package com.sequenceiq.datalake.service.sdx;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V2;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.IMAGE_CATALOG_GALLERY_KEY;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.collections4.CollectionUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImageV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackV4Request;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.model.VmTypeMeta;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.util.AzureHyperVGenerationUtil;
import com.sequenceiq.cloudbreak.validation.HyperVGenerationCompatibilityUtil;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.environment.api.v1.environment.model.response.DetailedEnvironmentResponse;
import com.sequenceiq.sdx.api.model.VmTypeMetaJson;
import com.sequenceiq.sdx.api.model.VmTypeResponse;

@Component
public class SdxHyperVGenerationValidator {

    private static final Logger LOGGER = LoggerFactory.getLogger(SdxHyperVGenerationValidator.class);

    private static final String DEFAULT_REGION_KEY = "default";

    @Inject
    private SdxRecommendationService sdxRecommendationService;

    @Inject
    private EntitlementService entitlementService;

    /**
     * Rejects an Azure image / instance type Hyper-V generation mismatch at request time, so the user gets a 400 instead of a provisioning failure minutes
     * later. When instance type fallback is enabled for the account, the fallback instance types are checked too, as the deployment may switch to any
     * of them after a capacity error. NVMe-only instance types (e.g. v6) are rejected too, unless the image is Gen2, includes the azure-vm-utils package
     * and the selected image is an Azure Marketplace or Azure Compute Gallery image, as a legacy managed image cannot declare NVMe support.
     * An image without the generation tag is checked as Generation 1 and is treated as not NVMe-capable. Deliberately fails open: an instance
     * type whose supported generations or disk controller types Azure did not report is not blocked here - the provisioning time
     * {@code AzureImageVmTypeCompatibilityValidator} is the second line of defence.
     *
     * @param availableVmTypes the VM types already fetched for the environment's region (credential, region, all architectures), or null to fetch them
     */
    public void validate(DetailedEnvironmentResponse environment, StackV4Request stackRequest, ImageV4Response imageV4Response,
            List<VmTypeResponse> availableVmTypes) {
        if (!CloudPlatform.AZURE.equalsIgnoreCase(environment.getCloudPlatform()) || imageV4Response == null) {
            return;
        }
        Optional<String> imageGeneration = AzureHyperVGenerationUtil.toGeneration(imageV4Response.getTags());
        if (CollectionUtils.isEmpty(stackRequest.getInstanceGroups())) {
            return;
        }
        try {
            Map<String, VmTypeResponse> vmTypesByName = getVmTypesByName(environment, availableVmTypes);
            boolean fallbackEnabled = entitlementService.isFallbackInstanceTypeEnabled(environment.getAccountId());
            HyperVGenerationCompatibilityUtil.validate(stackRequest, AzureHyperVGenerationUtil.toGenerationOrDefault(imageV4Response.getTags()),
                    instanceType -> getProperty(vmTypesByName.get(instanceType), VmTypeMeta.HYPER_V_GENERATIONS), fallbackEnabled);
            Function<String, Optional<String>> diskControllerTypesLookup = instanceType ->
                    getProperty(vmTypesByName.get(instanceType), VmTypeMeta.DISK_CONTROLLER_TYPES);
            if (!isNvmeCapableImage(environment, imageGeneration, imageV4Response)) {
                HyperVGenerationCompatibilityUtil.validateNoNvmeOnlyInstanceType(stackRequest, diskControllerTypesLookup, fallbackEnabled);
            }
            HyperVGenerationCompatibilityUtil.validateConsistentDiskControllerTypes(stackRequest, diskControllerTypesLookup, fallbackEnabled);
        } catch (BadRequestException e) {
            throw e;
        } catch (Exception e) {
            LOGGER.warn("Could not validate the Hyper-V generation of the instance types of environment {}. Proceeding without validation.",
                    environment.getCrn(), e);
        }
    }

    private Map<String, VmTypeResponse> getVmTypesByName(DetailedEnvironmentResponse environment, List<VmTypeResponse> availableVmTypes) {
        return Optional.ofNullable(availableVmTypes).orElseGet(() -> fetchAvailableVmTypes(environment))
                .stream()
                .collect(Collectors.toMap(VmTypeResponse::getValue, Function.identity(), (first, second) -> first));
    }

    private List<VmTypeResponse> fetchAvailableVmTypes(DetailedEnvironmentResponse environment) {
        String region = environment.getRegions().getNames().stream().findFirst().orElse(null);
        return sdxRecommendationService.getAvailableVmTypes(environment.getCredential().getCrn(), environment.getCloudPlatform(), region, null,
                Architecture.ALL_ARCHITECTURE);
    }

    private boolean isNvmeCapableImage(DetailedEnvironmentResponse environment, Optional<String> imageGeneration, ImageV4Response image) {
        return imageGeneration.filter(HYPER_V_GENERATION_V2::equals).isPresent()
                && AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(image.getPackageVersions())
                && isMarketplaceOrGalleryImageSelected(environment.getAccountId(), image);
    }

    private boolean isMarketplaceOrGalleryImageSelected(String accountId, ImageV4Response image) {
        Map<String, String> azureImages = findIgnoreCase(CloudPlatform.AZURE.name(), image.getImageSetsByProvider()).orElse(Map.of());
        boolean marketplaceSelected = entitlementService.azureMarketplaceImagesEnabled(accountId) && findIgnoreCase(DEFAULT_REGION_KEY, azureImages).isPresent();
        return marketplaceSelected || isGallerySelected(accountId, azureImages);
    }

    private boolean isGallerySelected(String accountId, Map<String, String> azureImages) {
        return !entitlementService.azureOnlyMarketplaceImagesEnabled(accountId)
                && entitlementService.isAzureImageGalleryEnabled(accountId)
                && findIgnoreCase(IMAGE_CATALOG_GALLERY_KEY, azureImages).isPresent();
    }

    private <T> Optional<T> findIgnoreCase(String key, Map<String, T> map) {
        return Optional.ofNullable(map).flatMap(entries -> entries.entrySet().stream()
                .filter(entry -> key.equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst());
    }

    private Optional<String> getProperty(VmTypeResponse vmType, String key) {
        return Optional.ofNullable(vmType)
                .map(VmTypeResponse::getVmTypeMetaJson)
                .map(VmTypeMetaJson::getProperties)
                .map(properties -> properties.get(key))
                .map(Object::toString);
    }
}
