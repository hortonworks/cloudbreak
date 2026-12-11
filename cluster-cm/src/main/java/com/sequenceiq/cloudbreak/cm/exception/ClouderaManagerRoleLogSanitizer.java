package com.sequenceiq.cloudbreak.cm.exception;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.common.anonymizer.AnonymizerUtil;

/**
 * Redacts and bounds a Cloudera Manager role's stderr log before it is surfaced in an exception message or logged.
 * <p>
 * The processing order is deliberate: the input is first bounded to a safe size, then redacted, and only then
 * truncated. Redacting before the final truncation guarantees that a secret marker is never cut away from its value,
 * leaving the value exposed. The initial size bound looks {@value #REDACTION_OVERLAP} characters in front of its cut
 * and moves the cut past any secret that straddles it, as recognised by this class's patterns or by
 * {@code AnonymizerUtil}'s, so it cannot split a marker from its value either.
 * <p>
 * The class is stateless and its own patterns are precompiled and linear in cost. Some {@code AnonymizerUtil} patterns
 * are not linear (e.g. {@code ldapmodify .* -w '}), but the input is always bounded to {@link #INPUT_CAP} before they
 * run &mdash; on both the {@link #sanitize(String)} path and the {@link #redact(String)} path &mdash; which bounds their
 * cost too, acceptable on this failure-only path and small enough that a future cancellation can interrupt a running
 * regex in good time. {@link #sanitize(String)} never throws; on any problem it logs and returns an empty result.
 * <p>
 * This is a security sanitizer, so it deliberately errs on the side of over-masking rather than leaking: any key whose
 * name ends in a secret word (e.g. {@code password}, {@code secret}, {@code token}, or anything ending in {@code key})
 * is masked, and the shared {@code AnonymizerUtil} adds bare-word false positives such as {@code "key store at"}
 * becoming {@code "key **** at"}. A slightly over-masked log is always preferable to one that leaks a credential.
 */
@Component
public class ClouderaManagerRoleLogSanitizer {

    /**
     * Upper bound on the amount of input the regex work is allowed to run over. Anything longer is reduced to its
     * last {@value} characters before redaction.
     */
    static final int INPUT_CAP = 64 * 1024;

    // Extra input in front of the INPUT_CAP cut that is searched for secrets straddling the cut. It is far longer than
    // any secret marker the patterns accept, so a marker whose value reaches past the cut is always seen whole.
    static final int REDACTION_OVERLAP = 1024;

    /**
     * Maximum length of the redacted {@code tail}.
     */
    static final int MAX_TAIL_LENGTH = 4096;

    /**
     * Maximum length of the whole redacted {@code extract} (several lines, one per line).
     */
    static final int MAX_EXTRACT_LENGTH = 500;

    // Maximum length of a single line inside the extract before it is abbreviated with ELLIPSIS.
    static final int MAX_EXTRACT_LINE_LENGTH = 300;

    // At most this many error-level lines are kept (the last ones, in original order) when any exist.
    private static final int MAX_ERROR_LINES = 3;

    // At most this many trailing non-noise lines are kept when there are no error-level lines.
    private static final int MAX_FALLBACK_LINES = 5;

    private static final String EXTRACT_SEPARATOR = "\n";

    // Capping the scanned length keeps the exception regex linear on pathological word-char runs.
    private static final int MAX_EXCEPTION_LINE_SCAN = 2048;

    private static final Logger LOGGER = LoggerFactory.getLogger(ClouderaManagerRoleLogSanitizer.class);

    private static final String MASK = "****";

    private static final String ELLIPSIS = "...";

    // Matching starts at the secret word itself, not at the start of the key name: any key-name text before it is left
    // untouched anyway, and a leading [\w.-]* run would make every position of a long word-char run backtrack.
    // 'key' deliberately also matches accessKey/privateKey/apiKey/secretKey (over-masking is intended).
    private static final String SECRET_KEY_NAME = "(?:password|passwd|secret|credential|token|key)";

    // A secret assignment: the secret key word, an optional closing quote, ':' or '=', and optional surrounding
    // whitespace. The quote may be backslash-escaped, as in JSON embedded in a JSON string: {\"password\":\"x\"}.
    private static final String SECRET_ASSIGNMENT_PREFIX =
            "(?i)(" + SECRET_KEY_NAME + "(?:\\\\?[\"'])?\\s*[:=]\\s*)";

