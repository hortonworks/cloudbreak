package com.sequenceiq.it.cloudbreak.util.azure.azurerm.action;

import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.azure.core.management.exception.ManagementException;
import com.azure.resourcemanager.AzureResourceManager;
import com.azure.resourcemanager.resources.fluentcore.arm.ResourceUtils;
import com.azure.resourcemanager.resources.models.GenericResource;
import com.azure.resourcemanager.resources.models.ResourceGroup;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;

/**
 * Gets resources one by one by their id to tell whether they still exist and in which provisioning state.
 */
@Component
public class AzureResourceStateAction {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureResourceStateAction.class);

    private static final int BAD_REQUEST_STATUS_CODE = 400;

    private static final int NOT_FOUND_STATUS_CODE = 404;

    private static final int TOO_MANY_REQUESTS_STATUS_CODE = 429;

    private static final int INTERNAL_SERVER_ERROR_STATUS_CODE = 500;

    private static final String EXISTS = "EXISTS";

    private static final String RESOURCE_GROUP_ID_PATTERN = "^/subscriptions/[^/]+/resourcegroups/[^/]+$";

    @Inject
    private AzureResourceManager azureResourceManager;

    /**
     * @param resourceIds Azure resource ids
     * @return the provisioning state of every resource that still exists by id; the deleted resources are not part of the result
     */
    public Map<String, String> getStatesOfExistingResources(Collection<String> resourceIds) {
        Map<String, String> existingResourceStates = new HashMap<>();
        for (String resourceId : resourceIds) {
            Optional<String> state = isResourceGroup(resourceId) ? getResourceGroupState(resourceId) : getGenericResourceState(resourceId);
            LOGGER.info("RESOURCE LEAK CHECK: Azure resource {} state: {}", resourceId, state.orElse("NOT FOUND"));
            state.ifPresent(s -> existingResourceStates.put(resourceId, s));
        }
        return existingResourceStates;
    }

    public static boolean isResourceGroup(String resourceId) {
        return resourceId.toLowerCase(Locale.ROOT).matches(RESOURCE_GROUP_ID_PATTERN);
    }

    private Optional<String> getResourceGroupState(String resourceId) {
        String resourceGroupName = ResourceUtils.nameFromResourceId(resourceId);
        try {
            if (!azureResourceManager.resourceGroups().contain(resourceGroupName)) {
                return Optional.empty();
            }
            ResourceGroup resourceGroup = azureResourceManager.resourceGroups().getByName(resourceGroupName);
            return Optional.of(Optional.ofNullable(resourceGroup.provisioningState()).orElse(EXISTS));
        } catch (ManagementException e) {
            return handleNotFound(e);
        }
    }

    private Optional<String> getGenericResourceState(String resourceId) {
        try {
            GenericResource resource = azureResourceManager.genericResources().getById(resourceId);
            return Optional.of(getProvisioningState(resource));
        } catch (ManagementException e) {
            return handleNotFound(e);
        }
    }

    private String getProvisioningState(GenericResource resource) {
        if (resource.properties() instanceof Map<?, ?> properties && properties.get("provisioningState") != null) {
            return properties.get("provisioningState").toString();
        }
        return EXISTS;
    }

    private Optional<String> handleNotFound(ManagementException e) {
        int statusCode = e.getResponse() == null ? 0 : e.getResponse().getStatusCode();
        if (statusCode == NOT_FOUND_STATUS_CODE) {
            LOGGER.debug("RESOURCE LEAK CHECK: Resource not found: {}", e.getMessage());
            return Optional.empty();
        } else if (statusCode >= BAD_REQUEST_STATUS_CODE && statusCode < INTERNAL_SERVER_ERROR_STATUS_CODE && statusCode != TOO_MANY_REQUESTS_STATUS_CODE) {
            throw new TestFailException(String.format("RESOURCE LEAK CHECK: Cannot get Azure resource: %s", e.getMessage()), e);
        }
        throw e;
    }
}
