package com.sequenceiq.cloudbreak.job.statuscheck;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_SYNC_INSTANCE_DELETED_BY_PROVIDER_CBMETADATA;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_SYNC_INSTANCE_DELETED_CBMETADATA;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STALE_STATUS_NOTIFICATION;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.event.ResourceEvent;
import com.sequenceiq.cloudbreak.job.HostHealthService;
import com.sequenceiq.cloudbreak.service.StackUpdater;
import com.sequenceiq.cloudbreak.service.metering.MeteringService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@Service
public class StackStatusWriter {

    private static final Logger LOGGER = LoggerFactory.getLogger(StackStatusWriter.class);

    private static final String UNHEALTHY_HOSTS_EVENT_TYPE = "RECOVERY";

    @Inject
    private StackUpdater stackUpdater;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    @Inject
    private CloudbreakEventService eventService;

    @Inject
    private HostHealthService hostHealthService;

    @Inject
    private MeteringService meteringService;

    public void write(StackDto stack, StackObservation observation, StatusDecision decision) {
        updateStackStatus(stack.getId(), decision);
        List<InstanceStatusChange> writtenChanges = updateInstanceStatuses(stack.getId(), decision.instanceStatusChanges());
        fireHealthEvents(stack.getId(), writtenChanges, decision);
        fireStaleEventIfTheCredentialIsInvalid(stack.getId(), decision);
        scheduleMeteringIfAnyInstanceIsRunning(stack.getId(), decision);
        updateCertificateAndStalenessState(stack, observation);
    }

    private void updateStackStatus(Long stackId, StatusDecision decision) {
        decision.stackStatusChange().ifPresent(statusChange -> stackUpdater.updateStackStatus(stackId, statusChange.status(), statusChange.reason()));
    }

    private List<InstanceStatusChange> updateInstanceStatuses(Long stackId, List<InstanceStatusChange> instanceStatusChanges) {
        return instanceStatusChanges.stream()
                .filter(instanceStatusChange -> updateInstanceStatus(stackId, instanceStatusChange))
                .toList();
    }

    private void fireStaleEventIfTheCredentialIsInvalid(Long stackId, StatusDecision decision) {
        if (decision.isStackStatusChangedTo(DetailedStackStatus.INVALID_CREDENTIAL)) {
            eventService.fireCloudbreakEvent(stackId, Status.STALE.name(), STALE_STATUS_NOTIFICATION);
        }
    }

    private void fireHealthEvents(Long stackId, List<InstanceStatusChange> writtenChanges, StatusDecision decision) {
        fireHealthEvent(stackId, UNHEALTHY_HOSTS_EVENT_TYPE, CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT, getUnhealthyHosts(writtenChanges, decision));
        fireHealthEvent(stackId, Status.AVAILABLE.name(), CLUSTER_RECOVERED_NODES_REPORTED_CLUSTER_EVENT, getHosts(writtenChanges, HostReport.RECOVERED));
    }

    private void scheduleMeteringIfAnyInstanceIsRunning(Long stackId, StatusDecision decision) {
        if (decision.anyInstanceRunning()) {
            meteringService.scheduleSyncIfNotScheduled(stackId);
        }
    }

    private void updateCertificateAndStalenessState(StackDto stack, StackObservation observation) {
        observation.clusterManager().ifPresent(clusterManager ->
                hostHealthService.updateCertificateAndStalenessState(stack, clusterManager.extendedHostStatuses()));
    }

    private boolean updateInstanceStatus(Long stackId, InstanceStatusChange instanceStatusChange) {
        InstanceMetadataView instance = instanceStatusChange.instance();
        try {
            instanceMetaDataService.updateInstanceStatus(instance, instanceStatusChange.status(), instanceStatusChange.statusReason());
            fireDeletedInstanceEventsIfDeleted(stackId, instanceStatusChange);
            return true;
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to update the status of instance {} to {} or to fire its deleted instance events, updating the other instances anyway",
                    instance.getInstanceId(), instanceStatusChange.status(), e);
            return false;
        }
    }

    private void fireDeletedInstanceEventsIfDeleted(Long stackId, InstanceStatusChange instanceStatusChange) {
        if (instanceStatusChange.report() == HostReport.DELETED_ON_PROVIDER_SIDE) {
            fireDeletedInstanceEvents(stackId, instanceStatusChange.instance(), STACK_SYNC_INSTANCE_DELETED_CBMETADATA);
        } else if (instanceStatusChange.report() == HostReport.DELETED_BY_PROVIDER) {
            fireDeletedInstanceEvents(stackId, instanceStatusChange.instance(), STACK_SYNC_INSTANCE_DELETED_BY_PROVIDER_CBMETADATA);
        }
    }

    private void fireDeletedInstanceEvents(Long stackId, InstanceMetadataView instance, ResourceEvent deletedInstanceEvent) {
        eventService.fireCloudbreakEvent(stackId, UNHEALTHY_HOSTS_EVENT_TYPE, CLUSTER_FAILED_NODES_REPORTED_CLUSTER_EVENT,
                Collections.singletonList(instance.getDiscoveryFQDN()));
        eventService.fireCloudbreakEvent(stackId, Status.DELETED_ON_PROVIDER_SIDE.name(), deletedInstanceEvent,
                Collections.singletonList(getInstanceName(instance)));
    }

    private String getInstanceName(InstanceMetadataView instance) {
        return instance.getDiscoveryFQDN() == null
                ? instance.getInstanceId()
                : String.format("%s (%s)", instance.getInstanceId(), instance.getDiscoveryFQDN());
    }

    private List<String> getUnhealthyHosts(List<InstanceStatusChange> writtenChanges, StatusDecision decision) {
        List<String> unhealthyHosts = new ArrayList<>(getHosts(writtenChanges, HostReport.UNHEALTHY));
        if (!unhealthyHosts.isEmpty()) {
            decision.unchangedUnhealthyHosts().forEach((host, healthIssue) -> unhealthyHosts.add(formatHost(host, healthIssue)));
        }
        return unhealthyHosts;
    }

    private List<String> getHosts(List<InstanceStatusChange> instanceStatusChanges, HostReport report) {
        return instanceStatusChanges.stream()
                .filter(instanceStatusChange -> instanceStatusChange.report() == report)
                .map(instanceStatusChange -> formatHost(instanceStatusChange.instance().getDiscoveryFQDN(), instanceStatusChange.healthIssue()))
                .collect(Collectors.toList());
    }

    private String formatHost(String host, Optional<String> healthIssue) {
        return healthIssue.map(issue -> String.format("%s: [%s]", host, issue)).orElse(host);
    }

    private void fireHealthEvent(Long stackId, String eventType, ResourceEvent resourceEvent, List<String> hosts) {
        if (!hosts.isEmpty()) {
            String hostList = String.join(", ", hosts);
            LOGGER.info("Reporting {} for hosts: {}", resourceEvent, hostList);
            eventService.fireCloudbreakEvent(stackId, eventType, resourceEvent, List.of(hostList));
        }
    }
}
