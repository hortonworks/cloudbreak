package com.sequenceiq.datalake.service.sdx;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_TAG;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImageV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.InstanceGroupV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.InstanceTemplateV4Request;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.environment.api.v1.credential.model.response.CredentialResponse;
import com.sequenceiq.environment.api.v1.environment.model.response.CompactRegionResponse;
import com.sequenceiq.environment.api.v1.environment.model.response.DetailedEnvironmentResponse;
import com.sequenceiq.sdx.api.model.VmTypeMetaJson;
import com.sequenceiq.sdx.api.model.VmTypeResponse;

@ExtendWith(MockitoExtension.class)
class SdxHyperVGenerationValidatorTest {

    private static final String CREDENTIAL_CRN = "crn:cdp:environments:us-west-1:acc:credential:1234";

    private static final String REGION = "westus2";

    private static final String ACCOUNT_ID = "acc";

    private static final String GEN1_ONLY_VM = "Standard_D2_v2";

    private static final String GEN2_ONLY_VM = "Standard_D2_v6";

    private static final String DUAL_GENERATION_VM = "Standard_D2s_v5";

    private static final String UNKNOWN_VM = "Standard_Whatever";

    private static final String NVME_ONLY_VM = "Standard_E8s_v6";

    private static final String NVME_ONLY_DUAL_GENERATION_VM = "Standard_NvmeOnly_dualgen";

    private static final String SCSI_ONLY_VM = "Standard_E16ds_v5";

    private static final String OTHER_NVME_ONLY_VM = "Standard_E16s_v6";

    private static final String SCSI_AND_NVME_VM = "Standard_E8ds_v5";

    private static final String MARKETPLACE_IMAGE = "cloudera:cdp:rhel9:2.0.0";

    private static final String GALLERY_IMAGE = "/subscriptions/sub/resourceGroups/rg/providers/Microsoft.Compute/galleries/gal/images/def/versions/1.0.0";

    private static final String REGION_VHD_IMAGE = "https://cdpimagestorage.blob.core.windows.net/images/cdp-image.vhd";

    @Mock
    private SdxRecommendationService sdxRecommendationService;

    @Mock
    private EntitlementService entitlementService;

