package com.sequenceiq.cloudbreak.job.statuscheck;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.job.HostHealthService;
import com.sequenceiq.cloudbreak.job.ProviderInstanceStatusService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterApiConnectors;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.flow.InstanceSyncState;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@Service
public class StackObserver {

    private static final Logger LOGGER = LoggerFactory.getLogger(StackObserver.class);

    @Inject
    private HostHealthService hostHealthService;

    @Inject
    private ProviderInstanceStatusService providerInstanceStatusService;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    @Inject
    private ClusterApiConnectors clusterApiConnectors;

    public StackObservation observe(StackDto stack) {
        List<InstanceMetadataView> instances = instanceMetaDataService.getAllNotTerminatedInstanceMetadataViewsByStackId(stack.getId());
        ClusterApi connector = clusterApiConnectors.getConnector(stack);
        return hostHealthService.isClusterManagerExpectedToRun(stack.getStack())
                ? observeClusterManagerThenProvider(stack, connector, instances)
                : observeProviderThenClusterManager(stack, connector, instances);
    }

    private StackObservation observeClusterManagerThenProvider(StackDto stack, ClusterApi connector, List<InstanceMetadataView> instances) {
        Optional<ClusterManagerObservation> clusterManager = observeClusterManager(stack, connector, instances);
        ProviderObservation provider = clusterManager.isPresent()
                ? observeProviderForUnhealthyHosts(stack, instances, clusterManager.get())
                : observeProviderForAllInstances(stack, instances);
        return createObservation(stack, instances, clusterManager, provider);
    }

    private StackObservation observeProviderThenClusterManager(StackDto stack, ClusterApi connector, List<InstanceMetadataView> instances) {
        ProviderObservation provider = observeProviderForAllInstances(stack, instances);
        Optional<ClusterManagerObservation> clusterManager = isStoppedStackRunningOnTheProvider(stack, provider)
                ? observeClusterManager(stack, connector, instances)
                : Optional.empty();
        return createObservation(stack, instances, clusterManager, provider);
    }

    private boolean isStoppedStackRunningOnTheProvider(StackDto stack, ProviderObservation provider) {
        return stack.getStack().isStopped() && provider.isAnyInstanceRunning();
    }

    private StackObservation createObservation(StackDto stack, List<InstanceMetadataView> instances, Optional<ClusterManagerObservation> clusterManager,
            ProviderObservation provider) {
        return new StackObservation(stack.getStack(), instances, clusterManager, provider, getComputeHostGroups(stack, clusterManager));
    }

    private Optional<ClusterManagerObservation> observeClusterManager(StackDto stack, ClusterApi connector, List<InstanceMetadataView> instances) {
        try {
            if (hostHealthService.isClusterManagerResponding(connector)) {
                return Optional.of(collectClusterHealth(stack, connector, instances));
            }
            LOGGER.debug("Cloudera Manager is not running, syncing with the cloud provider only");
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to query the cluster health from Cloudera Manager, syncing with the cloud provider only", e);
        }
        return Optional.empty();
    }

    private ClusterManagerObservation collectClusterHealth(StackDto stack, ClusterApi connector, List<InstanceMetadataView> instances) {
        ExtendedHostStatuses extendedHostStatuses = hostHealthService.getExtendedHostStatuses(stack, connector);
        Set<String> hostsWithSaltFailure = hostHealthService.getHostsWithSaltFailure(stack);
        Map<InstanceMetadataView, Optional<String>> failedInstances =
                hostHealthService.getFailedInstancesInstanceMetadata(stack, extendedHostStatuses, instances);
        hostHealthService.updateFailedInstancesWithSaltCheckResult(hostsWithSaltFailure, failedInstances, instances);
        return new ClusterManagerObservation(extendedHostStatuses, getUnhealthyHosts(failedInstances),
                hostHealthService.getHealthyHostNames(extendedHostStatuses, hostsWithSaltFailure));
    }

    private Map<String, Optional<String>> getUnhealthyHosts(Map<InstanceMetadataView, Optional<String>> failedInstances) {
        return failedInstances.entrySet().stream()
                .filter(entry -> entry.getKey().getDiscoveryFQDN() != null)
                .collect(Collectors.toMap(entry -> entry.getKey().getDiscoveryFQDN(), Map.Entry::getValue, (first, second) -> first));
    }

    private ProviderObservation observeProviderForUnhealthyHosts(StackDto stack, List<InstanceMetadataView> instances,
            ClusterManagerObservation clusterManager) {
        List<InstanceMetadataView> unhealthyInstances = instances.stream()
                .filter(instance -> clusterManager.isUnhealthy(instance.getDiscoveryFQDN()))
                .toList();
        try {
            return observeProvider(stack, unhealthyInstances, InstanceSyncState.RUNNING);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to query the cloud provider statuses of the unhealthy hosts, syncing with the Cloudera Manager health only", e);
            return new ProviderObservation(List.of(), InstanceSyncState.UNKNOWN, false);
        }
    }

    private ProviderObservation observeProviderForAllInstances(StackDto stack, List<InstanceMetadataView> instances) {
        return observeProvider(stack, instances, InstanceSyncState.DELETED_ON_PROVIDER_SIDE);
    }

    private ProviderObservation observeProvider(StackDto stack, Collection<InstanceMetadataView> instances, InstanceSyncState defaultState) {
        List<CloudVmInstanceStatus> instanceStatuses = providerInstanceStatusService.queryInstanceStatuses(stack, instances);
        return new ProviderObservation(instanceStatuses, defaultState, providerInstanceStatusService.isProviderUnreachable(instanceStatuses));
    }

    private Set<String> getComputeHostGroups(StackDto stack, Optional<ClusterManagerObservation> clusterManager) {
        return clusterManager.map(ClusterManagerObservation::hasUnhealthyHosts).orElse(false)
                ? hostHealthService.getComputeHostGroups(stack.getBlueprint())
                : Set.of();
    }
}
