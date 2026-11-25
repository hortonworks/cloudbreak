package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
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
public class ClouderaManagerStartupListenerTaskTest {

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

    @InjectMocks
    private ClouderaManagerStartupListenerTask underTest;

    private final Stack stack = new Stack();

    private ClouderaManagerPollerObject pollerObject;

    @BeforeEach
    public void setUp() {
        pollerObject = new ClouderaManagerPollerObject(stack, apiClient);
    }

    @Test
    public void testExtendedTimeoutMessage() {
        assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.handleTimeout(new ClouderaManagerPollerObject(new Stack(), new ApiClient())),
                "Polling of [API Echo] timed out. Please check Cloudera Manager logs and service status, " +
                        "possibly Cloudera Manager hasn't been started properly.");
    }

    @Test
    public void testGatewayTimeoutMeansNotRunningWithoutProbingTheServerProcess() throws ApiException {
        when(clouderaManagerApiPojoFactory.getToolsResourceApi(apiClient)).thenReturn(toolsResourceApi);
        when(toolsResourceApi.echo("test")).thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout"));

        assertFalse(underTest.checkStatus(pollerObject));

        verifyNoInteractions(clouderaManagerBusyPollingGuard);
    }

    @Test
    public void testSuccessfulEchoMeansRunning() throws ApiException {
        when(clouderaManagerApiPojoFactory.getToolsResourceApi(apiClient)).thenReturn(toolsResourceApi);
        when(toolsResourceApi.echo("test")).thenReturn(new ApiEcho().message("test"));

        assertTrue(underTest.checkStatus(pollerObject));

        verifyNoInteractions(clouderaManagerBusyPollingGuard);
    }

}