    // Secret values after such a prefix: escaped-double-quoted, double-quoted, single-quoted (all tolerating a missing
    // closing quote, but never running past the end of the line), or bare. Possessive quantifiers keep each match
    // linear. The whole value is masked as one unit. Inside an escaped value, \\\\ (an escaped backslash) and \\\" (an
    // escaped quote) are consumed whole, so neither is mistaken for the closing \".
    private static final Pattern SECRET_VALUE_ESCAPED_DOUBLE_QUOTED = Pattern.compile(
            SECRET_ASSIGNMENT_PREFIX + "\\\\\"(?:\\\\\\\\\\\\\\\\|\\\\\\\\\\\\\"|[^\"\\\\\\r\\n]|\\\\[^\"\\r\\n])*+(?:\\\\\")?");

    private static final Pattern SECRET_VALUE_DOUBLE_QUOTED = Pattern.compile(
            SECRET_ASSIGNMENT_PREFIX + "\"(?:[^\"\\\\\\r\\n]|\\\\.)*+\"?");

    private static final Pattern SECRET_VALUE_SINGLE_QUOTED = Pattern.compile(
            SECRET_ASSIGNMENT_PREFIX + "'(?:[^'\\\\\\r\\n]|\\\\.)*+'?");

    private static final Pattern SECRET_VALUE_BARE = Pattern.compile(
            SECRET_ASSIGNMENT_PREFIX + "(?!\\\\[\"'])[^\\s'\"]++");

    // Credentials in a URL userinfo, e.g. jdbc:postgresql://user:pw@host. The bounded scheme and the bounded, greedy
    // password (matched up to the last '@' so a password containing '@' or '/' is still masked) keep this linear.
    private static final Pattern URL_CREDENTIALS = Pattern.compile(
            "([a-zA-Z][a-zA-Z0-9+.-]{0,31}://[^:/?#\\s@]+:)[^\\s]{1,256}@");

    private static final Pattern PWD_PARAM = Pattern.compile("(?i)(pwd=)[^\\s'\"]*");

    private static final Pattern TOKEN_ASSIGNMENT = Pattern.compile("(?i)(token[\"']?\\s*[:=]\\s*[\"']?)[^\\s'\"]+");

    private static final Pattern AUTHORIZATION_HEADER = Pattern.compile(
            "(?i)(authorization\\s*:\\s*(?:bearer|basic|digest|negotiate)\\s+)\\S+");

    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(\\bbearer\\s+)\\S+");

    // AWS long-term (AKIA) and temporary STS (ASIA) access key ids.
    private static final Pattern AWS_ACCESS_KEY_ID = Pattern.compile("(?:AKIA|ASIA)[0-9A-Z]{16}");

    // Every pattern redact() masks with, AnonymizerUtil's included, so the size bound never cuts through a secret.
    private static final List<Pattern> SECRET_PATTERNS = Stream.concat(
            Stream.of(SECRET_VALUE_ESCAPED_DOUBLE_QUOTED, SECRET_VALUE_DOUBLE_QUOTED, SECRET_VALUE_SINGLE_QUOTED,
                    SECRET_VALUE_BARE, URL_CREDENTIALS, PWD_PARAM, TOKEN_ASSIGNMENT, AUTHORIZATION_HEADER, BEARER_TOKEN,
                    AWS_ACCESS_KEY_ID),
            AnonymizerUtil.getPatterns().stream()).toList();

    // CM's redactor sometimes eats the newline after a value it masked to the literal marker LOG-REDACTED, gluing the
    // next (glog) line onto it, e.g. "password=LOG-REDACTEDF1124 10:00:...". Treating LOG-REDACTED as a complete value
    // by re-inserting the newline before a following glog severity prefix keeps that line intact and still masked.
    private static final Pattern LOG_REDACTED_BEFORE_GLOG = Pattern.compile("LOG-REDACTED(?=[IWEF]\\d{4}(?:\\d{4})? )");

    private static final Pattern NEW_LINE = Pattern.compile("\\r?\\n");

