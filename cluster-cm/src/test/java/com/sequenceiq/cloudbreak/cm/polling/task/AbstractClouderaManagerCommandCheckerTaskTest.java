package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.cloudera.api.swagger.CommandsResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiCommand;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerRoleLogFetcher;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerCommandPollerObject;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.event.ResourceEvent;

@ExtendWith(MockitoExtension.class)
class AbstractClouderaManagerCommandCheckerTaskTest {

    private static final Long ID = 1L;

    private static final int FIVE = 5;

    private static final int SIX = 6;

    private static final int TEN = 10;

    private final ApiClient apiClient = mock(ApiClient.class);

    private final ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory = mock(ClouderaManagerApiPojoFactory.class);

    private final CommandsResourceApi commandsResourceApi = mock(CommandsResourceApi.class);

    private final ClusterEventService clusterEventService = mock(ClusterEventService.class);

    private final ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard = mock(ClouderaManagerBusyPollingGuard.class);

    private final ClouderaManagerRoleLogFetcher clouderaManagerRoleLogFetcher = mock(ClouderaManagerRoleLogFetcher.class);

    private final AbstractClouderaManagerCommandCheckerTask<ClouderaManagerCommandPollerObject> underTest
            = new ClouderaManagerDefaultListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                    clouderaManagerRoleLogFetcher, "Decommission host");

    @BeforeEach
    void setup() {
        when(clouderaManagerApiPojoFactory.getCommandsResourceApi(apiClient)).thenReturn(commandsResourceApi);
        lenient().when(clouderaManagerRoleLogFetcher.appendRoleStderr(any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void timeoutEventIsSentForRealCommandId() {
        underTest.sendTimeoutEvent(new ClouderaManagerCommandPollerObject(new Stack(), apiClient, ID));

        verify(clusterEventService).fireClusterManagerEvent(any(), eq(ResourceEvent.CLUSTER_CM_COMMAND_TIMEOUT), any(), any());
    }

    @Test
    void timeoutAndFailureEventsAreNotSentForSyntheticCommandId() {
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(new Stack(), apiClient, -1L);

        underTest.sendTimeoutEvent(pollerObject);
        underTest.sendFailureEvent(pollerObject);

        verifyNoInteractions(clusterEventService);
    }

    @Test
    void testPollingWithFiveInternalServerErrors() throws ApiException {
        Stack stack = new Stack();
        Long id = ID;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        when(commandsResourceApi.readCommand(id)).thenAnswer(new Http500Answer(FIVE));

        for (int i = 0; i < FIVE; i++) {
            boolean inProgress = underTest.checkStatus(pollerObject);
            assertFalse(inProgress);
        }
        boolean result = underTest.checkStatus(pollerObject);

        assertTrue(result);
    }

    @Test
    void testPollingWithSixInternalServerErrors() throws ApiException {
        Stack stack = new Stack();
        Long id = 1L;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        when(commandsResourceApi.readCommand(id)).thenAnswer(new Http500Answer(SIX));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> {
            for (int i = 0; i < SIX; i++) {
                boolean inProgress = underTest.checkStatus(pollerObject);
                assertFalse(inProgress);
            }
            underTest.checkStatus(pollerObject);
        }, "Operation is considered failed.");
    }

    @Test
    void testPollingWithFiveSocketExceptions() throws ApiException {
        Stack stack = new Stack();
        Long id = ID;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        SocketTimeoutException socketTimeoutException = new SocketTimeoutException("timeout");
        ApiException apiException0 = new ApiException(socketTimeoutException);
        SocketException socketException = new SocketException("Network is unreachable (connect failed)");
        ApiException apiException1 = new ApiException(socketException);
        when(commandsResourceApi.readCommand(id))
                .thenAnswer(new ExceptionThrowingApiCommandAnswer(apiException0, apiException1, apiException1, apiException1, apiException1));

        for (int i = 0; i < FIVE; i++) {
            boolean inProgress = underTest.checkStatus(pollerObject);
            assertFalse(inProgress);
        }
        boolean result = underTest.checkStatus(pollerObject);

        assertTrue(result);
    }

    @Test
    void testPollingWithThreeInternalServerErrorAndThreeSocketExceptions() throws ApiException {
        Stack stack = new Stack();
        Long id = 1L;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        SocketException socketException = new SocketException("Network is unreachable (connect failed)");
        ApiException socketApiException = new ApiException(socketException);
        ApiException internalServerError = new ApiException(HttpStatus.INTERNAL_SERVER_ERROR.value(), "error");
        when(commandsResourceApi.readCommand(id)).thenAnswer(new ExceptionThrowingApiCommandAnswer(internalServerError, internalServerError,
                internalServerError, socketApiException, socketApiException, socketApiException));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> {
            for (int i = 0; i < SIX; i++) {
                boolean inProgress = underTest.checkStatus(pollerObject);
                assertFalse(inProgress);
            }
            underTest.checkStatus(pollerObject);
        }, "Operation is considered failed.");
    }

    @Test
    void testPollingWithConnectException() throws ApiException {
        Stack stack = new Stack();
        stack.setId(1L);
        StackStatus stackStatus = new StackStatus();
        stackStatus.setStatus(Status.UPDATE_IN_PROGRESS);
        stack.setStackStatus(stackStatus);
        Long id = 1L;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        ConnectException connectException = new ConnectException("Connect failed.");
        ApiException apiException = new ApiException(connectException);
        ApiException[] exceptions = new ApiException[TEN];
        for (int i = 0; i < TEN; i++) {
            exceptions[i] = apiException;
        }
        when(commandsResourceApi.readCommand(id)).thenAnswer(new ExceptionThrowingApiCommandAnswer(exceptions));

        for (int i = 0; i < TEN; i++) {
            boolean inProgress = underTest.checkStatus(pollerObject);
            assertFalse(inProgress);
        }
        underTest.checkStatus(pollerObject);

        verify(clusterEventService, times(1)).fireCloudbreakEvent(any(), any(), anyList());
    }

    @Test
    void testHandleTimeoutWithoutKnownTimeoutAndNoCommandDetails() throws ApiException {
        Stack stack = new Stack();
        Long id = ID;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        ApiCommand apiCommand = new ApiCommand().active(false).success(false).id(id);
        when(commandsResourceApi.readCommand(id)).thenReturn(apiCommand);

        ClouderaManagerOperationFailedException ex = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(ex.getMessage())
                .contains("decommission host")
                .contains("command id: " + ID)
                .doesNotContain("Timeout limit");
    }

    @Test
    void testHandleTimeoutIncludesTimeoutLimitAndCommandDetails() throws ApiException {
        Stack stack = new Stack();
        Long id = ID;
        long timeoutSeconds = TimeUnit.MINUTES.toSeconds(30);
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id, timeoutSeconds);
        ApiCommand apiCommand = new ApiCommand()
                .active(false)
                .success(false)
                .id(id)
                .resultMessage("Service restart failed due to missing configuration");
        when(commandsResourceApi.readCommand(id)).thenReturn(apiCommand);

        ClouderaManagerOperationFailedException ex = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(ex.getMessage())
                .contains("decommission host")
                .contains("command id: " + ID)
                .contains("Timeout limit: 30 minutes")
                .contains("Service restart failed due to missing configuration");
    }

    @Test
    void testHandleTimeoutWhenCommandDetailsFetchFails() throws ApiException {
        Stack stack = new Stack();
        Long id = ID;
        long timeoutSeconds = TimeUnit.MINUTES.toSeconds(60);
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id, timeoutSeconds);
        when(commandsResourceApi.readCommand(id)).thenThrow(new ApiException("CM unreachable"));

        ClouderaManagerOperationFailedException ex = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(pollerObject));

        assertThat(ex.getMessage())
                .contains("decommission host")
                .contains("command id: " + ID)
                .contains("Timeout limit: 60 minutes")
                .doesNotContain("Please find more details");
    }

    @Test
    void doStatusCheckAppendsRoleStderrSuffixToFailureMessage() throws ApiException {
        Stack stack = new Stack();
        Long id = ID;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        ApiCommand apiCommand = new ApiCommand().active(false).success(false).id(id).resultMessage("Decommission failed");
        when(commandsResourceApi.readCommand(id)).thenReturn(apiCommand);
        when(clouderaManagerRoleLogFetcher.appendRoleStderr(any(), any(), any()))
                .thenAnswer(invocation -> invocation.getArgument(0) + "\n\nRole stderr:\nsvc/role:\ndisk full");

        ClouderaManagerOperationFailedException ex = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.doStatusCheck(pollerObject));

        assertThat(ex.getMessage())
                .startsWith("Please find more details on Cloudera Manager UI.")
                .contains("Decommission failed")
                .endsWith("\n\nRole stderr:\nsvc/role:\ndisk full");
    }

    @Test
    void doStatusCheckFetchesRoleStderrOnlyOnceAcrossRepeatedFailedPolls() throws ApiException {
        // PollingService retries a throwing doStatusCheck against the same task instance; the enriched message must be
        // memoized per command id so the best-effort stderr fetch runs at most once for the failed command.
        Stack stack = new Stack();
        Long id = ID;
        ClouderaManagerCommandPollerObject pollerObject = new ClouderaManagerCommandPollerObject(stack, apiClient, id);
        ApiCommand apiCommand = new ApiCommand().active(false).success(false).id(id).resultMessage("Decommission failed");
        when(commandsResourceApi.readCommand(id)).thenReturn(apiCommand);

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.doStatusCheck(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.doStatusCheck(pollerObject));
        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.doStatusCheck(pollerObject));

        verify(clouderaManagerRoleLogFetcher, times(1)).appendRoleStderr(any(), any(), any());
    }
}
