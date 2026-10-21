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

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.service.stack.flow.StackSyncService;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.cloudbreak.view.StackView;

@Component
public class StackStatusDecider {

    public static final EnumSet<Status> STATES_FROM_AVAILABLE_ALLOWED = EnumSet.of(
            Status.AMBIGUOUS,
            Status.NODE_FAILURE,
            Status.STOPPED,
            Status.START_FAILED,
            Status.STOP_FAILED,
            Status.UPDATE_FAILED,
            Status.ENABLE_SECURITY_FAILED,
            Status.DATAHUB_DISK_UPDATE_VALIDATION_FAILED,
            Status.DATAHUB_DISK_UPDATE_FAILED);

    private static final Logger LOGGER = LoggerFactory.getLogger(StackStatusDecider.class);

    private static final Set<InstanceStatus> STATES_TO_UNHEALTHY_ALLOWED = EnumSet.of(SERVICES_HEALTHY, SERVICES_RUNNING);

    private static final Set<InstanceStatus> STATES_TO_HEALTHY_ALLOWED = EnumSet.of(SERVICES_UNHEALTHY, SERVICES_RUNNING, DECOMMISSION_FAILED, FAILED);

    private static final Set<InstanceStatus> NOT_AVAILABLE_STATES = EnumSet.of(TERMINATED, DELETED_ON_PROVIDER_SIDE, DELETED_BY_PROVIDER, ZOMBIE);

    private static final Set<InstanceStatus> STATES_NOT_LISTED_AS_FAILED = EnumSet.of(SERVICES_UNHEALTHY, STOPPED);

    @Value("${cb.statuschecker.stale.after.days:30}")
    private int staleAfterDays;

    @Inject
    private CloudbreakMessagesService messagesService;

    public StatusDecision decide(StackObservation observation) {
        Map<InstanceSyncState, Integer> instanceStateCounts = countInstanceStates(observation);
        List<InstanceStatusChange> instanceStatusChanges = decideInstanceStatuses(observation);
        Optional<DetailedStackStatus> clusterManagerStatus = getStatusByClusterHealth(observation);
        Optional<StackStatusChange> stackStatusChange = decideStackStatus(observation, instanceStateCounts, instanceStatusChanges, clusterManagerStatus);
        StatusDecision decision = new StatusDecision(instanceStatusChanges, stackStatusChange, isAnyInstanceRunning(instanceStateCounts),
                getUnchangedUnhealthyHosts(observation, instanceStatusChanges));
        logDecision(observation, instanceStateCounts, clusterManagerStatus, decision);
        return decision;
    }

    private Map<InstanceSyncState, Integer> countInstanceStates(StackObservation observation) {
        Map<InstanceSyncState, Integer> instanceStateCounts = new EnumMap<>(InstanceSyncState.class);
        for (InstanceSyncState instanceSyncState : InstanceSyncState.values()) {
            instanceStateCounts.put(instanceSyncState, 0);
        }
        for (InstanceMetadataView instance : observation.instances()) {
            countInstanceState(instanceStateCounts, instance, observation.provider().getSyncState(instance));
        }
        return instanceStateCounts;
    }

    private boolean isAnyInstanceRunning(Map<InstanceSyncState, Integer> instanceStateCounts) {
        return instanceStateCounts.get(InstanceSyncState.RUNNING) > 0;
    }

    private List<InstanceStatusChange> decideInstanceStatuses(StackObservation observation) {
        return observation.instances().stream()
                .map(instance -> decideInstanceStatus(observation, instance, observation.provider().getSyncState(instance)))
                .flatMap(Optional::stream)
                .toList();
    }

    private Map<String, Optional<String>> getUnchangedUnhealthyHosts(StackObservation observation, List<InstanceStatusChange> instanceStatusChanges) {
        Set<String> hostsMarkedUnhealthy = instanceStatusChanges.stream()
                .filter(instanceStatusChange -> instanceStatusChange.report() == HostReport.UNHEALTHY)
                .map(instanceStatusChange -> instanceStatusChange.instance().getDiscoveryFQDN())
                .collect(Collectors.toSet());
        Map<String, Optional<String>> unchangedUnhealthyHosts = new LinkedHashMap<>();
        observation.instances().stream()
                .filter(instance -> isUnhealthy(observation, instance) && !hostsMarkedUnhealthy.contains(instance.getDiscoveryFQDN()))
                .filter(instance -> !STATES_NOT_LISTED_AS_FAILED.contains(instance.getInstanceStatus()))
                .filter(instance -> !isDeletedOnProvider(observation, instance))
                .filter(instance -> !isStoppedComputeInstance(observation, instance))
                .forEach(instance -> unchangedUnhealthyHosts.put(instance.getDiscoveryFQDN(), getHealthIssue(observation, instance)));
        return unchangedUnhealthyHosts;
    }

