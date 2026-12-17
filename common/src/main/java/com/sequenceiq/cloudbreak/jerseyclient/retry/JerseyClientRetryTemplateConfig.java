package com.sequenceiq.cloudbreak.jerseyclient.retry;

import java.time.Duration;

import jakarta.inject.Inject;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.retry.backoff.ExponentialBackOffPolicy;
import org.springframework.retry.support.RetryTemplate;

@Configuration
public class JerseyClientRetryTemplateConfig {

    @Inject
    private JerseyClientRetryProperties jerseyClientRetryProperties;

    @Bean
    public RetryTemplate jerseyClientRetryTemplate() {
        int retryLimit = jerseyClientRetryProperties.getDefaultRetryLimit();
        return createRetryTemplate(jerseyClientRetryProperties.getDefaultInitialBackoffDuration(), jerseyClientRetryProperties.getDefaultMaxBackoffDuration(),
                jerseyClientRetryProperties.getDefaultMultiplier(), retryLimit, retryLimit);
    }

    @Bean
    public RetryTemplate quartzJerseyClientRetryTemplate() {
        int retryLimit = jerseyClientRetryProperties.getQuartzRetryLimit();
        return createRetryTemplate(jerseyClientRetryProperties.getQuartzInitialBackoffDuration(), jerseyClientRetryProperties.getQuartzMaxBackoffDuration(),
                jerseyClientRetryProperties.getQuartzMultiplier(), retryLimit, retryLimit);
    }

    @Bean
    public RetryTemplate flowJerseyClientRetryTemplate() {
        return createRetryTemplate(jerseyClientRetryProperties.getDefaultInitialBackoffDuration(), jerseyClientRetryProperties.getDefaultMaxBackoffDuration(),
                jerseyClientRetryProperties.getDefaultMultiplier(), jerseyClientRetryProperties.getDefaultRetryLimit(),
                jerseyClientRetryProperties.getFlowProcessingExceptionRetryLimit());
    }

    private RetryTemplate createRetryTemplate(Duration initialInterval, Duration maxInterval, double multiplier, int retryLimit,
            int processingExceptionRetryLimit) {
        RetryTemplate retryTemplate = new RetryTemplate();
        ExponentialBackOffPolicy exponentialBackOffPolicy = new ExponentialBackOffPolicy();
        exponentialBackOffPolicy.setInitialInterval(initialInterval.toMillis());
        exponentialBackOffPolicy.setMultiplier(multiplier);
        exponentialBackOffPolicy.setMaxInterval(maxInterval.toMillis());
        retryTemplate.setBackOffPolicy(exponentialBackOffPolicy);
        retryTemplate.setRetryPolicy(new JerseyClientRetryPolicy(retryLimit, processingExceptionRetryLimit));
        return retryTemplate;
    }

}
