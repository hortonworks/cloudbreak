package com.sequenceiq.cloudbreak.cloud.azure.tag;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClientService;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.model.CloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.CloudResource;
import com.sequenceiq.common.api.type.ResourceType;
import com.sequenceiq.common.model.DefaultApplicationTag;

@ExtendWith(MockitoExtension.class)
class AzureSingleResourceTagUpdateStrategyTest {

    private static final String RESOURCE_REFERENCE = "resourceReference";

    private static final String RESOURCE_NAME = "resourceName";

    private static final String STACK_CRN = "crn:cdp:datahub:us-west-1:tenant:cluster:stack-1";

    private static final String OTHER_STACK_CRN = "crn:cdp:datahub:us-west-1:tenant:cluster:stack-2";

    private static final String RESOURCE_CRN_TAG_KEY = DefaultApplicationTag.RESOURCE_CRN.key();

    private static final Map<String, String> USER_DEFINED_TAGS = Map.of("custom", "value");

    private static final Map<String, String> EXISTING_TAGS = Map.of("existingKey", "existingValue");

    @Mock
    private AuthenticatedContext authenticatedContext;

    @Mock
    private CloudContext cloudContext;

    @Mock
    private CloudCredential cloudCredential;

    @Mock
    private AzureClientService azureClientService;

    @Mock
    private AzureClient azureClient;

    @InjectMocks
    private AzureSingleResourceTagUpdateStrategy underTest;

    @BeforeEach
    void setUp() {
        lenient().when(authenticatedContext.getCloudContext()).thenReturn(cloudContext);
        lenient().when(authenticatedContext.getCloudCredential()).thenReturn(cloudCredential);
        lenient().when(cloudContext.getCrn()).thenReturn(STACK_CRN);
    }

    private static Stream<Arguments> resourceTypes() {
        return Stream.of(
                resourceTypeArgs(ResourceType.AZURE_INSTANCE, false, AzureClient::getVirtualMachineTags, AzureClient::updateVirtualMachineTags),
                resourceTypeArgs(ResourceType.AZURE_DISK, false, AzureClient::getDiskTags, AzureClient::updateDiskTags),
                resourceTypeArgs(ResourceType.AZURE_LOAD_BALANCER, false, AzureClient::getLoadBalancerTags, AzureClient::updateLoadBalancerTags),
                resourceTypeArgs(ResourceType.AZURE_NETWORK_INTERFACE, false,
                        AzureClient::getNetworkInterfaceTags, AzureClient::updateNetworkInterfaceTags),
                resourceTypeArgs(ResourceType.AZURE_SECURITY_GROUP, false,
                        AzureClient::getNetworkSecurityGroupTags, AzureClient::updateNetworkSecurityGroupTags),
                resourceTypeArgs(ResourceType.AZURE_PUBLIC_IP, false, AzureClient::getPublicIpTags, AzureClient::updatePublicIpTags),
                resourceTypeArgs(ResourceType.AZURE_AVAILABILITY_SET, false,
                        AzureClient::getAvailabilitySetTags, AzureClient::updateAvailabilitySetTags),
                resourceTypeArgs(ResourceType.AZURE_RESOURCE_GROUP, true, AzureClient::getResourceGroupTags, AzureClient::updateResourceGroupTags));
    }

    private static Arguments resourceTypeArgs(ResourceType type, boolean nameBased,
            BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        return Arguments.of(type, nameBased, tagGetter, tagUpdater);
    }

    @ParameterizedTest
    @MethodSource("resourceTypes")
    void testDeleteTags(ResourceType type, boolean nameBased, BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        String resourceId = nameBased ? RESOURCE_NAME : RESOURCE_REFERENCE;
        CloudResource cloudResource = buildResource(type, nameBased, resourceId);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(tagGetter.apply(azureClient, resourceId)).thenReturn(withOwnerTag(type, EXISTING_TAGS));

        underTest.deleteTags(authenticatedContext, cloudResource, Set.of("existingKey"));

        tagUpdater.update(verify(azureClient), resourceId, withOwnerTag(type, Map.of()));
    }

