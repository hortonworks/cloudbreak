package com.sequenceiq.cloudbreak.core.flow2.cluster.verticalscale.rollingvs;

import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.AVAILABLE;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.UPDATE_FAILED;
import static com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status.UPDATE_IN_PROGRESS;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_ROOT_VOLUME_INCREASED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_ROOT_VOLUME_INCREASING;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALED_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_COMMISSION_INSTANCES_FAILED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_DECOMMISSIONED_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_DECOMMISSIONING_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_DECOMMISSION_INSTANCES_FAILED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_RESTARTED_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_RESTARTING_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_RESTART_INSTANCES_FAILED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_SERVICES_HEALTHY;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_STOPPED_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_STOPPING_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_STOP_INSTANCES_FAILED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_SUCCESSFULLY_COMPLETED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_WAITING_FOR_SERVICES_HEALTHY;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALE_WAITING_FOR_SERVICES_HEALTHY_UNSUCCESSFUL;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALING_FAILED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALING_INSTANCES;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALING_INSTANCES_FAILED;

import java.util.List;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.core.flow2.stack.CloudbreakFlowMessageService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;

@Component
public class RollingVerticalScaleService {

    private static final Logger LOGGER = LoggerFactory.getLogger(RollingVerticalScaleService.class);

    @Inject
    private CloudbreakFlowMessageService flowMessageService;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    @Inject
    private ClusterService clusterService;

