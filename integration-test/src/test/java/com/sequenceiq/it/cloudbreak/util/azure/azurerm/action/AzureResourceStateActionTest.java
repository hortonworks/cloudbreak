package com.sequenceiq.it.cloudbreak.util.azure.azurerm.action;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.azure.core.http.HttpResponse;
import com.azure.core.management.exception.ManagementException;
import com.azure.resourcemanager.AzureResourceManager;
import com.azure.resourcemanager.resources.models.GenericResource;
import com.azure.resourcemanager.resources.models.GenericResources;
import com.azure.resourcemanager.resources.models.ResourceGroup;
import com.azure.resourcemanager.resources.models.ResourceGroups;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;

@ExtendWith(MockitoExtension.class)
class AzureResourceStateActionTest {

    private static final String EXISTS = "EXISTS";

    private static final String RESOURCE_GROUP_NAME = "my-rg";

    private static final String RESOURCE_GROUP_ID = "/subscriptions/sub-id/resourceGroups/" + RESOURCE_GROUP_NAME;

    private static final String VM_ID = RESOURCE_GROUP_ID + "/providers/Microsoft.Compute/virtualMachines/my-vm";

    private static final String DISK_ID = RESOURCE_GROUP_ID + "/providers/Microsoft.Compute/disks/my-disk";

    private static final int BAD_REQUEST = 400;

    private static final int UNAUTHORIZED = 401;

    private static final int FORBIDDEN = 403;

    private static final int NOT_FOUND = 404;

    private static final int TOO_MANY_REQUESTS = 429;

    private static final int INTERNAL_SERVER_ERROR = 500;

    private static final int SERVICE_UNAVAILABLE = 503;

    @Mock
    private AzureResourceManager azureResourceManager;

    @Mock
    private ResourceGroups resourceGroups;

    @Mock
    private GenericResources genericResources;

    @InjectMocks
    private AzureResourceStateAction underTest;

