package com.sequenceiq.cloudbreak.cloud.azure.tag;

import static com.sequenceiq.common.api.type.ResourceType.AZURE_DATABASE;

import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.azure.resourcemanager.resources.fluentcore.arm.ResourceUtils;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClientService;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.model.CloudResource;
import com.sequenceiq.common.api.type.ResourceType;

@Service
public class AzureDatabaseResourceTagUpdateStrategy implements AzureTagUpdateStrategy {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureDatabaseResourceTagUpdateStrategy.class);

    private static final String FLEXIBLE_SERVER_RESOURCE_TYPE = "flexibleServers";

    private static final String SINGLE_SERVER_RESOURCE_TYPE = "servers";

    @Inject
    private AzureClientService azureClientService;

    @Override
    public Set<ResourceType> supportedTypes() {
        return Set.of(AZURE_DATABASE);
    }

    @Override
    public void updateTags(AuthenticatedContext authenticatedContext, CloudResource cloudResource, Map<String, String> tags) {
        String resourceId = cloudResource.getReference();
        if (StringUtils.isBlank(resourceId)) {
            LOGGER.warn("Skipping tag update for {} (AZURE_DATABASE): resource reference is null.", cloudResource.getName());
        } else {
            AzureClient azureClient = azureClientService.getClient(authenticatedContext.getCloudContext(), authenticatedContext.getCloudCredential());
            String resourceType = ResourceUtils.resourceTypeFromResourceId(resourceId);
            if (FLEXIBLE_SERVER_RESOURCE_TYPE.equalsIgnoreCase(resourceType)) {
                mergeAndWriteTags(LOGGER, "Azure flexible server", resourceId, azureClient.getFlexibleServerTags(resourceId), tags,
                        mergedTags -> azureClient.updateFlexibleServerTags(resourceId, mergedTags));
            } else if (SINGLE_SERVER_RESOURCE_TYPE.equalsIgnoreCase(resourceType)) {
                mergeAndWriteTags(LOGGER, "Azure single server", resourceId, azureClient.getSingleServerTags(resourceId), tags,
                        mergedTags -> azureClient.updateSingleServerTags(resourceId, mergedTags));
            } else {
                LOGGER.debug("Unsupported DB type for Azure database with resourceId {}", resourceId);
            }
        }
    }

    @Override
    public void deleteTags(AuthenticatedContext authenticatedContext, CloudResource cloudResource, Set<String> tagKeys) {
        String resourceId = cloudResource.getReference();
        if (StringUtils.isBlank(resourceId)) {
            LOGGER.warn("Skipping tag deletion for {} (AZURE_DATABASE): resource reference is null.", cloudResource.getName());
        } else {
            AzureClient azureClient = azureClientService.getClient(authenticatedContext.getCloudContext(), authenticatedContext.getCloudCredential());
            String resourceType = ResourceUtils.resourceTypeFromResourceId(resourceId);
            if (FLEXIBLE_SERVER_RESOURCE_TYPE.equalsIgnoreCase(resourceType)) {
                removeAndWriteTags(LOGGER, "Azure flexible server", resourceId, azureClient.getFlexibleServerTags(resourceId), tagKeys,
                        remainingTags -> azureClient.updateFlexibleServerTags(resourceId, remainingTags));
            } else if (SINGLE_SERVER_RESOURCE_TYPE.equalsIgnoreCase(resourceType)) {
                removeAndWriteTags(LOGGER, "Azure single server", resourceId, azureClient.getSingleServerTags(resourceId), tagKeys,
                        remainingTags -> azureClient.updateSingleServerTags(resourceId, remainingTags));
            } else {
                LOGGER.debug("Unsupported DB type for Azure database with resourceId {}", resourceId);
            }
        }
    }
}
