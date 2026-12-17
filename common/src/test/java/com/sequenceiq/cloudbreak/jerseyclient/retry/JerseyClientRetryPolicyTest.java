package com.sequenceiq.cloudbreak.jerseyclient.retry;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.Supplier;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.ResponseProcessingException;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.Test;
import org.springframework.retry.RetryContext;

class JerseyClientRetryPolicyTest {

    private static final int RETRY_LIMIT = 5;

    private static final int PROCESSING_EXCEPTION_RETRY_LIMIT = 9;

    private final JerseyClientRetryPolicy underTest = new JerseyClientRetryPolicy(RETRY_LIMIT, PROCESSING_EXCEPTION_RETRY_LIMIT);

    @Test
    void testProcessingExceptionIsRetriedUntilItsLimit() {
        assertRetriedUntil(PROCESSING_EXCEPTION_RETRY_LIMIT, () -> new ProcessingException("Connection reset"));
    }

    @Test
    void testServerErrorIsRetriedUntilTheDefaultLimit() {
        assertRetriedUntil(RETRY_LIMIT, InternalServerErrorException::new);
    }

    @Test
    void testResponseProcessingExceptionIsRetriedUntilTheDefaultLimit() {
        assertRetriedUntil(RETRY_LIMIT, () -> new ResponseProcessingException(Response.ok().build(), "Failed to read the entity"));
    }

    @Test
    void testServerErrorAfterProcessingExceptionsStopsAtTheDefaultLimit() {
        RetryContext context = underTest.open(null);
        for (int retry = 1; retry <= RETRY_LIMIT + 1; retry++) {
            underTest.registerThrowable(context, new ProcessingException("Connection reset"));
        }
        assertTrue(underTest.canRetry(context));

        underTest.registerThrowable(context, new InternalServerErrorException());

        assertFalse(underTest.canRetry(context));
    }

    @Test
    void testClientErrorIsNotRetried() {
        RetryContext context = underTest.open(null);

        underTest.registerThrowable(context, new BadRequestException());

        assertFalse(underTest.canRetry(context));
    }

    private void assertRetriedUntil(int retryLimit, Supplier<Throwable> throwableSupplier) {
        RetryContext context = underTest.open(null);
        assertTrue(underTest.canRetry(context));
        for (int retry = 1; retry <= retryLimit; retry++) {
            underTest.registerThrowable(context, throwableSupplier.get());
            assertTrue(underTest.canRetry(context), "Retry " + retry + " should be allowed");
        }

        underTest.registerThrowable(context, throwableSupplier.get());

        assertFalse(underTest.canRetry(context));
    }
}
