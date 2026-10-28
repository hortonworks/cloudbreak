package com.sequenceiq.freeipa.service.validation;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_TAG;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.azure.validator.AzureImageFormatValidator;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;
import com.sequenceiq.freeipa.dto.Credential;
import com.sequenceiq.freeipa.entity.InstanceGroup;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.entity.Template;
import com.sequenceiq.freeipa.service.CredentialService;
import com.sequenceiq.freeipa.service.stack.FreeIpaRecommendationService;

@ExtendWith(MockitoExtension.class)
class FreeIpaHyperVGenerationValidatorTest {

    private static final String STACK_NAME = "freeipa-stack";

    private static final String ACCOUNT_ID = "accountId";

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:accountId:environment:env";

    private static final String DEFAULT_GEN1_ONLY_VM = "Standard_DS3_v2";

    private static final String GEN2_ONLY_VM = "Standard_D2_v6";

    private static final String DUAL_GENERATION_VM = "Standard_D2s_v5";

    private static final String UNKNOWN_VM = "Standard_Whatever";

    private static final String NVME_ONLY_VM = "Standard_D4s_v6";

    private static final String SCSI_ONLY_VM = "Standard_D8ds_v5";

    private static final String OTHER_NVME_ONLY_VM = "Standard_D8s_v6";

    private static final String DUAL_GENERATION_NVME_ONLY_VM = "Standard_E4s_v6";

    private static final String SCSI_AND_NVME_VM = "Standard_D4ds_v5";

    private static final String MARKETPLACE_IMAGE = "cloudera:cdp:rhel9:2.0.0";

    private static final String GALLERY_IMAGE = "/subscriptions/sub/resourceGroups/rg/providers/Microsoft.Compute/galleries/gal/images/def/versions/1.0.0";

    private static final String REGION_VHD_IMAGE = "https://cdpimagestorage.blob.core.windows.net/images/cdp-image.vhd";

    @Mock
    private FreeIpaRecommendationService freeIpaRecommendationService;

    @Mock
    private EntitlementService entitlementService;

    @Spy
    private AzureImageFormatValidator azureImageFormatValidator;

    @Mock
    private CredentialService credentialService;

    @Mock
    private Credential credential;

