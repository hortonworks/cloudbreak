package com.sequenceiq.freeipa.service.image;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_V2;
import static com.sequenceiq.cloudbreak.constant.AzureConstants.IMAGE_CATALOG_GALLERY_KEY;

import java.util.Map;
import java.util.Optional;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.util.AzureHyperVGenerationUtil;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;

@Component
public class AzureGalleryImageResolver {

    @Inject
    private EntitlementService entitlementService;

    public Optional<String> resolve(String platform, Map<String, String> imagesByRegion, Image image, String accountId) {
        if (accountId == null) {
            return Optional.empty();
        }
        return findGalleryImage(platform, imagesByRegion)
                .filter(gallery -> isGen2Image(image))
                .filter(gallery -> entitlementService.isAzureImageGalleryEnabled(accountId));
    }

    public Optional<String> findGalleryImage(String platform, Map<String, String> imagesByRegion) {
        if (!CloudPlatform.AZURE.name().equalsIgnoreCase(platform)) {
            return Optional.empty();
        }
        return imagesByRegion.entrySet().stream()
                .filter(entry -> IMAGE_CATALOG_GALLERY_KEY.equalsIgnoreCase(entry.getKey()))
                .map(Map.Entry::getValue)
                .findFirst();
    }

    private boolean isGen2Image(Image image) {
        return AzureHyperVGenerationUtil.toGeneration(image.getTags()).filter(HYPER_V_GENERATION_V2::equals).isPresent();
    }
}
