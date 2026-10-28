package com.sequenceiq.freeipa.service.validation;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V2;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.collections4.CollectionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.azure.validator.AzureImageFormatValidator;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.util.AzureHyperVGenerationUtil;
import com.sequenceiq.cloudbreak.validation.HyperVGenerationCompatibilityUtil;
import com.sequenceiq.cloudbreak.validation.InstanceTypeCandidates;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;
import com.sequenceiq.freeipa.dto.Credential;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.CredentialService;
import com.sequenceiq.freeipa.service.stack.FreeIpaRecommendationService;

@Service
public class FreeIpaHyperVGenerationValidator {

    private static final Logger LOGGER = LoggerFactory.getLogger(FreeIpaHyperVGenerationValidator.class);

    @Inject
    private FreeIpaRecommendationService freeIpaRecommendationService;

    @Inject
    private EntitlementService entitlementService;

    @Inject
    private AzureImageFormatValidator azureImageFormatValidator;

    @Inject
    private CredentialService credentialService;

    /**
     * Rejects an Azure image / instance type Hyper-V generation mismatch at request time, so the user gets a 400 instead of a provisioning failure minutes
     * later. When instance type fallback is enabled for the account, the fallback instance types are checked too, as the deployment may switch to any
     * of them after a capacity error. NVMe-only instance types (e.g. v6) are rejected too, unless the image is Gen2, includes the azure-vm-utils package
     * and the selected image is an Azure Marketplace or Azure Compute Gallery image, as a legacy managed image cannot declare NVMe support.
     * An image without the generation tag is checked as Generation 1 and is treated as not NVMe-capable. Deliberately fails open: an instance
     * type whose supported generations or disk controller types Azure did not report is not blocked here - the provisioning time
     * {@code AzureImageVmTypeCompatibilityValidator} is the second line of defence.
     *
     * @param imageName the image name resolved from the image catalog for the stack, e.g. an Azure Marketplace URN or gallery image ID
     * @param availableVmTypes the VM types already fetched for the stack's region, or empty to fetch them
     */
    public void validate(Stack stack, Credential credential, Image targetImage, String imageName, Set<VmType> availableVmTypes) {
        if (!CloudPlatform.AZURE.equalsIgnoreCase(stack.getCloudPlatform()) || targetImage == null) {
            return;
        }
        try {
            validateInstanceTypes(stack, credential, targetImage, imageName, availableVmTypes);
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.warn("Could not validate the Hyper-V generation of the instance types of stack {}. Proceeding without validation.", stack.getName(), e);
        }
    }

    /**
     * Same as {@link #validate(Stack, Credential, Image, String, Set)}, for callers that have no credential at hand: the credential is fetched
     * from the environment of the stack and the VM types of the stack's region are always fetched.
     */
    public void validate(Stack stack, Image targetImage, String imageName) {
        if (!CloudPlatform.AZURE.equalsIgnoreCase(stack.getCloudPlatform()) || targetImage == null) {
            return;
        }
        Credential credential;
        try {
            credential = credentialService.getCredentialByEnvCrn(stack.getEnvironmentCrn());
        } catch (Exception e) {
            LOGGER.warn("Could not fetch the credential of stack {}. Proceeding without Hyper-V generation validation.", stack.getName(), e);
            return;
        }
        validate(stack, credential, targetImage, imageName, Set.of());
    }

    private void validateInstanceTypes(Stack stack, Credential credential, Image targetImage, String imageName, Set<VmType> availableVmTypes) {
        if (CollectionUtils.isEmpty(stack.getInstanceGroups())) {
            return;
        }
        Map<String, VmType> vmTypesByName = getVmTypesByName(stack, credential, availableVmTypes);
        boolean fallbackEnabled = entitlementService.isFallbackInstanceTypeEnabled(stack.getAccountId());
        List<InstanceTypeCandidates> candidates = toCandidates(stack);
        Function<String, Optional<String>> generations = instanceType -> getVmTypeMeta(vmTypesByName, instanceType).flatMap(VmTypeMeta::getHyperVGenerations);
        Function<String, Optional<String>> diskControllerTypes =
                instanceType -> getVmTypeMeta(vmTypesByName, instanceType).flatMap(VmTypeMeta::getDiskControllerTypes);
        HyperVGenerationCompatibilityUtil.validate(candidates, AzureHyperVGenerationUtil.toGenerationOrDefault(targetImage.getTags()), generations,
                fallbackEnabled);
        Optional<String> explicitImageGeneration = AzureHyperVGenerationUtil.toGeneration(targetImage.getTags());
        if (!isNvmeCapableImage(explicitImageGeneration, targetImage.getPackageVersions(), imageName)) {
            HyperVGenerationCompatibilityUtil.validateNoNvmeOnlyInstanceType(candidates, diskControllerTypes, fallbackEnabled);
        }
        HyperVGenerationCompatibilityUtil.validateConsistentDiskControllerTypes(candidates, diskControllerTypes, fallbackEnabled);
    }

    private Map<String, VmType> getVmTypesByName(Stack stack, Credential credential, Set<VmType> availableVmTypes) {
        Set<VmType> vmTypes = CollectionUtils.isEmpty(availableVmTypes)
                ? freeIpaRecommendationService.getAvailableVmTypes(stack, credential)
                : availableVmTypes;
        return vmTypes.stream()
                .collect(Collectors.toMap(VmType::getValue, Function.identity(), (first, second) -> first));
    }

    private List<InstanceTypeCandidates> toCandidates(Stack stack) {
        return stack.getInstanceGroups().stream()
                .filter(instanceGroup -> instanceGroup.getTemplate() != null)
                .map(instanceGroup -> new InstanceTypeCandidates(instanceGroup.getGroupName(), instanceGroup.getTemplate().getInstanceType(),
                        instanceGroup.getTemplate().getFallbackInstanceTypesAsList()))
                .toList();
    }

    private boolean isNvmeCapableImage(Optional<String> imageGeneration, Map<String, String> packageVersions, String imageName) {
        return imageGeneration.filter(HYPER_V_GENERATION_V2::equals).isPresent()
                && AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(packageVersions)
                && imageName != null
                && (azureImageFormatValidator.isMarketplaceImageFormat(imageName) || azureImageFormatValidator.isGalleryImageFormat(imageName));
    }

    private Optional<VmTypeMeta> getVmTypeMeta(Map<String, VmType> vmTypesByName, String instanceType) {
        return Optional.ofNullable(vmTypesByName.get(instanceType))
                .filter(VmType::isMetaSet)
                .map(VmType::getMetaData);
    }
}
