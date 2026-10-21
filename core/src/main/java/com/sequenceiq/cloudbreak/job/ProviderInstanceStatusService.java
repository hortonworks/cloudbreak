package com.sequenceiq.cloudbreak.job;

import static com.sequenceiq.cloudbreak.cloud.model.InstanceStatus.UNKNOWN;

import java.util.Collection;
import java.util.List;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.converter.spi.InstanceMetaDataToCloudInstanceConverter;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.service.stack.StackInstanceStatusChecker;
import com.sequenceiq.cloudbreak.view.InstanceMetadataView;

@Service
public class ProviderInstanceStatusService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ProviderInstanceStatusService.class);

    @Inject
    private StackInstanceStatusChecker stackInstanceStatusChecker;

    @Inject
    private InstanceMetaDataToCloudInstanceConverter cloudInstanceConverter;

    public List<CloudVmInstanceStatus> queryInstanceStatuses(StackDto stack, Collection<InstanceMetadataView> instances) {
        List<CloudInstance> cloudInstances = cloudInstanceConverter.convert(instances, stack.getStack());
        List<CloudVmInstanceStatus> instanceStatuses = stackInstanceStatusChecker.queryInstanceStatuses(stack, cloudInstances);
        LOGGER.debug("Cluster '{}' state check on provider, instances: {}", stack.getId(), instanceStatuses);
        return instanceStatuses;
    }

    public boolean isProviderUnreachable(List<CloudVmInstanceStatus> instanceStatuses) {
        if (!instanceStatuses.isEmpty()) {
            return instanceStatuses.stream()
                    .map(CloudVmInstanceStatus::getStatus)
                    .allMatch(UNKNOWN::equals);
        }
        return false;
    }
}
