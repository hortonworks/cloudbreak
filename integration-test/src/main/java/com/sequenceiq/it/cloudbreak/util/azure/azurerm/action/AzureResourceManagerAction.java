package com.sequenceiq.it.cloudbreak.util.azure.azurerm.action;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.azure.core.http.rest.PagedIterable;
import com.azure.resourcemanager.AzureResourceManager;
import com.azure.resourcemanager.resources.models.GenericResource;
import com.azure.resourcemanager.resources.models.ResourceGroup;
import com.sequenceiq.it.cloudbreak.util.azure.AzureResources;

@Component
public class AzureResourceManagerAction {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureResourceManagerAction.class);

    private static final String CLOUDERA_ENVIRONMENT_RESOURCE_NAME = "Cloudera-Environment-Resource-Name";

    @Inject
    private AzureResourceManager azureResourceManager;

    public Map<String, Map<String, String>> getResourcesAndTagsByEnvironmentCrnAndResourceTypes(String envCrn, List<AzureResources> resourceTypes) {
        Map<String, Map<String, String>> resourcesAndTags = new HashMap<>();

        for (AzureResources resourceType : resourceTypes) {
            LOGGER.info("Fetching resources of type: {} for environment CRN: {}", resourceType.getResourceType(), envCrn);

            if (resourceType == AzureResources.AZURE_RESOURCE_GROUP) {
                // the resource groups are not generic resources, so they have to be listed on their own
                resourcesAndTags.putAll(getResourceGroupsAndTagsByEnvironmentCrn(envCrn));
                continue;
            }

            PagedIterable<GenericResource> resources = azureResourceManager.genericResources().list();

            for (GenericResource resource : resources) {
                if (resource.type().equalsIgnoreCase(resourceType.getResourceType()) &&
                        resource.tags().containsKey(CLOUDERA_ENVIRONMENT_RESOURCE_NAME) &&
                        resource.tags().get(CLOUDERA_ENVIRONMENT_RESOURCE_NAME).equals(envCrn)) {

                    resourcesAndTags.put(resource.id(), resource.tags());
                }
            }
        }

        LOGGER.info("Fetched {} resources for environment CRN: {}", resourcesAndTags.size(), envCrn);
        return resourcesAndTags;
    }

    private Map<String, Map<String, String>> getResourceGroupsAndTagsByEnvironmentCrn(String envCrn) {
        Map<String, Map<String, String>> resourceGroupsAndTags = new HashMap<>();
        for (ResourceGroup resourceGroup : azureResourceManager.resourceGroups().list()) {
            Map<String, String> tags = resourceGroup.tags();
            if (tags != null && envCrn.equals(tags.get(CLOUDERA_ENVIRONMENT_RESOURCE_NAME))) {
                resourceGroupsAndTags.put(resourceGroup.id(), tags);
            }
        }
        LOGGER.info("Fetched {} resource groups for environment CRN: {}", resourceGroupsAndTags.size(), envCrn);
        return resourceGroupsAndTags;
    }
}