    @ParameterizedTest
    @MethodSource("resourceTypes")
    void testDeleteTagsSkipWhenKeyNotPresent(ResourceType type, boolean nameBased,
            BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        String resourceId = nameBased ? RESOURCE_NAME : RESOURCE_REFERENCE;
        CloudResource cloudResource = buildResource(type, nameBased, resourceId);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(tagGetter.apply(azureClient, resourceId)).thenReturn(withOwnerTag(type, Map.of("otherKey", "otherValue")));

        underTest.deleteTags(authenticatedContext, cloudResource, Set.of("existingKey"));

        tagUpdater.update(verify(azureClient, times(0)), resourceId, Map.of());
    }

    @ParameterizedTest
    @MethodSource("resourceTypes")
    void testUpdateTags(ResourceType type, boolean nameBased, BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        String resourceId = nameBased ? RESOURCE_NAME : RESOURCE_REFERENCE;
        CloudResource cloudResource = buildResource(type, nameBased, resourceId);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(tagGetter.apply(azureClient, resourceId)).thenReturn(withOwnerTag(type, Map.of()));

        underTest.updateTags(authenticatedContext, cloudResource, USER_DEFINED_TAGS);

        tagUpdater.update(verify(azureClient), resourceId, withOwnerTag(type, USER_DEFINED_TAGS));
    }

    @ParameterizedTest
    @MethodSource("resourceTypes")
    void testUpdateTagsWithoutNewTags(ResourceType type, boolean nameBased,
            BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        String resourceId = nameBased ? RESOURCE_NAME : RESOURCE_REFERENCE;
        CloudResource cloudResource = buildResource(type, nameBased, resourceId);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(tagGetter.apply(azureClient, resourceId)).thenReturn(withOwnerTag(type, USER_DEFINED_TAGS));

        underTest.updateTags(authenticatedContext, cloudResource, USER_DEFINED_TAGS);

        tagUpdater.update(verify(azureClient, times(0)), resourceId, USER_DEFINED_TAGS);
    }

    @ParameterizedTest
    @MethodSource("resourceTypes")
    void testUpdateTagsSkippedWhenIdIsNull(ResourceType type, boolean nameBased,
            BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        CloudResource cloudResource = buildResource(type, nameBased, null);

        underTest.updateTags(authenticatedContext, cloudResource, USER_DEFINED_TAGS);

        verifyNoInteractions(azureClient);
    }

    @ParameterizedTest
    @MethodSource("resourceTypes")
    void testDeleteTagsSkippedWhenIdIsNull(ResourceType type, boolean nameBased,
            BiFunction<AzureClient, String, Map<String, String>> tagGetter, TagUpdater tagUpdater) {
        CloudResource cloudResource = buildResource(type, nameBased, null);

        underTest.deleteTags(authenticatedContext, cloudResource, Set.of("existingKey"));

        verifyNoInteractions(azureClient);
    }

