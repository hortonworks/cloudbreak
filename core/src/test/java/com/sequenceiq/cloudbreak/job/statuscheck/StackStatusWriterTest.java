package com.sequenceiq.cloudbreak.job.statuscheck;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_SYNC_INSTANCE_DELETED_BY_PROVIDER_CBMETADATA;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_SYNC_INSTANCE_DELETED_CBMETADATA;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STALE_STATUS_NOTIFICATION;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.LinkedHashMap;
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
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.job.HostHealthService;
import com.sequenceiq.cloudbreak.service.StackUpdater;
import com.sequenceiq.cloudbreak.service.metering.MeteringService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;

@ExtendWith(MockitoExtension.class)
class StackStatusWriterTest {

    private static final Long STACK_ID = 1L;

    @InjectMocks
    private StackStatusWriter underTest;

    @Mock
    private StackUpdater stackUpdater;

    @Mock
    private InstanceMetaDataService instanceMetaDataService;

    @Mock
    private CloudbreakEventService eventService;

    @Mock
    private HostHealthService hostHealthService;

    @Mock
    private MeteringService meteringService;

    @Mock
    private StackDto stackDto;

    private final ExtendedHostStatuses extendedHostStatuses = new ExtendedHostStatuses(Map.of());

    private final InstanceMetaData first = instance("i1");

    private final InstanceMetaData second = instance("i2");

    private final InstanceMetaData third = instance("i3");

    @BeforeEach
    void setUp() {
        lenient().when(stackDto.getId()).thenReturn(STACK_ID);
    }