    private boolean isDeletedOnProvider(StackObservation observation, InstanceMetadataView instance) {
        return observation.provider().isDeleted(observation.provider().getSyncState(instance));
    }

    private void countInstanceState(Map<InstanceSyncState, Integer> instanceStateCounts, InstanceMetadataView instance, InstanceSyncState providerState) {
        if (instance.getInstanceId() != null) {
            instanceStateCounts.merge(providerState, 1, Integer::sum);
        } else if (isWithoutInstanceIdAndHost(instance)) {
            instanceStateCounts.merge(InstanceSyncState.DELETED, 1, Integer::sum);
        }
    }

    private boolean isWithoutInstanceIdAndHost(InstanceMetadataView instance) {
        return instance.getInstanceId() == null && instance.getDiscoveryFQDN() == null;
    }

    private Optional<InstanceStatusChange> decideInstanceStatus(StackObservation observation, InstanceMetadataView instance,
            InstanceSyncState providerState) {
        if (observation.provider().isDeleted(providerState)) {
            return decideDeletedInstanceStatus(instance, providerState);
        } else if (providerState == InstanceSyncState.STOPPED) {
            return decideStoppedInstanceStatus(observation, instance);
        } else if (isPrimaryGatewayRunningWithoutClusterManager(observation, instance, providerState)) {
            return decidePrimaryGatewayStatusWithoutClusterManager(instance);
        } else if (isRunningAgain(instance, providerState)) {
            return decideStatusOfInstanceRunningAgain(observation, instance);
        }
        return decideInstanceStatusByClusterHealth(observation, instance);
    }

    private boolean isPrimaryGatewayRunningWithoutClusterManager(StackObservation observation, InstanceMetadataView instance,
            InstanceSyncState providerState) {
        return providerState == InstanceSyncState.RUNNING && observation.clusterManager().isEmpty() && instance.isPrimaryGateway();
    }

    private boolean isRunningAgain(InstanceMetadataView instance, InstanceSyncState providerState) {
        return providerState == InstanceSyncState.RUNNING && !instance.isRunning();
    }

    private Optional<InstanceStatusChange> decidePrimaryGatewayStatusWithoutClusterManager(InstanceMetadataView instance) {
        return isMarkedClusterManagerNotResponding(instance)
                ? Optional.empty()
                : Optional.of(new InstanceStatusChange(instance, SERVICES_UNHEALTHY, StackSyncService.CM_SERVER_NOT_RESPONDING, HostReport.NONE));
    }

    private boolean isMarkedClusterManagerNotResponding(InstanceMetadataView instance) {
        return instance.getInstanceStatus() == SERVICES_UNHEALTHY && StackSyncService.CM_SERVER_NOT_RESPONDING.equals(instance.getStatusReason());
    }

    private Optional<InstanceStatusChange> decideStatusOfInstanceRunningAgain(StackObservation observation, InstanceMetadataView instance) {
        if (instance.isZombie()) {
            return Optional.empty();
        } else if (isUnhealthy(observation, instance)) {
            return Optional.of(getUnhealthyStatusChange(observation, instance));
        }
        return Optional.of(new InstanceStatusChange(instance, SERVICES_HEALTHY, StackSyncService.SERVICES_HEALTHY_REASON,
                isRecovered(observation, instance) ? HostReport.RECOVERED : HostReport.NONE));
    }

    private Optional<InstanceStatusChange> decideStoppedInstanceStatus(StackObservation observation, InstanceMetadataView instance) {
        if (instance.isStopped()) {
            return Optional.empty();
        }
        boolean reportUnhealthy = isUnhealthyChangeAllowed(observation, instance) && !isComputeInstance(observation, instance);
        return Optional.of(reportUnhealthy
                ? new InstanceStatusChange(instance, STOPPED, null, HostReport.UNHEALTHY, getHealthIssue(observation, instance))
                : new InstanceStatusChange(instance, STOPPED, null, HostReport.NONE));
    }

