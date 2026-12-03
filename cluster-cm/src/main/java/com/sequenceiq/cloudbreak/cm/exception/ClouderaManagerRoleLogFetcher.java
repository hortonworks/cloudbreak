package com.sequenceiq.cloudbreak.cm.exception;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.sequenceiq.cloudbreak.cluster.util.RoleStderrSuffix;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogSanitizer.SanitizedRoleLog;
import com.sequenceiq.cloudbreak.cm.exception.CommandDetails.CommandStatus;

import okhttp3.Call;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Best-effort fetcher of a failed Cloudera Manager role's stderr. On the failure-only path it queries
 * {@link RolesResourceApi#getStandardError(String, String, String)} for a bounded number of failed roles in parallel
 * and, from each fetched stderr, builds two things in a single fetch:
 * <ul>
 *     <li>a short, redacted extract per role, appended to the existing user-facing failure message; and</li>
 *     <li>a detailed text with the whole redacted stderr per role (tail-capped at {@value #MAX_DETAIL_BYTES_PER_ROLE}
 *     bytes), plus the redacted full-log tail when the stderr-only-redirect fallback was used. This detail is logged to
 *     the Cloudbreak log only (never surfaced to the user or shipped to the control plane).</li>
 * </ul>
 * Every CM interaction is best effort: any failure (API error, timeout, interruption) skips that single role, is logged
 * at debug/warn and never thrown, so surfacing richer failure context can never turn a failure into a different one.
 */
@Component
public class ClouderaManagerRoleLogFetcher {

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerRoleLogFetcher.class);

    private static final int MAX_SUFFIX_LENGTH = 1500;

    // Upper bound, in UTF-8 bytes, on the detailed, whole-stderr text kept per role in the logged detail. The tail is
    // kept and a marker is prefixed when the text is cut. The redaction bounds the text to
    // ClouderaManagerRoleLogSanitizer#INPUT_CAP characters, which can be several times as many bytes for non-ASCII
    // text, so this byte ceiling is enforced on its own rather than derived from that character count.
    private static final int MAX_DETAIL_BYTES_PER_ROLE = 64 * 1024;

    // Overall ceiling on the whole logged detail section, independent of role count: role sections that no longer fit
    // in this many bytes are omitted so the logged detail can never blow up regardless of how many roles are appended.
    private static final int MAX_DETAIL_TOTAL_BYTES = 128 * 1024;

    // Upper bound on the bytes the omission marker ("\n[... <n> more role log section(s) omitted ...]") can add after
    // the kept role sections. The whole-section cap reserves this room so the detail, marker included, never exceeds
    // MAX_DETAIL_TOTAL_BYTES.
    private static final int MAX_OMISSION_MARKER_BYTES = 64;

    // The role's full log is read stream-bounded: only the last FULL_LOG_TAIL_BYTES are kept (the per-process glog file
    // ends with the failure). The fetch first asks CM for only that suffix via a Range header; if CM ignores it and
    // streams the whole log, it is streamed through the ring in full keeping only the last FULL_LOG_TAIL_BYTES, so the
    // surfaced tail is always the real end of the log. The read is bounded in time by the fetch budget: its cancellation
    // interrupts the read, in which case no full-log extract is produced for that role.
    private static final int FULL_LOG_TAIL_BYTES = 64 * 1024;

    private static final int FULL_LOG_READ_CHUNK = 8 * 1024;

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    // The ellipsis the sanitizer appends to a line it abbreviates; stripped before comparing an extract line to a reason.
    private static final String ELLIPSIS = "...";

    // Only extract lines at least this long count toward the dedup: a short, generic line (e.g. "Error") is a substring
    // of almost any reason and must not, on its own, suppress an otherwise useful extract.
    private static final int MIN_DEDUP_LINE_LENGTH = 20;

    private final ClouderaManagerApiFactory clouderaManagerApiFactory;

    private final ClouderaManagerRoleLogSanitizer roleLogSanitizer;

    private final ExecutorService executorService;

    @Value("${cb.cm.role.stderr.fetch.enabled:true}")
    private boolean enabled;

    @Value("${cb.cm.role.stderr.fetch.max.roles:3}")
    private int maxRoles;

    @Value("${cb.cm.role.stderr.fetch.timeout.seconds:10}")
    private long timeoutSeconds;

    public ClouderaManagerRoleLogFetcher(
            ClouderaManagerApiFactory clouderaManagerApiFactory,
            ClouderaManagerRoleLogSanitizer roleLogSanitizer,
            @Qualifier(ClouderaManagerRoleLogFetcherConfig.CM_ROLE_LOG_FETCHER_EXECUTOR) ExecutorService executorService) {
        this.clouderaManagerApiFactory = clouderaManagerApiFactory;
        this.roleLogSanitizer = roleLogSanitizer;
        this.executorService = executorService;
    }

    /**
     * Fetches and sanitizes the stderr extract of each given role, best effort. Duplicate targets are collapsed, at
     * most {@code maxRoles} are queried, the queries run in parallel under an overall time budget, and only non-empty
     * extracts are returned in the targets' insertion order. Never throws; a target that cannot be fetched is skipped.
     *
     * @return target to redacted extract, insertion order preserved; empty when disabled or nothing could be fetched
     */
    public Map<RoleLogTarget, String> fetchExtracts(ApiClient apiClient, List<RoleLogTarget> targets) {
        Map<RoleLogTarget, String> extracts = new LinkedHashMap<>();
        // This path consumes only the short extract, so the whole-stderr detail redaction is skipped entirely.
        for (Map.Entry<RoleLogTarget, RoleLogContent> entry : fetchContents(apiClient, targets, false).entrySet()) {
            String extract = entry.getValue().extract();
            if (StringUtils.isNotBlank(extract)) {
                extracts.put(entry.getKey(), extract);
            }
        }
        return extracts;
    }

    // Fetches the full per-role content (short sanitized extract + whole redacted stderr + optional redacted full-log
    // tail) in a single parallel pass, so the user-facing suffix and the logged detail never fetch twice. The
    // detail-only redaction is produced only when includeDetail is set, so the extract-only callers pay nothing for it.
    private Map<RoleLogTarget, RoleLogContent> fetchContents(ApiClient apiClient, List<RoleLogTarget> targets, boolean includeDetail) {
        Map<RoleLogTarget, RoleLogContent> contents = new LinkedHashMap<>();
        if (!enabled) {
            LOGGER.debug("Cloudera Manager role stderr fetching is disabled, skipping");
            return contents;
        }
        if (targets == null || targets.isEmpty()) {
            return contents;
        }
        List<RoleLogTarget> distinctTargets = targets.stream().distinct().limit(maxRoles).toList();
        RolesResourceApi rolesResourceApi = clouderaManagerApiFactory.getRolesResourceApi(apiClient);
        Map<RoleLogTarget, Future<RoleLogContent>> futures = new LinkedHashMap<>();
        for (RoleLogTarget target : distinctTargets) {
            try {
                futures.put(target, executorService.submit(fetchTask(rolesResourceApi, target, includeDetail)));
            } catch (RejectedExecutionException e) {
                LOGGER.debug("Cloudera Manager role stderr fetch executor rejected the task for {}, skipping it", target);
            }
        }
        collectContents(futures, contents);
        if (!contents.isEmpty()) {
            LOGGER.info("Fetched Cloudera Manager role stderr for roles: {}", contents.keySet());
        }
        return contents;
    }

    private Callable<RoleLogContent> fetchTask(RolesResourceApi rolesResourceApi, RoleLogTarget target, boolean includeDetail) {
        return () -> {
            // RolesResourceApi#getStandardError parameter order is (clusterName, roleName, serviceName), matching the
            // CM path /clusters/{clusterName}/services/{serviceName}/roles/{roleName}/logs/stderr.
            String rawStderr = rolesResourceApi.getStandardError(target.clusterName(), target.roleName(), target.serviceName());
            Optional<SanitizedRoleLog> sanitized = roleLogSanitizer.sanitize(rawStderr);
            // The whole-stderr redaction feeds the logged detail only; the extract-only path skips it.
            String redactedStderr = includeDetail ? roleLogSanitizer.redact(rawStderr) : "";
            if (isUsefulExtract(sanitized)) {
                sanitized.ifPresent(log -> LOGGER.debug("Cloudera Manager role stderr for {}: {}", target, log.tail()));
                return new RoleLogContent(sanitized, redactedStderr, Optional.empty());
            }
            // Impala/Kudu redirect their stderr into a glog file, so stderr.log holds only "Redirecting stderr to ..."
            // lines; fall back to the role's full log and use its error lines. The full log is fetched regardless of
            // includeDetail because the extract itself depends on it; only its redacted tail is detail-only. Best
            // effort: on any failure keep stderr.
            Optional<String> rawFullLogTail = fetchFullLogRawTail(rolesResourceApi, target);
            Optional<SanitizedRoleLog> fromFullLog = rawFullLogTail.flatMap(roleLogSanitizer::sanitize);
            if (isUsefulExtract(fromFullLog)) {
                fromFullLog.ifPresent(log -> LOGGER.debug("Cloudera Manager role full log for {}: {}", target, log.tail()));
                Optional<String> redactedFullLogTail = includeDetail
                        ? rawFullLogTail.map(roleLogSanitizer::redact)
                        : Optional.empty();
                return new RoleLogContent(fromFullLog, redactedStderr, redactedFullLogTail);
            }
            return new RoleLogContent(sanitized, redactedStderr, Optional.empty());
        };
    }

    private boolean isUsefulExtract(Optional<SanitizedRoleLog> sanitized) {
        return sanitized.map(SanitizedRoleLog::extract)
                .filter(StringUtils::isNotBlank)
                .filter(extract -> !roleLogSanitizer.extractIsOnlyRedirectNoise(extract))
                .isPresent();
    }

    // Reads the role's full log stream-bounded and returns its decoded tail. The call first asks CM for only the last
    // FULL_LOG_TAIL_BYTES via a suffix Range header (getFullLogCall yields an okhttp Call with CM auth already applied,
    // rebuilt here with the extra header). When CM honours it (HTTP 206) the bounded body is the tail; when CM ignores
    // it (HTTP 200) the whole log is streamed through the ring keeping only the last FULL_LOG_TAIL_BYTES. getFullLog
    // parameter order matches getStandardError: (clusterName, roleName, serviceName). Best effort: any API, IO or
    // runtime failure (including the read being interrupted when the fetch budget's cancellation fires) is logged and
    // swallowed so the failure message is never broken; an interrupted read simply produces no full-log extract.
    private Optional<String> fetchFullLogRawTail(RolesResourceApi rolesResourceApi, RoleLogTarget target) {
        try {
            Call call = rolesResourceApi.getFullLogCall(target.clusterName(), target.roleName(), target.serviceName(), null, null);
            Request rangeRequest = call.request().newBuilder()
                    .header("Range", "bytes=-" + FULL_LOG_TAIL_BYTES)
                    .build();
            Call rangeCall = rolesResourceApi.getApiClient().getHttpClient().newCall(rangeRequest);
            try (Response response = rangeCall.execute()) {
                ResponseBody body = response.body();
                if (!response.isSuccessful() || body == null) {
                    LOGGER.debug("Cloudera Manager role full log fetch for {} returned HTTP {}, skipping the fallback",
                            target, response.code());
                    return Optional.empty();
                }
                boolean rangeHonoured = response.code() == HttpURLConnection.HTTP_PARTIAL;
                LOGGER.debug("Cloudera Manager role full log fetch for {} returned HTTP {} (range {})",
                        target, response.code(), rangeHonoured ? "honoured" : "ignored");
                try (InputStream in = body.byteStream()) {
                    byte[] tail = readBoundedTail(in);
                    return Optional.of(new String(tail, StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to fetch Cloudera Manager role full log for {}, skipping the fallback", target, e);
            return Optional.empty();
        }
    }

    // Streams the input to EOF keeping only its last FULL_LOG_TAIL_BYTES in a ring buffer, so the surfaced tail is
    // always the real end of the log. When CM honoured the suffix Range the whole body is that tail; when it ignored it
    // and streams the whole log, the ring keeps memory bounded regardless of size. The read is bounded in time by the
    // fetch budget: collectContents cancels the worker on timeout, which interrupts it, so each chunk read checks the
    // interrupt flag and aborts with an InterruptedIOException rather than relying on Okio to notice the interrupt.
    private byte[] readBoundedTail(InputStream in) throws IOException {
        byte[] ring = new byte[FULL_LOG_TAIL_BYTES];
        int filled = 0;
        int writePos = 0;
        byte[] chunk = new byte[FULL_LOG_READ_CHUNK];
        int read;
        while ((read = in.read(chunk)) != -1) {
            if (Thread.currentThread().isInterrupted()) {
                throw new InterruptedIOException("Interrupted while reading the Cloudera Manager role full log");
            }
            for (int i = 0; i < read; i++) {
                ring[writePos] = chunk[i];
                writePos = (writePos + 1) % ring.length;
                if (filled < ring.length) {
                    filled++;
                }
            }
        }
        byte[] result = new byte[filled];
        int start = filled < ring.length ? 0 : writePos;
        for (int i = 0; i < filled; i++) {
            result[i] = ring[(start + i) % ring.length];
        }
        return result;
    }

    private void collectContents(Map<RoleLogTarget, Future<RoleLogContent>> futures, Map<RoleLogTarget, RoleLogContent> contents) {
        long deadlineNanos = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        Iterator<Map.Entry<RoleLogTarget, Future<RoleLogContent>>> iterator = futures.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<RoleLogTarget, Future<RoleLogContent>> entry = iterator.next();
            RoleLogTarget target = entry.getKey();
            Future<RoleLogContent> future = entry.getValue();
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                LOGGER.warn("Cloudera Manager role stderr fetch time budget exhausted before {}, skipping it and the rest", target);
                future.cancel(true);
                cancelRemaining(iterator);
                return;
            }
            try {
                RoleLogContent content = future.get(remainingNanos, TimeUnit.NANOSECONDS);
                if (content != null && content.hasContent()) {
                    contents.put(target, content);
                }
            } catch (TimeoutException e) {
                LOGGER.warn("Timed out fetching Cloudera Manager role stderr for {}, skipping it and the rest", target);
                future.cancel(true);
                cancelRemaining(iterator);
                return;
            } catch (InterruptedException e) {
                LOGGER.warn("Interrupted while fetching Cloudera Manager role stderr for {}, skipping it and the rest", target);
                future.cancel(true);
                cancelRemaining(iterator);
                Thread.currentThread().interrupt();
                return;
            } catch (ExecutionException | RuntimeException e) {
                LOGGER.warn("Failed to fetch Cloudera Manager role stderr for {}, skipping it", target, e);
            }
        }
    }

    private void cancelRemaining(Iterator<Map.Entry<RoleLogTarget, Future<RoleLogContent>>> iterator) {
        while (iterator.hasNext()) {
            iterator.next().getValue().cancel(true);
        }
    }

    /**
     * Formats the extracts into a short suffix with every role and every one of its stderr lines on its own line, e.g.
     * {@code "\n\nRole stderr:\nhdfs/hdfs-NAMENODE-1:\n<line1>\n<line2>\nyarn/yarn-RESOURCEMANAGER-1:\n<line1>"}.
     * Each extract already carries its selected lines separated by newlines. The whole suffix is capped at
     * {@value #MAX_SUFFIX_LENGTH} characters.
     *
     * @return the suffix with a leading blank line, or an empty string when there is nothing to append
     */
    public String formatExtractSuffix(Map<RoleLogTarget, String> extracts) {
        if (extracts == null || extracts.isEmpty()) {
            return "";
        }
        StringBuilder suffix = new StringBuilder(RoleStderrSuffix.HEADER);
        for (Map.Entry<RoleLogTarget, String> entry : extracts.entrySet()) {
            RoleLogTarget target = entry.getKey();
            suffix.append('\n').append(target.serviceName()).append('/').append(target.roleName()).append(':')
                    .append('\n').append(entry.getValue());
        }
        return StringUtils.abbreviate(suffix.toString(), MAX_SUFFIX_LENGTH);
    }

    /**
     * Convenience for the pollers: builds targets from the failed leaf commands that carry a cluster, service and role,
     * fetches and sanitizes their stderr, drops any role whose result message already contains the same extract
     * (CB-35618 deduplication) and appends the formatted suffix to the message. In the same single fetch it additionally
     * builds a detailed text &mdash; the whole redacted stderr of each failed role ({@code "svc/role stderr:"}) tail-capped
     * at {@value #MAX_DETAIL_BYTES_PER_ROLE} bytes and the redacted full-log tail ({@code "svc/role log tail:"}) when the
     * stderr-only-redirect fallback was used &mdash; and logs it to the Cloudbreak log only. Never throws; on any error
     * the plain message is returned.
     *
     * @return the short, user-facing message with the redacted role stderr extract appended
     */
    public String appendRoleStderr(String message, ApiClient apiClient, List<CommandDetails> failedCommands) {
        try {
            Map<RoleLogTarget, String> reasonByTarget = buildReasonByTarget(failedCommands);
            if (reasonByTarget.isEmpty()) {
                return message;
            }
            Map<RoleLogTarget, RoleLogContent> contents = fetchContents(apiClient, new ArrayList<>(reasonByTarget.keySet()), true);
            if (contents.isEmpty()) {
                return message;
            }
            String shortMessage = message + formatExtractSuffix(dedupExtracts(contents, reasonByTarget));
            logDetailSection(contents);
            return shortMessage;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to append Cloudera Manager role stderr to the failure message, returning it unchanged", e);
            return message;
        }
    }

    private Map<RoleLogTarget, String> buildReasonByTarget(List<CommandDetails> failedCommands) {
        Map<RoleLogTarget, String> reasonByTarget = new LinkedHashMap<>();
        if (failedCommands == null || failedCommands.isEmpty()) {
            return reasonByTarget;
        }
        for (CommandDetails failedCommand : failedCommands) {
            // doStatusCheck passes failed-or-active commands; only genuinely FAILED ones have a final stderr to fetch.
            if (failedCommand.getCommandStatus() != CommandStatus.FAILED) {
                continue;
            }
            toTarget(failedCommand).ifPresent(target ->
                    reasonByTarget.merge(target, failedCommand.getReason(), (existing, added) -> existing + ' ' + added));
        }
        return reasonByTarget;
    }

    private Map<RoleLogTarget, String> dedupExtracts(Map<RoleLogTarget, RoleLogContent> contents, Map<RoleLogTarget, String> reasonByTarget) {
        Map<RoleLogTarget, String> newExtracts = new LinkedHashMap<>();
        for (Map.Entry<RoleLogTarget, RoleLogContent> entry : contents.entrySet()) {
            String extract = entry.getValue().extract();
            if (StringUtils.isBlank(extract)) {
                continue;
            }
            // The extract is already sanitized, but the reason is the raw CM command message. Redact it with the same
            // patterns and compare whitespace-normalized and case-insensitively, so a reason that already carries the
            // (redacted) stderr is not duplicated regardless of masking or case differences.
            String reason = reasonByTarget.getOrDefault(entry.getKey(), "");
            String redactedReason = normalizeForCompare(roleLogSanitizer.redact(reason));
            if (!reasonContainsExtract(redactedReason, extract)) {
                newExtracts.put(entry.getKey(), extract);
            }
        }
        return newExtracts;
    }

    // The extract's lines are each abbreviated with a trailing ELLIPSIS when longer than the sanitizer's per-line cap,
    // so the raw extract is not a substring of the reason. Compare each line's pre-abbreviation text instead: the role
    // is treated as a duplicate only when the reason already contains every one of its (possibly abbreviated) lines
    // that is long enough to carry real signal. Short, generic lines are ignored, and when no line qualifies the
    // extract is never treated as a duplicate.
    private boolean reasonContainsExtract(String redactedReason, String extract) {
        boolean anyQualifyingLine = false;
        for (String line : extract.split("\n")) {
            String normalized = StringUtils.removeEnd(normalizeForCompare(line), ELLIPSIS);
            if (normalized.length() < MIN_DEDUP_LINE_LENGTH) {
                continue;
            }
            anyQualifyingLine = true;
            if (!redactedReason.contains(normalized)) {
                return false;
            }
        }
        return anyQualifyingLine;
    }

    // Builds the detailed section and logs it to the Cloudbreak log only. It is never returned to the caller, so it
    // cannot reach the user-facing message, the flow log payload or the control plane.
    private void logDetailSection(Map<RoleLogTarget, RoleLogContent> contents) {
        String detailSection = formatDetailSection(contents);
        if (StringUtils.isNotBlank(detailSection)) {
            LOGGER.info("Cloudera Manager failed role log detail (redacted, Cloudbreak log only):{}", detailSection);
        }
    }

    // Builds the detailed section: the whole redacted stderr of every fetched failed role (noise kept, all attempts),
    // plus the redacted full-log tail when the fallback was used. Each piece is tail-capped per role, and whole labeled
    // sections are kept in order while they fit, so a role's header is never cut off its log. Sections past the overall
    // budget are replaced by an omission marker, keeping the detail within MAX_DETAIL_TOTAL_BYTES regardless of role count.
    private String formatDetailSection(Map<RoleLogTarget, RoleLogContent> contents) {
        List<String> sections = new ArrayList<>();
        for (Map.Entry<RoleLogTarget, RoleLogContent> entry : contents.entrySet()) {
            RoleLogTarget target = entry.getKey();
            RoleLogContent content = entry.getValue();
            addDetailSection(sections, target, "stderr", content.redactedStderr());
            content.redactedFullLogTail().ifPresent(logTail -> addDetailSection(sections, target, "log tail", logTail));
        }
        return joinWithinTotalBudget(sections);
    }

    private void addDetailSection(List<String> sections, RoleLogTarget target, String label, String text) {
        String body = capTail(text, MAX_DETAIL_BYTES_PER_ROLE);
        if (StringUtils.isNotBlank(body)) {
            sections.add("\n" + target.serviceName() + '/' + target.roleName() + ' ' + label + ":\n" + body);
        }
    }

    private String joinWithinTotalBudget(List<String> sections) {
        int budget = MAX_DETAIL_TOTAL_BYTES - MAX_OMISSION_MARKER_BYTES;
        StringBuilder detail = new StringBuilder();
        int usedBytes = 0;
        int kept = 0;
        for (String section : sections) {
            int sectionBytes = section.getBytes(StandardCharsets.UTF_8).length;
            if (usedBytes + sectionBytes > budget) {
                break;
            }
            detail.append(section);
            usedBytes += sectionBytes;
            kept++;
        }
        int omitted = sections.size() - kept;
        if (omitted > 0) {
            LOGGER.debug("Omitting {} role log section(s) from the detailed message to stay within {} bytes", omitted, MAX_DETAIL_TOTAL_BYTES);
            detail.append("\n[... ").append(omitted).append(" more role log section(s) omitted ...]");
        }
        return detail.toString();
    }

    // Keeps the last maxBytes UTF-8 bytes of the text, prefixing a marker when it is cut. A multi-byte character split
    // at the cut decodes to one or more leading replacement chars, all of which are dropped so the kept tail starts on
    // a clean character. The marker reports the bytes actually dropped, recomputed from the kept tail so the dropped
    // partial sequence is counted too rather than the pre-strip cut offset.
    private String capTail(String text, int maxBytes) {
        if (StringUtils.isEmpty(text)) {
            return "";
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return text;
        }
        String tail = StringUtils.stripStart(new String(bytes, bytes.length - maxBytes, maxBytes, StandardCharsets.UTF_8), "\uFFFD");
        int droppedBytes = bytes.length - tail.getBytes(StandardCharsets.UTF_8).length;
        return "[... truncated " + droppedBytes + " bytes ...]\n" + tail;
    }

    private Optional<RoleLogTarget> toTarget(CommandDetails commandDetails) {
        Optional<String> clusterName = commandDetails.getClusterName().filter(StringUtils::isNotBlank);
        Optional<String> serviceName = commandDetails.getServiceName().filter(StringUtils::isNotBlank);
        Optional<String> roleName = commandDetails.getRoleName().filter(StringUtils::isNotBlank);
        if (clusterName.isPresent() && serviceName.isPresent() && roleName.isPresent()) {
            return Optional.of(new RoleLogTarget(clusterName.get(), serviceName.get(), roleName.get()));
        }
        return Optional.empty();
    }

    private String normalizeForCompare(String value) {
        return WHITESPACE.matcher(value.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    // Per-role fetched content: the short sanitized extract (user-facing suffix + dedup), the whole redacted stderr
    // (logged detail) and, when the full-log fallback was used, its redacted tail.
    record RoleLogContent(Optional<SanitizedRoleLog> sanitized, String redactedStderr, Optional<String> redactedFullLogTail) {

        private String extract() {
            return sanitized.map(SanitizedRoleLog::extract).orElse("");
        }

        private boolean hasContent() {
            return StringUtils.isNotBlank(extract())
                    || StringUtils.isNotBlank(redactedStderr)
                    || redactedFullLogTail.filter(StringUtils::isNotBlank).isPresent();
        }
    }
}
