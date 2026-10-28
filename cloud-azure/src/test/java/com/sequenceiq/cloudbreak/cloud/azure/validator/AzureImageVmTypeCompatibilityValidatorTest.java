package com.sequenceiq.cloudbreak.cloud.azure.validator;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.azure.resourcemanager.compute.models.HyperVGenerationTypes;
import com.azure.resourcemanager.compute.models.ResourceSkuCapabilities;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.azure.AzureVmCapabilities;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.image.AzureImageHyperVGenerationResolver;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.context.CloudContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudConnectorException;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.cloud.model.InstanceTemplate;
import com.sequenceiq.cloudbreak.cloud.model.Location;
import com.sequenceiq.cloudbreak.cloud.model.Region;

@ExtendWith(MockitoExtension.class)
class AzureImageVmTypeCompatibilityValidatorTest {

    private static final String REGION = "westus2";

    private static final String ACCOUNT_ID = "accountId";

    private static final String GEN1_ONLY_VM = "Standard_D2_v2";

    private static final String GEN2_ONLY_VM = "Standard_D2_v6";

    private static final String DUAL_GENERATION_VM = "Standard_D2s_v5";

    private static final String UNKNOWN_VM = "Standard_Whatever";

    private static final String NVME_ONLY_VM = "Standard_D16ds_v6";

    private static final String OTHER_NVME_ONLY_VM = "Standard_E8ds_v6";

    private static final Map<String, String> AZURE_VM_UTILS_PACKAGE_VERSIONS = Map.of("azure-vm-utils", "0.6.0-1.el9");

    @Mock
    private AzureImageHyperVGenerationResolver azureImageHyperVGenerationResolver;

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private AzureImageFormatValidator azureImageFormatValidator;

    @Mock
    private AuthenticatedContext authenticatedContext;

    @Mock
    private AzureClient azureClient;

    @Mock
    private CloudStack cloudStack;

    @Mock
    private Image image;

    @InjectMocks
    private AzureImageVmTypeCompatibilityValidator underTest;