    private Optional<InstanceStatusChange> decideInstanceStatusByClusterHealth(StackObservation observation, InstanceMetadataView instance) {
        if (isUnhealthyChangeAllowed(observation, instance)) {
            return Optional.of(getUnhealthyStatusChange(observation, instance));
        } else if (isRecovered(observation, instance)) {
            return Optional.of(new InstanceStatusChange(instance, SERVICES_HEALTHY, "", HostReport.RECOVERED));
        }
        return Optional.empty();
    }

    private InstanceStatusChange getUnhealthyStatusChange(StackObservation observation, InstanceMetadataView instance) {
        Optional<String> healthIssue = getHealthIssue(observation, instance);
        return new InstanceStatusChange(instance, SERVICES_UNHEALTHY, healthIssue.orElseGet(() -> getHostHealthIssueMessage(instance.getDiscoveryFQDN())),
                HostReport.UNHEALTHY, healthIssue);
    }

    private boolean isUnhealthy(StackObservation observation, InstanceMetadataView instance) {
        return observation.clusterManager().map(clusterManager -> clusterManager.isUnhealthy(instance.getDiscoveryFQDN())).orElse(false);
    }

    private boolean isUnhealthyChangeAllowed(StackObservation observation, InstanceMetadataView instance) {
        return isUnhealthy(observation, instance) && STATES_TO_UNHEALTHY_ALLOWED.contains(instance.getInstanceStatus());
    }

    private boolean isHealthy(StackObservation observation, InstanceMetadataView instance) {
        return observation.clusterManager().map(clusterManager -> clusterManager.isHealthy(instance.getDiscoveryFQDN())).orElse(false);
    }

    private boolean isRecovered(StackObservation observation, InstanceMetadataView instance) {
        return isHealthy(observation, instance) && STATES_TO_HEALTHY_ALLOWED.contains(instance.getInstanceStatus());
    }

    private Optional<String> getHealthIssue(StackObservation observation, InstanceMetadataView instance) {
        return observation.clusterManager().flatMap(clusterManager -> clusterManager.unhealthyHosts().get(instance.getDiscoveryFQDN()));
    }

    private Optional<InstanceStatusChange> decideDeletedInstanceStatus(InstanceMetadataView instance, InstanceSyncState providerState) {
        if (isWithoutInstanceIdAndHost(instance)) {
            return Optional.of(new InstanceStatusChange(instance, TERMINATED, null, HostReport.NONE));
        } else if (instance.getInstanceId() == null) {
            return Optional.empty();
        } else if (providerState == InstanceSyncState.DELETED_BY_PROVIDER) {
            return decideDeletedStatusUnlessAlreadySet(instance, DELETED_BY_PROVIDER, HostReport.DELETED_BY_PROVIDER);
        }
        return decideDeletedStatusUnlessAlreadySet(instance, DELETED_ON_PROVIDER_SIDE, HostReport.DELETED_ON_PROVIDER_SIDE);
    }

    private Optional<InstanceStatusChange> decideDeletedStatusUnlessAlreadySet(InstanceMetadataView instance, InstanceStatus deletedStatus,
            HostReport report) {
        return instance.getInstanceStatus() == deletedStatus
                ? Optional.empty()
                : Optional.of(new InstanceStatusChange(instance, deletedStatus, null, report));
    }

    private String getHostHealthIssueMessage(String host) {
        return messagesService.getMessage(ResourceEvent.CLUSTER_FAILED_NODES_REPORTED_HOST_EVENT.getMessage(), List.of(host));
    }

    private Optional<DetailedStackStatus> getStatusByClusterHealth(StackObservation observation) {
        return observation.clusterManager().map(clusterManager -> isOnlyStoppedComputeHostsUnhealthy(observation, clusterManager)
                ? DetailedStackStatus.AVAILABLE
                : DetailedStackStatus.NODE_FAILURE);
    }

    private boolean isOnlyStoppedComputeHostsUnhealthy(StackObservation observation, ClusterManagerObservation clusterManager) {
        return observation.instances().stream()
                .filter(instance -> clusterManager.isUnhealthy(instance.getDiscoveryFQDN()))
                .allMatch(instance -> isStoppedComputeInstance(observation, instance));
    }

