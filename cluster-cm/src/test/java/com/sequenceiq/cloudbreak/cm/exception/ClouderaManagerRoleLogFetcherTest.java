package com.sequenceiq.cloudbreak.cm.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.api.swagger.RolesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.sequenceiq.cloudbreak.cm.client.retry.ClouderaManagerApiFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogSanitizer.SanitizedRoleLog;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerRoleLogFetcherTest {

    private static final String CLUSTER = "cluster-1";

    private static final String SVC1 = "svc-1";

    private static final String ROLE1 = "role-1";

    private static final String SVC2 = "svc-2";

    private static final String ROLE2 = "role-2";

    private static final RoleLogTarget TARGET1 = new RoleLogTarget(CLUSTER, SVC1, ROLE1);

    private static final RoleLogTarget TARGET2 = new RoleLogTarget(CLUSTER, SVC2, ROLE2);

    // The prefix the fetcher logs the redacted detail section with; the formatted detail section follows it.
    private static final String DETAIL_LOG_PREFIX = "Cloudera Manager failed role log detail (redacted, Cloudbreak log only):";

    @Mock
    private ClouderaManagerApiFactory clouderaManagerApiFactory;

    @Mock
    private ClouderaManagerRoleLogSanitizer roleLogSanitizer;

    @Mock
    private RolesResourceApi rolesResourceApi;

    @Mock
    private ApiClient apiClient;

    private ExecutorService executorService;

    private ClouderaManagerRoleLogFetcher underTest;

    private ListAppender<ILoggingEvent> logAppender;

    private Logger fetcherLogger;

    @BeforeEach
    void setUp() {
        executorService = Executors.newCachedThreadPool();
        underTest = new ClouderaManagerRoleLogFetcher(clouderaManagerApiFactory, roleLogSanitizer, executorService);
        ReflectionTestUtils.setField(underTest, "enabled", true);
        ReflectionTestUtils.setField(underTest, "maxRoles", 3);
        ReflectionTestUtils.setField(underTest, "timeoutSeconds", 10L);
        lenient().when(roleLogSanitizer.redact(ArgumentMatchers.anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        logAppender = new ListAppender<>();
        logAppender.start();
        fetcherLogger = (Logger) LoggerFactory.getLogger(ClouderaManagerRoleLogFetcher.class);
        fetcherLogger.addAppender(logAppender);
    }

    @AfterEach
    void tearDown() {
        fetcherLogger.detachAppender(logAppender);
        executorService.shutdownNow();
    }

    @Test
    void fetchExtractsReturnsEmptyWhenDisabled() {
        ReflectionTestUtils.setField(underTest, "enabled", false);

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).isEmpty();
        verify(clouderaManagerApiFactory, never()).getRolesResourceApi(apiClient);
    }

    @Test
    void fetchExtractsReturnsExtractsForEveryRoleInOrder() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE2, SVC2)).thenReturn("raw-2");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("extract-1"));
        when(roleLogSanitizer.sanitize("raw-2")).thenReturn(sanitized("extract-2"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1, TARGET2));

        assertThat(result).containsExactly(Map.entry(TARGET1, "extract-1"), Map.entry(TARGET2, "extract-2"));
    }

    @Test
    void fetchExtractsCapsAtMaxRoles() throws Exception {
        ReflectionTestUtils.setField(underTest, "maxRoles", 1);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("extract-1"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1, TARGET2));

        assertThat(result).containsExactly(Map.entry(TARGET1, "extract-1"));
        verify(rolesResourceApi, never()).getStandardError(CLUSTER, ROLE2, SVC2);
    }

    @Test
    void fetchExtractsCollapsesDuplicateTargets() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("extract-1"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1, TARGET1, TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "extract-1"));
        verify(rolesResourceApi).getStandardError(CLUSTER, ROLE1, SVC1);
    }

    @Test
    void fetchExtractsSkipsRoleThatThrowsAndKeepsTheRest() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenThrow(new ApiException("boom"));
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE2, SVC2)).thenReturn("raw-2");
        when(roleLogSanitizer.sanitize("raw-2")).thenReturn(sanitized("extract-2"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1, TARGET2));

        assertThat(result).containsExactly(Map.entry(TARGET2, "extract-2"));
    }

    @Test
    void fetchExtractsFallsBackToFullLogWhenStderrHasOnlyRedirectLines() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        when(roleLogSanitizer.sanitize("raw-stderr")).thenReturn(sanitized("Redirecting stderr to /var/log/x.log"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        mockFullLogCall(HttpURLConnection.HTTP_OK, "E1124 10:00:00 1 a.cc:1] boom");
        when(roleLogSanitizer.sanitize("E1124 10:00:00 1 a.cc:1] boom")).thenReturn(sanitized("E1124 boom"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "E1124 boom"));
        verify(rolesResourceApi).getFullLogCall(CLUSTER, ROLE1, SVC1, null, null);
    }

    @Test
    void fetchExtractsUsesBoundedBodyAsTailWhenCmHonoursRange() throws Exception {
        // CM answers 206 Partial Content for the suffix Range, so the bounded body is read straight as the tail.
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        when(roleLogSanitizer.sanitize("raw-stderr")).thenReturn(sanitized("Redirecting stderr to /var/log/x.log"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        mockFullLogCall(HttpURLConnection.HTTP_PARTIAL, "E1124 10:00:00 1 a.cc:1] partial boom");
        when(roleLogSanitizer.sanitize("E1124 10:00:00 1 a.cc:1] partial boom")).thenReturn(sanitized("partial boom"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "partial boom"));
    }

    @Test
    void fetchExtractsDoesNotFetchFullLogWhenStderrIsUseful() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "disk full"));
        verify(rolesResourceApi, never()).getFullLogCall(ArgumentMatchers.anyString(), ArgumentMatchers.anyString(),
                ArgumentMatchers.anyString(), ArgumentMatchers.any(), ArgumentMatchers.any());
    }

    @Test
    void fetchExtractsKeepsStderrExtractWhenFullLogFallbackFails() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        when(roleLogSanitizer.sanitize("raw-stderr")).thenReturn(sanitized("Redirecting stderr to /var/log/x.log"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        when(rolesResourceApi.getFullLogCall(CLUSTER, ROLE1, SVC1, null, null)).thenThrow(new ApiException("full log down"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "Redirecting stderr to /var/log/x.log"));
    }

    @Test
    void fetchExtractsReadsOnlyTheBoundedTailOfTheFullLogWhenRangeIgnored() throws Exception {
        String head = "THIS-IS-THE-HEAD-THAT-MUST-BE-DROPPED\n";
        String bodyBytes = head + "y".repeat(64 * 1024);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        // sanitize matches both the stderr (first call) and the full-log tail (second call); capture to assert the tail.
        ArgumentCaptor<String> sanitizeCaptor = ArgumentCaptor.forClass(String.class);
        when(roleLogSanitizer.sanitize(sanitizeCaptor.capture()))
                .thenReturn(sanitized("Redirecting stderr to /var/log/x.log"), sanitized("tail boom"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        // CM answers 200 (Range ignored) and streams the whole body; only the bounded tail is kept from the stream.
        mockFullLogCall(HttpURLConnection.HTTP_OK, bodyBytes);

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "tail boom"));
        String fullLogTail = sanitizeCaptor.getAllValues().get(sanitizeCaptor.getAllValues().size() - 1);
        assertThat(fullLogTail).hasSize(64 * 1024).doesNotContain("THIS-IS-THE-HEAD");
    }

    @Test
    void fetchExtractsKeepsRealEndWhenIgnoredRangeStreamsLargeLog() throws Exception {
        // CM answers 200 (Range ignored) and streams a log larger than 8 MB; the whole body is streamed through the
        // ring, so the kept tail is the real end of the log (REAL-ERROR), never the head or a window around the former
        // 8 MB stop point (HEAD-MARKER at the start, OLD-ERROR placed just before the 8 MB mark).
        int tailBytes = 64 * 1024;
        String tail = "f".repeat(tailBytes - "REAL-ERROR".length()) + "REAL-ERROR";
        int eightMb = 8 * 1024 * 1024;
        int bodySize = eightMb + 256 * 1024;
        int firstFillerLen = eightMb - "HEAD-MARKER".length() - "OLD-ERROR".length();
        int afterOldFillerLen = bodySize - eightMb - tail.length();
        String body = "HEAD-MARKER" + "p".repeat(firstFillerLen) + "OLD-ERROR" + "q".repeat(afterOldFillerLen) + tail;
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        // sanitize matches both the stderr (first call) and the full-log tail (second call); capture to assert the tail.
        ArgumentCaptor<String> sanitizeCaptor = ArgumentCaptor.forClass(String.class);
        when(roleLogSanitizer.sanitize(sanitizeCaptor.capture()))
                .thenReturn(sanitized("Redirecting stderr to /var/log/x.log"), sanitized("real tail boom"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        mockFullLogCall(HttpURLConnection.HTTP_OK, body);

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "real tail boom"));
        String fullLogTail = sanitizeCaptor.getAllValues().get(sanitizeCaptor.getAllValues().size() - 1);
        assertThat(fullLogTail).hasSize(tailBytes).contains("REAL-ERROR").doesNotContain("OLD-ERROR").doesNotContain("HEAD-MARKER");
    }

    @Test
    void fetchExtractsStopsReadingAndYieldsNoExtractForEndlessLogWhenTimeBudgetExhausted() throws Exception {
        // CM answers 200 and streams an endless body for the first role's full-log fallback. The fetch time budget's
        // cancellation interrupts the worker; readBoundedTail aborts rather than reading forever, so the endless role
        // yields no extract while the other role (collected first, fast) is still returned.
        ReflectionTestUtils.setField(underTest, "timeoutSeconds", 1L);
        CountDownLatch streamClosed = new CountDownLatch(1);
        InputStream endless = new InputStream() {
            @Override
            public int read() {
                return 'x';
            }

            @Override
            public int read(byte[] b, int off, int len) {
                // Yield the CPU each read so the fast sibling worker is not starved, and surface interruption: the
                // production read loop checks the interrupt flag before the next read and aborts, so restoring the flag
                // here is enough to stop the endless read.
                try {
                    Thread.sleep(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                for (int i = 0; i < len; i++) {
                    b[off + i] = 'x';
                }
                return len;
            }

            @Override
            public void close() {
                streamClosed.countDown();
            }
        };
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        // TARGET1 is collected first and fast with a useful stderr extract; TARGET2 is the endless full-log fallback.
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("extract-1"));
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE2, SVC2)).thenReturn("raw-redirect");
        when(roleLogSanitizer.sanitize("raw-redirect")).thenReturn(sanitized("Redirecting stderr to /var/log/x.log"));
        // Lenient: the fast sibling role's useful extract also hits extractIsOnlyRedirectNoise with a non-matching
        // argument before this stub is used, which strict stubbing would flag as a PotentialStubbingProblem.
        lenient().when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        mockEndlessFullLogCall(endless);

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1, TARGET2));

        assertThat(result).containsExactly(Map.entry(TARGET1, "extract-1"));
        assertThat(streamClosed.await(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void fetchExtractsReturnsPartialResultWhenTimeBudgetIsExhausted() throws Exception {
        ReflectionTestUtils.setField(underTest, "timeoutSeconds", 1L);
        CountDownLatch block = new CountDownLatch(1);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE2, SVC2)).thenAnswer(invocation -> {
            block.await();
            return "raw-2";
        });
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("extract-1"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1, TARGET2));

        assertThat(result).containsExactly(Map.entry(TARGET1, "extract-1"));
        block.countDown();
    }

    @Test
    void fetchExtractsSkipsRoleRejectedByExecutorAndKeepsTheRest() {
        ExecutorService rejectingExecutor = mock(ExecutorService.class);
        doThrow(new RejectedExecutionException("queue full"))
                .doReturn(CompletableFuture.completedFuture(content("extract-2")))
                .when(rejectingExecutor).submit(ArgumentMatchers.<Callable<ClouderaManagerRoleLogFetcher.RoleLogContent>>any());
        ClouderaManagerRoleLogFetcher fetcher = new ClouderaManagerRoleLogFetcher(clouderaManagerApiFactory, roleLogSanitizer, rejectingExecutor);
        ReflectionTestUtils.setField(fetcher, "enabled", true);
        ReflectionTestUtils.setField(fetcher, "maxRoles", 3);
        ReflectionTestUtils.setField(fetcher, "timeoutSeconds", 10L);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);

        Map<RoleLogTarget, String> result = fetcher.fetchExtracts(apiClient, List.of(TARGET1, TARGET2));

        assertThat(result).containsExactly(Map.entry(TARGET2, "extract-2"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void fetchExtractsCancelsAllRemainingFuturesWhenOneTimesOut() throws Exception {
        Future<ClouderaManagerRoleLogFetcher.RoleLogContent> future1 = mock(Future.class);
        Future<ClouderaManagerRoleLogFetcher.RoleLogContent> future2 = mock(Future.class);
        Future<ClouderaManagerRoleLogFetcher.RoleLogContent> future3 = mock(Future.class);
        when(future1.get(ArgumentMatchers.anyLong(), ArgumentMatchers.any())).thenReturn(content("extract-1"));
        when(future2.get(ArgumentMatchers.anyLong(), ArgumentMatchers.any())).thenThrow(new TimeoutException("slow"));
        ExecutorService mockExecutor = mock(ExecutorService.class);
        when(mockExecutor.submit(ArgumentMatchers.<Callable<ClouderaManagerRoleLogFetcher.RoleLogContent>>any()))
                .thenReturn(future1, future2, future3);
        ClouderaManagerRoleLogFetcher fetcher = new ClouderaManagerRoleLogFetcher(clouderaManagerApiFactory, roleLogSanitizer, mockExecutor);
        ReflectionTestUtils.setField(fetcher, "enabled", true);
        ReflectionTestUtils.setField(fetcher, "maxRoles", 3);
        ReflectionTestUtils.setField(fetcher, "timeoutSeconds", 10L);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        RoleLogTarget target3 = new RoleLogTarget(CLUSTER, "svc-3", "role-3");

        Map<RoleLogTarget, String> result = fetcher.fetchExtracts(apiClient, List.of(TARGET1, TARGET2, target3));

        assertThat(result).containsExactly(Map.entry(TARGET1, "extract-1"));
        verify(future2).cancel(true);
        verify(future3).cancel(true);
    }

    @Test
    void appendRoleStderrExcludesStillActiveCommands() {
        CommandDetails activeCommand = new CommandDetails(1L, "name", CommandDetails.CommandStatus.ACTIVE,
                Optional.of("reason"), Optional.of(CLUSTER), Optional.of(SVC1), Optional.of(ROLE1), Optional.empty());

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(activeCommand));

        assertThat(result).isEqualTo("Command failed.");
        verify(clouderaManagerApiFactory, never()).getRolesResourceApi(apiClient);
    }

    @Test
    void appendRoleStderrFetchesOnlyFailedCommandsWhenActivePresent() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE2, SVC2)).thenReturn("raw-2");
        when(roleLogSanitizer.sanitize("raw-2")).thenReturn(sanitized("boom"));
        CommandDetails activeCommand = new CommandDetails(1L, "active", CommandDetails.CommandStatus.ACTIVE,
                Optional.of("reason"), Optional.of(CLUSTER), Optional.of(SVC1), Optional.of(ROLE1), Optional.empty());

        String result = underTest.appendRoleStderr("Command failed.", apiClient,
                List.of(activeCommand, failedCommand(SVC2, ROLE2, "reason")));

        assertThat(result).isEqualTo("Command failed.\n\nRole stderr:\n" + SVC2 + "/" + ROLE2 + ":\nboom");
        verify(rolesResourceApi, never()).getStandardError(CLUSTER, ROLE1, SVC1);
    }

    @Test
    void formatExtractSuffixReturnsEmptyWhenNoExtracts() {
        assertThat(underTest.formatExtractSuffix(Map.of())).isEmpty();
    }

    @Test
    void formatExtractSuffixFormatsEachRole() {
        Map<RoleLogTarget, String> extracts = new LinkedHashMap<>();
        extracts.put(TARGET1, "extract-1");
        extracts.put(TARGET2, "extract-2");

        String suffix = underTest.formatExtractSuffix(extracts);

        assertThat(suffix).isEqualTo("\n\nRole stderr:\n" + SVC1 + "/" + ROLE1 + ":\nextract-1\n" + SVC2 + "/" + ROLE2 + ":\nextract-2");
    }

    @Test
    void formatExtractSuffixIsCappedAt1500Characters() {
        Map<RoleLogTarget, String> extracts = new LinkedHashMap<>();
        extracts.put(TARGET1, "x".repeat(2000));

        String suffix = underTest.formatExtractSuffix(extracts);

        assertThat(suffix).hasSize(1500);
        assertThat(suffix).endsWith("...");
    }

    @Test
    void appendRoleStderrAppendsSuffixToMessage() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "generic reason")));

        assertThat(result).isEqualTo("Command failed.\n\nRole stderr:\n" + SVC1 + "/" + ROLE1 + ":\ndisk full");
    }

    @Test
    void appendRoleStderrSkipsRoleWhoseReasonAlreadyContainsTheExtract() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full was detected on data node"));
        String reason = "role failed because   disk    full was detected on data node";

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, reason)));

        assertThat(result).isEqualTo("Command failed.");
    }

    @Test
    void appendRoleStderrDoesNotDedupWhenOnlyShortGenericLineMatchesReason() throws Exception {
        // The extract's single line is shorter than the dedup minimum, so even though it is a substring of the reason
        // it must not suppress the extract: a short, generic line carries no real signal to deduplicate on.
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("Error"));
        String reason = "the command reported a generic Error while starting the role";

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, reason)));

        assertThat(result).isEqualTo("Command failed.\n\nRole stderr:\n" + SVC1 + "/" + ROLE1 + ":\nError");
    }

    @Test
    void appendRoleStderrDedupsWhenRedactedReasonContainsTheMaskedExtract() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("failed: password=****"));
        String reason = "failed: password=hunter2";
        when(roleLogSanitizer.redact(reason)).thenReturn("failed: password=****");

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, reason)));

        assertThat(result).isEqualTo("Command failed.");
    }

    @Test
    void appendRoleStderrDedupsWhenReasonDiffersFromExtractOnlyByCase() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("Disk Full Detected On Data Node"));

        String result = underTest.appendRoleStderr("Command failed.", apiClient,
                List.of(failedCommand(SVC1, ROLE1, "the node reported disk full detected on data node earlier")));

        assertThat(result).isEqualTo("Command failed.");
    }

    @Test
    void appendRoleStderrSkipsCommandsWithoutAllTargetFields() {
        CommandDetails missingRole = new CommandDetails(1L, "name", CommandDetails.CommandStatus.FAILED,
                Optional.of("reason"), Optional.of(CLUSTER), Optional.of(SVC1), Optional.empty(), Optional.empty());

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(missingRole));

        assertThat(result).isEqualTo("Command failed.");
        verify(clouderaManagerApiFactory, never()).getRolesResourceApi(apiClient);
    }

    @Test
    void appendRoleStderrReturnsOriginalMessageOnUnexpectedError() {
        lenient().when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenThrow(new RuntimeException("boom"));

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "reason")));

        assertThat(result).isEqualTo("Command failed.");
    }

    @Test
    void appendRoleStderrLogsDetailWithWholeRedactedStderr() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));
        when(roleLogSanitizer.redact("raw-1")).thenReturn("whole redacted stderr line1\nline2");

        String message = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "generic reason")));

        assertThat(message).isEqualTo("Command failed.\n\nRole stderr:\n" + SVC1 + "/" + ROLE1 + ":\ndisk full");
        // The whole redacted stderr is logged to the Cloudbreak log only, never returned to the caller.
        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        assertThat(detailSection).contains("\n" + SVC1 + "/" + ROLE1 + " stderr:\nwhole redacted stderr line1\nline2");
        assertThat(message).doesNotContain("whole redacted stderr");
        verify(roleLogSanitizer).redact("raw-1");
    }

    @Test
    void appendRoleStderrLogsDetailCappingStderrTailPerRoleWithMarker() throws Exception {
        int cap = 64 * 1024;
        int overCap = cap + 40 * 1024;
        String huge = "A".repeat(overCap);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));
        when(roleLogSanitizer.redact("raw-1")).thenReturn(huge);

        underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "reason")));

        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        int truncated = overCap - cap;
        assertThat(detailSection).contains("[... truncated " + truncated + " bytes ...]\n");
        // the kept tail is exactly the last 64 KB of 'A's
        assertThat(detailSection).endsWith("A".repeat(cap));
    }

    @Test
    void appendRoleStderrLogsDetailCappingMultiByteStderrPerRoleInBytes() throws Exception {
        // 64 K two-byte characters fit the sanitizer's INPUT_CAP character bound but are 128 KB in UTF-8; the per-role
        // cap is a byte ceiling, so only the last 64 KB (32 K characters) may be kept.
        int cap = 64 * 1024;
        String multiByte = "é".repeat(cap);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));
        when(roleLogSanitizer.redact("raw-1")).thenReturn(multiByte);

        underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "reason")));

        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        assertThat(detailSection)
                .contains("[... truncated " + cap + " bytes ...]\n")
                .endsWith("\n" + "é".repeat(cap / 2));
    }

    @Test
    void appendRoleStderrLogsDetailCappingWholeDetailSectionRegardlessOfRoleCount() throws Exception {
        // Each of three roles yields 64 KB of redacted stderr, which alone would make a ~192 KB detail section; the
        // overall MAX_DETAIL_TOTAL_BYTES (128 KB) cap must keep whole labeled role sections and omit the rest with a marker.
        String perRole = "A".repeat(64 * 1024);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE2, SVC1)).thenReturn("raw-2");
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC2)).thenReturn("raw-3");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full 1"));
        when(roleLogSanitizer.sanitize("raw-2")).thenReturn(sanitized("disk full 2"));
        when(roleLogSanitizer.sanitize("raw-3")).thenReturn(sanitized("disk full 3"));
        when(roleLogSanitizer.redact("raw-1")).thenReturn(perRole);
        when(roleLogSanitizer.redact("raw-2")).thenReturn(perRole);
        when(roleLogSanitizer.redact("raw-3")).thenReturn(perRole);

        underTest.appendRoleStderr("Command failed.", apiClient, List.of(
                failedCommand(SVC1, ROLE1, "reason 1"),
                failedCommand(SVC1, ROLE2, "reason 2"),
                failedCommand(SVC2, ROLE1, "reason 3")));

        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        assertThat(detailSection.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(128 * 1024);
        // The first role's section is kept whole, header included, and the sections that no longer fit are omitted
        // rather than tail-cut, so no role log appears without its header.
        assertThat(detailSection).startsWith("\n" + SVC1 + "/" + ROLE1 + " stderr:\n" + perRole);
        assertThat(detailSection).doesNotContain(SVC1 + "/" + ROLE2 + " stderr:").doesNotContain(SVC2 + "/" + ROLE1 + " stderr:");
        assertThat(detailSection).endsWith("\n[... 2 more role log section(s) omitted ...]");
        assertThat(detailSection).doesNotContain("[... truncated ");
    }

    @Test
    void appendRoleStderrLogsDetailWithFullLogTailWhenFallbackUsed() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        when(roleLogSanitizer.sanitize("raw-stderr")).thenReturn(sanitized("Redirecting stderr to /var/log/x.log"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        when(roleLogSanitizer.redact("raw-stderr")).thenReturn("redacted redirect noise");
        mockFullLogCall(HttpURLConnection.HTTP_OK, "E1124 10:00:00 1 a.cc:1] boom");
        when(roleLogSanitizer.sanitize("E1124 10:00:00 1 a.cc:1] boom")).thenReturn(sanitized("E1124 boom"));
        when(roleLogSanitizer.redact("E1124 10:00:00 1 a.cc:1] boom")).thenReturn("redacted full log tail");

        String message = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "reason")));

        assertThat(message).endsWith("\n\nRole stderr:\n" + SVC1 + "/" + ROLE1 + ":\nE1124 boom");
        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        assertThat(detailSection)
                .contains("\n" + SVC1 + "/" + ROLE1 + " stderr:\nredacted redirect noise")
                .contains("\n" + SVC1 + "/" + ROLE1 + " log tail:\nredacted full log tail");
    }

    @Test
    void appendRoleStderrLogsNoDetailWhenNoTargetCommands() {
        String message = underTest.appendRoleStderr("Command failed.", apiClient, List.of());

        assertThat(message).isEqualTo("Command failed.");
        assertThat(loggedDetailSection()).isNull();
        verify(clouderaManagerApiFactory, never()).getRolesResourceApi(apiClient);
    }

    @Test
    void fetchExtractsDoesNotProduceDetailRedaction() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "disk full"));
        verify(roleLogSanitizer, never()).redact(ArgumentMatchers.anyString());
    }

    @Test
    void fetchExtractsDoesNotRedactFullLogTailForDetailOnFallback() throws Exception {
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-stderr");
        when(roleLogSanitizer.sanitize("raw-stderr")).thenReturn(sanitized("Redirecting stderr to /var/log/x.log"));
        when(roleLogSanitizer.extractIsOnlyRedirectNoise("Redirecting stderr to /var/log/x.log")).thenReturn(true);
        mockFullLogCall(HttpURLConnection.HTTP_OK, "E1124 10:00:00 1 a.cc:1] boom");
        when(roleLogSanitizer.sanitize("E1124 10:00:00 1 a.cc:1] boom")).thenReturn(sanitized("E1124 boom"));

        Map<RoleLogTarget, String> result = underTest.fetchExtracts(apiClient, List.of(TARGET1));

        assertThat(result).containsExactly(Map.entry(TARGET1, "E1124 boom"));
        verify(roleLogSanitizer, never()).redact(ArgumentMatchers.anyString());
    }

    @Test
    void appendRoleStderrDedupsWhenAbbreviatedExtractLineIsAlreadyInReason() throws Exception {
        // The fetched extract line is longer than the sanitizer's per-line cap, so it arrives already abbreviated with
        // a trailing ellipsis; the reason carries the full (un-abbreviated) line, so the role must still be deduped.
        String longLine = "disk full on /data " + "x".repeat(400);
        String abbreviatedExtract = longLine.substring(0, 300) + "...";
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized(abbreviatedExtract));
        String reason = "node reported: " + longLine + " at boot";

        String result = underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, reason)));

        assertThat(result).isEqualTo("Command failed.");
    }

    @Test
    void appendRoleStderrLogsDetailMarkerCountingThePartialCharDroppedWhenTailIsCapped() throws Exception {
        // Place a 2-byte 'ä' so the 64 KB per-role cut lands on its second byte: the leading replacement char is
        // stripped, and the marker must count that extra dropped byte (12) rather than the pre-strip cut offset (11).
        int maxBytes = 64 * 1024;
        String payload = "A".repeat(10) + "ä" + "B".repeat(maxBytes - 1);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));
        when(roleLogSanitizer.redact("raw-1")).thenReturn(payload);

        underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "reason")));

        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        assertThat(detailSection)
                .contains("[... truncated 12 bytes ...]\n")
                .doesNotContain("[... truncated 11 bytes ...]")
                .doesNotContain("�")
                .endsWith("B".repeat(maxBytes - 1));
    }

    @Test
    void appendRoleStderrLogsDetailStrippingWholeLeadingRunOfReplacementCharsWhenTailIsCapped() throws Exception {
        // Place a 3-byte '€' so the 64 KB per-role cut lands inside it leaving two dangling continuation bytes, which
        // decode to two leading replacement chars; the whole run must be stripped (not just the first) and the marker
        // must count both dropped bytes (13) rather than the pre-strip cut offset (11).
        int maxBytes = 64 * 1024;
        String payload = "A".repeat(10) + "€" + "B".repeat(maxBytes - 2);
        when(clouderaManagerApiFactory.getRolesResourceApi(apiClient)).thenReturn(rolesResourceApi);
        when(rolesResourceApi.getStandardError(CLUSTER, ROLE1, SVC1)).thenReturn("raw-1");
        when(roleLogSanitizer.sanitize("raw-1")).thenReturn(sanitized("disk full"));
        when(roleLogSanitizer.redact("raw-1")).thenReturn(payload);

        underTest.appendRoleStderr("Command failed.", apiClient, List.of(failedCommand(SVC1, ROLE1, "reason")));

        String detailSection = loggedDetailSection();
        assertThat(detailSection).isNotNull();
        assertThat(detailSection)
                .contains("[... truncated 13 bytes ...]\n")
                .doesNotContain("�")
                .endsWith("B".repeat(maxBytes - 2));
    }

    // Returns the formatted detail section the fetcher logged (the text after DETAIL_LOG_PREFIX), or null if none.
    private String loggedDetailSection() {
        return logAppender.list.stream()
                .map(ILoggingEvent::getFormattedMessage)
                .filter(message -> message.startsWith(DETAIL_LOG_PREFIX))
                .map(message -> message.substring(DETAIL_LOG_PREFIX.length()))
                .reduce((first, second) -> second)
                .orElse(null);
    }

    // Wires the full-log fallback: getFullLogCall yields a Call with a real Request, and the Range-rebuilt Call executes
    // against the ApiClient's okhttp client, returning a response with the given status code and body.
    private void mockFullLogCall(int code, String body) throws Exception {
        Call call = mock(Call.class);
        when(rolesResourceApi.getFullLogCall(CLUSTER, ROLE1, SVC1, null, null)).thenReturn(call);
        when(call.request()).thenReturn(new Request.Builder().url("http://localhost/logs/full").build());
        OkHttpClient httpClient = mock(OkHttpClient.class);
        when(rolesResourceApi.getApiClient()).thenReturn(apiClient);
        when(apiClient.getHttpClient()).thenReturn(httpClient);
        Call rangeCall = mock(Call.class);
        when(httpClient.newCall(ArgumentMatchers.any(Request.class))).thenReturn(rangeCall);
        when(rangeCall.execute()).thenReturn(response(code, body));
    }

    // Wires the full-log fallback for TARGET2 (mockFullLogCall is hardwired to ROLE1/SVC1) with an HTTP 200 response
    // whose body streams from the given endless InputStream, so the read only ends when the worker is interrupted.
    private void mockEndlessFullLogCall(InputStream endless) throws Exception {
        Call call = mock(Call.class);
        when(rolesResourceApi.getFullLogCall(CLUSTER, ROLE2, SVC2, null, null)).thenReturn(call);
        when(call.request()).thenReturn(new Request.Builder().url("http://localhost/logs/full").build());
        OkHttpClient httpClient = mock(OkHttpClient.class);
        when(rolesResourceApi.getApiClient()).thenReturn(apiClient);
        when(apiClient.getHttpClient()).thenReturn(httpClient);
        Call rangeCall = mock(Call.class);
        when(httpClient.newCall(ArgumentMatchers.any(Request.class))).thenReturn(rangeCall);
        ResponseBody endlessBody = mock(ResponseBody.class);
        when(endlessBody.byteStream()).thenReturn(endless);
        Response endlessResponse = new Response.Builder()
                .request(new Request.Builder().url("http://localhost/logs/full").build())
                .protocol(Protocol.HTTP_1_1)
                .code(HttpURLConnection.HTTP_OK)
                .message("OK")
                .body(endlessBody)
                .build();
        when(rangeCall.execute()).thenReturn(endlessResponse);
    }

    private CommandDetails failedCommand(String serviceName, String roleName, String reason) {
        return new CommandDetails(1L, "name", CommandDetails.CommandStatus.FAILED,
                Optional.of(reason), Optional.of(CLUSTER), Optional.of(serviceName), Optional.of(roleName), Optional.empty());
    }

    private Optional<SanitizedRoleLog> sanitized(String extract) {
        return Optional.of(new SanitizedRoleLog(extract, extract));
    }

    private ClouderaManagerRoleLogFetcher.RoleLogContent content(String extract) {
        return new ClouderaManagerRoleLogFetcher.RoleLogContent(sanitized(extract), extract, Optional.empty());
    }

    private Response response(int code, String body) {
        return new Response.Builder()
                .request(new Request.Builder().url("http://localhost/logs/full").build())
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message(code == HttpURLConnection.HTTP_PARTIAL ? "Partial Content" : "OK")
                .body(ResponseBody.create(body, MediaType.get("text/plain")))
                .build();
    }
}
