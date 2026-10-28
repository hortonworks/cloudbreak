package com.sequenceiq.cloudbreak.cloud.azure.validator;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.azure.resourcemanager.compute.models.HyperVGenerationTypes;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.cloud.Validator;
import com.sequenceiq.cloudbreak.cloud.azure.AzureVmCapabilities;
import com.sequenceiq.cloudbreak.cloud.azure.client.AzureClient;
import com.sequenceiq.cloudbreak.cloud.azure.image.AzureImageHyperVGenerationResolver;
import com.sequenceiq.cloudbreak.cloud.context.AuthenticatedContext;
import com.sequenceiq.cloudbreak.cloud.exception.CloudConnectorException;
import com.sequenceiq.cloudbreak.cloud.model.CloudStack;
import com.sequenceiq.cloudbreak.cloud.model.Group;
import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.cloud.model.InstanceTemplate;
import com.sequenceiq.cloudbreak.cloud.model.Location;
import com.sequenceiq.cloudbreak.cloud.model.Region;
import com.sequenceiq.cloudbreak.util.AzureHyperVGenerationUtil;

@Component
public class AzureImageVmTypeCompatibilityValidator implements Validator {

    private static final Logger LOGGER = LoggerFactory.getLogger(AzureImageVmTypeCompatibilityValidator.class);

    @Inject
    private AzureImageHyperVGenerationResolver azureImageHyperVGenerationResolver;

    @Inject
    private EntitlementService entitlementService;

    @Inject
    private AzureImageFormatValidator azureImageFormatValidator;

    @Override
    public void validate(AuthenticatedContext ac, CloudStack cloudStack) {
        Image image = cloudStack.getImage();
        if (image == null) {
            LOGGER.debug("Skipping image/VM type compatibility checks: the stack has no image.");
            return;
        }
        if (cloudStack.getGroups().isEmpty()) {
            LOGGER.debug("Skipping image/VM type compatibility checks: the stack has no instance groups to check against.");
            return;
        }
        Optional<String> regionName = getRegionName(ac);
        if (regionName.isEmpty()) {
            LOGGER.debug("Skipping image/VM type compatibility checks: no region is available in the cloud context.");
            return;
        }

        String region = regionName.get();
        Optional<Map<String, AzureVmCapabilities>> hostCapabilities = fetchHostCapabilities(ac, region,
                "skipping the Hyper-V generation, NVMe-only and fallback disk controller checks");
        if (hostCapabilities.isEmpty()) {
            return;
        }

        Map<String, AzureVmCapabilities> capabilities = hostCapabilities.get();
        boolean fallbackEnabled = entitlementService.isFallbackInstanceTypeEnabled(ac.getCloudContext().getAccountId());
        Optional<HyperVGenerationTypes> imageGeneration = azureImageHyperVGenerationResolver.resolve(image);
        validateHyperVGeneration(cloudStack, capabilities, region, imageGeneration.orElse(HyperVGenerationTypes.V1), fallbackEnabled);
        if (!isNvmeCapableImage(image, imageGeneration)) {
            validateDiskControllerTypes(cloudStack, capabilities, fallbackEnabled);
        }
        if (fallbackEnabled) {
            validateNoMixedDiskControllerFallbacks(cloudStack, capabilities);
        }
    }

    public List<String> collectNvmeOnlyInstanceTypes(AuthenticatedContext ac, CloudStack cloudStack) {
        if (cloudStack.getGroups().isEmpty()) {
            return List.of();
        }
        Optional<String> regionName = getRegionName(ac);
        if (regionName.isEmpty()) {
            return List.of();
        }
        return fetchHostCapabilities(ac, regionName.get(), "skipping the NVMe-only check of the VHD fallback image")
                .map(capabilities -> collectNvmeOnlyOffenders(cloudStack, capabilities,
                        entitlementService.isFallbackInstanceTypeEnabled(ac.getCloudContext().getAccountId())))
                .orElse(List.of());
    }

    private Optional<Map<String, AzureVmCapabilities>> fetchHostCapabilities(AuthenticatedContext ac, String region, String skippedChecks) {
        try {
            Map<String, AzureVmCapabilities> capabilities = ac.getParameter(AzureClient.class).getHostCapabilities(region);
            if (capabilities == null) {
                LOGGER.warn("No VM capabilities were returned for region '{}', {}.", region, skippedChecks);
            }
            return Optional.ofNullable(capabilities);
        } catch (Exception e) {
            LOGGER.warn("Could not fetch VM capabilities for region '{}', {}.", region, skippedChecks, e);
            return Optional.empty();
        }
    }

    private void validateHyperVGeneration(CloudStack cloudStack, Map<String, AzureVmCapabilities> capabilities, String region,
            HyperVGenerationTypes imageGeneration, boolean fallbackEnabled) {
        boolean gen2Image = HyperVGenerationTypes.V2.equals(imageGeneration);
        List<String> offenders = collectOffenders(cloudStack, capabilities, region, gen2Image, fallbackEnabled);
        if (!offenders.isEmpty()) {
            String errorMessage = errorMessage(gen2Image, offenders);
            LOGGER.warn("{} Image: {}", errorMessage, cloudStack.getImage().getImageName());
            throw new CloudConnectorException(errorMessage);
        }
    }

