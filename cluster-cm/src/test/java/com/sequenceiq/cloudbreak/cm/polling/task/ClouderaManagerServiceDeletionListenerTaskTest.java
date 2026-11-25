package com.sequenceiq.cloudbreak.cm.polling.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import com.cloudera.api.swagger.ServicesResourceApi;
import com.cloudera.api.swagger.client.ApiClient;
import com.cloudera.api.swagger.client.ApiException;
import com.cloudera.api.swagger.model.ApiService;
import com.cloudera.api.swagger.model.ApiServiceList;
import com.sequenceiq.cloudbreak.cluster.service.ClusterEventService;
import com.sequenceiq.cloudbreak.cm.DataView;
import com.sequenceiq.cloudbreak.cm.client.ClouderaManagerApiPojoFactory;
import com.sequenceiq.cloudbreak.cm.exception.ClouderaManagerOperationFailedException;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerBusyPollingGuard;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerPollerObject;
import com.sequenceiq.cloudbreak.cm.polling.ClouderaManagerServerProcessState;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.event.ResourceEvent;

@ExtendWith(MockitoExtension.class)
class ClouderaManagerServiceDeletionListenerTaskTest {

    private static final String CLUSTER_NAME = "cluster";

    private static final String SERVICE_TYPE = "SPARK_ON_YARN";

    private static final ClouderaManagerServerProcessState RUNNING = new ClouderaManagerServerProcessState("active", "1234");

    @Mock
    private ClouderaManagerApiPojoFactory clouderaManagerApiPojoFactory;

    @Mock
    private ClusterEventService clusterEventService;

    @Mock
    private ClouderaManagerBusyPollingGuard clouderaManagerBusyPollingGuard;

    @Mock
    private ApiClient apiClient;

    @Mock
    private ServicesResourceApi servicesResourceApi;

    private final Stack stack = new Stack();

    private ClouderaManagerPollerObject pollerObject;

    private ClouderaManagerServiceDeletionListenerTask underTest;

    @BeforeEach
    void setUp() {
        stack.setName(CLUSTER_NAME);
        pollerObject = new ClouderaManagerPollerObject(stack, apiClient);
        underTest = new ClouderaManagerServiceDeletionListenerTask(clouderaManagerApiPojoFactory, clusterEventService, clouderaManagerBusyPollingGuard,
                SERVICE_TYPE);
        when(clouderaManagerApiPojoFactory.getServicesResourceApi(apiClient)).thenReturn(servicesResourceApi);
    }

    @Test
    void testCheckStatusReturnsTrueWhenTheServiceIsGone() throws ApiException {
        when(servicesResourceApi.readServices(CLUSTER_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(List.of(new ApiService().name("HDFS"))));

        assertTrue(underTest.checkStatus(pollerObject));

        verifyNoInteractions(clouderaManagerBusyPollingGuard, clusterEventService);
    }

    @Test
    void testCheckStatusReturnsFalseWhenTheServiceIsStillThere() throws ApiException {
        when(servicesResourceApi.readServices(CLUSTER_NAME, DataView.SUMMARY.name()))
                .thenReturn(new ApiServiceList().items(List.of(new ApiService().name(SERVICE_TYPE))));

        assertFalse(underTest.checkStatus(pollerObject));
    }

    @Test
    void testGatewayTimeoutIsHandledAsBusyClouderaManagerWhenTheProcessIsRunning() throws ApiException {
        when(servicesResourceApi.readServices(CLUSTER_NAME, DataView.SUMMARY.name()))
                .thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout"));
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(RUNNING));

        assertFalse(underTest.checkStatus(pollerObject));

        verify(clouderaManagerBusyPollingGuard).probe(stack);
        verify(clusterEventService).fireCloudbreakEvent(stack, ResourceEvent.CLUSTER_CM_BUSY, List.of("Service deletion"));
        assertThat(underTest.getBusyClusterManagerTimeoutDetails()).isPresent();
    }

    @Test
    void testGatewayTimeoutFailsTheOperationWhenTheProcessIsNotRunning() throws ApiException {
        when(servicesResourceApi.readServices(CLUSTER_NAME, DataView.SUMMARY.name()))
                .thenThrow(new ApiException(HttpStatus.GATEWAY_TIMEOUT.value(), "Gateway Timeout"));
        when(clouderaManagerBusyPollingGuard.probe(stack)).thenReturn(Optional.of(new ClouderaManagerServerProcessState("failed", "0")));

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage())
                .contains("[Service deletion]")
                .contains("Gateway Timeout")
                .contains("not running");
        assertThat(exception.getCause()).isInstanceOf(ApiException.class);
        verify(clusterEventService, never()).fireCloudbreakEvent(any(), any(), any(List.class));
    }

    @Test
    void testOtherApiExceptionsAreWrappedAndPropagateWithoutProbingTheClouderaManagerProcess() throws ApiException {
        ApiException apiException = new ApiException(HttpStatus.INTERNAL_SERVER_ERROR.value(), "error");
        when(servicesResourceApi.readServices(CLUSTER_NAME, DataView.SUMMARY.name())).thenThrow(apiException);

        ClouderaManagerOperationFailedException exception = assertThrows(ClouderaManagerOperationFailedException.class,
                () -> underTest.checkStatus(pollerObject));

        assertThat(exception.getMessage()).isEqualTo("Failed to get " + SERVICE_TYPE + " service name from Cloudera Manager.");
        assertThat(exception.getCause()).isSameAs(apiException);
        verifyNoInteractions(clouderaManagerBusyPollingGuard, clusterEventService);
    }
}
