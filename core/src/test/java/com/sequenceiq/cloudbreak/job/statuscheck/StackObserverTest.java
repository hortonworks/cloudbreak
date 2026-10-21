package com.sequenceiq.cloudbreak.job.statuscheck;

import static com.sequenceiq.cloudbreak.cloud.model.HostName.hostName;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.InstanceStatus;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.common.type.HealthCheck;
import com.sequenceiq.cloudbreak.common.type.HealthCheckResult;
import com.sequenceiq.cloudbreak.common.type.HealthCheckType;
import com.sequenceiq.cloudbreak.domain.Blueprint;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.job.HostHealthService;
import com.sequenceiq.cloudbreak.job.ProviderInstanceStatusService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@ExtendWith(MockitoExtension.class)
class StackObserverTest {

    private static final Long STACK_ID = 1L;

    @InjectMocks
    private StackObserver underTest;

    @Mock
    private HostHealthService hostHealthService;

    @Mock
    private ProviderInstanceStatusService providerInstanceStatusService;

    @Mock
    private InstanceMetaDataService instanceMetaDataService;

    @Mock
    private ClusterApiConnectors clusterApiConnectors;

    @Mock
    private StackDto stackDto;

    @Mock
    private ClusterApi clusterApi;

    private final ExtendedHostStatuses extendedHostStatuses = new ExtendedHostStatuses(Map.of(
            hostName("i1"), Set.of(new HealthCheck(HealthCheckType.HOST, HealthCheckResult.HEALTHY, Optional.empty(), List.of())),
            hostName("i2"), Set.of(new HealthCheck(HealthCheckType.HOST, HealthCheckResult.UNHEALTHY, Optional.empty(), List.of())),
            hostName("i3"), Set.of(new HealthCheck(HealthCheckType.HOST, HealthCheckResult.HEALTHY, Optional.empty(), List.of()))));

    private final Blueprint blueprint = new Blueprint();

    private Stack stack;

    private InstanceMetaData master;

    private InstanceMetaData worker;

    private List<InstanceMetadataView> instances;