    @InjectMocks
    private SdxHyperVGenerationValidator underTest;

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyInstanceTypeThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(GEN1_ONLY_VM), image("2"), null));

        assertTrue(exception.getMessage().contains("generation V2"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN1_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndDualGenerationInstanceTypeThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(DUAL_GENERATION_VM), image("2"), null));
    }

    @Test
    void testValidateWhenGen1ImageAndGen2OnlyInstanceTypeThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(GEN2_ONLY_VM), image("1"), null));

        assertTrue(exception.getMessage().contains("generation V1"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN2_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenOnlyOneOfSeveralInstanceGroupsIsIncompatibleThenOnlyThatOneIsReported() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(DUAL_GENERATION_VM, GEN1_ONLY_VM), image("2"), null));

        assertTrue(exception.getMessage().contains(GEN1_ONLY_VM), exception.getMessage());
        assertTrue(!exception.getMessage().contains(DUAL_GENERATION_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndNvmeOnlyInstanceTypeThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(SCSI_AND_NVME_VM, NVME_ONLY_DUAL_GENERATION_VM), image(null), null));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_DUAL_GENERATION_VM
                        + " (group-" + NVME_ONLY_DUAL_GENERATION_VM + ")."),
                exception.getMessage());
        assertTrue(!exception.getMessage().contains(SCSI_AND_NVME_VM), exception.getMessage());
        verify(entitlementService, never()).isAzureImageGalleryEnabled(anyString());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndGen1CapableInstanceTypesThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(GEN1_ONLY_VM, DUAL_GENERATION_VM), image(null), null));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndGen2OnlyInstanceTypeThenBadRequestAsGeneration1Image() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(DUAL_GENERATION_VM, GEN2_ONLY_VM), image(null), null));

        assertTrue(exception.getMessage().contains("generation V1"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN2_ONLY_VM + " (group-" + GEN2_ONLY_VM + ", supports V2)"), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndScsiCapableInstanceTypesThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(SCSI_AND_NVME_VM, SCSI_ONLY_VM), image(null), null));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndNvmeOnlyFallbackAndFallbackEnabledThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(SCSI_AND_NVME_VM, NVME_ONLY_DUAL_GENERATION_VM), image(null), null));

        assertTrue(exception.getMessage().contains(NVME_ONLY_DUAL_GENERATION_VM + " (group-" + SCSI_AND_NVME_VM + " fallback)"), exception.getMessage());
    }

    @Test
    void testValidateWhenNotAzureThenSkippedWithoutFetchingVmTypes() {
        DetailedEnvironmentResponse environment = azureEnvironment();
        environment.setCloudPlatform("AWS");

        underTest.validate(environment, stackRequest(GEN1_ONLY_VM), image("2"), null);

        verify(sdxRecommendationService, never()).getAvailableVmTypes(anyString(), anyString(), any(), any(), anyString());
    }

    @Test
    void testValidateWhenImageIsNullThenSkippedWithoutFetchingVmTypes() {
        underTest.validate(azureEnvironment(), stackRequest(GEN1_ONLY_VM), null, null);

        verify(sdxRecommendationService, never()).getAvailableVmTypes(anyString(), anyString(), any(), any(), anyString());
    }

    @Test
    void testValidateWhenInstanceTypeGenerationsAreNotReportedThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(UNKNOWN_VM), image("2"), null));
    }

    @Test
    void testValidateWhenVmTypeFetchFailsThenAccepted() {
        when(sdxRecommendationService.getAvailableVmTypes(anyString(), anyString(), any(), any(), anyString()))
                .thenThrow(new RuntimeException("Could not reach the environment service"));

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(GEN1_ONLY_VM), image("2"), null));
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyFallbackAndFallbackEnabledThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(DUAL_GENERATION_VM, GEN1_ONLY_VM), image("2"), null));

        assertTrue(exception.getMessage().contains(GEN1_ONLY_VM + " (group-" + DUAL_GENERATION_VM + " fallback"), exception.getMessage());
        assertTrue(!exception.getMessage().contains(DUAL_GENERATION_VM + " ("), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(DUAL_GENERATION_VM, GEN1_ONLY_VM), image("2"), null));
    }

    @Test
    void testValidateWhenGen2ImageAndCompatibleFallbacksAndFallbackEnabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(),
                stackRequestWithFallbacks(DUAL_GENERATION_VM, GEN2_ONLY_VM, DUAL_GENERATION_VM), image("2"), null));
    }

    @Test
    void testValidateWhenFallbackGenerationsAreNotReportedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(DUAL_GENERATION_VM, UNKNOWN_VM), image("2"), null));
    }

    @Test
    void testValidateWhenAvailableVmTypesAreProvidedThenTheyAreUsedWithoutFetching() {
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(GEN1_ONLY_VM), image("2"), vmTypes()));

        assertTrue(exception.getMessage().contains(GEN1_ONLY_VM), exception.getMessage());
        verify(sdxRecommendationService, never()).getAvailableVmTypes(anyString(), anyString(), any(), any(), anyString());
    }

    @Test
    void testValidateWhenProvidedAvailableVmTypesAreEmptyThenAcceptedWithoutFetching() {
        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(GEN1_ONLY_VM), image("2"), List.of()));

        verify(sdxRecommendationService, never()).getAvailableVmTypes(anyString(), anyString(), any(), any(), anyString());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndSelectedImageIsRegionVhdThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.isAzureImageGalleryEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(DUAL_GENERATION_VM, NVME_ONLY_VM), image("2"), null));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM + " (group-" + NVME_ONLY_VM + ")."),
                exception.getMessage());
        assertTrue(exception.getMessage().contains("Azure Marketplace or Azure Compute Gallery image"), exception.getMessage());
        assertTrue(exception.getMessage().contains("azure-vm-utils"), exception.getMessage());
        assertTrue(!exception.getMessage().contains(DUAL_GENERATION_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndMarketplaceImageSelectedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), marketplaceImage(), null));
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndGalleryImageSelectedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isAzureImageGalleryEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), galleryImage(), null));
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndGalleryEntryButGalleryEntitlementDisabledThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.isAzureImageGalleryEnabled(ACCOUNT_ID)).thenReturn(false);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), galleryImage(), null));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndOnlyMarketplaceImagesAllowedAndOnlyGalleryEntryThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.azureOnlyMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), galleryImage(), null));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndMarketplaceEntryButMarketplaceEntitlementDisabledThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(false);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), marketplaceImage(), null));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageWithoutAzureVmUtilsAndNvmeOnlyInstanceTypeThenBadRequest() {
        setUpVmTypes();
        ImageV4Response image = image("2");
        image.setPackageVersions(Map.of("salt", "3006.9"));

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), image, null));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM), exception.getMessage());
        assertTrue(exception.getMessage().contains("azure-vm-utils"), exception.getMessage());
        verify(entitlementService, never()).isAzureImageGalleryEnabled(anyString());
    }

    @Test
    void testValidateWhenGen1ImageAndNvmeOnlyInstanceTypeThenGenerationMismatchIsReported() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequest(NVME_ONLY_VM), image("1"), null));

        assertTrue(exception.getMessage().contains("generation V1"), exception.getMessage());
        verify(entitlementService, never()).isAzureImageGalleryEnabled(anyString());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyFallbackAndFallbackEnabledAndSelectedImageIsRegionVhdThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(SCSI_AND_NVME_VM, NVME_ONLY_VM), image("2"), null));

        assertTrue(exception.getMessage().contains(NVME_ONLY_VM + " (group-" + SCSI_AND_NVME_VM + " fallback)"), exception.getMessage());
        assertTrue(!exception.getMessage().contains(SCSI_AND_NVME_VM + " (group"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(SCSI_AND_NVME_VM, NVME_ONLY_VM), image("2"), null));
    }

    @Test
    void testValidateWhenGen2ImageAndScsiAndNvmeInstanceTypeThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(SCSI_AND_NVME_VM), image("2"), null));
    }

    @Test
    void testValidateWhenDiskControllerTypesAreNotReportedThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequest(GEN2_ONLY_VM, UNKNOWN_VM), image("2"), null));
    }

    @Test
    void testValidateWhenMixedNvmeOnlyAndScsiFallbackAndFallbackEnabledAndMarketplaceImageSelectedThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(NVME_ONLY_VM, SCSI_AND_NVME_VM), marketplaceImage(), null));

        assertEquals("Instance group group-" + NVME_ONLY_VM + " mixes NVMe-only and SCSI-capable instance types in its fallback list: "
                + NVME_ONLY_VM + ", " + SCSI_AND_NVME_VM + ". Primary and fallback instance types must either all be NVMe-only or all support SCSI.",
                exception.getMessage());
    }

    @Test
    void testValidateWhenAllNvmeOnlyFallbackAndFallbackEnabledAndMarketplaceImageSelectedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(NVME_ONLY_VM, OTHER_NVME_ONLY_VM), marketplaceImage(), null));
    }

    @Test
    void testValidateWhenAllScsiCapableFallbackAndFallbackEnabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(SCSI_AND_NVME_VM, SCSI_ONLY_VM), image("2"), null));
    }

    @Test
    void testValidateWhenUnknownDiskControllerTypeInFallbackChainAndFallbackEnabledAndMarketplaceImageSelectedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(NVME_ONLY_VM, UNKNOWN_VM, OTHER_NVME_ONLY_VM),
                marketplaceImage(), null));
    }

    @Test
    void testValidateWhenMixedNvmeOnlyAndScsiFallbackAndFallbackDisabledAndMarketplaceImageSelectedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);
        when(entitlementService.azureMarketplaceImagesEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(azureEnvironment(), stackRequestWithFallbacks(NVME_ONLY_VM, SCSI_AND_NVME_VM), marketplaceImage(), null));
    }

    private StackV4Request stackRequestWithFallbacks(String instanceType, String... fallbacks) {
        StackV4Request stackRequest = stackRequest(instanceType);
        stackRequest.getInstanceGroups().getFirst().getTemplate().setFallbackInstanceTypes(List.of(fallbacks));
        return stackRequest;
    }

    private void setUpVmTypes() {
        when(sdxRecommendationService.getAvailableVmTypes(anyString(), anyString(), any(), any(), anyString())).thenReturn(vmTypes());
    }

    private List<VmTypeResponse> vmTypes() {
        return List.of(
                vmType(GEN1_ONLY_VM, "V1"),
                vmType(GEN2_ONLY_VM, "V2"),
                vmType(DUAL_GENERATION_VM, "V1,V2"),
                vmType(UNKNOWN_VM, null),
                vmType(NVME_ONLY_VM, "V2", "NVMe"),
                vmType(OTHER_NVME_ONLY_VM, "V2", "NVMe"),
                vmType(NVME_ONLY_DUAL_GENERATION_VM, "V1,V2", "NVMe"),
                vmType(SCSI_ONLY_VM, "V1,V2", "SCSI"),
                vmType(SCSI_AND_NVME_VM, "V1,V2", "SCSI,NVMe"));
    }

    private VmTypeResponse vmType(String name, String hyperVGenerations) {
        return vmType(name, hyperVGenerations, null);
    }

    private VmTypeResponse vmType(String name, String hyperVGenerations, String diskControllerTypes) {
        VmTypeMetaJson metaJson = new VmTypeMetaJson();
        Map<String, Object> properties = new HashMap<>();
        if (hyperVGenerations != null) {
            properties.put(VmTypeMeta.HYPER_V_GENERATIONS, hyperVGenerations);
        }
        if (diskControllerTypes != null) {
            properties.put(VmTypeMeta.DISK_CONTROLLER_TYPES, diskControllerTypes);
        }
        if (!properties.isEmpty()) {
            metaJson.setProperties(properties);
        }
        return new VmTypeResponse(name, metaJson);
    }

    private ImageV4Response marketplaceImage() {
        ImageV4Response image = image("2");
        image.setImageSetsByProvider(Map.of("azure", Map.of("default", MARKETPLACE_IMAGE, "West US", REGION_VHD_IMAGE)));
        return image;
    }

    private ImageV4Response galleryImage() {
        ImageV4Response image = image("2");
        image.setImageSetsByProvider(Map.of("azure", Map.of("gallery", GALLERY_IMAGE, "West US", REGION_VHD_IMAGE)));
        return image;
    }

    private ImageV4Response image(String generationTag) {
        ImageV4Response image = new ImageV4Response();
        image.setImageSetsByProvider(Map.of("azure", Map.of("West US", REGION_VHD_IMAGE)));
        image.setTags(generationTag == null ? Map.of("release-version", "7.3.1") : Map.of(HYPER_V_GENERATION_TAG, generationTag));
        image.setPackageVersions(Map.of("azure-vm-utils", "0.6.0-1.el9"));
        return image;
    }

    private StackV4Request stackRequest(String... instanceTypes) {
        List<InstanceGroupV4Request> instanceGroups = new ArrayList<>();
        for (String instanceType : instanceTypes) {
            InstanceTemplateV4Request template = new InstanceTemplateV4Request();
            template.setInstanceType(instanceType);
            InstanceGroupV4Request instanceGroup = new InstanceGroupV4Request();
            instanceGroup.setName("group-" + instanceType);
            instanceGroup.setTemplate(template);
            instanceGroups.add(instanceGroup);
        }
        StackV4Request stackRequest = new StackV4Request();
        stackRequest.setInstanceGroups(instanceGroups);
        return stackRequest;
    }

    private DetailedEnvironmentResponse azureEnvironment() {
        CredentialResponse credential = new CredentialResponse();
        credential.setCrn(CREDENTIAL_CRN);
        CompactRegionResponse regions = new CompactRegionResponse();
        regions.setNames(List.of(REGION));
        DetailedEnvironmentResponse environment = new DetailedEnvironmentResponse();
        environment.setCloudPlatform("AZURE");
        environment.setAccountId(ACCOUNT_ID);
        environment.setCredential(credential);
        environment.setRegions(regions);
        return environment;
    }
}