    private static final Pattern JAVA_EXCEPTION_LINE = Pattern.compile(
            "^\\s*([a-zA-Z_$][\\w$]*\\.)+[A-Z][\\w$]*(Exception|Error)(:.*)?$");

    // Noise lines produced by the CM agent wrapper around the role's own output, dropped before selecting the extract.
    private static final Pattern CM_AGENT_LOG_LINE = Pattern.compile(
            "^\\[\\d{1,2}/\\w{3}/\\d{4} [\\d:]+ [+-]\\d{4}\\] \\d+ \\S+ (?:redactor|launcher|proc_watcher)\\b.*");

    // The bare output of a `date` invocation, e.g. "Tue Nov 24 03:00:30 PM UTC 2026".
    private static final Pattern DATE_OUTPUT_LINE = Pattern.compile("^\\w{3} \\w{3} \\s?\\d{1,2} .*\\d{4}$");

    // A glog line at ERROR (E) or FATAL (F) severity. The date is 4 digits in older glog ("E1124 ...") or the full
    // 8 digits in newer builds ("E20261124 ..."), so both widths are accepted.
    private static final Pattern GLOG_ERROR_LINE = Pattern.compile("^[EF]\\d{4}(?:\\d{4})? ");

    // A CM agent wrapper line that announces the start of a role's process, e.g.
    // "[24/Nov/2026 15:55:54 +0000] 8835 MainThread redactor INFO Started launcher: /opt/.../impala.sh ...".
    // The supervisor retries a failed start by appending to the same stderr.log, so each such line begins a new attempt.
    private static final Pattern STARTED_LAUNCHER_MARKER = Pattern.compile("Started launcher:");

    // Impala/Kudu redirect their process stderr into a glog file, so stderr.log carries only lines like
    // "Redirecting stderr to /var/log/catalogd/catalogd...log.ERROR.20261124-155558.15534" and no real error.
    private static final Pattern REDIRECT_LINE = Pattern.compile("^Redirecting std(?:err|out) to\\b");

    // ERROR or FATAL as a standalone word (case-sensitive, to avoid matching e.g. "errorCount").
    private static final Pattern ERROR_WORD = Pattern.compile("\\b(?:ERROR|FATAL)\\b");

    public Optional<SanitizedRoleLog> sanitize(String rawLog) {
        try {
            if (rawLog == null || rawLog.isBlank()) {
                return Optional.empty();
            }
            String redacted = rawLog.length() > INPUT_CAP
                    ? dropLeadingPartialLine(redactPatterns(bound(rawLog)))
                    : redactPatterns(rawLog);
            String tail = buildTail(redacted);
            String extract = buildExtract(redacted);
            return Optional.of(new SanitizedRoleLog(extract, tail));
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to sanitize Cloudera Manager role log, returning empty result", e);
            return Optional.empty();
        }
    }

    // Cuts the input to about its last INPUT_CAP characters. A secret that starts before the cut and ends after it would
    // lose its marker and leak its value, so the cut is moved past the end of every such match. The leading partial
    // line is dropped only after redaction: a marker on that line may still own a value on the next one.
    private String bound(String input) {
        String window = input.substring(Math.max(0, input.length() - INPUT_CAP - REDACTION_OVERLAP));
        int cut = window.length() - INPUT_CAP;
        int previousCut;
        do {
            previousCut = cut;
            for (Pattern pattern : SECRET_PATTERNS) {
                cut = moveCutPastStraddlingMatch(pattern, window, cut);
            }
        } while (cut != previousCut);
        return window.substring(cut);
    }

    private int moveCutPastStraddlingMatch(Pattern pattern, String window, int cut) {
        Matcher matcher = pattern.matcher(window);
        int newCut = cut;
        while (matcher.find() && matcher.start() < newCut) {
            newCut = Math.max(newCut, matcher.end());
        }
        return newCut;
    }

    /**
     * Masks the password part of the credentials in the URLs of the text, e.g. {@code https://user:****@host/path}.
     *
     * @return the masked text, or {@code null} for {@code null}
     */
    public static String maskUrlCredentials(String text) {
        if (text == null) {
            return null;
        }
        return URL_CREDENTIALS.matcher(text).replaceAll("$1" + MASK + "@");
    }

