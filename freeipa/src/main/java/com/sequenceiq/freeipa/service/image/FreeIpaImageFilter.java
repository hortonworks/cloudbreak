package com.sequenceiq.freeipa.service.image;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.inject.Inject;

import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;

@Component
public class FreeIpaImageFilter {

    public static final Comparator<Image> BY_CREATED_THEN_UUID = Comparator.comparingLong(Image::getCreated)
            .thenComparing(Image::getUuid, Comparator.nullsFirst(Comparator.naturalOrder()));

    private static final Logger LOGGER = LoggerFactory.getLogger(FreeIpaImageFilter.class);

    private static final String DEFAULT_REGION = "default";

    @Inject
    private ProviderSpecificImageFilter providerSpecificImageFilter;

    @Inject
    private SupportedOsService supportedOsService;

    @Inject
    private PreferredOsService preferredOsService;

    @Inject
    private AzureGalleryImageResolver azureGalleryImageResolver;

    public List<Image> filterImages(List<Image> candidateImages, FreeIpaImageFilterSettings imageFilterSettings) {
        LOGGER.debug("Filtering images with the following parameters: {}", imageFilterSettings);
        if (StringUtils.isNotBlank(imageFilterSettings.currentImageId())) {
            return candidateImages.stream()
                    .filter(img -> filterPlatformAndRegionOrGallery(imageFilterSettings, img))
                    .filter(img -> filterOs(imageFilterSettings, img))
                    .filter(img -> filterTags(imageFilterSettings, img))
                    //It's not clear why we check the provider image reference (eg. the AMI in case of AWS) as imageId here.
                    //For safety and backward compatibility reasons the check remains here but should be checked if it really needed.
                    .filter(img -> hasSameUuid(imageFilterSettings.currentImageId(), img)
                            || (imageFilterSettings.matchBySourceImageId() && hasMatchingSourceImageId(imageFilterSettings.currentImageId(), img))
                            || isMatchingImageIdInRegion(imageFilterSettings, img))
                    .collect(Collectors.toList());
        } else {
            String platform = imageFilterSettings.platform();
            List<Image> filteredImages = candidateImages.stream()
                    .filter(img -> filterPlatformAndRegion(imageFilterSettings, img))
                    .filter(img -> filterOs(imageFilterSettings, img))
                    .filter(img -> filterTags(imageFilterSettings, img))
                    .filter(image -> imageFilterSettings.architecture() == null || architectureMatches(image, imageFilterSettings))
                    .toList();
            if (!filteredImages.isEmpty()) {
                List<Image> notApplicableImages = new ArrayList<>(candidateImages);
                notApplicableImages.removeAll(filteredImages);
                Set<String> notApplicableImageIds = notApplicableImages.stream().map(Image::getUuid).collect(Collectors.toSet());
                LOGGER.debug("Used filter: {} | Images filtered: {}", imageFilterSettings, notApplicableImageIds);
                return providerSpecificImageFilter.filterImages(platform, filteredImages);
            } else {
                LOGGER.warn("Could not find any FreeIPA image matching {} in {}", imageFilterSettings, candidateImages);
                throw new ImageNotFoundException(String.format("Could not find any FreeIPA image on platform '%s' in region '%s' with os '%s' in catalog '%s'",
                        imageFilterSettings.platform(), imageFilterSettings.region(), imageFilterSettings.targetOs(), imageFilterSettings.catalog()));
            }
        }
    }

    private static boolean architectureMatches(Image image, FreeIpaImageFilterSettings imageFilterSettings) {
        if (image.getArchitecture() == null && Architecture.X86_64.equals(imageFilterSettings.architecture())) {
            return true;
        } else {
            return imageFilterSettings.architecture().getName().equalsIgnoreCase(image.getArchitecture());
        }
    }

    private boolean filterPlatformAndRegion(FreeIpaImageFilterSettings imageFilterSettings, Image image) {
        Map<String, String> imagesByRegion = image.getImageSetsByProvider().get(imageFilterSettings.platform());
        return imagesByRegion != null
                && (CollectionUtils.containsAny(imagesByRegion.keySet(), imageFilterSettings.region(), DEFAULT_REGION)
                || azureGalleryImageResolver.resolve(imageFilterSettings.platform(), imagesByRegion, image, imageFilterSettings.accountId()).isPresent());
    }