    @BeforeEach
    void setUp() {
        lenient().when(cloudStack.getImage()).thenReturn(image);
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(GEN1_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 2"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN1_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndDualGenerationInstanceTypeThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(DUAL_GENERATION_VM);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGen1ImageAndGen2OnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V1);
        setUpGroups(GEN2_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 1"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN2_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen1ImageAndDualGenerationInstanceTypeThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V1);
        setUpGroups(DUAL_GENERATION_VM);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenOnlyOneOfSeveralGroupsIsIncompatibleThenOnlyThatOneIsReported() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(DUAL_GENERATION_VM, GEN1_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains(GEN1_ONLY_VM), exception.getMessage());
        assertTrue(!exception.getMessage().contains(DUAL_GENERATION_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndNvmeOnlyInstanceTypeThenRejectedAsGen1() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroups(DUAL_GENERATION_VM, NVME_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 1"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
        assertFalse(exception.getMessage().contains("(" + DUAL_GENERATION_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndGen2OnlyInstanceTypeThenRejectedAsGen1() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroups(GEN1_ONLY_VM, GEN2_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 1"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + GEN2_ONLY_VM + ")"), exception.getMessage());
        assertFalse(exception.getMessage().contains("(" + GEN1_ONLY_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndGen1OnlyInstanceTypeThenAccepted() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroups(GEN1_ONLY_VM);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndScsiCapableInstanceTypeThenAccepted() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroups(DUAL_GENERATION_VM);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndNvmeOnlyFallbackAndFallbackEnabledThenRejectedAsGen1() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 1"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndNvmeOnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndMixedNvmeOnlyAndScsiFallbackAndFallbackEnabledThenNvmeOnlyRejectedAsGen1() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM, OTHER_NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 1"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + OTHER_NVME_ONLY_VM + ")"), exception.getMessage());
        assertFalse(exception.getMessage().contains("mixes NVMe-only"), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndCapabilitiesAreNotReportedThenAccepted() {
        setUpAzureClient();
        setUpUntaggedImage();
        setUpGroups(UNKNOWN_VM);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenStackHasNoImageThenSkippedWithoutCallingAzure() {
        when(cloudStack.getImage()).thenReturn(null);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));

        verify(azureClient, never()).getHostCapabilities(anyString());
        verifyNoInteractions(azureImageHyperVGenerationResolver);
    }

    @Test
    void testValidateWhenInstanceTypeCapabilitiesAreNotReportedThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(UNKNOWN_VM);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenCapabilityFetchFailsThenAccepted() {
        setUpCloudContext();
        when(authenticatedContext.getParameter(AzureClient.class)).thenReturn(azureClient);
        when(azureClient.getHostCapabilities(REGION)).thenThrow(new RuntimeException("Azure is having a bad day"));
        when(cloudStack.getGroups()).thenReturn(List.of(mock(Group.class)));

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenCapabilitiesAreNullThenAccepted() {
        setUpCloudContext();
        when(authenticatedContext.getParameter(AzureClient.class)).thenReturn(azureClient);
        when(azureClient.getHostCapabilities(REGION)).thenReturn(null);
        when(cloudStack.getGroups()).thenReturn(List.of(mock(Group.class)));

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));

        verify(entitlementService, never()).isFallbackInstanceTypeEnabled(anyString());
    }

    @Test
    void testValidateWhenStackHasNoGroupsThenSkippedWithoutCallingAzure() {
        when(cloudStack.getGroups()).thenReturn(List.of());

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));

        verify(azureClient, never()).getHostCapabilities(anyString());
    }

    @Test
    void testValidateWhenCloudContextHasNoLocationThenSkippedWithoutCallingAzure() {
        when(cloudStack.getGroups()).thenReturn(List.of(mock(Group.class)));
        CloudContext cloudContext = mock(CloudContext.class);
        when(authenticatedContext.getCloudContext()).thenReturn(cloudContext);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));

        verify(azureClient, never()).getHostCapabilities(anyString());
    }

    @Test
    void testValidateWhenCloudContextHasNoRegionThenSkippedWithoutCallingAzure() {
        when(cloudStack.getGroups()).thenReturn(List.of(mock(Group.class)));
        CloudContext cloudContext = mock(CloudContext.class);
        when(cloudContext.getLocation()).thenReturn(Location.location(null));
        when(authenticatedContext.getCloudContext()).thenReturn(cloudContext);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));

        verify(azureClient, never()).getHostCapabilities(anyString());
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyFallbackAndFallbackEnabledThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, GEN1_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("(" + GEN1_ONLY_VM + ")"), exception.getMessage());
        assertTrue(!exception.getMessage().contains("(" + DUAL_GENERATION_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, GEN1_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGen2ImageAndCompatibleFallbacksAndFallbackEnabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, GEN2_ONLY_VM, DUAL_GENERATION_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenFallbackCapabilitiesAreNotReportedThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, UNKNOWN_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGen2ManagedImageAndNvmeOnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(DUAL_GENERATION_VM, NVME_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller"), exception.getMessage());
        assertTrue(exception.getMessage().contains("Azure Marketplace or Azure Compute Gallery image"), exception.getMessage());
        assertTrue(exception.getMessage().contains("azure-vm-utils"), exception.getMessage());
        assertFalse(exception.getMessage().contains("CDP_AZURE_IMAGE_GALLERY"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
        assertFalse(exception.getMessage().contains("(" + DUAL_GENERATION_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2GalleryImageAndNvmeOnlyInstanceTypeThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(NVME_ONLY_VM);
        when(azureImageFormatValidator.isGalleryImageFormat(image)).thenReturn(true);
        when(image.getPackageVersions()).thenReturn(AZURE_VM_UTILS_PACKAGE_VERSIONS);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGen2MarketplaceImageAndNvmeOnlyInstanceTypeThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(NVME_ONLY_VM);
        when(azureImageFormatValidator.isMarketplaceImageFormat(image)).thenReturn(true);
        when(image.getPackageVersions()).thenReturn(AZURE_VM_UTILS_PACKAGE_VERSIONS);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGen2GalleryImageWithoutAzureVmUtilsAndNvmeOnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(NVME_ONLY_VM);
        when(azureImageFormatValidator.isGalleryImageFormat(image)).thenReturn(true);
        when(image.getPackageVersions()).thenReturn(Map.of("salt", "3006.9"));

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("azure-vm-utils"), exception.getMessage());
        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2MarketplaceImageWithBlankAzureVmUtilsVersionAndNvmeOnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(NVME_ONLY_VM);
        when(azureImageFormatValidator.isMarketplaceImageFormat(image)).thenReturn(true);
        when(image.getPackageVersions()).thenReturn(Map.of("azure-vm-utils", " "));

        assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGen2ManagedImageWithAzureVmUtilsAndNvmeOnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroups(NVME_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen1GalleryImageAndNvmeOnlyInstanceTypeThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V1);
        setUpGroups(NVME_ONLY_VM);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("is Generation 1"), exception.getMessage());
        verify(azureImageFormatValidator, never()).isGalleryImageFormat(image);
    }

    @Test
    void testValidateWhenGen2ManagedImageAndNvmeOnlyFallbackAndFallbackEnabledThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("(" + NVME_ONLY_VM + ")"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ManagedImageAndNvmeOnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGalleryImageAndFallbackMixesNvmeOnlyAndScsiCapableAndFallbackEnabledThenRejected() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpNvmeCapableImage();
        setUpGroupWithFallbacks(NVME_ONLY_VM, DUAL_GENERATION_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        CloudConnectorException exception = assertThrows(CloudConnectorException.class, () -> underTest.validate(authenticatedContext, cloudStack));

        assertTrue(exception.getMessage().contains("Instance group group-" + NVME_ONLY_VM + " mixes NVMe-only and SCSI-capable instance types"),
                exception.getMessage());
        assertTrue(exception.getMessage().contains(NVME_ONLY_VM + ", " + DUAL_GENERATION_VM), exception.getMessage());
        assertTrue(exception.getMessage().contains("must either all be NVMe-only or all support SCSI"), exception.getMessage());
    }

    @Test
    void testValidateWhenGalleryImageAndFallbackMixesNvmeOnlyAndScsiCapableAndFallbackDisabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpNvmeCapableImage();
        setUpGroupWithFallbacks(NVME_ONLY_VM, DUAL_GENERATION_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGalleryImageAndAllFallbacksNvmeOnlyAndFallbackEnabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpNvmeCapableImage();
        setUpGroupWithFallbacks(NVME_ONLY_VM, OTHER_NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGalleryImageAndAllFallbacksScsiCapableAndFallbackEnabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpNvmeCapableImage();
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, GEN2_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testValidateWhenGalleryImageAndNvmeOnlyPrimaryWithUnknownFallbackAndFallbackEnabledThenAccepted() {
        setUpAzureClient();
        setUpImageGeneration(HyperVGenerationTypes.V2);
        setUpNvmeCapableImage();
        setUpGroupWithFallbacks(NVME_ONLY_VM, UNKNOWN_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(authenticatedContext, cloudStack));
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenPrimaryIsNvmeOnlyThenReported() {
        setUpAzureClient();
        setUpGroups(DUAL_GENERATION_VM, NVME_ONLY_VM);

        List<String> result = underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack);

        assertEquals(List.of("group-" + NVME_ONLY_VM + " (" + NVME_ONLY_VM + ")"), result);
        verifyNoInteractions(azureImageHyperVGenerationResolver);
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenAllScsiCapableThenEmpty() {
        setUpAzureClient();
        setUpGroups(DUAL_GENERATION_VM, GEN1_ONLY_VM, UNKNOWN_VM);

        assertTrue(underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack).isEmpty());
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenNvmeOnlyFallbackAndFallbackEnabledThenReported() {
        setUpAzureClient();
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        List<String> result = underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack);

        assertEquals(List.of("group-" + DUAL_GENERATION_VM + " (" + NVME_ONLY_VM + ")"), result);
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenNvmeOnlyFallbackAndFallbackDisabledThenEmpty() {
        setUpAzureClient();
        setUpGroupWithFallbacks(DUAL_GENERATION_VM, NVME_ONLY_VM);
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertTrue(underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack).isEmpty());
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenCapabilityFetchFailsThenEmpty() {
        setUpCloudContext();
        when(authenticatedContext.getParameter(AzureClient.class)).thenReturn(azureClient);
        when(azureClient.getHostCapabilities(REGION)).thenThrow(new RuntimeException("Azure is having a bad day"));
        when(cloudStack.getGroups()).thenReturn(List.of(mock(Group.class)));

        assertTrue(underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack).isEmpty());

        verify(entitlementService, never()).isFallbackInstanceTypeEnabled(anyString());
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenStackHasNoGroupsThenEmptyWithoutCallingAzure() {
        when(cloudStack.getGroups()).thenReturn(List.of());

        assertTrue(underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack).isEmpty());

        verify(azureClient, never()).getHostCapabilities(anyString());
    }

    @Test
    void testCollectNvmeOnlyInstanceTypesWhenCloudContextHasNoRegionThenEmptyWithoutCallingAzure() {
        when(cloudStack.getGroups()).thenReturn(List.of(mock(Group.class)));
        CloudContext cloudContext = mock(CloudContext.class);
        when(cloudContext.getLocation()).thenReturn(Location.location(null));
        when(authenticatedContext.getCloudContext()).thenReturn(cloudContext);

        assertTrue(underTest.collectNvmeOnlyInstanceTypes(authenticatedContext, cloudStack).isEmpty());

        verify(azureClient, never()).getHostCapabilities(anyString());
    }

    private void setUpNvmeCapableImage() {
        when(azureImageFormatValidator.isGalleryImageFormat(image)).thenReturn(true);
        when(image.getPackageVersions()).thenReturn(AZURE_VM_UTILS_PACKAGE_VERSIONS);
    }

    private void setUpGroupWithFallbacks(String flavor, String... fallbacks) {
        InstanceTemplate template = mock(InstanceTemplate.class);
        when(template.getFlavor()).thenReturn(flavor);
        lenient().when(template.getFallbackInstanceTypes()).thenReturn(List.of(fallbacks));
        Group group = mock(Group.class);
        when(group.getReferenceInstanceTemplate()).thenReturn(template);
        lenient().when(group.getName()).thenReturn("group-" + flavor);
        when(cloudStack.getGroups()).thenReturn(List.of(group));
    }

    private void setUpUntaggedImage() {
        when(azureImageHyperVGenerationResolver.resolve(image)).thenReturn(Optional.empty());
    }

    private void setUpImageGeneration(HyperVGenerationTypes generation) {
        when(azureImageHyperVGenerationResolver.resolve(image)).thenReturn(Optional.of(generation));
    }

    private void setUpAzureClient() {
        setUpCloudContext();
        Map<String, AzureVmCapabilities> capabilities = Map.of(
                GEN1_ONLY_VM, capabilitiesWithGenerations("V1"),
                GEN2_ONLY_VM, capabilitiesWithGenerations("V2"),
                DUAL_GENERATION_VM, capabilitiesWithGenerations("V1,V2"),
                NVME_ONLY_VM, nvmeOnlyCapabilities(),
                OTHER_NVME_ONLY_VM, nvmeOnlyCapabilities());
        when(authenticatedContext.getParameter(AzureClient.class)).thenReturn(azureClient);
        when(azureClient.getHostCapabilities(REGION)).thenReturn(capabilities);
    }

    private void setUpGroups(String... flavors) {
        List<Group> groups = List.of(flavors).stream().map(flavor -> {
            InstanceTemplate template = mock(InstanceTemplate.class);
            when(template.getFlavor()).thenReturn(flavor);
            Group group = mock(Group.class);
            when(group.getReferenceInstanceTemplate()).thenReturn(template);
            // Only queried for the groups that turn out to be incompatible.
            lenient().when(group.getName()).thenReturn("group-" + flavor);
            return group;
        }).toList();
        when(cloudStack.getGroups()).thenReturn(groups);
    }

    private AzureVmCapabilities capabilitiesWithGenerations(String hyperVGenerations) {
        ResourceSkuCapabilities skuCapability = mock(ResourceSkuCapabilities.class);
        when(skuCapability.name()).thenReturn("HyperVGenerations");
        when(skuCapability.value()).thenReturn(hyperVGenerations);
        return new AzureVmCapabilities(null, List.of(skuCapability));
    }

    private AzureVmCapabilities nvmeOnlyCapabilities() {
        ResourceSkuCapabilities hyperVGenerations = mock(ResourceSkuCapabilities.class);
        when(hyperVGenerations.name()).thenReturn("HyperVGenerations");
        when(hyperVGenerations.value()).thenReturn("V2");
        ResourceSkuCapabilities diskControllerTypes = mock(ResourceSkuCapabilities.class);
        when(diskControllerTypes.name()).thenReturn("DiskControllerTypes");
        when(diskControllerTypes.value()).thenReturn("NVMe");
        return new AzureVmCapabilities(null, List.of(hyperVGenerations, diskControllerTypes));
    }

    private void setUpCloudContext() {
        CloudContext cloudContext = mock(CloudContext.class);
        when(cloudContext.getLocation()).thenReturn(Location.location(Region.region(REGION)));
        lenient().when(cloudContext.getAccountId()).thenReturn(ACCOUNT_ID);
        when(authenticatedContext.getCloudContext()).thenReturn(cloudContext);
    }
}
