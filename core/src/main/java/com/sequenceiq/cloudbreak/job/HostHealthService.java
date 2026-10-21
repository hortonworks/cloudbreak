package com.sequenceiq.cloudbreak.job;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.DECOMMISSION_FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.SERVICES_RUNNING;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.SERVICES_UNHEALTHY;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus.STOPPED;
import static com.sequenceiq.cloudbreak.cloud.model.HostName.hostName;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_FAILED_NODES_SALT_FAILURE_EVENT;
import static java.util.stream.Collectors.toSet;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.google.common.collect.Sets;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.HostName;
import com.sequenceiq.cloudbreak.cluster.api.ClusterApi;
import com.sequenceiq.cloudbreak.cluster.status.ExtendedHostStatuses;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessor;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessorFactory;
import com.sequenceiq.cloudbreak.common.type.HealthCheckType;
import com.sequenceiq.cloudbreak.common.type.Versioned;
import com.sequenceiq.cloudbreak.domain.Blueprint;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.message.CloudbreakMessagesService;
import com.sequenceiq.cloudbreak.orchestrator.model.GatewayConfig;
import com.sequenceiq.cloudbreak.orchestrator.salt.SaltSyncService;
import com.sequenceiq.cloudbreak.service.GatewayConfigService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.stack.RuntimeVersionService;
import com.sequenceiq.cloudbreak.service.stack.ServiceStatusCheckerLogLocationDecorator;
import com.sequenceiq.cloudbreak.util.Benchmark;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;
import com.sequenceiq.cloudbreak.view.StackView;

@Service
public class HostHealthService {

    private static final EnumSet<InstanceStatus> STATES_FROM_HEALTHY_ALLOWED = EnumSet.of(
            SERVICES_UNHEALTHY,
            SERVICES_RUNNING,
            DECOMMISSION_FAILED,
            FAILED);

    private static final Logger LOGGER = LoggerFactory.getLogger(HostHealthService.class);

    @Inject
    private ClusterService clusterService;

    @Inject
    private RuntimeVersionService runtimeVersionService;

    @Inject
    private CmTemplateProcessorFactory cmTemplateProcessorFactory;

    @Inject
    private ServiceStatusCheckerLogLocationDecorator serviceStatusCheckerLogLocationDecorator;

    @Inject
    private StackStatusCheckerConfig config;

    @Inject
    private SaltSyncService saltSyncService;

    @Inject
    private GatewayConfigService gatewayConfigService;

    @Inject
    private CloudbreakMessagesService messagesService;

    public boolean isClusterManagerExpectedToRun(StackView stack) {
        return !stack.isStopped() && !stack.isStackInDeletionOrFailedPhase();
    }

    public boolean isClusterManagerResponding(ClusterApi connector) {
        return Benchmark.measureAndWarnIfLong(() -> connector.clusterStatusService().isClusterManagerRunningQuickCheck(),
                LOGGER,
                "Checking Cloudera Manager is running");
    }

    public ExtendedHostStatuses getExtendedHostStatuses(StackDto stack, ClusterApi connector) {
        return Benchmark.measureAndWarnIfLong(() -> connector.clusterStatusService()
                        .getExtendedHostStatuses(runtimeVersionService.getRuntimeVersion(stack.getCluster().getId())),
                LOGGER,
                "Getting extended host statuses");
    }

    public Set<String> getHostsWithSaltFailure(StackDto stackDto) {
        try {
            if (config.isSaltCheckEnabled() && !Set.of(Status.STOPPED, Status.DELETED_ON_PROVIDER_SIDE).contains(stackDto.getStatus())) {
                Optional<GatewayConfig> gatewayConfig = gatewayConfigService.getPrimaryGatewayConfigIfPresent(stackDto);
                if (gatewayConfig.isPresent()) {
                    Optional<Set<String>> failedMinions = saltSyncService.checkSaltMinions(gatewayConfig.get());
                    return failedMinions.map(failedMinionFqdns -> getFilteredFailedMinions(stackDto, failedMinionFqdns)).orElse(Set.of());
                } else {
                    LOGGER.warn("Gateway instance cannot be found, skipping salt check.");
                }
            }
        } catch (Exception e) {
            LOGGER.warn("Failed to check salt status for instances, skipping. Reason: ", e);
        }
        return Set.of();
    }

    public Map<InstanceMetadataView, Optional<String>> getFailedInstancesInstanceMetadata(StackDto stack, ExtendedHostStatuses hostStatuses,
            Collection<InstanceMetadataView> runningInstances) {
        Map<String, Optional<String>> failedHosts = hostStatuses.getHostsHealth().entrySet().stream()
                .filter(e -> !hostStatuses.isHostHealthy(e.getKey()))
                .collect(Collectors.toMap(e -> e.getKey().value(), e -> Optional.ofNullable(hostStatuses.statusReasonForHost(e.getKey()))));
        Set<String> noReportHosts = runningInstances.stream()
                .filter(instanceMetaData -> instanceMetaData.getDiscoveryFQDN() != null)
                .filter(instanceMetaData -> !instanceMetaData.isZombie())
                .map(InstanceMetadataView::getDiscoveryFQDN)
                .filter(discoveryFQDN -> hostStatuses.getHostsHealth().get(hostName(discoveryFQDN)) == null)
                .collect(toSet());
        return serviceStatusCheckerLogLocationDecorator.decorate(runningInstances.stream()
                .filter(i -> failedHosts.containsKey(i.getDiscoveryFQDN()) || noReportHosts.contains(i.getDiscoveryFQDN()))
                .collect(Collectors.toMap(imd -> imd, imd -> getReasonForFailedInstance(failedHosts, imd))), hostStatuses, stack);
    }