    public void decommissionInstances(Long stackId, Set<String> hostNames, String group) {
        clusterService.updateClusterStatusByStackId(stackId, DetailedStackStatus.CLUSTER_VERTICALSCALE_IN_PROGRESS);
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_DECOMMISSIONING_INSTANCES, group, String.join(", ", hostNames));
    }

    public void updateClusterStatus(Long stackId) {
        clusterService.updateClusterStatusByStackId(stackId, DetailedStackStatus.CLUSTER_VERTICALSCALE_IN_PROGRESS);
    }

    public void finishDecommissionInstances(Long stackId, List<String> decommissionedInstanceIds, String group) {
        if (!decommissionedInstanceIds.isEmpty()) {
            instanceMetaDataService.updateStatus(stackId, decommissionedInstanceIds, InstanceStatus.DECOMMISSIONED);
            flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                    CLUSTER_VERTICALSCALE_DECOMMISSIONED_INSTANCES, group, String.join(", ", decommissionedInstanceIds));
        }
    }

    public void failedToDecommissionInstances(Long stackId, Set<String> failedToDecommissionHostNames, String group, String message) {
        if (!failedToDecommissionHostNames.isEmpty()) {
            flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                    CLUSTER_VERTICALSCALE_DECOMMISSION_INSTANCES_FAILED, group, String.join(",", failedToDecommissionHostNames), message);
        }
    }

    public void stopInstances(Long stackId, List<String> instanceIds, String group) {
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_STOPPING_INSTANCES, group, String.join(", ", instanceIds));
    }

    public void finishStopInstances(Long stackId, List<String> stoppedInstances, String group) {
        if (!stoppedInstances.isEmpty()) {
            instanceMetaDataService.updateStatus(stackId, stoppedInstances, InstanceStatus.STOPPED);
            flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                    CLUSTER_VERTICALSCALE_STOPPED_INSTANCES, group, String.join(", ", stoppedInstances));
        }
    }

    public void failedToStopInstance(Long stackId, List<String> failedToStopCloudInstance, String group, String message) {
        if (!failedToStopCloudInstance.isEmpty()) {
            flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                    CLUSTER_VERTICALSCALE_STOP_INSTANCES_FAILED, group, String.join(",", failedToStopCloudInstance), message);
        }
    }

    public void verticalScaleInstances(Long stackId, List<String> instanceIds, StackVerticalScaleV4Request payload) {
        if (!instanceIds.isEmpty()) {
            if (payload.getTemplate().getInstanceType() != null) {
                flowMessageService.fireEventAndLog(stackId,
                        Status.UPDATE_IN_PROGRESS.name(),
                        CLUSTER_VERTICALSCALING_INSTANCES,
                        payload.getGroup(),
                        String.join(", ", instanceIds));
            }
            if (payload.getTemplate().getRootVolume() != null && payload.getTemplate().getRootVolume().getSize() != null) {
                flowMessageService.fireEventAndLog(stackId,
                        Status.UPDATE_IN_PROGRESS.name(),
                        CLUSTER_ROOT_VOLUME_INCREASING,
                        payload.getTemplate().getRootVolume().getSize().toString(),
                        payload.getGroup());
            }
        }
    }

    public void finishVerticalScaleInstances(Long stackId, Set<String> instanceIds, StackVerticalScaleV4Request payload) {
        if (!instanceIds.isEmpty()) {
            if (payload.getTemplate().getInstanceType() != null) {
                flowMessageService.fireEventAndLog(stackId,
                        Status.STOPPED.name(),
                        CLUSTER_VERTICALSCALED_INSTANCES,
                        payload.getGroup(),
                        String.join(", ", instanceIds));
            }
            if (payload.getTemplate().getRootVolume() != null && payload.getTemplate().getRootVolume().getSize() != null) {
                flowMessageService.fireEventAndLog(stackId,
                        Status.UPDATE_IN_PROGRESS.name(),
                        CLUSTER_ROOT_VOLUME_INCREASED,
                        payload.getTemplate().getRootVolume().getSize().toString(),
                        payload.getGroup());
            }
        }
    }

    public void failedVerticalScaleInstances(Long stackId, List<String> instanceIds, StackVerticalScaleV4Request payload, String message) {
        if (!instanceIds.isEmpty()) {
            if (payload.getTemplate().getInstanceType() != null) {
                flowMessageService.fireEventAndLog(stackId,
                        UPDATE_FAILED.name(),
                        CLUSTER_VERTICALSCALING_INSTANCES_FAILED,
                        payload.getGroup(),
                        String.join(", ", instanceIds),
                        message);
            }
        }
    }

    public void startInstances(Long stackId, List<String> instanceIds, String group, List<String> stoppedInstanceIds) {
        instanceMetaDataService.updateStatus(stackId, instanceIds, InstanceStatus.RESTARTING);
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_RESTARTING_INSTANCES, group, String.join(", ", instanceIds), String.join(", ", stoppedInstanceIds));
    }

    public void finishStartInstances(Long stackId, List<String> instanceIds, String group) {
        instanceMetaDataService.updateStatus(stackId, instanceIds, InstanceStatus.SERVICES_RUNNING);
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_RESTARTED_INSTANCES, group, String.join(", ", instanceIds));
    }

    public void failedStartInstances(Long stackId, List<String> instanceIds, String group, String message) {
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_RESTART_INSTANCES_FAILED, group, String.join(", ", instanceIds), message);
    }

    public void failedCommissionInstances(Long stackId, List<String> instanceIds, String group, String message) {
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_COMMISSION_INSTANCES_FAILED, group, String.join(", ", instanceIds), message);
    }

    public void failedVerticalScale(Long stackId, List<String> instanceIds, String message) {
        clusterService.updateClusterStatusByStackId(stackId, DetailedStackStatus.CLUSTER_VERTICALSCALE_FAILED, message);
        flowMessageService.fireEventAndLog(stackId, UPDATE_FAILED.name(),
                CLUSTER_VERTICALSCALING_FAILED, message, String.join(", ", instanceIds));
    }

    public void verticalScalingCompletedSuccessfully(Long stackId, String message, Status preOperationStatus, List<String> successfulInstanceIds) {
        DetailedStackStatus completionStatus = Status.STOPPED.equals(preOperationStatus)
                ? DetailedStackStatus.STOPPED
                : DetailedStackStatus.CLUSTER_VERTICALSCALE_COMPLETE;
        flowMessageService.fireEventAndLog(stackId, completionStatus.getStatus().name(),
                CLUSTER_VERTICALSCALE_SUCCESSFULLY_COMPLETED, String.join(", ", successfulInstanceIds));
        clusterService.updateClusterStatusByStackId(stackId, completionStatus, message);
    }

    public void updateInstancesToServicesHealthy(Long stackId, List<String> instanceIds) {
        if (!instanceIds.isEmpty()) {
            instanceMetaDataService.updateStatus(stackId, instanceIds, InstanceStatus.SERVICES_HEALTHY);
            flowMessageService.fireEventAndLog(stackId, AVAILABLE.name(),
                    CLUSTER_VERTICALSCALE_SERVICES_HEALTHY, String.join(", ", instanceIds));
        }
    }

    public void updateInstancesToServiceUnhealthy(Long stackId, String group, List<String> unhealthyInstanceIds) {
        if (!unhealthyInstanceIds.isEmpty()) {
            flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                    CLUSTER_VERTICALSCALE_WAITING_FOR_SERVICES_HEALTHY_UNSUCCESSFUL, group, String.join(", ", unhealthyInstanceIds));
            instanceMetaDataService.updateStatus(stackId, unhealthyInstanceIds, InstanceStatus.SERVICES_UNHEALTHY);
        }
    }

    public void waitingForServicesHealthy(Long stackId, String group, List<String> instanceIds) {
        flowMessageService.fireEventAndLog(stackId, UPDATE_IN_PROGRESS.name(),
                CLUSTER_VERTICALSCALE_WAITING_FOR_SERVICES_HEALTHY, group, String.join(", ", instanceIds));
    }
}
