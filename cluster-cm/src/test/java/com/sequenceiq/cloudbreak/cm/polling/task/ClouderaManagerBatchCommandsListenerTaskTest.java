package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.cloudera.api.swagger.CommandsResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCommand;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandListPollerObject;
import com.sequenceiq.cloudbreak.domain.stack.Stack;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerBatchCommandsListenerTaskTest {

    private static final Long ID = 1L;

    @Mock
    private ApiClient apiClient;

    @Mock
    private ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory;

    @Mock
    private CommandsResourceApi commandsResourceApi;

    @Mock
    private ClusterEventService clusterEventService;

        @Mock
    private ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard;

@Mock
    private ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher;

    private ClouderaManagerBatchCommandsListenerTask underTest;

    @BeforeEach
    void setUp() {
        underTest = new ClouderaManagerBatchCommandsListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                clouderaManagerRoleLogFetcher, "test");
        lenient().when(clouderaManagerRoleLogFetcher.appendRoleStderr(any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void doStatusCheckFetchesRoleStderrOnlyOnceAcrossRepeatedFailedPolls() throws ApiException {
        // PollingService retries a throwing doStatusCheck against the same task instance; the enriched message must be
        // memoized per polled command-id set so the best-effort stderr fetch runs at most once for the failed batch.
        ClouderaManagerCommandListPollerObject pollerObject =
                new ClouderaManagerCommandListPollerObject(new Stack(), apiClient, List.of(ID));
        ApiCommand apiCommand = new ApiCommand().active(false).success(false).id(ID).resultMessage("Batch command failed");
        when(clouderaManagerApiPojoFactory.getCommandsResourceApi(apiClient)).thenReturn(commandsResourceApi);
        when(commandsResourceApi.readCommand(ID)).thenReturn(apiCommand);

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.doStatusCheck(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.doStatusCheck(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.doStatusCheck(pollerObject));

        verify(clouderaManagerRoleLogFetcher, times(1)).appendRoleStderr(any(), any(), any());
    }
}
