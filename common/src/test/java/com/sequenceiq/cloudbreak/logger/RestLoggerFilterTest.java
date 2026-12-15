package com.sequenceiq.cloudbreak.logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.AdditionalMatchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.event.Level;
import org.slf4j.spi.LoggingEventBuilder;

@ExtendWith(MockitoExtension.class)
class RestLoggerFilterTest {

    private static final int CONCURRENT_THREADS = 16;

    private static final int CONCURRENT_REQUESTS = 2_000;

    private static final long MILLIS_PER_DAY = Duration.ofDays(1).toMillis();

    private static final long NANOS_PER_MILLI = Duration.ofMillis(1).toNanos();

    private static final Pattern LOGGED_TIMES = Pattern.compile("startTime: (\\S+) \\nendTime: (\\S+) \\nduration: (\\d+) ms");

    private RestLoggerFilter underTest;

    @Mock
    private LogVerifier logger;

    @Mock
    private LoggingEventBuilder loggingEventBuilder;

    @Mock
    private HttpServletRequest request;

    @Mock
    private HttpServletResponse response;

    @Mock
    private FilterChain filterChain;

    @BeforeEach
    public void init() throws Exception {
        underTest = new RestLoggerFilter(true, logger);
    }

    @Test
    void doFilterCredential() throws ServletException, IOException {
        ArgumentCaptor<Level> requestArgumentCaptor = ArgumentCaptor.forClass(Level.class);

        when(request.getRequestURI()).thenReturn("env/credential");
        when(request.getMethod()).thenReturn("post");
        when(request.getCharacterEncoding()).thenReturn("UTF8");
        when(logger.atLevel(requestArgumentCaptor.capture())).thenReturn(loggingEventBuilder);
        underTest.doFilterInternal(request, response, filterChain);

        verify(loggingEventBuilder, times(1)).log(anyString());
        verify(loggingEventBuilder).log(contains("REDACTED COMPLETELY"));
        assertEquals(Level.DEBUG, requestArgumentCaptor.getValue());
    }

    @Test
    void doFilterOther() throws ServletException, IOException {
        ArgumentCaptor<Level> requestArgumentCaptor = ArgumentCaptor.forClass(Level.class);

        when(request.getRequestURI()).thenReturn("env/something");
        when(request.getMethod()).thenReturn("post");
        when(request.getCharacterEncoding()).thenReturn("UTF8");
        when(logger.atLevel(requestArgumentCaptor.capture())).thenReturn(loggingEventBuilder);
        underTest.doFilterInternal(request, response, filterChain);

        verify(loggingEventBuilder, times(1)).log(anyString());
        verify(loggingEventBuilder).log(not(contains("REDACTED COMPLETELY")));
        assertEquals(Level.DEBUG, requestArgumentCaptor.getValue());
    }

    @Test
    void doFilterWhenGetFailMustReturnDebugLogging() throws ServletException, IOException {
        ArgumentCaptor<Level> requestArgumentCaptor = ArgumentCaptor.forClass(Level.class);

        when(request.getRequestURI()).thenReturn("env/something");
        when(request.getMethod()).thenReturn("get");
        when(response.getStatus()).thenReturn(404);
        when(request.getCharacterEncoding()).thenReturn("UTF8");
        when(logger.atLevel(requestArgumentCaptor.capture())).thenReturn(loggingEventBuilder);
        underTest.doFilterInternal(request, response, filterChain);

        verify(loggingEventBuilder, times(1)).log(anyString());
        verify(loggingEventBuilder).log(not(contains("REDACTED COMPLETELY")));
        assertEquals(Level.DEBUG, requestArgumentCaptor.getValue());
    }