    private void validateDiskControllerTypes(CloudStack cloudStack, Map<String, AzureVmCapabilities> capabilities, boolean fallbackEnabled) {
        List<String> nvmeOnlyOffenders = collectNvmeOnlyOffenders(cloudStack, capabilities, fallbackEnabled);
        if (!nvmeOnlyOffenders.isEmpty()) {
            String errorMessage = String.format("The following instance types only support NVMe disk controller: %s. NVMe-only instance types "
                    + "require a Generation 2 Azure Marketplace or Azure Compute Gallery image that includes the azure-vm-utils package. "
                    + "Choose an instance type that supports SCSI disk controller.", String.join(", ", nvmeOnlyOffenders));
            LOGGER.warn("{} Image: {}", errorMessage, cloudStack.getImage().getImageName());
            throw new CloudConnectorException(errorMessage);
        }
    }

    private void validateNoMixedDiskControllerFallbacks(CloudStack cloudStack, Map<String, AzureVmCapabilities> capabilities) {
        for (Group group : cloudStack.getGroups()) {
            List<String> knownFlavors = candidateFlavors(group.getReferenceInstanceTemplate(), true).stream()
                    .filter(flavor -> capabilities.get(flavor) != null)
                    .toList();
            long nvmeOnlyCount = knownFlavors.stream().filter(flavor -> !capabilities.get(flavor).isScsiSupported()).count();
            if (nvmeOnlyCount != 0 && nvmeOnlyCount != knownFlavors.size()) {
                String errorMessage = String.format("Instance group %s mixes NVMe-only and SCSI-capable instance types in its fallback list: %s. "
                        + "Primary and fallback instance types must either all be NVMe-only or all support SCSI.",
                        group.getName(), String.join(", ", knownFlavors));
                LOGGER.warn("{}", errorMessage);
                throw new CloudConnectorException(errorMessage);
            }
        }
    }

    private boolean isNvmeCapableImage(Image image, Optional<HyperVGenerationTypes> imageGeneration) {
        return imageGeneration.filter(HyperVGenerationTypes.V2::equals).isPresent()
                && (azureImageFormatValidator.isGalleryImageFormat(image) || azureImageFormatValidator.isMarketplaceImageFormat(image))
                && AzureHyperVGenerationUtil.isAzureVmUtilsInstalled(image.getPackageVersions());
    }

    private Optional<String> getRegionName(AuthenticatedContext ac) {
        return Optional.ofNullable(ac.getCloudContext().getLocation())
                .map(Location::getRegion)
                .map(Region::value)
                .filter(StringUtils::isNotBlank);
    }

    private List<String> collectOffenders(CloudStack cloudStack, Map<String, AzureVmCapabilities> capabilities, String region, boolean gen2Image,
            boolean fallbackEnabled) {
        List<String> offenders = new ArrayList<>();
        for (Group group : cloudStack.getGroups()) {
            for (String flavor : candidateFlavors(group.getReferenceInstanceTemplate(), fallbackEnabled)) {
                AzureVmCapabilities vmCapabilities = capabilities.get(flavor);
                if (vmCapabilities == null) {
                    LOGGER.debug("No capabilities reported for instance type '{}' in region '{}', skipping its generation check.", flavor, region);
                } else if (gen2Image ? !vmCapabilities.isGen2Supported() : !vmCapabilities.isGen1Supported()) {
                    offenders.add(group.getName() + " (" + flavor + ")");
                }
            }
        }
        return offenders;
    }

    private List<String> collectNvmeOnlyOffenders(CloudStack cloudStack, Map<String, AzureVmCapabilities> capabilities, boolean fallbackEnabled) {
        List<String> offenders = new ArrayList<>();
        for (Group group : cloudStack.getGroups()) {
            for (String flavor : candidateFlavors(group.getReferenceInstanceTemplate(), fallbackEnabled)) {
                AzureVmCapabilities vmCapabilities = capabilities.get(flavor);
                if (vmCapabilities != null && !vmCapabilities.isScsiSupported()) {
                    offenders.add(group.getName() + " (" + flavor + ")");
                }
            }
        }
        return offenders;
    }

    private List<String> candidateFlavors(InstanceTemplate template, boolean fallbackEnabled) {
        Stream<String> fallbacks = fallbackEnabled
                ? Optional.ofNullable(template.getFallbackInstanceTypes()).orElse(List.of()).stream()
                : Stream.empty();
        return Stream.concat(Stream.of(template.getFlavor()), fallbacks)
                .filter(StringUtils::isNotBlank)
                .distinct()
                .toList();
    }

    private String errorMessage(boolean gen2Image, List<String> offenders) {
        String imageGeneration = gen2Image ? "2" : "1";
        String vmGeneration = gen2Image ? "1" : "2";
        return String.format("The selected Azure image is Generation %s but the following instance types only support Generation %s: %s. "
                        + "Choose a Generation %s compatible instance type or a Generation %s image.",
                imageGeneration, vmGeneration, String.join(", ", offenders), imageGeneration, vmGeneration);
    }
}