    private boolean isStoppedComputeInstance(StackObservation observation, InstanceMetadataView instance) {
        return isComputeInstance(observation, instance) && isStoppedOrNotStartedAgain(instance, observation.provider().getSyncState(instance));
    }

    private boolean isComputeInstance(StackObservation observation, InstanceMetadataView instance) {
        return observation.computeGroups().contains(instance.getInstanceGroupName());
    }

    private boolean isStoppedOrNotStartedAgain(InstanceMetadataView instance, InstanceSyncState providerState) {
        return providerState == InstanceSyncState.STOPPED || (instance.isStopped() && providerState != InstanceSyncState.RUNNING);
    }

    private Optional<StackStatusChange> decideStackStatus(StackObservation observation, Map<InstanceSyncState, Integer> instanceStateCounts,
            List<InstanceStatusChange> instanceStatusChanges, Optional<DetailedStackStatus> clusterManagerStatus) {
        Optional<StackStatusChange> clusterManagerStatusChange = clusterManagerStatus.map(status -> new StackStatusChange(status,
                getStatusReasonByClusterHealth(observation, status)));
        Optional<StackStatusChange> stackStatusChange = isAnyInstanceRunning(instanceStateCounts) && clusterManagerStatusChange.isPresent()
                ? clusterManagerStatusChange
                : decideStatusByInstanceStates(observation, instanceStateCounts, instanceStatusChanges).or(() -> clusterManagerStatusChange);
        return stackStatusChange.filter(statusChange -> isStatusChanged(observation.stack(), statusChange));
    }

    private String getStatusReasonByClusterHealth(StackObservation observation, DetailedStackStatus status) {
        StackView stack = observation.stack();
        boolean anyUnhealthyHost = observation.clusterManager().map(ClusterManagerObservation::hasUnhealthyHosts).orElse(false);
        boolean syncedFromAnotherStatus = stack.isStopped() || !STATES_FROM_AVAILABLE_ALLOWED.contains(stack.getStatus());
        return status == DetailedStackStatus.AVAILABLE && !anyUnhealthyHost && syncedFromAnotherStatus
                ? StackSyncService.SYNC_STATUS_REASON
                : "";
    }

    private Optional<StackStatusChange> decideStatusByInstanceStates(StackObservation observation, Map<InstanceSyncState, Integer> instanceStateCounts,
            List<InstanceStatusChange> instanceStatusChanges) {
        if (isAnyInstanceRunning(instanceStateCounts)) {
            return observation.stack().getStatus() == Status.UNREACHABLE
                    ? Optional.empty()
                    : Optional.of(new StackStatusChange(DetailedStackStatus.CLUSTER_MANAGER_NOT_RESPONDING, StackSyncService.CM_SERVER_NOT_RESPONDING));
        }
        return decideStatusWithoutRunningInstance(observation, instanceStateCounts,
                countAvailableInstancesAfterTheChanges(observation.instances(), instanceStatusChanges));
    }

    private Optional<StackStatusChange> decideStatusWithoutRunningInstance(StackObservation observation, Map<InstanceSyncState, Integer> instanceStateCounts,
            long availableInstances) {
        StackView stack = observation.stack();
        if (isAllStopped(instanceStateCounts, availableInstances) && stack.getStatus() != Status.STOPPED) {
            return Optional.of(new StackStatusChange(DetailedStackStatus.STOPPED, StackSyncService.SYNC_STATUS_REASON));
        } else if (isAllDeletedOnProvider(instanceStateCounts, availableInstances) && stack.getStatus() != Status.DELETE_FAILED) {
            return Optional.of(new StackStatusChange(DetailedStackStatus.DELETED_ON_PROVIDER_SIDE, StackSyncService.SYNC_STATUS_REASON));
        } else if (isProviderNotResponding(observation)) {
            return Optional.of(new StackStatusChange(DetailedStackStatus.PROVIDER_NOT_RESPONDING, StackSyncService.PROVIDER_NOT_RESPONDING));
        } else if (isStale(stack)) {
            return Optional.of(new StackStatusChange(DetailedStackStatus.INVALID_CREDENTIAL,
                    String.format(StackSyncService.INVALID_CREDENTIAL_REASON, staleAfterDays)));
        }
        return Optional.empty();
    }