    @Test
    void doFilterWhenGetSuccessMustReturnDebugLoggingWithRedactedResponse() throws ServletException, IOException {
        ArgumentCaptor<Level> requestArgumentCaptor = ArgumentCaptor.forClass(Level.class);

        when(request.getRequestURI()).thenReturn("env/something");
        when(request.getMethod()).thenReturn("get");
        when(response.getStatus()).thenReturn(200);
        when(request.getCharacterEncoding()).thenReturn("UTF8");
        when(logger.atLevel(requestArgumentCaptor.capture())).thenReturn(loggingEventBuilder);
        underTest.doFilterInternal(request, response, filterChain);

        verify(loggingEventBuilder, times(1)).log(anyString());
        verify(loggingEventBuilder).log(contains("REDACTED COMPLETELY"));
        assertEquals(Level.DEBUG, requestArgumentCaptor.getValue());
    }

    @Test
    void doFilterUnsupportedEncoding() throws ServletException, IOException {
        ArgumentCaptor<Level> requestArgumentCaptor = ArgumentCaptor.forClass(Level.class);

        when(request.getRequestURI()).thenReturn("env/something");
        when(request.getMethod()).thenReturn("post");
        when(request.getCharacterEncoding()).thenReturn("WRONG");
        when(logger.atLevel(requestArgumentCaptor.capture())).thenReturn(loggingEventBuilder);
        underTest.doFilterInternal(request, response, filterChain);

        verify(loggingEventBuilder, times(1)).log(anyString());
        verify(loggingEventBuilder).log(contains("We were not able to encode the content"));
        assertEquals(Level.DEBUG, requestArgumentCaptor.getValue());
    }

    @Test
    void doFilterLogsTheTimesOfEachRequestWhenRequestsFinishConcurrently() throws Exception {
        when(request.getRequestURI()).thenReturn("env/something");
        when(request.getMethod()).thenReturn("post");
        when(request.getCharacterEncoding()).thenReturn("UTF8");
        when(logger.atLevel(Level.DEBUG)).thenReturn(loggingEventBuilder);
        doAnswer(invocation -> waitLessThanAMillisecond()).when(filterChain).doFilter(any(), any());

        filterConcurrently();

        ArgumentCaptor<String> logs = ArgumentCaptor.forClass(String.class);
        verify(loggingEventBuilder, times(CONCURRENT_REQUESTS)).log(logs.capture());
        List<String> logsWithWrongTimes = logs.getAllValues().stream()
                .filter(log -> !loggedTimesMatchTheLoggedDuration(log))
                .toList();
        assertTrue(logsWithWrongTimes.isEmpty(),
                () -> logsWithWrongTimes.size() + " of " + CONCURRENT_REQUESTS + " logs have wrong times, the first one: " + logsWithWrongTimes.getFirst());
    }

    private void filterConcurrently() throws InterruptedException, ExecutionException {
        try (ExecutorService executor = Executors.newFixedThreadPool(CONCURRENT_THREADS)) {
            List<Future<Void>> filteredRequests = executor.invokeAll(Collections.nCopies(CONCURRENT_REQUESTS, () -> {
                underTest.doFilterInternal(request, response, filterChain);
                return null;
            }));
            for (Future<Void> filteredRequest : filteredRequests) {
                filteredRequest.get();
            }
        }
    }

    private static Void waitLessThanAMillisecond() throws InterruptedException {
        Thread.sleep(Duration.ofNanos(ThreadLocalRandom.current().nextLong(NANOS_PER_MILLI)));
        return null;
    }

    private static boolean loggedTimesMatchTheLoggedDuration(String log) {
        Matcher loggedTimes = LOGGED_TIMES.matcher(log);
        try {
            return loggedTimes.find() && millisBetween(loggedTimes.group(1), loggedTimes.group(2)) == Long.parseLong(loggedTimes.group(3));
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static long millisBetween(String startTime, String endTime) {
        long millisFromStartToEnd = Math.floorMod(ChronoUnit.MILLIS.between(LocalTime.parse(startTime), LocalTime.parse(endTime)), MILLIS_PER_DAY);
        return Math.min(millisFromStartToEnd, MILLIS_PER_DAY - millisFromStartToEnd);
    }
}
