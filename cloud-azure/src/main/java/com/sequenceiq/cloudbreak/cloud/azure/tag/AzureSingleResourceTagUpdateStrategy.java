package com.sequenceiq.cloudbreak.cloud.azure.tag;

import static com.sequenceiq.common.api.type.ResourceType.AZURE_AVAILABILITY_SET;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_DISK;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_INSTANCE;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_LOAD_BALANCER;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_NETWORK_INTERFACE;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_PUBLIC_IP;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_RESOURCE_GROUP;
import static com.sequenceiq.common.api.type.ResourceType.AZURE_SECURITY_GROUP;
import static com.sequenceiq.common.model.DefaultApplicationTag.RESOURCE_CRN;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClientService;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.model.CloudResource;
import com.sequenceiq.common.api.type.ResourceType;

/**
 * Handles tag update/deletion for every Azure resource type that is addressed by a single ID (either its Azure
 * resource reference or, for resource groups, its name) and exposes plain get/update tag calls on {@link AzureClient}.
 * The per-type differences (which {@link AzureClient} methods to call, and whether the resource is identified by
 * reference or by name) are captured in {@link #OPS_BY_TYPE} instead of one subclass per resource type.
 */
@Service
public class AzureSingleResourceTagUpdateStrategy implements AzureTagUpdateStrategy {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureSingleResourceTagUpdateStrategy.class);

    private static final Map<ResourceType, ResourceOps> OPS_BY_TYPE = Map.ofEntries(
            Map.entry(AZURE_INSTANCE, new ResourceOps("virtual machine", false,
                    AzureClient::getVirtualMachineTags, AzureClient::updateVirtualMachineTags)),
            Map.entry(AZURE_DISK, new ResourceOps("disk", false,
                    AzureClient::getDiskTags, AzureClient::updateDiskTags)),
            Map.entry(AZURE_LOAD_BALANCER, new ResourceOps("load balancer", false,
                    AzureClient::getLoadBalancerTags, AzureClient::updateLoadBalancerTags)),
            Map.entry(AZURE_NETWORK_INTERFACE, new ResourceOps("network interface", false,
                    AzureClient::getNetworkInterfaceTags, AzureClient::updateNetworkInterfaceTags)),
            Map.entry(AZURE_SECURITY_GROUP, new ResourceOps("network security group", false,
                    AzureClient::getNetworkSecurityGroupTags, AzureClient::updateNetworkSecurityGroupTags)),
            Map.entry(AZURE_PUBLIC_IP, new ResourceOps("public IP", false,
                    AzureClient::getPublicIpTags, AzureClient::updatePublicIpTags)),
            Map.entry(AZURE_AVAILABILITY_SET, new ResourceOps("availability set", false,
                    AzureClient::getAvailabilitySetTags, AzureClient::updateAvailabilitySetTags)),
            Map.entry(AZURE_RESOURCE_GROUP, new ResourceOps("resource group", true,
                    AzureClient::getResourceGroupTags, AzureClient::updateResourceGroupTags)));

    @Inject
    private AzureClientService azureClientService;

    @Override
    public Set<ResourceType> supportedTypes() {
        return OPS_BY_TYPE.keySet();
    }

    @Override
    public void updateTags(AuthenticatedContext authenticatedContext, CloudResource cloudResource, Map<String, String> tags) {
        ResourceOps ops = OPS_BY_TYPE.get(cloudResource.getType());
        String resourceId = resolveResourceId(cloudResource, ops);
        if (StringUtils.isBlank(resourceId)) {
            logSkippingTagUpdate(cloudResource, ops);
        } else {
            AzureClient azureClient = azureClient(authenticatedContext);
            Map<String, String> existingTags = ops.tagGetter().apply(azureClient, resourceId);
            if (isOwnedByStack(authenticatedContext, cloudResource, existingTags, "update")) {
                writeMergedTags(azureClient, ops, resourceId, existingTags, tags);
            }
        }
    }

    @Override
    public void deleteTags(AuthenticatedContext authenticatedContext, CloudResource cloudResource, Set<String> tagKeys) {
        ResourceOps ops = OPS_BY_TYPE.get(cloudResource.getType());
        String resourceId = resolveResourceId(cloudResource, ops);
        if (StringUtils.isBlank(resourceId)) {
            logSkippingTagDeletion(cloudResource, ops);
        } else {
            AzureClient azureClient = azureClient(authenticatedContext);
            Map<String, String> existingTags = ops.tagGetter().apply(azureClient, resourceId);
            if (isOwnedByStack(authenticatedContext, cloudResource, existingTags, "deletion")) {
                writeRemainingTags(azureClient, ops, resourceId, existingTags, tagKeys);
            }
        }
    }

    /**
     * Allows other Azure strategies (e.g. volume sets iterating over their individual disks) to reuse the same
     * read-merge-write logic for a resource type owned by this class, without going through {@link CloudResource}.
     */
    void applyTagUpdate(AzureClient azureClient, ResourceType resourceType, String resourceId, Map<String, String> tags) {
        ResourceOps ops = OPS_BY_TYPE.get(resourceType);
        writeMergedTags(azureClient, ops, resourceId, ops.tagGetter().apply(azureClient, resourceId), tags);
    }

    /**
     * Allows other Azure strategies (e.g. volume sets iterating over their individual disks) to reuse the same
     * read-remove-write logic for a resource type owned by this class, without going through {@link CloudResource}.
     */
    void applyTagDeletion(AzureClient azureClient, ResourceType resourceType, String resourceId, Set<String> tagKeys) {
        ResourceOps ops = OPS_BY_TYPE.get(resourceType);
        writeRemainingTags(azureClient, ops, resourceId, ops.tagGetter().apply(azureClient, resourceId), tagKeys);
    }

    private void writeMergedTags(AzureClient azureClient, ResourceOps ops, String resourceId, Map<String, String> existingTags,
            Map<String, String> tags) {
        mergeAndWriteTags(LOGGER, ops.label(), resourceId, existingTags, tags,
                mergedTags -> ops.tagUpdater().update(azureClient, resourceId, mergedTags));
    }

    private void writeRemainingTags(AzureClient azureClient, ResourceOps ops, String resourceId, Map<String, String> existingTags,
            Set<String> tagKeys) {
        removeAndWriteTags(LOGGER, ops.label(), resourceId, existingTags, tagKeys,
                remainingTags -> ops.tagUpdater().update(azureClient, resourceId, remainingTags));
    }

    /**
     * A resource group is only re-tagged when CDP created it for this stack (MULTIPLE resource group usage), which its resource CRN tag
     * tells. A group the customer brought (SINGLE usage) may hold other workloads, and its tags belong to the customer.
     */
    private boolean isOwnedByStack(AuthenticatedContext authenticatedContext, CloudResource cloudResource, Map<String, String> existingTags,
            String operation) {
        boolean owned = true;
        if (cloudResource.getType() == AZURE_RESOURCE_GROUP) {
            String stackCrn = authenticatedContext.getCloudContext().getCrn();
            Optional<String> ownerCrn = findTagValue(existingTags, RESOURCE_CRN.key());
            owned = stackCrn != null && ownerCrn.filter(stackCrn::equals).isPresent();
            if (!owned) {
                LOGGER.info("Skipping tag {} for resource group {}: it was not created for {}, its {} tag is {}.", operation,
                        cloudResource.getName(), stackCrn, RESOURCE_CRN.key(), ownerCrn.orElse("missing"));
            }
        }
        return owned;
    }

    private String resolveResourceId(CloudResource cloudResource, ResourceOps ops) {
        return ops.nameBased() ? cloudResource.getName() : cloudResource.getReference();
    }

    private void logSkippingTagUpdate(CloudResource cloudResource, ResourceOps ops) {
        if (ops.nameBased()) {
            LOGGER.warn("Skipping tag update for resource group: resource name is null.");
        } else {
            LOGGER.warn("Skipping tag update for {} ({}): resource reference is null.", cloudResource.getName(), cloudResource.getType());
        }
    }

    private void logSkippingTagDeletion(CloudResource cloudResource, ResourceOps ops) {
        if (ops.nameBased()) {
            LOGGER.warn("Skipping tag deletion for resource group: resource name is null.");
        } else {
            LOGGER.warn("Skipping tag deletion for {} ({}): resource reference is null.", cloudResource.getName(), cloudResource.getType());
        }
    }

    private AzureClient azureClient(AuthenticatedContext authenticatedContext) {
        return azureClientService.getClient(authenticatedContext.getCloudContext(), authenticatedContext.getCloudCredential());
    }

    private record ResourceOps(String label, boolean nameBased,
            BiFunction<AzureClient, String, Map<String, String>> tagGetter, AzureTagUpdater tagUpdater) {
    }

    @FunctionalInterface
    private interface AzureTagUpdater {
        void update(AzureClient azureClient, String resourceId, Map<String, String> tags);
    }
}
