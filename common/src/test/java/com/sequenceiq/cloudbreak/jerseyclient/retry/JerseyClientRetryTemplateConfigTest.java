package com.sequenceiq.cloudbreak.jerseyclient.retry;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.ProcessingException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.retry.RetryContext;
import org.springframework.retry.RetryPolicy;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class JerseyClientRetryTemplateConfigTest {

    private final JerseyClientRetryTemplateConfig underTest = new JerseyClientRetryTemplateConfig();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(underTest, "jerseyClientRetryProperties", new JerseyClientRetryProperties());
    }

    @Test
    void testDefaultTemplate() {
        RetryTemplate retryTemplate = underTest.jerseyClientRetryTemplate();

        assertThat(countAttempts(retryTemplate, new ProcessingException("Connection reset"))).isEqualTo(6);
        assertThat(countAttempts(retryTemplate, new InternalServerErrorException())).isEqualTo(6);
        assertBackOff(retryTemplate, 3000L, 60000L);
    }

    @Test
    void testQuartzTemplate() {
        RetryTemplate retryTemplate = underTest.quartzJerseyClientRetryTemplate();

        assertThat(countAttempts(retryTemplate, new ProcessingException("Connection reset"))).isEqualTo(6);
        assertThat(countAttempts(retryTemplate, new InternalServerErrorException())).isEqualTo(6);
        assertBackOff(retryTemplate, 1000L, 5000L);
    }

    @Test
    void testFlowTemplateRetriesProcessingExceptionLongerWithTheDefaultBackOff() {
        RetryTemplate retryTemplate = underTest.flowJerseyClientRetryTemplate();

        assertThat(countAttempts(retryTemplate, new ProcessingException("Connection reset"))).isEqualTo(10);
        assertThat(countAttempts(retryTemplate, new InternalServerErrorException())).isEqualTo(6);
        assertBackOff(retryTemplate, 3000L, 60000L);
    }

    private int countAttempts(RetryTemplate retryTemplate, Throwable throwable) {
        RetryPolicy retryPolicy = (RetryPolicy) ReflectionTestUtils.getField(retryTemplate, "retryPolicy");
        RetryContext context = retryPolicy.open(null);
        int attempts = 0;
        while (retryPolicy.canRetry(context)) {
            attempts++;
            retryPolicy.registerThrowable(context, throwable);
        }
        return attempts;
    }

    private void assertBackOff(RetryTemplate retryTemplate, long initialInterval, long maxInterval) {
        ExponentialBackOffPolicy backOffPolicy = (ExponentialBackOffPolicy) ReflectionTestUtils.getField(retryTemplate, "backOffPolicy");
        assertThat(backOffPolicy.getInitialInterval()).isEqualTo(initialInterval);
        assertThat(backOffPolicy.getMaxInterval()).isEqualTo(maxInterval);
        assertThat(backOffPolicy.getMultiplier()).isEqualTo(2.0);
    }
}