    @BeforeEach
    void setUp() {
        lenient().when(azureResourceManager.resourceGroups()).thenReturn(resourceGroups);
        lenient().when(azureResourceManager.genericResources()).thenReturn(genericResources);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            RESOURCE_GROUP_ID,
            "/subscriptions/sub-id/resourcegroups/" + RESOURCE_GROUP_NAME,
            "/SUBSCRIPTIONS/sub-id/RESOURCEGROUPS/" + RESOURCE_GROUP_NAME,
            "/Subscriptions/sub-id/ResourceGroups/" + RESOURCE_GROUP_NAME
    })
    void testResourceGroupIdIsRoutedToResourceGroupsCaseInsensitively(String resourceGroupId) {
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenReturn(true);
        when(resourceGroups.getByName(RESOURCE_GROUP_NAME)).thenReturn(resourceGroup);
        when(resourceGroup.provisioningState()).thenReturn("Succeeded");

        assertThat(underTest.getStatesOfExistingResources(List.of(resourceGroupId))).containsExactly(entry(resourceGroupId, "Succeeded"));
        verifyNoInteractions(genericResources);
    }

    @Test
    void testResourceGroupWithoutProvisioningStateExists() {
        ResourceGroup resourceGroup = mock(ResourceGroup.class);
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenReturn(true);
        when(resourceGroups.getByName(RESOURCE_GROUP_NAME)).thenReturn(resourceGroup);

        assertThat(underTest.getStatesOfExistingResources(List.of(RESOURCE_GROUP_ID))).containsExactly(entry(RESOURCE_GROUP_ID, EXISTS));
    }

    @Test
    void testNotContainedResourceGroupIsGone() {
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenReturn(false);

        assertThat(underTest.getStatesOfExistingResources(List.of(RESOURCE_GROUP_ID))).isEmpty();
        verify(resourceGroups, never()).getByName(RESOURCE_GROUP_NAME);
    }

    @Test
    void testResourceGroupDeletedBetweenContainAndGetIsGone() {
        ManagementException notFound = managementException(NOT_FOUND);
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenReturn(true);
        when(resourceGroups.getByName(RESOURCE_GROUP_NAME)).thenThrow(notFound);

        assertThat(underTest.getStatesOfExistingResources(List.of(RESOURCE_GROUP_ID))).isEmpty();
    }

    @Test
    void testResourceGroupTransientErrorIsRethrown() {
        ManagementException exception = managementException(TOO_MANY_REQUESTS);
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(RESOURCE_GROUP_ID))).isSameAs(exception);
    }

    @Test
    void testResourceGroupNonTransientErrorThrowsTestFailException() {
        ManagementException exception = managementException(FORBIDDEN);
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(RESOURCE_GROUP_ID)))
                .isInstanceOf(TestFailException.class)
                .hasCause(exception);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            VM_ID,
            RESOURCE_GROUP_ID + "/",
            "/subscriptions/sub-id",
            "/subscriptions/sub-id/resourceGroups/" + RESOURCE_GROUP_NAME + "/providers/Microsoft.Network/networkSecurityGroups/resourceGroups"
    })
    void testNonResourceGroupIdIsRoutedToGenericResources(String resourceId) {
        GenericResource resource = mock(GenericResource.class);
        when(genericResources.getById(resourceId)).thenReturn(resource);
        when(resource.properties()).thenReturn(Map.of("provisioningState", "Succeeded"));

        assertThat(underTest.getStatesOfExistingResources(List.of(resourceId))).containsExactly(entry(resourceId, "Succeeded"));
        verifyNoInteractions(resourceGroups);
    }

    @Test
    void testProvisioningStateIsReadFromProperties() {
        GenericResource resource = mock(GenericResource.class);
        when(genericResources.getById(VM_ID)).thenReturn(resource);
        when(resource.properties()).thenReturn(Map.of("provisioningState", "Deleting", "vmId", "1234"));

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID))).containsExactly(entry(VM_ID, "Deleting"));
    }

    @Test
    void testNullPropertiesMeanExists() {
        GenericResource resource = mock(GenericResource.class);
        when(genericResources.getById(VM_ID)).thenReturn(resource);

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID))).containsExactly(entry(VM_ID, EXISTS));
    }

    @Test
    void testPropertiesWithoutProvisioningStateMeanExists() {
        GenericResource resource = mock(GenericResource.class);
        when(genericResources.getById(VM_ID)).thenReturn(resource);
        when(resource.properties()).thenReturn(Map.of("vmId", "1234"));

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID))).containsExactly(entry(VM_ID, EXISTS));
    }

    @Test
    void testNullProvisioningStateMeansExists() {
        GenericResource resource = mock(GenericResource.class);
        Map<String, Object> properties = new HashMap<>();
        properties.put("provisioningState", null);
        when(genericResources.getById(VM_ID)).thenReturn(resource);
        when(resource.properties()).thenReturn(properties);

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID))).containsExactly(entry(VM_ID, EXISTS));
    }

    @Test
    void testNonMapPropertiesMeanExists() {
        GenericResource resource = mock(GenericResource.class);
        when(genericResources.getById(VM_ID)).thenReturn(resource);
        when(resource.properties()).thenReturn("not a map");

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID))).containsExactly(entry(VM_ID, EXISTS));
    }

    @Test
    void testNotFoundGenericResourceIsGone() {
        ManagementException notFound = managementException(NOT_FOUND);
        when(genericResources.getById(VM_ID)).thenThrow(notFound);

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {TOO_MANY_REQUESTS, INTERNAL_SERVER_ERROR, SERVICE_UNAVAILABLE})
    void testGenericResourceTransientErrorIsRethrown(int statusCode) {
        ManagementException exception = managementException(statusCode);
        when(genericResources.getById(VM_ID)).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(VM_ID))).isSameAs(exception);
    }

    @ParameterizedTest
    @ValueSource(ints = {BAD_REQUEST, UNAUTHORIZED, FORBIDDEN})
    void testGenericResourceNonTransientErrorThrowsTestFailException(int statusCode) {
        ManagementException exception = managementException(statusCode);
        when(genericResources.getById(VM_ID)).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(VM_ID)))
                .isInstanceOf(TestFailException.class)
                .hasMessageContaining("Status code " + statusCode)
                .hasCause(exception);
    }

    @Test
    void testErrorWithoutResponseIsRethrown() {
        ManagementException exception = new ManagementException("no response", null);
        when(genericResources.getById(VM_ID)).thenThrow(exception);

        assertThatThrownBy(() -> underTest.getStatesOfExistingResources(List.of(VM_ID))).isSameAs(exception);
    }

    @Test
    void testOnlyTheExistingResourcesAreReturned() {
        GenericResource vm = mock(GenericResource.class);
        ManagementException notFound = managementException(NOT_FOUND);
        when(genericResources.getById(VM_ID)).thenReturn(vm);
        when(vm.properties()).thenReturn(Map.of("provisioningState", "Succeeded"));
        when(genericResources.getById(DISK_ID)).thenThrow(notFound);
        when(resourceGroups.contain(RESOURCE_GROUP_NAME)).thenReturn(false);

        assertThat(underTest.getStatesOfExistingResources(List.of(VM_ID, DISK_ID, RESOURCE_GROUP_ID))).containsOnly(entry(VM_ID, "Succeeded"));
    }

    private static ManagementException managementException(int statusCode) {
        HttpResponse response = mock(HttpResponse.class);
        when(response.getStatusCode()).thenReturn(statusCode);
        return new ManagementException("Status code " + statusCode, response);
    }
}
