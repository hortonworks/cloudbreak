package com.sequenceiq.cloudbreak.cm.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.concurrent.CommonExecutorServiceFactory;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerRoleLogFetcherConfigTest {

    @Mock
    private CommonExecutorServiceFactory commonExecutorServiceFactory;

    @Mock
    private ExecutorService executorService;

    @InjectMocks
    private ClouderaManagerRoleLogFetcherConfig underTest;

    @Test
    void cmRoleLogFetcherExecutorBuildsBoundedDaemonPoolViaFactory() {
        ReflectionTestUtils.setField(underTest, "poolSize", 4);
        ReflectionTestUtils.setField(underTest, "queueCapacity", 20);
        when(commonExecutorServiceFactory.newThreadPoolExecutorService(
                eq("cm-role-log-fetcher"),
                eq(ClouderaManagerRoleLogFetcherConfig.CM_ROLE_LOG_FETCHER_EXECUTOR),
                eq(4), eq(4), eq(0L), eq(TimeUnit.MILLISECONDS),
                any(ArrayBlockingQueue.class),
                any(ThreadPoolExecutor.AbortPolicy.class),
                anyList()))
                .thenReturn(executorService);

        assertThat(underTest.cmRoleLogFetcherExecutor()).isSameAs(executorService);
    }
}