    @Test
    void stackStatusIsWrittenFirstAndTheClusterStateLast() {
        StatusDecision decision = new StatusDecision(List.of(
                new InstanceStatusChange(first, InstanceStatus.SERVICES_UNHEALTHY, "bad health", HostReport.UNHEALTHY, Optional.of("bad health")),
                new InstanceStatusChange(second, InstanceStatus.STOPPED, null, HostReport.UNHEALTHY, Optional.empty()),
                new InstanceStatusChange(third, InstanceStatus.SERVICES_HEALTHY, "", HostReport.RECOVERED)),
                Optional.of(new StackStatusChange(DetailedStackStatus.NODE_FAILURE, "")), true, Map.of());

        underTest.write(stackDto, observation(true), decision);

        InOrder inOrder = inOrder(stackUpdater, instanceMetaDataService, eventService, hostHealthService, meteringService);
        inOrder.verify(stackUpdater).updateStackStatus(STACK_ID, DetailedStackStatus.NODE_FAILURE, "");
        inOrder.verify(instanceMetaDataService).updateInstanceStatus(first, InstanceStatus.SERVICES_UNHEALTHY, "bad health");
        inOrder.verify(instanceMetaDataService).updateInstanceStatus(second, InstanceStatus.STOPPED, null);
        inOrder.verify(instanceMetaDataService).updateInstanceStatus(third, InstanceStatus.SERVICES_HEALTHY, "");
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i1: [bad health], i2"));
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "AVAILABLE", CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT, List.of("i3"));
        inOrder.verify(meteringService).scheduleSyncIfNotScheduled(STACK_ID);
        inOrder.verify(hostHealthService).updateCertificateAndStalenessState(stackDto, extendedHostStatuses);
    }

    @Test
    void failingDeletedInstanceEventLeavesTheHostOutOfTheHealthEventAndDoesNotBlockTheOtherInstances() {
        doThrow(new RuntimeException("event error")).when(eventService)
                .fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i1"));
        StatusDecision decision = new StatusDecision(List.of(
                new InstanceStatusChange(first, InstanceStatus.DELETED_ON_PROVIDER_SIDE, null, HostReport.DELETED_ON_PROVIDER_SIDE),
                new InstanceStatusChange(second, InstanceStatus.SERVICES_UNHEALTHY, "bad health", HostReport.UNHEALTHY, Optional.of("bad health"))),
                Optional.empty(), true, Map.of());

        underTest.write(stackDto, observation(true), decision);

        verify(instanceMetaDataService).updateInstanceStatus(first, InstanceStatus.DELETED_ON_PROVIDER_SIDE, null);
        verify(instanceMetaDataService).updateInstanceStatus(second, InstanceStatus.SERVICES_UNHEALTHY, "bad health");
        verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i2: [bad health]"));
        verify(meteringService).scheduleSyncIfNotScheduled(STACK_ID);
    }

    @Test
    void unchangedUnhealthyHostsAreListedInTheFailedNodesEventOfTheHostsMarkedUnhealthy() {
        StatusDecision decision = new StatusDecision(List.of(
                new InstanceStatusChange(first, InstanceStatus.SERVICES_UNHEALTHY, "bad health", HostReport.UNHEALTHY, Optional.of("bad health"))),
                Optional.empty(), true, orderedMap("i2", Optional.of("decommission failed"), "i3", Optional.empty()));

        underTest.write(stackDto, observation(true), decision);

        verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT,
                List.of("i1: [bad health], i2: [decommission failed], i3"));
    }

    @Test
    void unchangedUnhealthyHostsAloneDoNotFireTheFailedNodesEvent() {
        StatusDecision decision = new StatusDecision(List.of(), Optional.empty(), true, Map.of("i2", Optional.of("decommission failed")));

        underTest.write(stackDto, observation(true), decision);

        verify(eventService, never()).fireCloudbreakEvent(eq(STACK_ID), eq("RECOVERY"), eq(CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT), any());
    }

    @Test
    void deletedInstancesFireTheFailedNodeAndTheDeletedInstanceEvents() {
        StatusDecision decision = new StatusDecision(List.of(
                new InstanceStatusChange(first, InstanceStatus.DELETED_ON_PROVIDER_SIDE, null, HostReport.DELETED_ON_PROVIDER_SIDE),
                new InstanceStatusChange(second, InstanceStatus.DELETED_BY_PROVIDER, null, HostReport.DELETED_BY_PROVIDER)), Optional.empty(), false, Map.of());

        underTest.write(stackDto, observation(false), decision);

        InOrder inOrder = inOrder(eventService);
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i1"));
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "DELETED_ON_PROVIDER_SIDE", STACK_SYNC_INSTANCE_DELETED_CBMETADATA, List.of("i1 (i1)"));
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i2"));
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "DELETED_ON_PROVIDER_SIDE", STACK_SYNC_INSTANCE_DELETED_BY_PROVIDER_CBMETADATA,
                List.of("i2 (i2)"));
        verify(meteringService, never()).scheduleSyncIfNotScheduled(anyLong());
        verifyNoInteractions(hostHealthService, stackUpdater);
    }

    @Test
    void failingInstanceWriteIsNotReportedAndDoesNotBlockTheOtherInstances() {
        doThrow(new RuntimeException("database error")).when(instanceMetaDataService).updateInstanceStatus(eq(first), any(), any());
        StatusDecision decision = new StatusDecision(List.of(
                new InstanceStatusChange(first, InstanceStatus.SERVICES_UNHEALTHY, "bad health", HostReport.UNHEALTHY, Optional.of("bad health")),
                new InstanceStatusChange(second, InstanceStatus.SERVICES_UNHEALTHY, "bad health", HostReport.UNHEALTHY, Optional.of("bad health"))),
                Optional.of(new StackStatusChange(DetailedStackStatus.NODE_FAILURE, "")), true, Map.of());

        underTest.write(stackDto, observation(true), decision);

        verify(instanceMetaDataService).updateInstanceStatus(second, InstanceStatus.SERVICES_UNHEALTHY, "bad health");
        verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i2: [bad health]"));
        verify(stackUpdater).updateStackStatus(STACK_ID, DetailedStackStatus.NODE_FAILURE, "");
    }

    @Test
    void invalidCredentialFiresTheStaleEventAfterTheInstanceAndHealthEvents() {
        StatusDecision decision = new StatusDecision(List.of(
                new InstanceStatusChange(first, InstanceStatus.DELETED_ON_PROVIDER_SIDE, null, HostReport.DELETED_ON_PROVIDER_SIDE),
                new InstanceStatusChange(second, InstanceStatus.SERVICES_UNHEALTHY, "bad health", HostReport.UNHEALTHY, Optional.of("bad health"))),
                Optional.of(new StackStatusChange(DetailedStackStatus.INVALID_CREDENTIAL, "invalid")), false, Map.of());

        underTest.write(stackDto, observation(false), decision);

        InOrder inOrder = inOrder(stackUpdater, eventService);
        inOrder.verify(stackUpdater).updateStackStatus(STACK_ID, DetailedStackStatus.INVALID_CREDENTIAL, "invalid");
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "DELETED_ON_PROVIDER_SIDE", STACK_SYNC_INSTANCE_DELETED_CBMETADATA, List.of("i1 (i1)"));
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "RECOVERY", CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, List.of("i2: [bad health]"));
        inOrder.verify(eventService).fireCloudbreakEvent(STACK_ID, "STALE", STALE_STATUS_NOTIFICATION);
    }

    private Map<String, Optional<String>> orderedMap(String firstHost, Optional<String> firstIssue, String secondHost, Optional<String> secondIssue) {
        Map<String, Optional<String>> hosts = new LinkedHashMap<>();
        hosts.put(firstHost, firstIssue);
        hosts.put(secondHost, secondIssue);
        return hosts;
    }

    private StackObservation observation(boolean clusterManagerAnswered) {
        Optional<ClusterManagerObservation> clusterManager = clusterManagerAnswered
                ? Optional.of(new ClusterManagerObservation(extendedHostStatuses, Map.of(), Set.of()))
                : Optional.empty();
        return new StackObservation(new Stack(), List.of(first, second, third), clusterManager,
                new ProviderObservation(List.of(), InstanceSyncState.RUNNING, false), Set.of());
    }

    private static InstanceMetaData instance(String instanceId) {
        InstanceMetaData instance = new InstanceMetaData();
        instance.setInstanceId(instanceId);
        instance.setDiscoveryFQDN(instanceId);
        return instance;
    }
}