    @BeforeEach
    void setUp() {
        stack = new Stack();
        stack.setId(STACK_ID);
        master = instance("i1");
        worker = instance("i2");
        instances = List.of(master, worker);
        when(stackDto.getId()).thenReturn(STACK_ID);
        when(stackDto.getStack()).thenReturn(stack);
        lenient().when(instanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID)).thenReturn(instances);
        when(clusterApiConnectors.getConnector(stackDto)).thenReturn(clusterApi);
    }

    @Test
    void clusterManagerAnswerLimitsTheProviderQueryToTheUnhealthyHostsAndReadsTheComputeGroups() {
        clusterManagerExpectedToRun(true);
        clusterManagerAnswers(new HashMap<>(Map.of(worker, Optional.of("unhealthy"))));
        when(hostHealthService.getHostsWithSaltFailure(stackDto)).thenReturn(Set.of("i3"));
        when(hostHealthService.getHealthyHostNames(extendedHostStatuses, Set.of("i3"))).thenReturn(Set.of("i1"));
        when(stackDto.getBlueprint()).thenReturn(blueprint);
        when(hostHealthService.getComputeHostGroups(blueprint)).thenReturn(Set.of("compute"));
        List<CloudVmInstanceStatus> workerStatus = List.of(cloudVmInstanceStatus(worker, InstanceStatus.STOPPED));
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, List.of(worker))).thenReturn(workerStatus);

        StackObservation result = underTest.observe(stackDto);

        ClusterManagerObservation clusterManager = result.clusterManager().orElseThrow();
        assertEquals(Map.of("i2", Optional.of("unhealthy")), clusterManager.unhealthyHosts());
        assertEquals(Set.of("i1"), clusterManager.healthyHosts());
        assertEquals(extendedHostStatuses, clusterManager.extendedHostStatuses());
        assertEquals(InstanceSyncState.STOPPED, result.provider().getSyncState(worker));
        assertEquals(InstanceSyncState.RUNNING, result.provider().getSyncState(master));
        assertEquals(Set.of("compute"), result.computeGroups());
        assertEquals(stack, result.stack());
    }

    @Test
    void healthyClusterDoesNotReadTheComputeGroups() {
        clusterManagerExpectedToRun(true);
        clusterManagerAnswers(new HashMap<>());

        StackObservation result = underTest.observe(stackDto);

        assertEquals(Set.of(), result.computeGroups());
        verify(hostHealthService, never()).getComputeHostGroups(any());
    }

    @Test
    void instancesAreReadOnceBeforeTheRemoteCalls() {
        clusterManagerExpectedToRun(true);
        when(hostHealthService.isClusterManagerResponding(clusterApi)).thenReturn(false);
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, instances)).thenReturn(List.of());

        StackObservation result = underTest.observe(stackDto);

        assertEquals(instances, result.instances());
        InOrder inOrder = inOrder(instanceMetaDataService, hostHealthService, providerInstanceStatusService);
        inOrder.verify(instanceMetaDataService).getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID);
        inOrder.verify(hostHealthService).isClusterManagerResponding(clusterApi);
        inOrder.verify(providerInstanceStatusService).queryInstanceStatuses(stackDto, instances);
        verify(instanceMetaDataService, times(1)).getAllNotTerminatedInstanceMetadataViewsByStackId(STACK_ID);
    }

    @Test
    void providerFailureForTheUnhealthyHostsKeepsTheClusterManagerObservationAndMarksTheProviderStatesUnknown() {
        clusterManagerExpectedToRun(true);
        clusterManagerAnswers(new HashMap<>(Map.of(worker, Optional.of("unhealthy"))));
        when(stackDto.getBlueprint()).thenReturn(blueprint);
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, List.of(worker))).thenThrow(new RuntimeException("environment unavailable"));

        StackObservation result = underTest.observe(stackDto);

        assertEquals(Map.of("i2", Optional.of("unhealthy")), result.clusterManager().orElseThrow().unhealthyHosts());
        assertEquals(InstanceSyncState.UNKNOWN, result.provider().getSyncState(worker));
        assertEquals(InstanceSyncState.UNKNOWN, result.provider().getSyncState(master));
        assertFalse(result.provider().isUnreachable());
    }

    @Test
    void providerFailureWithoutClusterManagerAnswerIsNotCaught() {
        clusterManagerExpectedToRun(true);
        when(hostHealthService.isClusterManagerResponding(clusterApi)).thenReturn(false);
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, instances)).thenThrow(new RuntimeException("environment unavailable"));

        assertThrows(RuntimeException.class, () -> underTest.observe(stackDto));
    }

    @Test
    void clusterManagerNotRespondingQueriesTheProviderForAllInstances() {
        clusterManagerExpectedToRun(true);
        when(hostHealthService.isClusterManagerResponding(clusterApi)).thenReturn(false);
        List<CloudVmInstanceStatus> unknownStatuses = List.of(cloudVmInstanceStatus(master, InstanceStatus.UNKNOWN),
                cloudVmInstanceStatus(worker, InstanceStatus.UNKNOWN));
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, instances)).thenReturn(unknownStatuses);
        when(providerInstanceStatusService.isProviderUnreachable(unknownStatuses)).thenReturn(true);

        StackObservation result = underTest.observe(stackDto);

        assertTrue(result.clusterManager().isEmpty());
        assertTrue(result.provider().isUnreachable());
        assertEquals(InstanceSyncState.DELETED_ON_PROVIDER_SIDE, result.provider().getSyncState(instance("missing")));
        verify(hostHealthService, never()).getExtendedHostStatuses(any(), any());
    }

    @Test
    void clusterManagerFailureFallsBackToTheProvider() {
        clusterManagerExpectedToRun(true);
        when(hostHealthService.isClusterManagerResponding(clusterApi)).thenReturn(true);
        when(hostHealthService.getExtendedHostStatuses(stackDto, clusterApi)).thenThrow(new RuntimeException("timeout"));
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, instances)).thenReturn(List.of());

        StackObservation result = underTest.observe(stackDto);

        assertTrue(result.clusterManager().isEmpty());
        verify(hostHealthService, never()).getHostsWithSaltFailure(any());
    }

    @Test
    void stoppedStackWithoutRunningInstanceDoesNotAskTheClusterManager() {
        storeStackStatus(DetailedStackStatus.STOPPED);
        clusterManagerExpectedToRun(false);
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, instances)).thenReturn(List.of(
                cloudVmInstanceStatus(master, InstanceStatus.STOPPED), cloudVmInstanceStatus(worker, InstanceStatus.STOPPED)));

        StackObservation result = underTest.observe(stackDto);

        assertTrue(result.clusterManager().isEmpty());
        verify(hostHealthService, never()).isClusterManagerResponding(any());
    }

    @Test
    void stoppedStackWithRunningInstanceAsksTheClusterManager() {
        storeStackStatus(DetailedStackStatus.STOPPED);
        clusterManagerExpectedToRun(false);
        when(providerInstanceStatusService.queryInstanceStatuses(stackDto, instances)).thenReturn(List.of(
                cloudVmInstanceStatus(master, InstanceStatus.STARTED), cloudVmInstanceStatus(worker, InstanceStatus.STARTED)));
        clusterManagerAnswers(new HashMap<>());

        StackObservation result = underTest.observe(stackDto);

        assertTrue(result.clusterManager().isPresent());
        assertEquals(InstanceSyncState.RUNNING, result.provider().getSyncState(worker));
        assertEquals(InstanceSyncState.DELETED_ON_PROVIDER_SIDE, result.provider().getSyncState(instance("missing")));
        verify(providerInstanceStatusService).queryInstanceStatuses(any(), any());
    }

    private void clusterManagerExpectedToRun(boolean expectedToRun) {
        when(hostHealthService.isClusterManagerExpectedToRun(stack)).thenReturn(expectedToRun);
    }

    private void clusterManagerAnswers(Map<InstanceMetadataView, Optional<String>> failedInstances) {
        when(hostHealthService.isClusterManagerResponding(clusterApi)).thenReturn(true);
        when(hostHealthService.getExtendedHostStatuses(stackDto, clusterApi)).thenReturn(extendedHostStatuses);
        when(hostHealthService.getFailedInstancesInstanceMetadata(stackDto, extendedHostStatuses, instances)).thenReturn(failedInstances);
    }

    private void storeStackStatus(DetailedStackStatus detailedStackStatus) {
        stack.setStackStatus(new StackStatus(stack, detailedStackStatus.getStatus(), "", detailedStackStatus));
    }

    private InstanceMetaData instance(String instanceId) {
        InstanceMetaData instance = new InstanceMetaData();
        instance.setInstanceId(instanceId);
        instance.setDiscoveryFQDN(instanceId);
        return instance;
    }

    private CloudVmInstanceStatus cloudVmInstanceStatus(InstanceMetaData instance, InstanceStatus instanceStatus) {
        return new CloudVmInstanceStatus(new CloudInstance(instance.getInstanceId(), null, null, "subnet-1", "az1"), instanceStatus);
    }
}
