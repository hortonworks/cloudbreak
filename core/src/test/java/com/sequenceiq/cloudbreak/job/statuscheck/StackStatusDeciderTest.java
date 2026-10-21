package com.sequenceiq.cloudbreak.job.statuscheck;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.DECOMMISSION_FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.DELETED_BY_PROVIDER;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.DELETED_ON_PROVIDER_SIDE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.SERVICES_HEALTHY;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.SERVICES_RUNNING;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.SERVICES_UNHEALTHY;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.STOPPED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.TERMINATED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.ZOMBIE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.lenient;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceMetadataType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.service.stack.flow.StackSyncService;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@ExtendWith(MockitoExtension.class)
class StackStatusDeciderTest {

    private static final String WORKER = "worker";

    private static final String COMPUTE = "compute";

    private static final String HEALTH_ISSUE = "bad health";

    private static final String HOST_MESSAGE = "Health issues with node i1.";

    @InjectMocks
    private StackStatusDecider underTest;

    @Mock
    private CloudbreakMessagesService messagesService;

    private Stack stack;

    @BeforeEach
    void setUp() {
        stack = new Stack();
        stack.setId(1L);
        storeStackStatus(DetailedStackStatus.AVAILABLE);
        ReflectionTestUtils.setField(underTest, "staleAfterDays", 30);
        lenient().when(messagesService.getMessage(ResourceEvent.CLUSTER_FAILED_NODES_REPORTED_HOST_EVENT.getMessage(), List.of("i1"))).thenReturn(HOST_MESSAGE);
    }