    /**
     * Redacts secrets from an arbitrary piece of text with exactly the same patterns {@link #sanitize(String)} applies
     * to a role log, so a caller can redact another string (e.g. a failure reason) and compare it against a sanitized
     * extract on equal footing. Never throws: on any error it returns {@value #MASK} rather than risk leaking a secret.
     *
     * @return the redacted text, {@code ""} for {@code null}, or {@value #MASK} if redaction failed
     */
    public String redact(String rawText) {
        if (rawText == null) {
            return "";
        }
        try {
            String input = rawText.length() > INPUT_CAP ? bound(rawText) : rawText;
            return redactPatterns(input);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to redact text, returning a fully masked value to avoid leaking secrets", e);
            return MASK;
        }
    }

    private String redactPatterns(String input) {
        // Re-break CM's glued "LOG-REDACTED<glog line>" before anything else, so the glued-on glog line survives as its
        // own line and the bare-value pattern below masks only the LOG-REDACTED marker rather than eating into it.
        String redacted = LOG_REDACTED_BEFORE_GLOG.matcher(input).replaceAll("LOG-REDACTED\n");
        // Mask structured (quoted / bare) secrets first, so a whole value is masked as one unit before AnonymizerUtil's
        // bare-word patterns would otherwise mask only up to the first whitespace and leak a space-separated value.
        redacted = SECRET_VALUE_ESCAPED_DOUBLE_QUOTED.matcher(redacted).replaceAll("$1\\\\\"" + MASK + "\\\\\"");
        redacted = SECRET_VALUE_DOUBLE_QUOTED.matcher(redacted).replaceAll("$1\"" + MASK + "\"");
        redacted = SECRET_VALUE_SINGLE_QUOTED.matcher(redacted).replaceAll("$1'" + MASK + "'");
        redacted = SECRET_VALUE_BARE.matcher(redacted).replaceAll("$1" + MASK);
        redacted = AnonymizerUtil.anonymize(redacted);
        redacted = maskUrlCredentials(redacted);
        redacted = PWD_PARAM.matcher(redacted).replaceAll("$1" + MASK);
        redacted = TOKEN_ASSIGNMENT.matcher(redacted).replaceAll("$1" + MASK);
        redacted = AUTHORIZATION_HEADER.matcher(redacted).replaceAll("$1" + MASK);
        redacted = BEARER_TOKEN.matcher(redacted).replaceAll("$1" + MASK);
        redacted = AWS_ACCESS_KEY_ID.matcher(redacted).replaceAll(MASK);
        return redacted;
    }

    private String buildTail(String redacted) {
        String tail = redacted;
        if (tail.length() > MAX_TAIL_LENGTH) {
            tail = dropLeadingPartialLine(tail.substring(tail.length() - MAX_TAIL_LENGTH));
        }
        return tail.strip();
    }