    private boolean isAllStopped(Map<InstanceSyncState, Integer> instanceStateCounts, long availableInstances) {
        return availableInstances > 0 && instanceStateCounts.get(InstanceSyncState.STOPPED) == availableInstances;
    }

    private boolean isAllDeletedOnProvider(Map<InstanceSyncState, Integer> instanceStateCounts, long availableInstances) {
        return availableInstances == 0
                && instanceStateCounts.get(InstanceSyncState.DELETED_ON_PROVIDER_SIDE) + instanceStateCounts.get(InstanceSyncState.DELETED_BY_PROVIDER) > 0;
    }

    private boolean isProviderNotResponding(StackObservation observation) {
        return observation.provider().isUnreachable() && canBeMarkedProviderNotResponding(observation.stack());
    }

    private boolean canBeMarkedProviderNotResponding(StackView stack) {
        return stack.getStatus() != Status.UNREACHABLE || stack.getDetailedStatus() == DetailedStackStatus.CLUSTER_MANAGER_NOT_RESPONDING;
    }

    private long countAvailableInstancesAfterTheChanges(List<InstanceMetadataView> instances, List<InstanceStatusChange> instanceStatusChanges) {
        Map<InstanceMetadataView, InstanceStatus> changedStatuses = new IdentityHashMap<>();
        instanceStatusChanges.forEach(change -> changedStatuses.put(change.instance(), change.status()));
        return instances.stream()
                .map(instance -> changedStatuses.getOrDefault(instance, instance.getInstanceStatus()))
                .filter(instanceStatus -> !NOT_AVAILABLE_STATES.contains(instanceStatus))
                .count();
    }

    private boolean isStale(StackView stack) {
        StackStatus stackStatus = stack.getStackStatus();
        return stackStatus.getDetailedStackStatus() == DetailedStackStatus.PROVIDER_NOT_RESPONDING
                && stackStatus.getCreated() != null
                && System.currentTimeMillis() - stackStatus.getCreated() > TimeUnit.DAYS.toMillis(staleAfterDays);
    }

    private boolean isStatusChanged(StackView stack, StackStatusChange statusChange) {
        return statusChange.status() == DetailedStackStatus.AVAILABLE
                ? !stack.isAvailable()
                : statusChange.status() != stack.getDetailedStatus();
    }

    private void logDecision(StackObservation observation, Map<InstanceSyncState, Integer> instanceStateCounts,
            Optional<DetailedStackStatus> clusterManagerStatus, StatusDecision decision) {
        List<String> instanceChanges = decision.instanceStatusChanges().stream()
                .map(this::describeInstanceStatusChange)
                .toList();
        Object[] arguments = {observation.stack().getDetailedStatus(), clusterManagerStatus.orElse(null), getSeenProviderStates(instanceStateCounts),
                observation.provider().isUnreachable(), describeStackStatusChange(decision), instanceChanges};
        String message = "Stack status decision: current status: {}, cluster manager status: {}, provider states: {}, provider unreachable: {}, "
                + "status change: {}, instance changes: {}";
        if (decision.hasChanges()) {
            LOGGER.info(message, arguments);
        } else {
            LOGGER.debug(message, arguments);
        }
    }

    private Map<InstanceSyncState, Integer> getSeenProviderStates(Map<InstanceSyncState, Integer> instanceStateCounts) {
        Map<InstanceSyncState, Integer> seenProviderStates = new EnumMap<>(InstanceSyncState.class);
        instanceStateCounts.forEach((instanceSyncState, count) -> {
            if (count > 0) {
                seenProviderStates.put(instanceSyncState, count);
            }
        });
        return seenProviderStates;
    }

    private String describeStackStatusChange(StatusDecision decision) {
        return decision.stackStatusChange()
                .map(statusChange -> String.format("%s, reason: \"%s\"", statusChange.status(), statusChange.reason()))
                .orElse("none");
    }

    private String describeInstanceStatusChange(InstanceStatusChange change) {
        String description = String.format("%s: %s -> %s", change.instance().getInstanceId(), change.instance().getInstanceStatus(), change.status());
        return change.report() == HostReport.NONE ? description : String.format("%s, report %s", description, change.report());
    }
}
