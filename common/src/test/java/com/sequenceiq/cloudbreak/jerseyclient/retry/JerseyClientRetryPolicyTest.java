package com.sequenceiq.cloudbreak.jerseyclient.retry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.ProcessingException;

import org.junit.jupiter.api.Test;
import org.springframework.retry.RetryContext;

class JerseyClientRetryPolicyTest {

    private static final int RETRY_LIMIT = 9;

    private final JerseyClientRetryPolicy underTest = new JerseyClientRetryPolicy(RETRY_LIMIT);

    @Test
    void testProcessingExceptionIsRetriedUntilTheLimit() {
        RetryContext context = underTest.open(null);
        assertTrue(underTest.canRetry(context));
        for (int retry = 1; retry <= RETRY_LIMIT; retry++) {
            underTest.registerThrowable(context, new ProcessingException("Connection reset"));
            assertTrue(underTest.canRetry(context), "Retry " + retry + " should be allowed");
        }

        underTest.registerThrowable(context, new ProcessingException("Connection reset"));

        assertFalse(underTest.canRetry(context));
    }

    @Test
    void testClientErrorIsNotRetried() {
        RetryContext context = underTest.open(null);

        underTest.registerThrowable(context, new BadRequestException());

        assertFalse(underTest.canRetry(context));
    }

    @Test
    void testServerErrorIsRetried() {
        RetryContext context = underTest.open(null);

        underTest.registerThrowable(context, new InternalServerErrorException());

        assertTrue(underTest.canRetry(context));
    }
}