    @InjectMocks
    private FreeIpaHyperVGenerationValidator underTest;

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyDefaultInstanceTypeThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains("generation V2"), exception.getMessage());
        assertTrue(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM), exception.getMessage());
        assertTrue(exception.getMessage().contains("group-" + DEFAULT_GEN1_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndDualGenerationInstanceTypeThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", DUAL_GENERATION_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenGen1ImageAndGen2OnlyInstanceTypeThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", GEN2_ONLY_VM), credential, image("1"), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains("generation V1"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN2_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenOnlyOneOfSeveralInstanceGroupsIsIncompatibleThenOnlyThatOneIsReported() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", DUAL_GENERATION_VM, DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM), exception.getMessage());
        assertFalse(exception.getMessage().contains(DUAL_GENERATION_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndNvmeOnlyInstanceTypeThenBadRequestEvenWithMarketplaceImage() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", SCSI_AND_NVME_VM, DUAL_GENERATION_NVME_ONLY_VM), credential, image(null), MARKETPLACE_IMAGE,
                        Set.of()));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + DUAL_GENERATION_NVME_ONLY_VM
                + " (group-" + DUAL_GENERATION_NVME_ONLY_VM + ")."), exception.getMessage());
        assertFalse(exception.getMessage().contains(SCSI_AND_NVME_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndGen2OnlyInstanceTypeThenBadRequestAsUntaggedImageIsCheckedAsGen1() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM, GEN2_ONLY_VM), credential, image(null), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains("generation V1"), exception.getMessage());
        assertTrue(exception.getMessage().contains(GEN2_ONLY_VM), exception.getMessage());
        assertFalse(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndGen1OnlyInstanceTypeThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), credential, image(null), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndScsiCapableInstanceTypesThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", SCSI_AND_NVME_VM, SCSI_ONLY_VM), credential, image(null), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenImageHasNoGenerationTagAndMixedNvmeOnlyAndScsiFallbackAndFallbackEnabledThenNvmeOnlyBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stackWithFallbacks(SCSI_AND_NVME_VM, DUAL_GENERATION_NVME_ONLY_VM), credential, image(null), MARKETPLACE_IMAGE,
                        Set.of()));

        assertTrue(exception.getMessage().contains(DUAL_GENERATION_NVME_ONLY_VM + " (group-" + SCSI_AND_NVME_VM + " fallback)"), exception.getMessage());
    }

    @Test
    void testValidateWhenNotAzureThenSkippedWithoutFetchingVmTypes() {
        underTest.validate(stack("AWS", DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of());

        verify(freeIpaRecommendationService, never()).getAvailableVmTypes(any(), any());
    }

    @Test
    void testValidateWhenImageIsNullThenSkippedWithoutFetchingVmTypes() {
        underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), credential, null, MARKETPLACE_IMAGE, Set.of());

        verify(freeIpaRecommendationService, never()).getAvailableVmTypes(any(), any());
    }

    @Test
    void testValidateWhenInstanceTypeGenerationsAreNotReportedThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", UNKNOWN_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenVmTypeFetchFailsThenAccepted() {
        when(freeIpaRecommendationService.getAvailableVmTypes(any(), any())).thenThrow(new RuntimeException("Could not reach the cloud provider"));

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyFallbackAndFallbackEnabledThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stackWithFallbacks(DUAL_GENERATION_VM, DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM + " (group-" + DUAL_GENERATION_VM + " fallback"), exception.getMessage());
        assertFalse(exception.getMessage().contains(DUAL_GENERATION_VM + " ("), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndGen1OnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(DUAL_GENERATION_VM, DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE,
                Set.of()));
    }

    @Test
    void testValidateWhenGen2ImageAndCompatibleFallbacksAndFallbackEnabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(DUAL_GENERATION_VM, GEN2_ONLY_VM, DUAL_GENERATION_VM), credential, image("2"),
                MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenFallbackGenerationsAreNotReportedThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(DUAL_GENERATION_VM, UNKNOWN_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenAvailableVmTypesAreProvidedThenTheyAreUsedWithoutFetching() {
        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, vmTypes()));

        assertTrue(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM), exception.getMessage());
        verify(freeIpaRecommendationService, never()).getAvailableVmTypes(any(), any());
    }

    @Test
    void testValidateWhenProvidedAvailableVmTypesAreEmptyThenTheyAreFetched() {
        setUpVmTypes();
        Stack stack = stack("AZURE", DEFAULT_GEN1_ONLY_VM);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack, credential, image("2"), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM), exception.getMessage());
        verify(freeIpaRecommendationService).getAvailableVmTypes(stack, credential);
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndSelectedImageIsRegionVhdThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", DUAL_GENERATION_VM, NVME_ONLY_VM), credential, image("2"), REGION_VHD_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM + " (group-" + NVME_ONLY_VM + ")."),
                exception.getMessage());
        assertTrue(exception.getMessage().contains("Azure Marketplace or Azure Compute Gallery image"), exception.getMessage());
        assertTrue(exception.getMessage().contains("azure-vm-utils"), exception.getMessage());
        assertFalse(exception.getMessage().contains(DUAL_GENERATION_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndSelectedImageIsMarketplaceThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", NVME_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndSelectedImageIsGalleryThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", NVME_ONLY_VM), credential, image("2"), GALLERY_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyInstanceTypeAndImageNameIsNullThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", NVME_ONLY_VM), credential, image("2"), null, Set.of()));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageWithoutAzureVmUtilsAndNvmeOnlyInstanceTypeThenBadRequest() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", NVME_ONLY_VM), credential, image("2", Map.of("salt", "3006.9")), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains("only support NVMe disk controller: " + NVME_ONLY_VM), exception.getMessage());
        assertTrue(exception.getMessage().contains("azure-vm-utils"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen1ImageAndNvmeOnlyInstanceTypeThenGenerationMismatchIsReported() {
        setUpVmTypes();

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stack("AZURE", NVME_ONLY_VM), credential, image("1"), MARKETPLACE_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains("generation V1"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyFallbackAndFallbackEnabledAndSelectedImageIsRegionVhdThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stackWithFallbacks(SCSI_AND_NVME_VM, NVME_ONLY_VM), credential, image("2"), REGION_VHD_IMAGE, Set.of()));

        assertTrue(exception.getMessage().contains(NVME_ONLY_VM + " (group-" + SCSI_AND_NVME_VM + " fallback)"), exception.getMessage());
        assertFalse(exception.getMessage().contains(SCSI_AND_NVME_VM + " (group"), exception.getMessage());
    }

    @Test
    void testValidateWhenGen2ImageAndNvmeOnlyFallbackAndFallbackDisabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(SCSI_AND_NVME_VM, NVME_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenGen2ImageAndScsiAndNvmeInstanceTypeThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", SCSI_AND_NVME_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenDiskControllerTypesAreNotReportedThenAccepted() {
        setUpVmTypes();

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", GEN2_ONLY_VM, UNKNOWN_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenMixedNvmeOnlyAndScsiFallbackAndFallbackEnabledThenBadRequest() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        BadRequestException exception = assertThrows(BadRequestException.class,
                () -> underTest.validate(stackWithFallbacks(NVME_ONLY_VM, SCSI_AND_NVME_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));

        assertEquals("Instance group group-" + NVME_ONLY_VM + " mixes NVMe-only and SCSI-capable instance types in its fallback list: "
                + NVME_ONLY_VM + ", " + SCSI_AND_NVME_VM + ". Primary and fallback instance types must either all be NVMe-only or all support SCSI.",
                exception.getMessage());
    }

    @Test
    void testValidateWhenAllNvmeOnlyFallbackAndFallbackEnabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(NVME_ONLY_VM, OTHER_NVME_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenAllScsiCapableFallbackAndFallbackEnabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(SCSI_AND_NVME_VM, SCSI_ONLY_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenUnknownDiskControllerTypeInFallbackChainAndFallbackEnabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(true);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(NVME_ONLY_VM, UNKNOWN_VM, OTHER_NVME_ONLY_VM), credential, image("2"),
                MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWhenMixedNvmeOnlyAndScsiFallbackAndFallbackDisabledThenAccepted() {
        setUpVmTypes();
        when(entitlementService.isFallbackInstanceTypeEnabled(ACCOUNT_ID)).thenReturn(false);

        assertDoesNotThrow(() -> underTest.validate(stackWithFallbacks(NVME_ONLY_VM, SCSI_AND_NVME_VM), credential, image("2"), MARKETPLACE_IMAGE, Set.of()));
    }

    @Test
    void testValidateWithoutCredentialWhenCredentialIsFetchedThenInstanceTypesAreValidated() {
        setUpVmTypes();
        when(credentialService.getCredentialByEnvCrn(ENVIRONMENT_CRN)).thenReturn(credential);
        Stack stack = stack("AZURE", DEFAULT_GEN1_ONLY_VM);

        BadRequestException exception = assertThrows(BadRequestException.class, () -> underTest.validate(stack, image("2"), MARKETPLACE_IMAGE));

        assertTrue(exception.getMessage().contains(DEFAULT_GEN1_ONLY_VM), exception.getMessage());
        verify(freeIpaRecommendationService).getAvailableVmTypes(stack, credential);
    }

    @Test
    void testValidateWithoutCredentialWhenInstanceTypesAreCompatibleThenAccepted() {
        setUpVmTypes();
        when(credentialService.getCredentialByEnvCrn(ENVIRONMENT_CRN)).thenReturn(credential);

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", DUAL_GENERATION_VM), image("2"), MARKETPLACE_IMAGE));
    }

    @Test
    void testValidateWithoutCredentialWhenCredentialFetchFailsThenAcceptedWithoutFetchingVmTypes() {
        when(credentialService.getCredentialByEnvCrn(ENVIRONMENT_CRN)).thenThrow(new RuntimeException("Environment service is not reachable"));

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), image("2"), MARKETPLACE_IMAGE));

        verify(freeIpaRecommendationService, never()).getAvailableVmTypes(any(), any());
    }

    @Test
    void testValidateWithoutCredentialWhenCredentialIsNotFoundThenAcceptedWithoutFetchingVmTypes() {
        when(credentialService.getCredentialByEnvCrn(ENVIRONMENT_CRN))
                .thenThrow(new BadRequestException("Credential not found by environment CRN: " + ENVIRONMENT_CRN));

        assertDoesNotThrow(() -> underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), image("2"), MARKETPLACE_IMAGE));

        verify(freeIpaRecommendationService, never()).getAvailableVmTypes(any(), any());
    }

    @Test
    void testValidateWithoutCredentialWhenNotAzureThenSkippedWithoutFetchingCredential() {
        underTest.validate(stack("AWS", DEFAULT_GEN1_ONLY_VM), image("2"), MARKETPLACE_IMAGE);

        verify(credentialService, never()).getCredentialByEnvCrn(any());
    }

    @Test
    void testValidateWithoutCredentialWhenImageIsNullThenSkippedWithoutFetchingCredential() {
        underTest.validate(stack("AZURE", DEFAULT_GEN1_ONLY_VM), null, MARKETPLACE_IMAGE);

        verify(credentialService, never()).getCredentialByEnvCrn(any());
    }

    private void setUpVmTypes() {
        when(freeIpaRecommendationService.getAvailableVmTypes(any(), any())).thenReturn(vmTypes());
    }

    private Set<VmType> vmTypes() {
        return Set.of(
                vmType(DEFAULT_GEN1_ONLY_VM, "V1", null),
                vmType(GEN2_ONLY_VM, "V2", null),
                vmType(DUAL_GENERATION_VM, "V1,V2", null),
                vmType(UNKNOWN_VM, null, null),
                vmType(NVME_ONLY_VM, "V2", "NVMe"),
                vmType(DUAL_GENERATION_NVME_ONLY_VM, "V1,V2", "NVMe"),
                vmType(OTHER_NVME_ONLY_VM, "V2", "NVMe"),
                vmType(SCSI_ONLY_VM, "V1,V2", "SCSI"),
                vmType(SCSI_AND_NVME_VM, "V1,V2", "SCSI,NVMe"));
    }

    private VmType vmType(String name, String hyperVGenerations, String diskControllerTypes) {
        return VmType.vmTypeWithMeta(name, VmTypeMeta.VmTypeMetaBuilder.builder()
                .withHyperVGenerations(hyperVGenerations)
                .withDiskControllerTypes(diskControllerTypes)
                .create(), true);
    }

    private Image image(String generationTag) {
        return image(generationTag, Map.of("azure-vm-utils", "0.6.0-1.el9"));
    }

    private Image image(String generationTag, Map<String, String> packageVersions) {
        return new Image(1L, "date", "description", "redhat8", "uuid", Map.of(), "osType", packageVersions, true, "x86_64",
                generationTag == null ? Map.of("release-version", "7.3.1") : Map.of(HYPER_V_GENERATION_TAG, generationTag));
    }

    private Stack stackWithFallbacks(String instanceType, String... fallbacks) {
        Stack stack = stack("AZURE", instanceType);
        stack.getInstanceGroups().iterator().next().getTemplate().setFallbackInstanceTypes(new Json(List.of(fallbacks)));
        return stack;
    }

    private Stack stack(String cloudPlatform, String... instanceTypes) {
        Stack stack = new Stack();
        stack.setName(STACK_NAME);
        stack.setAccountId(ACCOUNT_ID);
        stack.setEnvironmentCrn(ENVIRONMENT_CRN);
        stack.setCloudPlatform(cloudPlatform);
        stack.setRegion("westus2");
        Set<InstanceGroup> instanceGroups = new LinkedHashSet<>();
        for (String instanceType : instanceTypes) {
            Template template = new Template();
            template.setInstanceType(instanceType);
            InstanceGroup instanceGroup = new InstanceGroup();
            instanceGroup.setGroupName("group-" + instanceType);
            instanceGroup.setTemplate(template);
            instanceGroups.add(instanceGroup);
        }
        stack.setInstanceGroups(instanceGroups);
        return stack;
    }
}
