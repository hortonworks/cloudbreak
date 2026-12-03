package com.sequenceiq.cloudbreak.cm.polling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.stubbing.OngoingStubbing;
import org.springframework.http.HttpStatus;

import com.cloudera.api.swagger.CommandsResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCommand;
import com.sequenceiq.cloudbreak.cloud.scheduler.PollGroup;
import com.sequenceiq.cloudbreak.cloud.store.InMemoryStateStore;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cluster.status.ClusterManagerServerProcessState;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.polling.task.ClouderaManagerDefaultListenerTask;
import com.sequenceiq.cloudbreak.common.exception.CloudbreakServiceException;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.polling.ExtendedPollingResult;
import com.sequenceiq.cloudbreak.polling.PollingService;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerBusyPollingTest {

    private static final long STACK_ID = 98_001L;

    private static final long CLUSTER_ID = 98_002L;

    private static final Long COMMAND_ID = 1L;

    private static final String COMMAND_NAME = "Stop services";

    private static final int INTERVAL_MS = 1;

    private static final int TIMEOUT_SECONDS = 30;

    private static final int GATEWAY_TIMEOUTS_BEFORE_THE_COMMAND_STARTS = 8;

    private static final int TOLERATED_CONSECUTIVE_FAILURES = 5;

    private static final ClusterManagerServerProcessState RUNNING = new ClusterManagerServerProcessState("active", "1234");

    @Mock
    private ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory;

    @Mock
    private ClusterEventService clusterEventService;

    @Mock
    private ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard;

    @Mock
    private ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher;

    @Mock
    private ApiClient apiClient;

    @Mock
    private CommandsResourceApi commandsResourceApi;

    private final PollingService<ClouderaManagerCommandPollerObject> pollingService = new PollingService<>();

    private final Stack stack = new Stack();

    private ClouderaManagerCommandPollerObject pollerObject;

    private ClouderaManagerDefaultListenerTask underTest;

    @BeforeEach
    void setUp() {
        stack.setId(STACK_ID);
        Cluster cluster = new Cluster();
        cluster.setId(CLUSTER_ID);
        stack.setCluster(cluster);
        InMemoryStateStore.putStack(STACK_ID, PollGroup.POLLABLE);
        InMemoryStateStore.putCluster(CLUSTER_ID, PollGroup.POLLABLE);
        pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, COMMAND_ID, TIMEOUT_SECONDS);
        underTest = new ClouderaManagerDefaultListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                clouderaManagerRoleLogFetcher, COMMAND_NAME);
        when(clouderaManagerApiPojoFactory.getCommandsResourceApi(apiClient)).thenReturn(commandsResourceApi);
    }

    @AfterEach
    void tearDown() {
        InMemoryStateStore.deleteStack(STACK_ID);
        InMemoryStateStore.deleteCluster(CLUSTER_ID);
    }

    @Test
    void testPollingSurvivesMoreGatewayTimeoutsThanTheConsecutiveFailureLimitWhileClouderaManagerIsRunning() throws ApiException {
        ApiCommand activeCommand = new ApiCommand().active(true).id(COMMAND_ID);
        ApiCommand successfulCommand = new ApiCommand().active(false).success(true).id(COMMAND_ID);
        OngoingStubbing<ApiCommand> readCommand = when(commandsResourceApi.readCommand(COMMAND_ID));
        for (int i = 0; i < GATEWAY_TIMEOUTS_BEFORE_THE_COMMAND_STARTS; i++) {
            readCommand = readCommand.thenThrow(gatewayTimeout());
        }
        readCommand.thenReturn(activeCommand).thenReturn(successfulCommand);
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING));

        ExtendedPollingResult result = pollingService.pollWithAbsoluteTimeout(underTest, pollerObject, INTERVAL_MS, TIMEOUT_SECONDS);

        assertThat(GATEWAY_TIMEOUTS_BEFORE_THE_COMMAND_STARTS).isGreaterThan(TOLERATED_CONSECUTIVE_FAILURES);
        assertThat(result.isSuccess()).isTrue();
        verify(commandsResourceApi, times(GATEWAY_TIMEOUTS_BEFORE_THE_COMMAND_STARTS + 2)).readCommand(COMMAND_ID);
        verify(clouderaManagerBusyPollingGuard, times(GATEWAY_TIMEOUTS_BEFORE_THE_COMMAND_STARTS)).probe(stack);
        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
    }

    @Test
    void testPollingFailsAfterTheConsecutiveFailureLimitWhenClouderaManagerProcessCannotBeChecked() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty());

        CloudbreakServiceException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> pollingService.pollWithAbsoluteTimeout(underTest, pollerObject, INTERVAL_MS, TIMEOUT_SECONDS));

        assertThat(exception.getCause()).isInstanceOf(ApiException.class);
        assertThat(exception.getMessage())
                .contains(COMMAND_NAME)
                .contains("Gateway Timeout")
                .contains("could not be checked");
        verify(commandsResourceApi, times(TOLERATED_CONSECUTIVE_FAILURES)).readCommand(COMMAND_ID);
        verify(clouderaManagerBusyPollingGuard, times(1)).probe(stack);
        verify(clusterEventService, never()).fireCloudbreakEvent(any(), any(), any(List.class));
    }

    @Test
    void testPollingFailsAfterTheConsecutiveFailureLimitWhenClouderaManagerProcessIsNotRunning() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(new ClusterManagerServerProcessState("failed", "0")));

        CloudbreakServiceException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> pollingService.pollWithAbsoluteTimeout(underTest, pollerObject, INTERVAL_MS, TIMEOUT_SECONDS));

        assertThat(exception.getMessage())
                .contains(COMMAND_NAME)
                .contains("Gateway Timeout")
                .contains("not running")
                .contains("(state: failed, PID: 0)");
        verify(commandsResourceApi, times(TOLERATED_CONSECUTIVE_FAILURES)).readCommand(COMMAND_ID);
        verify(clouderaManagerBusyPollingGuard, times(TOLERATED_CONSECUTIVE_FAILURES)).probe(stack);
    }

    @Test
    void testPollingTimeoutMessageMentionsThatClouderaManagerWasRunningButDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING));
        pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, COMMAND_ID, 1);

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> pollingService.pollWithAbsoluteTimeout(underTest, pollerObject, 20, 1));

        assertThat(exception.getMessage())
                .contains("Operation timed out")
                .contains("stop services")
                .contains("did not respond")
                .contains("for the last 1 minute(s)")
                .contains("Gateway Timeout");
        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
        verify(clusterEventService).fireClusterManagerEvent(any(), any(ResourceEvent.class), any(), any());
    }

    private static ApiException gatewayTimeout() {
        return new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout");
    }
}