    static Stream<Arguments> hostRules() {
        return Stream.of(
                Arguments.of("deleted by provider", SERVICES_HEALTHY, Provider.TERMINATED_BY_PROVIDER, Health.UNHEALTHY, WORKER,
                        DELETED_BY_PROVIDER, null, HostReport.DELETED_BY_PROVIDER),
                Arguments.of("already deleted by provider", DELETED_BY_PROVIDER, Provider.TERMINATED_BY_PROVIDER, Health.HEALTHY, WORKER, null, null, null),
                Arguments.of("terminated on provider, not reported unhealthy", SERVICES_HEALTHY, Provider.TERMINATED, Health.UNHEALTHY, WORKER,
                        DELETED_ON_PROVIDER_SIDE, null, HostReport.DELETED_ON_PROVIDER_SIDE),
                Arguments.of("failed on provider", SERVICES_HEALTHY, Provider.FAILED, Health.HEALTHY, WORKER,
                        DELETED_ON_PROVIDER_SIDE, null, HostReport.DELETED_ON_PROVIDER_SIDE),
                Arguments.of("already deleted on provider", DELETED_ON_PROVIDER_SIDE, Provider.TERMINATED, Health.NOT_REPORTED, WORKER, null, null, null),
                Arguments.of("unhealthy worker stopped on provider is reported", SERVICES_HEALTHY, Provider.STOPPED, Health.UNHEALTHY, WORKER,
                        STOPPED, null, HostReport.UNHEALTHY),
                Arguments.of("unhealthy compute host stopped on provider", SERVICES_HEALTHY, Provider.STOPPED, Health.UNHEALTHY, COMPUTE,
                        STOPPED, null, HostReport.NONE),
                Arguments.of("already unhealthy worker stopped on provider", SERVICES_UNHEALTHY, Provider.STOPPED, Health.UNHEALTHY, WORKER,
                        STOPPED, null, HostReport.NONE),
                Arguments.of("recovered host stopped on provider", SERVICES_UNHEALTHY, Provider.STOPPED, Health.HEALTHY, WORKER,
                        STOPPED, null, HostReport.NONE),
                Arguments.of("already stopped", STOPPED, Provider.STOPPED, Health.UNHEALTHY, WORKER, null, null, null),
                Arguments.of("stored failed, running and healthy", FAILED, Provider.STARTED, Health.HEALTHY, WORKER,
                        SERVICES_HEALTHY, StackSyncService.SERVICES_HEALTHY_REASON, HostReport.RECOVERED),
                Arguments.of("stored stopped, running but unhealthy", STOPPED, Provider.STARTED, Health.UNHEALTHY, COMPUTE,
                        SERVICES_UNHEALTHY, HEALTH_ISSUE, HostReport.UNHEALTHY),
                Arguments.of("stored failed, running but unhealthy", FAILED, Provider.MISSING, Health.UNHEALTHY, WORKER,
                        SERVICES_UNHEALTHY, HEALTH_ISSUE, HostReport.UNHEALTHY),
                Arguments.of("stored stopped, running but not reported by cluster manager", STOPPED, Provider.STARTED, Health.NOT_REPORTED_UNHEALTHY,
                        WORKER, SERVICES_UNHEALTHY, HOST_MESSAGE, HostReport.UNHEALTHY),
                Arguments.of("stored stopped, running and not known by cluster manager", STOPPED, Provider.STARTED, Health.NOT_REPORTED, WORKER,
                        SERVICES_HEALTHY, StackSyncService.SERVICES_HEALTHY_REASON, HostReport.NONE),
                Arguments.of("zombie running", ZOMBIE, Provider.STARTED, Health.NOT_REPORTED, WORKER, null, null, null),
                Arguments.of("zombie running and unhealthy", ZOMBIE, Provider.STARTED, Health.UNHEALTHY, WORKER, null, null, null),
                Arguments.of("zombie running and healthy", ZOMBIE, Provider.MISSING, Health.HEALTHY, WORKER, null, null, null),
                Arguments.of("unhealthy running host", SERVICES_HEALTHY, Provider.STARTED, Health.UNHEALTHY, WORKER,
                        SERVICES_UNHEALTHY, HEALTH_ISSUE, HostReport.UNHEALTHY),
                Arguments.of("unhealthy host missing from the provider response", SERVICES_RUNNING, Provider.MISSING, Health.UNHEALTHY, COMPUTE,
                        SERVICES_UNHEALTHY, HEALTH_ISSUE, HostReport.UNHEALTHY),
                Arguments.of("unhealthy host with unknown provider state", SERVICES_HEALTHY, Provider.UNKNOWN, Health.UNHEALTHY, WORKER,
                        SERVICES_UNHEALTHY, HEALTH_ISSUE, HostReport.UNHEALTHY),
                Arguments.of("host not reported by cluster manager", SERVICES_HEALTHY, Provider.STARTED, Health.NOT_REPORTED_UNHEALTHY, WORKER,
                        SERVICES_UNHEALTHY, HOST_MESSAGE, HostReport.UNHEALTHY),
                Arguments.of("already unhealthy", SERVICES_UNHEALTHY, Provider.STARTED, Health.UNHEALTHY, WORKER, null, null, null),
                Arguments.of("recovered unhealthy host", SERVICES_UNHEALTHY, Provider.MISSING, Health.HEALTHY, WORKER,
                        SERVICES_HEALTHY, "", HostReport.RECOVERED),
                Arguments.of("recovered failed host with unknown provider state", FAILED, Provider.UNKNOWN, Health.HEALTHY, WORKER,
                        SERVICES_HEALTHY, "", HostReport.RECOVERED),
                Arguments.of("healthy host", SERVICES_HEALTHY, Provider.MISSING, Health.HEALTHY, WORKER, null, null, null)
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("hostRules")
    void hostRule(String description, InstanceStatus storedStatus, Provider provider, Health health, String group, InstanceStatus expectedStatus,
            String expectedReason, HostReport expectedReport) {
        InstanceMetaData instance = instance("i1", group, storedStatus);

        StatusDecision decision = underTest.decide(observation(List.of(instance), clusterManager(Map.of("i1", health)), provider(Map.of("i1", provider)),
                Set.of(COMPUTE)));

        if (expectedStatus == null) {
            assertEquals(List.of(), decision.instanceStatusChanges());
        } else {
            InstanceStatusChange change = decision.instanceStatusChanges().getFirst();
            assertEquals(expectedStatus, change.status());
            assertEquals(expectedReason, change.statusReason());
            assertEquals(expectedReport, change.report());
            Optional<String> expectedHealthIssue = expectedReport == HostReport.UNHEALTHY && health == Health.UNHEALTHY
                    ? Optional.of(HEALTH_ISSUE)
                    : Optional.empty();
            assertEquals(expectedHealthIssue, change.healthIssue());
        }
    }

    @Test
    void instanceWithoutIdAndHostIsTerminated() {
        InstanceMetaData instance = instance(null, WORKER, SERVICES_HEALTHY);
        instance.setDiscoveryFQDN(null);

        StatusDecision decision = underTest.decide(observation(List.of(instance), Optional.empty(), provider(Map.of()), Set.of()));

        assertEquals(List.of(new InstanceStatusChange(instance, TERMINATED, null, HostReport.NONE)), decision.instanceStatusChanges());
    }

    @Test
    void instanceWithoutIdButWithHostIsLeftAlone() {
        InstanceMetaData instance = instance(null, WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(instance), Optional.empty(), provider(Map.of()), Set.of()));

        assertEquals(List.of(), decision.instanceStatusChanges());
        assertEquals(Optional.empty(), decision.stackStatusChange());
    }

    @Test
    void primaryGatewayRunningWithoutClusterManagerIsMarkedUnhealthyOnce() {
        InstanceMetaData gateway = instance("i1", WORKER, STOPPED);
        gateway.setInstanceMetadataType(InstanceMetadataType.GATEWAY_PRIMARY);

        StatusDecision decision = underTest.decide(observation(List.of(gateway), Optional.empty(), provider(Map.of("i1", Provider.STARTED)), Set.of()));

        assertEquals(List.of(new InstanceStatusChange(gateway, SERVICES_UNHEALTHY, StackSyncService.CM_SERVER_NOT_RESPONDING, HostReport.NONE)),
                decision.instanceStatusChanges());
        assertEquals(DetailedStackStatus.CLUSTER_MANAGER_NOT_RESPONDING, decision.stackStatusChange().orElseThrow().status());
        assertTrue(decision.anyInstanceRunning());
    }

    @Test
    void primaryGatewayAlreadyMarkedUnhealthyBecauseClusterManagerDoesNotAnswerIsNotWrittenAgain() {
        InstanceMetaData gateway = instance("i1", WORKER, SERVICES_UNHEALTHY);
        gateway.setInstanceMetadataType(InstanceMetadataType.GATEWAY_PRIMARY);
        gateway.setStatusReason(StackSyncService.CM_SERVER_NOT_RESPONDING);

        StatusDecision decision = underTest.decide(observation(List.of(gateway), Optional.empty(), provider(Map.of("i1", Provider.STARTED)), Set.of()));

        assertEquals(List.of(), decision.instanceStatusChanges());
    }

    @Test
    void primaryGatewayUnhealthyForAnotherReasonGetsTheClusterManagerNotRespondingReason() {
        InstanceMetaData gateway = instance("i1", WORKER, SERVICES_UNHEALTHY);
        gateway.setInstanceMetadataType(InstanceMetadataType.GATEWAY_PRIMARY);
        gateway.setStatusReason(HEALTH_ISSUE);

        StatusDecision decision = underTest.decide(observation(List.of(gateway), Optional.empty(), provider(Map.of("i1", Provider.STARTED)), Set.of()));

        assertEquals(List.of(new InstanceStatusChange(gateway, SERVICES_UNHEALTHY, StackSyncService.CM_SERVER_NOT_RESPONDING, HostReport.NONE)),
                decision.instanceStatusChanges());
    }

    @Test
    void unhealthyHostsThatAreNotMarkedUnhealthyAreListedWithTheirHealthIssue() {
        InstanceMetaData changed = instance("i1", WORKER, SERVICES_HEALTHY);
        InstanceMetaData decommissionFailed = instance("i2", WORKER, DECOMMISSION_FAILED);
        InstanceMetaData notReported = instance("i3", WORKER, FAILED);
        InstanceMetaData alreadyUnhealthy = instance("i4", WORKER, SERVICES_UNHEALTHY);
        InstanceMetaData storedStopped = instance("i5", WORKER, STOPPED);
        InstanceMetaData deleted = instance("i6", WORKER, DECOMMISSION_FAILED);
        InstanceMetaData stoppedCompute = instance("i7", COMPUTE, DECOMMISSION_FAILED);
        InstanceMetaData healthy = instance("i8", WORKER, DECOMMISSION_FAILED);

        StatusDecision decision = underTest.decide(observation(
                List.of(changed, decommissionFailed, notReported, alreadyUnhealthy, storedStopped, deleted, stoppedCompute, healthy),
                clusterManager(Map.of("i1", Health.UNHEALTHY, "i2", Health.UNHEALTHY, "i3", Health.NOT_REPORTED_UNHEALTHY, "i4", Health.UNHEALTHY,
                        "i5", Health.UNHEALTHY, "i6", Health.UNHEALTHY, "i7", Health.UNHEALTHY, "i8", Health.HEALTHY)),
                provider(Map.of("i3", Provider.UNKNOWN, "i5", Provider.STOPPED, "i6", Provider.TERMINATED, "i7", Provider.STOPPED)), Set.of(COMPUTE)));

        assertEquals(Map.of("i2", Optional.of(HEALTH_ISSUE), "i3", Optional.empty()), decision.unchangedUnhealthyHosts());
    }

    @Test
    void unhealthyRunningHostMovesTheStackToNodeFailure() {
        InstanceMetaData worker = instance("i1", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(worker), clusterManager(Map.of("i1", Health.UNHEALTHY)), provider(Map.of()),
                Set.of(COMPUTE)));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.NODE_FAILURE, "")), decision.stackStatusChange());
        assertTrue(decision.anyInstanceRunning());
    }

    @Test
    void onlyStoppedComputeHostsUnhealthyKeepTheDetailedStatusOfAnAvailableStack() {
        storeStackStatus(DetailedStackStatus.DOWNSCALE_BY_STOP_FAILED);
        InstanceMetaData storedStopped = instance("i1", COMPUTE, STOPPED);
        InstanceMetaData stoppedOnProvider = instance("i2", COMPUTE, SERVICES_HEALTHY);
        InstanceMetaData worker = instance("i3", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(storedStopped, stoppedOnProvider, worker),
                clusterManager(Map.of("i1", Health.UNHEALTHY, "i2", Health.UNHEALTHY, "i3", Health.HEALTHY)),
                provider(Map.of("i1", Provider.STOPPED, "i2", Provider.STOPPED)), Set.of(COMPUTE)));

        assertEquals(Optional.empty(), decision.stackStatusChange());
    }

    @Test
    void unhealthyComputeHostStoredStoppedButRunningOnProviderMovesTheStackToNodeFailure() {
        InstanceMetaData compute = instance("i1", COMPUTE, STOPPED);

        StatusDecision decision = underTest.decide(observation(List.of(compute), clusterManager(Map.of("i1", Health.UNHEALTHY)),
                provider(Map.of("i1", Provider.STARTED)), Set.of(COMPUTE)));

        assertEquals(DetailedStackStatus.NODE_FAILURE, decision.stackStatusChange().orElseThrow().status());
    }

    @Test
    void unhealthyComputeHostStoredStoppedWithUnknownProviderStateStillCountsAsStopped() {
        InstanceMetaData compute = instance("i1", COMPUTE, STOPPED);
        InstanceMetaData worker = instance("i2", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(compute, worker), clusterManager(Map.of("i1", Health.UNHEALTHY, "i2", Health.HEALTHY)),
                provider(Map.of("i1", Provider.UNKNOWN)), Set.of(COMPUTE)));

        assertEquals(List.of(), decision.instanceStatusChanges());
        assertEquals(Optional.empty(), decision.stackStatusChange());
    }

    @Test
    void healthyClusterMovesAClusterManagerNotRespondingStackToAvailableWithTheSyncReason() {
        storeStackStatus(DetailedStackStatus.CLUSTER_MANAGER_NOT_RESPONDING);

        StatusDecision decision = underTest.decide(observation(List.of(instance("i1", WORKER, SERVICES_HEALTHY)),
                clusterManager(Map.of("i1", Health.HEALTHY)), provider(Map.of()), Set.of()));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.AVAILABLE, StackSyncService.SYNC_STATUS_REASON)), decision.stackStatusChange());
    }

    @Test
    void onlyStoppedComputeHostsUnhealthyMoveAClusterManagerNotRespondingStackToAvailableWithoutReason() {
        storeStackStatus(DetailedStackStatus.CLUSTER_MANAGER_NOT_RESPONDING);
        InstanceMetaData compute = instance("i1", COMPUTE, STOPPED);
        InstanceMetaData worker = instance("i2", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(compute, worker), clusterManager(Map.of("i1", Health.UNHEALTHY, "i2", Health.HEALTHY)),
                provider(Map.of("i1", Provider.STOPPED)), Set.of(COMPUTE)));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.AVAILABLE, "")), decision.stackStatusChange());
    }

    @Test
    void stoppedStackRunningAgainMovesToAvailableWithTheSyncReason() {
        storeStackStatus(DetailedStackStatus.STOPPED);

        StatusDecision decision = underTest.decide(observation(List.of(instance("i1", WORKER, STOPPED)), clusterManager(Map.of("i1", Health.HEALTHY)),
                provider(Map.of("i1", Provider.STARTED)), Set.of()));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.AVAILABLE, StackSyncService.SYNC_STATUS_REASON)), decision.stackStatusChange());
    }

    @Test
    void healthyClusterMovesANodeFailureStackToAvailableWithoutReason() {
        storeStackStatus(DetailedStackStatus.NODE_FAILURE);

        StatusDecision decision = underTest.decide(observation(List.of(instance("i1", WORKER, SERVICES_HEALTHY)),
                clusterManager(Map.of("i1", Health.HEALTHY)), provider(Map.of()), Set.of()));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.AVAILABLE, "")), decision.stackStatusChange());
    }

    @Test
    void healthyClusterKeepsTheDetailedStatusOfAnAvailableStack() {
        storeStackStatus(DetailedStackStatus.CLUSTER_UPGRADE_VALIDATION_FAILED);

        StatusDecision decision = underTest.decide(observation(List.of(instance("i1", WORKER, SERVICES_HEALTHY)),
                clusterManager(Map.of("i1", Health.HEALTHY)), provider(Map.of()), Set.of()));

        assertEquals(Optional.empty(), decision.stackStatusChange());
    }

    @Test
    void runningHostsWithoutClusterManagerKeepAnUnreachableStack() {
        storeStackStatus(DetailedStackStatus.PROVIDER_NOT_RESPONDING);
        InstanceMetaData worker = instance("i1", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(worker), Optional.empty(), provider(Map.of("i1", Provider.STARTED)), Set.of()));

        assertEquals(Optional.empty(), decision.stackStatusChange());
    }

    @Test
    void allHostsStoppedMoveTheStackToStopped() {
        InstanceMetaData master = instance("i1", WORKER, SERVICES_HEALTHY);
        InstanceMetaData worker = instance("i2", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(master, worker), clusterManager(Map.of("i1", Health.UNHEALTHY, "i2", Health.UNHEALTHY)),
                provider(Map.of("i1", Provider.STOPPED, "i2", Provider.STOPPED)), Set.of()));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.STOPPED, StackSyncService.SYNC_STATUS_REASON)), decision.stackStatusChange());
        assertFalse(decision.anyInstanceRunning());
    }

    @Test
    void allHostsTerminatedMoveTheStackToDeletedOnProviderSide() {
        InstanceMetaData master = instance("i1", WORKER, SERVICES_HEALTHY);
        InstanceMetaData worker = instance("i2", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(master, worker), Optional.empty(),
                provider(Map.of("i1", Provider.TERMINATED, "i2", Provider.TERMINATED_BY_PROVIDER)), Set.of()));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.DELETED_ON_PROVIDER_SIDE, StackSyncService.SYNC_STATUS_REASON)),
                decision.stackStatusChange());
    }

    @Test
    void hostsFailedOnProviderDoNotMoveTheStackToDeletedOnProviderSide() {
        InstanceMetaData master = instance("i1", WORKER, SERVICES_HEALTHY);
        InstanceMetaData worker = instance("i2", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(master, worker), Optional.empty(),
                provider(Map.of("i1", Provider.FAILED, "i2", Provider.FAILED)), Set.of()));

        assertEquals(2, decision.instanceStatusChanges().size());
        assertEquals(Optional.empty(), decision.stackStatusChange());
    }

    @Test
    void unknownProviderStatesMoveTheStackToProviderNotResponding() {
        InstanceMetaData worker = instance("i1", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(worker), Optional.empty(),
                new ProviderObservation(List.of(providerStatus("i1", com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.UNKNOWN)),
                        InstanceSyncState.DELETED_ON_PROVIDER_SIDE, true), Set.of()));

        assertEquals(Optional.of(new StackStatusChange(DetailedStackStatus.PROVIDER_NOT_RESPONDING, StackSyncService.PROVIDER_NOT_RESPONDING)),
                decision.stackStatusChange());
    }

    @Test
    void providerNotRespondingForLongerThanTheStaleWindowMovesTheStackToInvalidCredential() {
        stack.setStackStatus(new StackStatus(stack, DetailedStackStatus.PROVIDER_NOT_RESPONDING.getStatus(), "", DetailedStackStatus.PROVIDER_NOT_RESPONDING,
                Instant.now().minus(Duration.ofDays(31)).toEpochMilli()));
        InstanceMetaData worker = instance("i1", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(worker), Optional.empty(),
                new ProviderObservation(List.of(providerStatus("i1", com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.UNKNOWN)),
                        InstanceSyncState.DELETED_ON_PROVIDER_SIDE, true), Set.of()));

        assertEquals(DetailedStackStatus.INVALID_CREDENTIAL, decision.stackStatusChange().orElseThrow().status());
    }

    @Test
    void unknownProviderStatesAfterAProviderFailureFallBackToTheClusterManagerStatus() {
        InstanceMetaData worker = instance("i1", WORKER, SERVICES_HEALTHY);

        StatusDecision decision = underTest.decide(observation(List.of(worker), clusterManager(Map.of("i1", Health.UNHEALTHY)),
                new ProviderObservation(List.of(), InstanceSyncState.UNKNOWN, false), Set.of()));

        assertEquals(DetailedStackStatus.NODE_FAILURE, decision.stackStatusChange().orElseThrow().status());
        assertFalse(decision.anyInstanceRunning());
    }

    private StackObservation observation(List<InstanceMetadataView> instances, Optional<ClusterManagerObservation> clusterManager,
            ProviderObservation provider, Set<String> computeGroups) {
        return new StackObservation(stack, instances, clusterManager, provider, computeGroups);
    }

    private Optional<ClusterManagerObservation> clusterManager(Map<String, Health> healthByHost) {
        Map<String, Optional<String>> unhealthyHosts = new HashMap<>();
        Set<String> healthyHosts = new HashSet<>();
        healthByHost.forEach((host, health) -> {
            switch (health) {
                case HEALTHY -> healthyHosts.add(host);
                case UNHEALTHY -> unhealthyHosts.put(host, Optional.of(HEALTH_ISSUE));
                case NOT_REPORTED_UNHEALTHY -> unhealthyHosts.put(host, Optional.empty());
                default -> {
                }
            }
        });
        return Optional.of(new ClusterManagerObservation(new ExtendedHostStatuses(Map.of()), unhealthyHosts, healthyHosts));
    }

    private ProviderObservation provider(Map<String, Provider> providerStatesByInstanceId) {
        List<CloudVmInstanceStatus> instanceStatuses = providerStatesByInstanceId.entrySet().stream()
                .filter(entry -> entry.getValue() != Provider.MISSING)
                .map(entry -> providerStatus(entry.getKey(), com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.valueOf(entry.getValue().name())))
                .toList();
        return new ProviderObservation(instanceStatuses, InstanceSyncState.RUNNING, false);
    }

    private CloudVmInstanceStatus providerStatus(String instanceId, com.sequenceiq.cloudbreak.cloud.model.InstanceStatus instanceStatus) {
        return new CloudVmInstanceStatus(new CloudInstance(instanceId, null, null, "subnet-1", "az1"), instanceStatus);
    }

    private void storeStackStatus(DetailedStackStatus detailedStackStatus) {
        stack.setStackStatus(new StackStatus(stack, detailedStackStatus.getStatus(), "", detailedStackStatus));
    }

    private InstanceMetaData instance(String instanceId, String groupName, InstanceStatus instanceStatus) {
        InstanceGroup instanceGroup = new InstanceGroup();
        instanceGroup.setGroupName(groupName);
        InstanceMetaData instance = new InstanceMetaData();
        instance.setInstanceId(instanceId);
        instance.setDiscoveryFQDN(instanceId == null ? "host-without-id" : instanceId);
        instance.setInstanceGroup(instanceGroup);
        instance.setInstanceStatus(instanceStatus);
        instance.setInstanceMetadataType(InstanceMetadataType.CORE);
        return instance;
    }

    private enum Provider {
        STARTED,
        STOPPED,
        TERMINATED,
        TERMINATED_BY_PROVIDER,
        FAILED,
        UNKNOWN,
        MISSING
    }

    private enum Health {
        HEALTHY,
        UNHEALTHY,
        NOT_REPORTED_UNHEALTHY,
        NOT_REPORTED
    }
}