    @Test
    void testUpdateTagsReplacesExistingTagWithDifferentKeyCase() {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_INSTANCE, false, RESOURCE_REFERENCE);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getVirtualMachineTags(RESOURCE_REFERENCE)).thenReturn(Map.of("owner", "old", "existingKey", "existingValue"));

        underTest.updateTags(authenticatedContext, cloudResource, Map.of("Owner", "new"));

        verify(azureClient).updateVirtualMachineTags(RESOURCE_REFERENCE, Map.of("Owner", "new", "existingKey", "existingValue"));
    }

    @Test
    void testUpdateTagsSkippedWhenTagAlreadyPresentWithDifferentKeyCase() {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_INSTANCE, false, RESOURCE_REFERENCE);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getVirtualMachineTags(RESOURCE_REFERENCE)).thenReturn(Map.of("OWNER", "value"));

        underTest.updateTags(authenticatedContext, cloudResource, Map.of("owner", "value"));

        verify(azureClient, never()).updateVirtualMachineTags(any(), any());
    }

    @Test
    void testDeleteTagsRemovesExistingTagWithDifferentKeyCase() {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_INSTANCE, false, RESOURCE_REFERENCE);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getVirtualMachineTags(RESOURCE_REFERENCE)).thenReturn(Map.of("Owner", "value", "existingKey", "existingValue"));

        underTest.deleteTags(authenticatedContext, cloudResource, Set.of("owner"));

        verify(azureClient).updateVirtualMachineTags(RESOURCE_REFERENCE, Map.of("existingKey", "existingValue"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Cloudera-Resource-Name", "cloudera-resource-name"})
    void testResourceGroupTagsUpdatedWhenCreatedForStack(String crnTagKey) {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_RESOURCE_GROUP, true, RESOURCE_NAME);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getResourceGroupTags(RESOURCE_NAME)).thenReturn(Map.of(crnTagKey, STACK_CRN));

        underTest.updateTags(authenticatedContext, cloudResource, USER_DEFINED_TAGS);

        verify(azureClient).updateResourceGroupTags(RESOURCE_NAME, Map.of(crnTagKey, STACK_CRN, "custom", "value"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"Cloudera-Resource-Name", "cloudera-resource-name"})
    void testResourceGroupTagsDeletedWhenCreatedForStack(String crnTagKey) {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_RESOURCE_GROUP, true, RESOURCE_NAME);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getResourceGroupTags(RESOURCE_NAME)).thenReturn(Map.of(crnTagKey, STACK_CRN, "existingKey", "existingValue"));

        underTest.deleteTags(authenticatedContext, cloudResource, Set.of("existingKey"));

        verify(azureClient).updateResourceGroupTags(RESOURCE_NAME, Map.of(crnTagKey, STACK_CRN));
    }

    @ParameterizedTest
    @MethodSource("resourceGroupsNotCreatedForStack")
    void testResourceGroupTagsNotUpdatedWhenNotCreatedForStack(String stackCrn, Map<String, String> resourceGroupTags) {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_RESOURCE_GROUP, true, RESOURCE_NAME);
        when(cloudContext.getCrn()).thenReturn(stackCrn);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getResourceGroupTags(RESOURCE_NAME)).thenReturn(resourceGroupTags);

        underTest.updateTags(authenticatedContext, cloudResource, USER_DEFINED_TAGS);

        verify(azureClient, never()).updateResourceGroupTags(any(), any());
    }

    @ParameterizedTest
    @MethodSource("resourceGroupsNotCreatedForStack")
    void testResourceGroupTagsNotDeletedWhenNotCreatedForStack(String stackCrn, Map<String, String> resourceGroupTags) {
        CloudResource cloudResource = buildResource(ResourceType.AZURE_RESOURCE_GROUP, true, RESOURCE_NAME);
        when(cloudContext.getCrn()).thenReturn(stackCrn);
        when(azureClientService.getClient(cloudContext, cloudCredential)).thenReturn(azureClient);
        when(azureClient.getResourceGroupTags(RESOURCE_NAME)).thenReturn(resourceGroupTags);

        underTest.deleteTags(authenticatedContext, cloudResource, Set.of("custom"));

        verify(azureClient, never()).updateResourceGroupTags(any(), any());
    }

    private static Stream<Arguments> resourceGroupsNotCreatedForStack() {
        return Stream.of(
                Arguments.of(STACK_CRN, Map.of(RESOURCE_CRN_TAG_KEY, OTHER_STACK_CRN, "custom", "value")),
                Arguments.of(STACK_CRN, Map.of("custom", "value")),
                Arguments.of(null, Map.of(RESOURCE_CRN_TAG_KEY, STACK_CRN, "custom", "value")));
    }

    private Map<String, String> withOwnerTag(ResourceType type, Map<String, String> tags) {
        Map<String, String> result = new HashMap<>(tags);
        if (type == ResourceType.AZURE_RESOURCE_GROUP) {
            result.put(RESOURCE_CRN_TAG_KEY, STACK_CRN);
        }
        return result;
    }

    private CloudResource buildResource(ResourceType type, boolean nameBased, String resourceId) {
        // CloudResource requires a non-null name, so a blank name is used in place of a null one to exercise the
        // "resource ID is missing" scenario for name-based resources (e.g. resource groups).
        String name = nameBased ? (resourceId == null ? " " : resourceId) : type.name().toLowerCase();
        return CloudResource.builder()
                .withType(type)
                .withName(name)
                .withInstanceId(null)
                .withReference(nameBased ? RESOURCE_REFERENCE : resourceId)
                .withParameters(Collections.emptyMap())
                .build();
    }

    @FunctionalInterface
    private interface TagUpdater {
        void update(AzureClient azureClient, String resourceId, Map<String, String> tags);
    }
}
