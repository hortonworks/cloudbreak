package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.cloudera.api.swagger.ToolsResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiEcho;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollerObject;
import com.sequenceiq.cloudbreak.domain.stack.Stack;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerStatusListenerTaskTest {

    private static final String ECHO_MESSAGE = "test";

    @Mock
    private ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory;

    @Mock
    private ClusterEventService clusterEventService;

    @Mock
    private ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard;

    @Mock
    private ApiClient apiClient;

    @Mock
    private ToolsResourceApi toolsResourceApi;

    private final Stack stack = new Stack();

    private ClouderaManagerPollerObject pollerObject;

    private ClouderaManagerStatusListenerTask underTest;

    @BeforeEach
    void setUp() throws ApiException {
        pollerObject = new ClouderaManagerPollerObject(stack, apiClient);
        underTest = new ClouderaManagerStatusListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard);
        lenient().when(clouderaManagerApiPojoFactory.getToolsResourceApi(apiClient)).thenReturn(toolsResourceApi);
    }

    @Test
    void testGatewayTimeoutWithRunningServerProcessMeansRunning() throws ApiException {
        ApiException gatewayTimeout = new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout");
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenThrow(gatewayTimeout);
        when(clouderaManagerBusyPollingGuard.isBusyButRunning(stack, gatewayTimeout)).thenReturn(true);

        assertTrue(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard).isBusyButRunning(stack, gatewayTimeout);
    }

    @Test
    void testGatewayTimeoutWithoutRunningServerProcessMeansNotRunning() throws ApiException {
        ApiException gatewayTimeout = new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout");
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenThrow(gatewayTimeout);
        when(clouderaManagerBusyPollingGuard.isBusyButRunning(stack, gatewayTimeout)).thenReturn(false);

        assertFalse(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard).isBusyButRunning(stack, gatewayTimeout);
    }

    @Test
    void testBadGatewayMeansNotRunningAsItIsNotBusy() throws ApiException {
        ApiException exception = new ApiException(HttpStatus.BAD_GATEWAY.value(), "Bad Gateway");
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenThrow(exception);

        assertFalse(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard).isBusyButRunning(stack, exception);
    }

    @Test
    void testServiceUnavailableMeansNotRunningAsItIsNotBusy() throws ApiException {
        ApiException exception = new ApiException(HttpStatus.SERVICE_UNAVAILABLE.value(), "Service Unavailable");
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenThrow(exception);

        assertFalse(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard).isBusyButRunning(stack, exception);
    }

    @Test
    void testConnectionRefusedMeansNotRunningAsItIsNotBusy() throws ApiException {
        ApiException exception = new ApiException("java.net.ConnectException: Connection refused");
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenThrow(exception);

        assertFalse(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard).isBusyButRunning(stack, exception);
    }

    @Test
    void testSuccessfulEchoMeansRunningWithoutProbingTheServerProcess() throws ApiException {
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenReturn(new ApiEcho().message(ECHO_MESSAGE));

        assertTrue(underTest.checkStatus(pollerObject));

        verifyNoInteractions(clouderaManagerBusyPollingGuard);
    }

    @Test
    void testOtherErrorFails() throws ApiException {
        when(toolsResourceApi.echo(ECHO_MESSAGE)).thenThrow(new ApiException(HttpStatus.FORBIDDEN.value(), "Forbidden"));

        assertThrows(ClouderaManagerOperationFailedException.class, () -> underTest.checkStatus(pollerObject));

        verifyNoInteractions(clouderaManagerBusyPollingGuard);
    }

    @Test
    void testHandleTimeoutIsIgnored() {
        assertDoesNotThrow(() -> underTest.handleTimeout(pollerObject));
    }
}
