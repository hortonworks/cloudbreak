package com.sequenceiq.cloudbreak.core.flow2.cluster.verticalscale;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_ROOT_VOLUME_INCREASED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_ROOT_VOLUME_INCREASING;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALED;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.CLUSTER_VERTICALSCALING;

import java.util.Collections;
import java.util.Optional;
import java.util.Set;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.google.common.base.Strings;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.DetailedStackStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.InstanceTemplateV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.volume.VolumeV4Request;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.type.TemporaryStorage;
import com.sequenceiq.cloudbreak.core.flow2.stack.CloudbreakFlowMessageService;
import com.sequenceiq.cloudbreak.domain.Template;
import com.sequenceiq.cloudbreak.domain.VolumeTemplate;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.service.cluster.ClusterService;
import com.sequenceiq.cloudbreak.service.stack.InstanceGroupService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.template.TemplateService;

@Service
public class CoreVerticalScaleService {
    private static final Logger LOGGER = LoggerFactory.getLogger(CoreVerticalScaleService.class);

    @Inject
    private ClusterService clusterService;

    @Inject
    private InstanceGroupService instanceGroupService;

    @Inject
    private TemplateService templateService;

    @Inject
    private CloudbreakFlowMessageService flowMessageService;

    @Inject
    private StackService stackService;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    public void verticalScale(Long stackId, StackVerticalScaleV4Request payload, String previousInstanceType) {
        clusterService.updateClusterStatusByStackId(stackId, DetailedStackStatus.CLUSTER_VERTICALSCALE_IN_PROGRESS);
        if (payload.getTemplate().getInstanceType() != null) {
            flowMessageService.fireEventAndLog(stackId,
                    Status.UPDATE_IN_PROGRESS.name(),
                    CLUSTER_VERTICALSCALING,
                    payload.getGroup(),
                    previousInstanceType,
                    payload.getTemplate().getInstanceType());
        }
        if (payload.getTemplate().getRootVolume() != null && payload.getTemplate().getRootVolume().getSize() != null) {
            flowMessageService.fireEventAndLog(stackId,
                    Status.UPDATE_IN_PROGRESS.name(),
                    CLUSTER_ROOT_VOLUME_INCREASING,
                    payload.getTemplate().getRootVolume().getSize().toString(),
                    payload.getGroup());
        }
    }

    public void finishVerticalScale(Long stackId, StackVerticalScaleV4Request payload, String previousInstanceType) {
        clusterService.updateClusterStatusByStackId(stackId, DetailedStackStatus.STOPPED);
        if (payload.getTemplate().getInstanceType() != null) {
            flowMessageService.fireEventAndLog(stackId,
                    Status.STOPPED.name(),
                    CLUSTER_VERTICALSCALED,
                    payload.getGroup(),
                    previousInstanceType,
                    payload.getTemplate().getInstanceType());
        }
        if (payload.getTemplate().getRootVolume() != null && payload.getTemplate().getRootVolume().getSize() != null) {
            flowMessageService.fireEventAndLog(stackId,
                    Status.UPDATE_IN_PROGRESS.name(),
                    CLUSTER_ROOT_VOLUME_INCREASED,
                    payload.getTemplate().getRootVolume().getSize().toString(),
                    payload.getGroup());
        }
    }

    public void updateTemplateWithVerticalScaleInformation(Long stackId, StackVerticalScaleV4Request stackVerticalScaleV4Request,
            Integer instanceStorageCount, Integer instanceStorageSize, Set<String> instanceIds) {
        Stack stack = stackService.getById(stackId);
        Optional<InstanceGroup> optionalGroup = instanceGroupService.getInstanceGroupWithTemplateAndInstancesByGroupNameInStack(stackId,
                stackVerticalScaleV4Request.getGroup());
        if (optionalGroup.isPresent() && stackVerticalScaleV4Request.getTemplate() != null) {
            InstanceGroup group = optionalGroup.get();
            Template template = templateService.get(group.getTemplate().getId());
            InstanceTemplateV4Request requestedTemplate = stackVerticalScaleV4Request.getTemplate();
            String instanceType = requestedTemplate.getInstanceType();
            setFallbackInstanceTypesIfNecessary(requestedTemplate, template);
            if (!Strings.isNullOrEmpty(instanceType)) {
                template.setInstanceType(instanceType);
                updateProviderInstanceType(group, instanceType, instanceIds);
                template.setInstanceStorageCount(instanceStorageCount);
                template.setInstanceStorageSize(instanceStorageSize);
            }
            if (requestedTemplate.getRootVolume() != null) {
                Integer rootVolumeSize = requestedTemplate.getRootVolume().getSize();
                template.setRootVolumeSize(rootVolumeSize);
            }
            updateVolumeTemplate(requestedTemplate, template);
            if (instanceStorageCount != null) {
                if (instanceStorageCount > 0 && template.getTemporaryStorage().equals(TemporaryStorage.ATTACHED_VOLUMES) && !stack.isDatalake()) {
                    template.setTemporaryStorage(TemporaryStorage.EPHEMERAL_VOLUMES);
                } else if (instanceStorageCount == 0) {
                    template.setTemporaryStorage(TemporaryStorage.ATTACHED_VOLUMES);
                }
            }
            templateService.savePure(template);
        }
    }

    private void updateProviderInstanceType(InstanceGroup group, String instanceType, Set<String> instanceIds) {
        group.getNotDeletedAndNotZombieInstanceMetaDataSet().stream()
                .filter(im -> instanceIds == null || instanceIds.contains(im.getInstanceId()))
                .forEach(im -> {
                    im.setProviderInstanceType(instanceType);
                    instanceMetaDataService.save(im);
                });
    }

    private static void setFallbackInstanceTypesIfNecessary(InstanceTemplateV4Request requestedTemplate, Template template) {
        String requestedInstanceType = requestedTemplate.getInstanceType();
        if (requestedTemplate.getFallbackInstanceTypes() != null) {
            template.setFallbackInstanceTypes(new Json(requestedTemplate.getFallbackInstanceTypes()));
        } else if (Strings.isNullOrEmpty(requestedInstanceType) || requestedInstanceType.equalsIgnoreCase(template.getInstanceType())) {
            LOGGER.debug("The instance type {} does not change and no fallback instance types were requested, keeping the current ones.",
                    template.getInstanceType());
        } else {
            template.setFallbackInstanceTypes(new Json(Collections.emptyList()));
        }
    }

    private void updateVolumeTemplate(InstanceTemplateV4Request requestedTemplate, Template template) {
        Set<VolumeV4Request> requestedAttachedVolumes = requestedTemplate.getAttachedVolumes();
        if (requestedAttachedVolumes != null) {
            for (VolumeTemplate volumeTemplateInTheDatabase : template.getVolumeTemplates()) {
                for (VolumeV4Request volumeV4Request : requestedAttachedVolumes) {
                    if (volumeTemplateInTheDatabase.getVolumeType().equals(volumeV4Request.getType())) {
                        volumeTemplateInTheDatabase.setVolumeCount(volumeV4Request.getCount());
                        volumeTemplateInTheDatabase.setVolumeSize(volumeV4Request.getSize());
                    }
                }
            }
        }
    }
}