    private boolean filterPlatformAndRegionOrGallery(FreeIpaImageFilterSettings imageFilterSettings, Image image) {
        Map<String, String> imagesByRegion = image.getImageSetsByProvider().get(imageFilterSettings.platform());
        return imagesByRegion != null
                && (CollectionUtils.containsAny(imagesByRegion.keySet(), imageFilterSettings.region(), DEFAULT_REGION)
                || azureGalleryImageResolver.findGalleryImage(imageFilterSettings.platform(), imagesByRegion).isPresent());
    }

    private boolean filterOs(FreeIpaImageFilterSettings imageFilterSettings, Image image) {
        String candidateImageOs = image.getOs();
        return osSupported(candidateImageOs)
                && targetOsEmptyOrTargetOsEquals(imageFilterSettings, candidateImageOs)
                && majorOsUpgradeAllowedOrCurrentOsEquals(imageFilterSettings, candidateImageOs);
    }

    private boolean osSupported(String candidateImageOs) {
        return supportedOsService.isSupported(candidateImageOs);
    }

    private boolean majorOsUpgradeAllowedOrCurrentOsEquals(FreeIpaImageFilterSettings imageFilterSettings, String candidateImageOs) {
        return majorOsUpgradeAllowed(imageFilterSettings, candidateImageOs)
                || currentOsEmptyOrCurrentOsEquals(imageFilterSettings, candidateImageOs);
    }

    private boolean currentOsEmptyOrCurrentOsEquals(FreeIpaImageFilterSettings imageFilterSettings, String candidateImageOs) {
        return candidateImageOs.equalsIgnoreCase(imageFilterSettings.currentOs()) || StringUtils.isBlank(imageFilterSettings.currentOs());
    }

    private boolean targetOsEmptyOrTargetOsEquals(FreeIpaImageFilterSettings imageFilterSettings, String candidateImageOs) {
        return StringUtils.isBlank(imageFilterSettings.targetOs()) || imageFilterSettings.targetOs().equalsIgnoreCase(candidateImageOs);
    }

    private boolean filterTags(FreeIpaImageFilterSettings imageFilterSettings, Image image) {
        Map<String, String> tags = image.getTags();
        Map<String, String> tagFilters = Optional.ofNullable(imageFilterSettings.tagFilters()).orElse(Map.of());
        for (Map.Entry<String, String> tagFilter : tagFilters.entrySet()) {
            if (tags.containsKey(tagFilter.getKey()) && !tagFilter.getValue().equals(tags.get(tagFilter.getKey()))) {
                return false;
            }
        }
        return true;
    }

    private boolean majorOsUpgradeAllowed(FreeIpaImageFilterSettings imageFilterSettings, String targetOs) {
        Optional<OsType> currentOsType = OsType.getByOsOptional(imageFilterSettings.currentOs());
        Optional<OsType> targetOsOptional = StringUtils.isNotBlank(targetOs) ? OsType.getByOsOptional(targetOs) : Optional.empty();
        return imageFilterSettings.allowMajorOsUpgrade()
                && (currentOsType.isPresent() && targetOsOptional.isPresent() && currentOsType.get().getMajorOsTargets().contains(targetOsOptional.get()));
    }

    private boolean isMatchingImageIdInRegion(FreeIpaImageFilterSettings imageFilterSettings, Image img) {
        Map<String, String> imagesByRegion = img.getImageSetsByProvider().get(imageFilterSettings.platform());
        if (imagesByRegion == null) {
            return false;
        }
        return Stream.concat(Stream.ofNullable(imagesByRegion.get(imageFilterSettings.region())),
                        azureGalleryImageResolver.findGalleryImage(imageFilterSettings.platform(), imagesByRegion).stream())
                .anyMatch(imageName -> imageName.equalsIgnoreCase(imageFilterSettings.currentImageId()));
    }

    private boolean hasSameUuid(String imageId, Image img) {
        return img.getUuid().equalsIgnoreCase(imageId);
    }

    private boolean hasMatchingSourceImageId(String imageId, Image img) {
        return StringUtils.isNotBlank(img.getSourceImageId()) && img.getSourceImageId().equalsIgnoreCase(imageId);
    }

    public Optional<Image> findMostRecentImage(List<Image> compatibleImages) {
        LOGGER.debug("Not found any image compatible with the application version. Falling back to the most recent image.");
        return compatibleImages.stream()
                .max(newestImageWithPreferredOs());
    }

    public Comparator<Image> newestImageWithPreferredOs() {
        String preferredOs = preferredOsService.getDefaultOs();
        return Comparator.<Image, Integer>comparing(img -> preferredOs.equalsIgnoreCase(img.getOs()) ? 1 : 0)
                .thenComparing(Image::getDate)
                .thenComparing(BY_CREATED_THEN_UUID);
    }
}
