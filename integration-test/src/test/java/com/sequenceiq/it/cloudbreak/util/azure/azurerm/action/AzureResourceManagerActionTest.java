package com.sequenceiq.it.cloudbreak.util.azure.azurerm.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.azure.core.http.rest.PagedIterable;
import com.azure.resourcemanager.AzureResourceManager;
import com.azure.resourcemanager.resources.models.GenericResource;
import com.azure.resourcemanager.resources.models.GenericResources;
import com.azure.resourcemanager.resources.models.ResourceGroup;
import com.azure.resourcemanager.resources.models.ResourceGroups;
import com.sequenceiq.it.cloudbreak.util.azure.AzureResources;

@ExtendWith(MockitoExtension.class)
class AzureResourceManagerActionTest {

    private static final String TAG_KEY = "Cloudera-Environment-Resource-Name";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:tenant:environment:env-id";

    private static final String OTHER_ENV_CRN = "crn:cdp:environments:us-west-1:tenant:environment:other-env-id";

    private static final String RESOURCE_GROUP_ID = "/subscriptions/sub-id/resourceGroups/my-rg";

    private static final String VM_ID = RESOURCE_GROUP_ID + "/providers/Microsoft.Compute/virtualMachines/my-vm";

    @Mock
    private AzureResourceManager azureResourceManager;

    @Mock
    private ResourceGroups resourceGroups;

    @Mock
    private GenericResources genericResources;

    @InjectMocks
    private AzureResourceManagerAction underTest;

    @BeforeEach
    void setUp() {
        lenient().when(azureResourceManager.resourceGroups()).thenReturn(resourceGroups);
        lenient().when(azureResourceManager.genericResources()).thenReturn(genericResources);
    }

    @Test
    void testTaggedResourceGroupsAreReturned() {
        Map<String, String> tags = Map.of(TAG_KEY, ENV_CRN);
        ResourceGroup tagged = resourceGroup(RESOURCE_GROUP_ID, tags);
        ResourceGroup otherEnvironment = resourceGroup("/subscriptions/sub-id/resourceGroups/other-rg", Map.of(TAG_KEY, OTHER_ENV_CRN));
        ResourceGroup untagged = resourceGroup("/subscriptions/sub-id/resourceGroups/untagged-rg", Map.of());
        ResourceGroup nullTags = resourceGroup("/subscriptions/sub-id/resourceGroups/null-tags-rg", null);
        mockResourceGroups(tagged, otherEnvironment, untagged, nullTags);

        Map<String, Map<String, String>> result =
                underTest.getResourcesAndTagsByEnvironmentCrnAndResourceTypes(ENV_CRN, List.of(AzureResources.AZURE_RESOURCE_GROUP));

        assertThat(result).containsExactly(entry(RESOURCE_GROUP_ID, tags));
        verifyNoInteractions(genericResources);
    }

    @Test
    void testResourceGroupsAndGenericResourcesAreReturnedTogether() {
        Map<String, String> tags = Map.of(TAG_KEY, ENV_CRN);
        mockResourceGroups(resourceGroup(RESOURCE_GROUP_ID, tags));
        GenericResource vm = mock(GenericResource.class);
        when(vm.id()).thenReturn(VM_ID);
        when(vm.type()).thenReturn(AzureResources.AZURE_INSTANCE.getResourceType());
        when(vm.tags()).thenReturn(tags);
        PagedIterable<GenericResource> genericResourceList = mock(PagedIterable.class);
        when(genericResourceList.iterator()).thenReturn(List.of(vm).iterator());
        when(genericResources.list()).thenReturn(genericResourceList);

        Map<String, Map<String, String>> result = underTest.getResourcesAndTagsByEnvironmentCrnAndResourceTypes(ENV_CRN,
                List.of(AzureResources.AZURE_RESOURCE_GROUP, AzureResources.AZURE_INSTANCE));

        assertThat(result).containsOnly(entry(RESOURCE_GROUP_ID, tags), entry(VM_ID, tags));
    }

    private void mockResourceGroups(ResourceGroup... groups) {
        PagedIterable<ResourceGroup> resourceGroupList = mock(PagedIterable.class);
        when(resourceGroupList.iterator()).thenReturn(List.of(groups).iterator());
        when(resourceGroups.list()).thenReturn(resourceGroupList);
    }

    private static ResourceGroup resourceGroup(String id, Map<String, String> tags) {
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        lenient().when(resourceGroup.id()).thenReturn(id);
        when(resourceGroup.tags()).thenReturn(tags);
        return resourceGroup;
    }
}
