package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import com.cloudera.api.swagger.CommandsResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCommand;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.error.mapper.ClouderaManagerErrorMapperService;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandListPollerObject;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerServerProcessState;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.event.ResourceEvent;

@ExtendWith(MockitoExtension.class)
class AbstractClouderaManagerApiCheckerTaskGatewayTimeoutTest {

    private static final Long COMMAND_ID = 1L;

    private static final String COMMAND_NAME = "Decommission host";

    private static final int MORE_THAN_THE_TOLERATED_ERROR_LIMIT = 12;

    private static final String BUSY_SINCE_FIELD = "busyClusterManagerSince";

    private static final Duration MAX_BUSY_DURATION = Duration.ofMinutes(60);

    private static final ClouderaManagerServerProcessState RUNNING_PID_1 = new ClouderaManagerServerProcessState("active", "1");

    private static final ClouderaManagerServerProcessState RUNNING_PID_2 = new ClouderaManagerServerProcessState("active", "2");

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

    private final Stack stack = new Stack();

    private ClouderaManagerCommandPollerObject pollerObject;

    private AbstractClouderaManagerCommandCheckerTask<ClouderaManagerCommandPollerObject> underTest;

    @BeforeEach
    void setUp() {
        pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, COMMAND_ID);
        underTest = new ClouderaManagerDefaultListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                clouderaManagerRoleLogFetcher, COMMAND_NAME);
        lenient().when(clouderaManagerApiPojoFactory.getCommandsResourceApi(apiClient)).thenReturn(commandsResourceApi);
        lenient().when(clouderaManagerRoleLogFetcher.appendRoleStderr(any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void testGatewayTimeoutWithRunningClouderaManagerKeepsPollingAndNotifiesOnce() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));

        assertThatCode(() -> {
            for (int i = 0; i < MORE_THAN_THE_TOLERATED_ERROR_LIMIT; i++) {
                assertFalse(underTest.checkStatus(pollerObject));
            }
        }).doesNotThrowAnyException();

        verify(clouderaManagerBusyPollingGuard, times(MORE_THAN_THE_TOLERATED_ERROR_LIMIT)).probe(stack);
        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
    }

    @Test
    void testGatewayTimeoutWithEmptyProbeFailsTheOperation() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty());

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .contains("[" + COMMAND_NAME + "]")
                .contains("Gateway Timeout")
                .contains("could not be checked");
        verify(clusterEventService, never()).fireCloudbreakEvent(any(), any(), any(List.class));
    }

    @ParameterizedTest(name = "activeState={0}, mainPid={1}")
    @CsvSource({"failed, 0", "inactive, 0", "activating, 0", "deactivating, 1234", "active, 0"})
    void testGatewayTimeoutWithNotRunningClouderaManagerFailsTheOperation(String activeState, String mainPid) throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(new ClouderaManagerServerProcessState(activeState, mainPid)));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .contains("Gateway Timeout")
                .contains("not running")
                .contains("(state: " + activeState + ", PID: " + mainPid + ")");
        verify(clusterEventService, never()).fireCloudbreakEvent(any(), any(), any(List.class));
    }

    @Test
    void testGatewayTimeoutAfterClouderaManagerRestartFailsTheOperation() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1), Optional.of(RUNNING_PID_2));

        assertFalse(underTest.checkStatus(pollerObject));
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .contains("Gateway Timeout")
                .contains("restarted")
                .contains("PID 1 -> 2");
    }

    @Test
    void testGatewayTimeoutAfterTheClouderaManagerProcessStoppedFailsTheOperation() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack))
                .thenReturn(Optional.of(RUNNING_PID_1), Optional.of(new ClouderaManagerServerProcessState("failed", "0")));

        assertFalse(underTest.checkStatus(pollerObject));
        assertThatThrownBy(() -> underTest.checkStatus(pollerObject))
                .isInstanceOf(ClouderaManagerOperationFailedException.class)
                .hasMessageContaining("not running")
                .hasMessageContaining("(state: failed, PID: 0)");
    }

    @Test
    void testSuccessfulResponseEndsTheBusyPeriodSoTheNextGatewayTimeoutMayHaveADifferentPid() throws ApiException {
        ApiCommand finishedCommand = new ApiCommand().active(false).success(true).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID))
                .thenThrow(gatewayTimeout())
                .thenReturn(finishedCommand)
                .thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1), Optional.of(RUNNING_PID_2));

        assertFalse(underTest.checkStatus(pollerObject));
        assertTrue(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));

        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
    }

    @Test
    void testActiveCommandResponseEndsTheBusyPeriod() throws ApiException {
        ApiCommand activeCommand = new ApiCommand().active(true).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID))
                .thenThrow(gatewayTimeout())
                .thenReturn(activeCommand)
                .thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1), Optional.of(RUNNING_PID_2));

        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));

        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isPresent();
    }

    @Test
    void testGatewayTimeoutAfterTheMaxBusyDurationFailsTheOperation() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        when(clouderaManagerBusyPollingGuard.getMaxBusyDuration()).thenReturn(Optional.of(MAX_BUSY_DURATION));

        assertFalse(underTest.checkStatus(pollerObject));
        ReflectionTestUtils.setField(underTest, BUSY_SINCE_FIELD, Instant.now().minus(MAX_BUSY_DURATION).minusSeconds(1));
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .startsWith("Cloudera Manager [" + COMMAND_NAME + "] operation failed. Reason: Gateway Timeout. ")
                .contains("The Cloudera Manager server process is running, but Cloudera Manager did not respond to the polling requests "
                        + "for more than 60 minute(s).");
        assertThat(exception.getCause()).isInstanceOf(ApiException.class);
        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
    }

    @Test
    void testGatewayTimeoutBeforeTheMaxBusyDurationKeepsPolling() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        when(clouderaManagerBusyPollingGuard.getMaxBusyDuration()).thenReturn(Optional.of(MAX_BUSY_DURATION));

        assertFalse(underTest.checkStatus(pollerObject));
        ReflectionTestUtils.setField(underTest, BUSY_SINCE_FIELD, Instant.now().minus(MAX_BUSY_DURATION).plus(Duration.ofMinutes(1)));

        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));
        verify(clouderaManagerBusyPollingGuard, times(3)).probe(stack);
    }

    @Test
    void testGatewayTimeoutWithoutMaxBusyDurationKeepsPollingEvenIfTheBusyPeriodIsVeryLong() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        when(clouderaManagerBusyPollingGuard.getMaxBusyDuration()).thenReturn(Optional.empty());

        assertFalse(underTest.checkStatus(pollerObject));
        ReflectionTestUtils.setField(underTest, BUSY_SINCE_FIELD, Instant.now().minus(Duration.ofDays(30)));

        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));
        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
    }

    @Test
    void testSuccessfulResponseRestartsTheMaxBusyDuration() throws ApiException {
        ApiCommand activeCommand = new ApiCommand().active(true).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID))
                .thenThrow(gatewayTimeout())
                .thenReturn(activeCommand)
                .thenThrow(gatewayTimeout())
                .thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        when(clouderaManagerBusyPollingGuard.getMaxBusyDuration()).thenReturn(Optional.of(MAX_BUSY_DURATION));

        assertFalse(underTest.checkStatus(pollerObject));
        ReflectionTestUtils.setField(underTest, BUSY_SINCE_FIELD, Instant.now().minus(MAX_BUSY_DURATION).minus(Duration.ofMinutes(10)));
        assertFalse(underTest.checkStatus(pollerObject));
        assertThat(ReflectionTestUtils.getField(underTest, BUSY_SINCE_FIELD)).isNull();

        assertFalse(underTest.checkStatus(pollerObject));
        Instant newBusySince = (Instant) ReflectionTestUtils.getField(underTest, BUSY_SINCE_FIELD);
        assertThat(newBusySince).isAfter(Instant.now().minus(MAX_BUSY_DURATION));
        assertFalse(underTest.checkStatus(pollerObject));
    }

    @Test
    void testGatewayTimeoutKeepsFailingOnceTheMaxBusyDurationWasExceeded() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        when(clouderaManagerBusyPollingGuard.getMaxBusyDuration()).thenReturn(Optional.of(MAX_BUSY_DURATION));

        assertFalse(underTest.checkStatus(pollerObject));
        ReflectionTestUtils.setField(underTest, BUSY_SINCE_FIELD, Instant.now().minus(MAX_BUSY_DURATION).minusSeconds(1));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));
    }

    @Test
    void testCommandHandleTimeoutAfterGatewayTimeoutMentionsThatClouderaManagerDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(underTest.checkStatus(pollerObject));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .contains("did not respond")
                .contains("for the last 1 minute(s)")
                .contains("Gateway Timeout");
    }

    @Test
    void testCommandHandleTimeoutAfterTheBusyPeriodEndedDoesNotMentionThatClouderaManagerDidNotRespond() throws ApiException {
        ApiCommand activeCommand = new ApiCommand().active(true).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout()).thenReturn(activeCommand);
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .doesNotContain("did not respond");
    }

    @Test
    void testCommandHandleTimeoutWithoutGatewayTimeoutDoesNotMentionThatClouderaManagerDidNotRespond() throws ApiException {
        ApiCommand apiCommand = new ApiCommand().active(false).success(false).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenReturn(apiCommand);

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .doesNotContain("did not respond");
        verifyNoInteractions(clouderaManagerBusyPollingGuard);
    }

    @Test
    void testApiCheckerHandleTimeoutAfterGatewayTimeoutMentionsThatClouderaManagerDidNotRespond() {
        AbstractClouderaManagerApiCheckerTask<ClouderaManagerCommandPollerObject> apiCheckerTask = new AbstractClouderaManagerApiCheckerTask<>(
                clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard) {
            @Override
            protected boolean doStatusCheck(ClouderaManagerCommandPollerObject pollerObject) throws ApiException {
                throw gatewayTimeout();
            }

            @Override
            protected String getPollingName() {
                return "echo";
            }
        };
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(apiCheckerTask.checkStatus(pollerObject));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> apiCheckerTask.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .startsWith("Polling of [echo] timed out.")
                .contains("did not respond")
                .contains("Gateway Timeout");
        verify(clusterEventService).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of("echo"));
    }

    @Test
    void testHandleTimeoutAfterTheClouderaManagerProcessStoppedDoesNotMentionThatClouderaManagerDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack))
                .thenReturn(Optional.of(RUNNING_PID_1), Optional.of(new ClouderaManagerServerProcessState("failed", "0")));
        assertFalse(underTest.checkStatus(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));

        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isEmpty();
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .doesNotContain("did not respond")
                .doesNotContain("Gateway Timeout");
    }

    @Test
    void testHandleTimeoutAfterTheClouderaManagerProcessRestartedDoesNotMentionThatClouderaManagerDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1), Optional.of(RUNNING_PID_2));
        assertFalse(underTest.checkStatus(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));

        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isEmpty();
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .doesNotContain("did not respond");
    }

    @Test
    void testHandleTimeoutAfterTheLastProbeWasEmptyDoesNotMentionThatClouderaManagerDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1), Optional.empty());
        assertFalse(underTest.checkStatus(pollerObject));
        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isPresent();
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));

        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isEmpty();
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .doesNotContain("did not respond");
    }

    @Test
    void testHandleTimeoutAfterRepeatedGatewayTimeoutsWithTheSameRunningProcessMentionsThatClouderaManagerDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("decommission host")
                .contains("did not respond")
                .contains("Gateway Timeout");
    }

    @Test
    void testHandleTimeoutAfterTheMaxBusyDurationWasExceededWithTheSameRunningProcessMentionsThatClouderaManagerDidNotRespond() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        when(clouderaManagerBusyPollingGuard.getMaxBusyDuration()).thenReturn(Optional.of(MAX_BUSY_DURATION));
        assertFalse(underTest.checkStatus(pollerObject));
        ReflectionTestUtils.setField(underTest, BUSY_SINCE_FIELD, Instant.now().minus(MAX_BUSY_DURATION).minusSeconds(1));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));

        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isPresent();
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .contains("did not respond")
                .contains("for the last 61 minute(s)");
    }

    @Test
    void testProbeResultIsClearedWhenClouderaManagerRespondsAgain() throws ApiException {
        ApiCommand activeCommand = new ApiCommand().active(true).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout()).thenReturn(activeCommand);
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));

        assertThat(ReflectionTestUtils.getField(underTest, "lastClusterManagerProcessState")).isNull();
        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isEmpty();
    }

    @Test
    void testBadGatewayKeepsPollingWithoutProbingClouderaManager() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(new ApiException(HttpStatus.BAD_GATEWAY.value(), "Bad Gateway"));

        for (int i = 0; i < MORE_THAN_THE_TOLERATED_ERROR_LIMIT; i++) {
            assertFalse(underTest.checkStatus(pollerObject));
        }

        verifyNoInteractions(clouderaManagerBusyPollingGuard, clusterEventService);
        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isEmpty();
    }

    @Test
    void testInternalServerErrorIsStillToleratedOnlyFiveTimesWithoutProbingClouderaManager() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(new ApiException(HttpStatus.INTERNAL_SERVER_ERROR.value(), "error"));

        for (int i = 0; i < 5; i++) {
            assertFalse(underTest.checkStatus(pollerObject));
        }
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage()).contains("Operation is considered failed.");
        verifyNoInteractions(clouderaManagerBusyPollingGuard, clusterEventService);
    }

    @Test
    void testGatewayTimeoutDoesNotProbeAgainAfterTheProbeWasUnavailable() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty());

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));
        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .contains("Gateway Timeout")
                .contains("could not be checked");
        verify(clouderaManagerBusyPollingGuard, times(1)).probe(stack);
    }

    @Test
    void testSuccessfulResponseAfterUnavailableProbeMakesTheNextGatewayTimeoutProbeAgain() throws ApiException {
        ApiCommand activeCommand = new ApiCommand().active(true).id(COMMAND_ID);
        when(commandsResourceApi.readCommand(COMMAND_ID))
                .thenThrow(gatewayTimeout())
                .thenReturn(activeCommand)
                .thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty(), Optional.of(RUNNING_PID_1));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard, times(2)).probe(stack);
        verify(clusterEventService, times(1)).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of(COMMAND_NAME));
    }

    @Test
    void testBadGatewayDoesNotResetTheUnavailableProbe() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID))
                .thenThrow(gatewayTimeout())
                .thenThrow(new ApiException(HttpStatus.BAD_GATEWAY.value(), "Bad Gateway"))
                .thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty());

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));
        assertFalse(underTest.checkStatus(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard, times(1)).probe(stack);
    }

    @Test
    void testGatewayTimeoutWithBlankMessageFallsBackToGatewayTimeoutReason() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), ""));
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty());

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage()).startsWith("Cloudera Manager [" + COMMAND_NAME + "] operation failed. Reason: Gateway Timeout. The state of");
    }

    @Test
    void testGatewayTimeoutWithNullMessageFallsBackToGatewayTimeoutReason() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), (String) null));
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(new ClouderaManagerServerProcessState("inactive", "0")));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage()).startsWith("Cloudera Manager [" + COMMAND_NAME + "] operation failed. Reason: Gateway Timeout. The Cloudera Manager");
    }

    @Test
    void testGatewayTimeoutMessageWithTrailingPeriodDoesNotGetADoublePeriod() throws ApiException {
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout."));
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.empty());

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .startsWith("Cloudera Manager [" + COMMAND_NAME + "] operation failed. Reason: Gateway Timeout. The state of")
                .doesNotContain("..");
    }

    @Test
    void testTemplateInstallationTimeoutAfterGatewayTimeoutMentionsThatClouderaManagerDidNotRespond() throws ApiException {
        ClouderaManagerTemplateInstallationChecker templateChecker = new ClouderaManagerTemplateInstallationChecker(clouderaManagerApiPojoFactory,
                clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher, mock(ClouderaManagerErrorMapperService.class));
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(templateChecker.checkStatus(pollerObject));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> templateChecker.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .startsWith("Installation of CDP with Cloudera Manager has timed out (command id: " + COMMAND_ID + ").")
                .contains("did not respond")
                .contains("for the last 1 minute(s)");
    }

    @Test
    void testTemplateInstallationTimeoutWithoutGatewayTimeoutDoesNotMentionThatClouderaManagerDidNotRespond() throws ApiException {
        ClouderaManagerTemplateInstallationChecker templateChecker = new ClouderaManagerTemplateInstallationChecker(clouderaManagerApiPojoFactory,
                clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher, mock(ClouderaManagerErrorMapperService.class));
        when(commandsResourceApi.readCommand(COMMAND_ID)).thenThrow(new ApiException("CM unreachable"));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> templateChecker.handleTimeout(pollerObject));

        assertThat(exception.getMessage())
                .startsWith("Installation of CDP with Cloudera Manager has timed out")
                .doesNotContain("did not respond");
    }

    @Test
    void testBatchCommandsTimeoutAfterGatewayTimeoutMentionsThatClouderaManagerDidNotRespond() throws ApiException {
        ClouderaManagerBatchCommandsListenerTask batchTask = new ClouderaManagerBatchCommandsListenerTask(clouderaManagerApiPojoFactory,
                clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher, "Restart");
        ClouderaManagerCommandListPollerObject listPollerObject = new ClouderaManagerCommandListPollerObject(stack, apiClient, List.of(1L, 2L));
        when(commandsResourceApi.readCommand(1L)).thenThrow(gatewayTimeout());
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING_PID_1));
        assertFalse(batchTask.checkStatus(listPollerObject));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> batchTask.handleTimeout(listPollerObject));

        assertThat(exception.getMessage())
                .startsWith("Operation timed out. Failed to execute all of the following commands: [1, 2].")
                .contains("did not respond")
                .contains("for the last 1 minute(s)");
    }

    @Test
    void testBatchCommandsTimeoutWithoutGatewayTimeoutDoesNotMentionThatClouderaManagerDidNotRespond() {
        ClouderaManagerBatchCommandsListenerTask batchTask = new ClouderaManagerBatchCommandsListenerTask(clouderaManagerApiPojoFactory,
                clusterEventService, clouderaManagerBusyPollingGuard, clouderaManagerRoleLogFetcher, "Restart");
        ClouderaManagerCommandListPollerObject listPollerObject = new ClouderaManagerCommandListPollerObject(stack, apiClient, List.of(1L, 2L));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> batchTask.handleTimeout(listPollerObject));

        assertThat(exception.getMessage()).isEqualTo("Operation timed out. Failed to execute all of the following commands: [1, 2].");
    }

    private static ApiException gatewayTimeout() {
        return new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout");
    }
}