    public void updateFailedInstancesWithSaltCheckResult(Set<String> hostsWithSaltFailure,
            Map<InstanceMetadataView, Optional<String>> failedInstancesInstanceMetadata,
            List<InstanceMetadataView> runningInstances) {
        String saltFailureMessage = messagesService.getMessage(CLUSTER_FAILED_NODES_SALT_FAILURE_EVENT.getMessage());
        hostsWithSaltFailure.forEach(hostWithSaltFailure -> {
            Optional<InstanceMetadataView> instanceMetadataView;
            Optional<String> reasonWithSaltMessage = Optional.of(saltFailureMessage);
            Optional<Map.Entry<InstanceMetadataView, Optional<String>>> entryForHost = failedInstancesInstanceMetadata.entrySet().stream()
                    .filter(entry -> StringUtils.equals(entry.getKey().getDiscoveryFQDN(), hostWithSaltFailure))
                    .findFirst();
            if (entryForHost.isPresent()) {
                Optional<String> reason = entryForHost.get().getValue();
                instanceMetadataView = Optional.ofNullable(entryForHost.get().getKey());
                if (reason.isPresent()) {
                    reasonWithSaltMessage = Optional.of(String.format("%s %s", reason.get(), saltFailureMessage));
                }
            } else {
                instanceMetadataView = runningInstances.stream()
                        .filter(imd -> StringUtils.equals(imd.getDiscoveryFQDN(), hostWithSaltFailure))
                        .findFirst();
            }
            if (instanceMetadataView.isPresent()) {
                failedInstancesInstanceMetadata.put(instanceMetadataView.get(), reasonWithSaltMessage);
            }
        });
    }

    public Set<String> getNewHealthyHostNames(ExtendedHostStatuses hostStatuses, Collection<InstanceMetadataView> runningInstances,
            Set<String> hostsWithSaltFailure) {
        Set<String> healthyHosts = getHealthyHostNames(hostStatuses, hostsWithSaltFailure);
        Set<String> unhealthyStoredHosts = runningInstances.stream()
                .filter(i -> STATES_FROM_HEALTHY_ALLOWED.contains(i.getInstanceStatus()))
                .filter(i -> i.getDiscoveryFQDN() != null)
                .map(InstanceMetadataView::getDiscoveryFQDN)
                .collect(toSet());
        return Sets.intersection(healthyHosts, unhealthyStoredHosts);
    }

    public Set<String> getHealthyHostNames(ExtendedHostStatuses hostStatuses, Set<String> hostsWithSaltFailure) {
        return hostStatuses.getHostsHealth().keySet().stream()
                .filter(hostStatuses::isHostHealthy)
                .map(HostName::value)
                .filter(host -> !hostsWithSaltFailure.contains(host))
                .collect(toSet());
    }

    public Map<String, Optional<String>> getNewFailedNodeNamesWithReason(Map<InstanceMetadataView, Optional<String>> failedInstances) {
        return failedInstances.entrySet()
                .stream()
                .filter(e -> !Set.of(SERVICES_UNHEALTHY, STOPPED)
                        .contains(e.getKey().getInstanceStatus()))
                .filter(e -> e.getKey().getDiscoveryFQDN() != null)
                .collect(Collectors.toMap(e -> e.getKey().getDiscoveryFQDN(), Map.Entry::getValue));
    }

    public void updateCertificateAndStalenessState(StackDto stack, ExtendedHostStatuses extendedHostStatuses) {
        clusterService.updateClusterCertExpirationState(
                stack.getCluster(),
                extendedHostStatuses.isAnyUnhealthyWithType(HealthCheckType.CERTIFICATE),
                extendedHostStatuses.getUnhealthyReasonWithType(HealthCheckType.CERTIFICATE));

        clusterService.updateClusterConfigurationStaleness(
                stack.getCluster(),
                extendedHostStatuses.isAnyUnhealthyWithType(HealthCheckType.SERVICE_CONFIG_STALENESS),
                extendedHostStatuses.getUnhealthyReasonWithType(HealthCheckType.SERVICE_CONFIG_STALENESS));
    }

    public Set<String> getComputeHostGroups(Blueprint blueprint) {
        String blueprintText = blueprint.getBlueprintJsonText();
        CmTemplateProcessor blueprintProcessor = cmTemplateProcessorFactory.get(blueprintText);
        Versioned blueprintVersion = () -> blueprintProcessor.getVersion().get();
        return blueprintProcessor.getComputeHostGroups(blueprintVersion);
    }

    private Set<String> getFilteredFailedMinions(StackDto stackDto, Set<String> failedMinions) {
        Set<String> reachableImdFqdns = stackDto.getReachableInstances().stream().map(InstanceMetadataView::getDiscoveryFQDN).collect(toSet());
        Set<String> failedMinionsPresentInDatabase = failedMinions.stream().filter(reachableImdFqdns::contains).collect(toSet());
        if (!failedMinionsPresentInDatabase.isEmpty()) {
            LOGGER.debug("Salt minions check failed for: {}", failedMinionsPresentInDatabase);
            if (config.isSaltCheckStatusChangeEnabled()) {
                return failedMinionsPresentInDatabase;
            }
        }
        return Set.of();
    }

    private Optional<String> getReasonForFailedInstance(Map<String, Optional<String>> failedHosts, InstanceMetadataView imd) {
        if (failedHosts.containsKey(imd.getDiscoveryFQDN())) {
            return failedHosts.get(imd.getDiscoveryFQDN());
        }
        return Optional.empty();
    }
}
