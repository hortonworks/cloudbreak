package com.sequenceiq.cloudbreak.service.stack;

import static com.sequenceiq.cloudbreak.cloud.model.AvailabilityZone.availabilityZone;
import static com.sequenceiq.cloudbreak.cloud.model.Location.location;
import static com.sequenceiq.cloudbreak.cloud.model.Region.region;
import static java.util.stream.Collectors.toList;

import java.util.Collections;
import java.util.List;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.handler.InstanceStateQuery;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudInstance;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceProviderHealth;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmInstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.InstanceStatus;
import com.sequenceiq.cloudbreak.cloud.model.Location;
import com.sequenceiq.cloudbreak.converter.spi.CredentialToCloudCredentialConverter;
import com.sequenceiq.cloudbreak.dto.StackDtoDelegate;
import com.sequenceiq.cloudbreak.service.environment.credential.CredentialConverter;
import com.sequenceiq.environment.client.EnvironmentInternalCrnClient;

@Service
public class StackInstanceStatusChecker {

    private static final Logger LOGGER = LoggerFactory.getLogger(StackInstanceStatusChecker.class);

    @Inject
    private InstanceStateQuery instanceStateQuery;

    @Inject
    private EnvironmentInternalCrnClient environmentInternalCrnClient;

    @Inject
    private CredentialConverter credentialConverter;

    @Inject
    private CredentialToCloudCredentialConverter cloudCredentialConverter;

    public List<CloudVmInstanceStatus> queryInstanceStatuses(StackDtoDelegate stack, List<CloudInstance> cloudInstances) {
        List<CloudVmInstanceStatus> result = Collections.emptyList();
        if (!cloudInstances.isEmpty()) {
            CloudContext cloudContext = prepareCloudContext(stack);
            addStackParameters(stack, cloudInstances);
            CloudCredential cloudCredential = getCloudCredential(stack.getEnvironmentCrn());
            result = getCloudVmInstanceStatuses(cloudInstances, cloudContext, cloudCredential);
        }
        return result;
    }

    public List<CloudVmInstanceProviderHealth> queryInstanceProviderHealth(StackDtoDelegate stack, List<CloudInstance> cloudInstances) {
        if (cloudInstances.isEmpty()) {
            return Collections.emptyList();
        }
        try {
            CloudContext cloudContext = prepareCloudContext(stack);
            addStackParameters(stack, cloudInstances);
            CloudCredential cloudCredential = getCloudCredential(stack.getEnvironmentCrn());
            return instanceStateQuery.getCloudVmInstanceProviderHealth(cloudCredential, cloudContext, cloudInstances);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to get cloud vm instance provider health", e);
            return Collections.emptyList();
        }
    }

    private void addStackParameters(StackDtoDelegate stack, List<CloudInstance> cloudInstances) {
        cloudInstances.forEach(instance -> stack.getParameters().forEach(instance::putParameter));
    }

    private CloudContext prepareCloudContext(StackDtoDelegate stack) {
        Location location = location(region(stack.getRegion()), availabilityZone(stack.getAvailabilityZone()));
        return CloudContext.Builder.builder()
                .withId(stack.getId())
                .withName(stack.getName())
                .withOriginalName(stack.getOriginalName())
                .withCrn(stack.getResourceCrn())
                .withPlatform(stack.getCloudPlatform())
                .withVariant(stack.getPlatformVariant())
                .withLocation(location)
                .withWorkspaceId(stack.getWorkspaceId())
                .withAccountId(Crn.safeFromString(stack.getResourceCrn()).getAccountId())
                .withTenantId(stack.getTenant().getId())
                .build();
    }

    private List<CloudVmInstanceStatus> getCloudVmInstanceStatuses(List<CloudInstance> cloudInstances,
            CloudContext cloudContext, CloudCredential cloudCredential) {
        List<CloudVmInstanceStatus> instanceStatuses;
        try {
            instanceStatuses = instanceStateQuery.getCloudVmInstanceStatusesWithoutRetry(cloudCredential, cloudContext, cloudInstances);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to get cloud vm instance statuses", e);
            instanceStatuses = cloudInstances.stream()
                    .map(instance -> new CloudVmInstanceStatus(instance, InstanceStatus.UNKNOWN))
                    .collect(toList());
        }
        return instanceStatuses;
    }

    private CloudCredential getCloudCredential(String environmentCrn) {
        return cloudCredentialConverter.convert(
                credentialConverter.convert(
                        environmentInternalCrnClient.withInternalCrn().credentialV1Endpoint().getByEnvironmentCrn(environmentCrn)
                )
        );
    }
}
