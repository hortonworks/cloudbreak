package com.sequenceiq.cloudbreak.cm.exception;

import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import jakarta.inject.Inject;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.sequenceiq.cloudbreak.concurrent.CommonExecutorServiceFactory;
import com.sequenceiq.cloudbreak.concurrent.MDCCopyDecorator;

/**
 * Dedicated, small, bounded executor for the best-effort {@link ClouderaManagerRoleLogFetcher} CM stderr calls, kept
 * separate from the shared {@code cloudbreakListeningScheduledExecutorService} (used by stack creation/repair) so a slow
 * CM can never starve that pool. Threads are daemon and MDC context is copied onto them via {@link MDCCopyDecorator} so
 * the fetch logs keep the stack/flow context. The queue is bounded and overflow is rejected with
 * {@link ThreadPoolExecutor.AbortPolicy}; the fetcher treats the rejection as "skip this role".
 */
@Configuration
public class ClouderaManagerRoleLogFetcherConfig {

    public static final String CM_ROLE_LOG_FETCHER_EXECUTOR = "cmRoleLogFetcherExecutor";

    @Value("${cb.cm.role.stderr.fetch.pool.size:4}")
    private int poolSize;

    @Value("${cb.cm.role.stderr.fetch.queue.capacity:20}")
    private int queueCapacity;

    @Inject
    private CommonExecutorServiceFactory commonExecutorServiceFactory;

    @Bean(name = CM_ROLE_LOG_FETCHER_EXECUTOR, destroyMethod = "shutdown")
    public ExecutorService cmRoleLogFetcherExecutor() {
        return commonExecutorServiceFactory.newThreadPoolExecutorService("cm-role-log-fetcher", CM_ROLE_LOG_FETCHER_EXECUTOR,
                poolSize, poolSize, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(queueCapacity),
                new ThreadPoolExecutor.AbortPolicy(), List.of(new MDCCopyDecorator()));
    }
}