    // Selects the meaningful lines of the redacted log: after dropping CM-wrapper noise, the last few error-level lines
    // if any exist, otherwise the last few remaining lines. Each kept line is bounded and they are joined into one
    // short, redacted extract. Falls back to the last non-blank original line so a log with content never yields empty.
    private String buildExtract(String redacted) {
        // A supervisor that retries a failed start appends every attempt to the same stderr.log; only the last attempt
        // is relevant, so when a "Started launcher:" marker exists keep only the lines after the last one.
        String[] lines = linesOfLastStartAttempt(NEW_LINE.split(redacted));
        List<String> kept = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String line : lines) {
            // Dedupe identical kept lines (after redaction) so a line repeated within the attempt is listed only once.
            if (!isNoise(line) && seen.add(line.strip())) {
                kept.add(line);
            }
        }
        if (kept.isEmpty()) {
            String fallback = selectLastNonBlankLine(lines);
            return fallback == null ? "" : cutLine(fallback.strip());
        }
        List<String> errorLines = kept.stream().filter(this::isErrorLine).toList();
        List<String> selected = errorLines.isEmpty()
                ? lastLines(kept, MAX_FALLBACK_LINES)
                : lastLines(errorLines, MAX_ERROR_LINES);
        String joined = selected.stream()
                .map(line -> cutLine(line.strip()))
                .collect(Collectors.joining(EXTRACT_SEPARATOR));
        return abbreviate(joined, MAX_EXTRACT_LENGTH);
    }

    private List<String> lastLines(List<String> lines, int max) {
        int from = Math.max(0, lines.size() - max);
        return lines.subList(from, lines.size());
    }

    // Returns the lines of the last start attempt: everything after the last "Started launcher:" CM agent line, or the
    // whole input if no such marker exists. The marker line itself is CM-wrapper noise and is excluded from the slice.
    private String[] linesOfLastStartAttempt(String[] lines) {
        int lastMarker = -1;
        for (int i = 0; i < lines.length; i++) {
            if (isStartedLauncherLine(lines[i])) {
                lastMarker = i;
            }
        }
        return lastMarker < 0 ? lines : Arrays.copyOfRange(lines, lastMarker + 1, lines.length);
    }

    private boolean isStartedLauncherLine(String line) {
        return STARTED_LAUNCHER_MARKER.matcher(line).find() && CM_AGENT_LOG_LINE.matcher(line).matches();
    }

    /**
     * Tells whether an extract carries no real failure information, i.e. it is blank or every one of its joined
     * segments is only a "Redirecting stderr/stdout to ..." line. Impala and Kudu redirect their process stderr into a
     * glog file, so their stderr.log yields such an extract and the caller should fall back to the role's full log.
     *
     * @return {@code true} when the extract is blank or contains only redirect lines, {@code false} otherwise
     */
    public boolean extractIsOnlyRedirectNoise(String extract) {
        if (extract == null || extract.isBlank()) {
            return true;
        }
        for (String segment : extract.split(Pattern.quote(EXTRACT_SEPARATOR))) {
            String stripped = segment.strip();
            if (!stripped.isEmpty() && !REDIRECT_LINE.matcher(stripped).find()) {
                return false;
            }
        }
        return true;
    }

    private boolean isNoise(String line) {
        if (line.isBlank()) {
            return true;
        }
        String stripped = line.strip();
        return line.contains("UserWarning: pkg_resources")
                || "import pkg_resources".equals(stripped)
                || line.startsWith("+ ")
                || CM_AGENT_LOG_LINE.matcher(line).matches()
                || DATE_OUTPUT_LINE.matcher(stripped).matches();
    }

    private boolean isErrorLine(String line) {
        return GLOG_ERROR_LINE.matcher(line.strip()).find()
                || line.contains("Caused by:")
                || isExceptionLine(line)
                || ERROR_WORD.matcher(line).find();
    }

    private boolean isExceptionLine(String line) {
        return line.strip().startsWith("Exception in thread")
                || (line.length() <= MAX_EXCEPTION_LINE_SCAN && JAVA_EXCEPTION_LINE.matcher(line).matches());
    }

    private String selectLastNonBlankLine(String[] lines) {
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].isBlank()) {
                return lines[i];
            }
        }
        return null;
    }

    private String dropLeadingPartialLine(String input) {
        int newLineIndex = input.indexOf('\n');
        if (newLineIndex >= 0) {
            return input.substring(newLineIndex + 1);
        }
        // No newline: drop the leading partial token too, so a fragment cut out of a longer token never surfaces.
        // Linear scan, no backtracking.
        int boundary = indexOfTokenBoundary(input);
        return boundary >= 0 ? input.substring(boundary) : "";
    }

    private int indexOfTokenBoundary(String input) {
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (Character.isWhitespace(c) || c == ',' || c == ';' || c == '&') {
                return i;
            }
        }
        return -1;
    }

    // Each kept line is emitted on its own line in the extract, so any embedded carriage return (a lone \r that
    // NEW_LINE did not split on) or stray newline is removed first to guarantee the line stays single-line.
    private String cutLine(String line) {
        return abbreviate(line.replace("\r", "").replace("\n", ""), MAX_EXTRACT_LINE_LENGTH);
    }

    private String abbreviate(String text, int max) {
        if (text.length() > max) {
            return text.substring(0, max) + ELLIPSIS;
        }
        return text;
    }

    /**
     * Immutable result of sanitizing a role log.
     *
     * @param extract a short, redacted set of the most meaningful lines (one per line) to append to a failure message
     * @param tail    the redacted last part of the log, suitable for logging
     */
    public record SanitizedRoleLog(String extract, String tail) {
    }
}
