package com.sequenceiq.freeipa.service.image;

import static com.sequenceiq.cloudbreak.constant.AzureConstants.HYPER_V_GENERATION_TAG;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;

@ExtendWith(MockitoExtension.class)
class AzureGalleryImageResolverTest {

    private static final String ACCOUNT_ID = "1234";

    private static final String GALLERY_IMAGE_ID = "/subscriptions/sub-id/resourceGroups/image-rg/providers/Microsoft.Compute/galleries/cdp_images"
            + "/images/freeipa-g2/versions/1.0.0";

    private static final Map<String, String> IMAGES_BY_REGION = Map.of("West US", "https://cldrwestus.blob.core.windows.net/images/freeipa.vhd",
            "Gallery", GALLERY_IMAGE_ID);

    @Mock
    private EntitlementService entitlementService;

    @Mock
    private Image image;

    @InjectMocks
    private AzureGalleryImageResolver underTest;

    @Test
    void resolveReturnsGalleryImageForGen2ImageWithEntitlement() {
        when(image.getTags()).thenReturn(Map.of(HYPER_V_GENERATION_TAG, "2"));
        when(entitlementService.isAzureImageGalleryEnabled(ACCOUNT_ID)).thenReturn(true);

        Optional<String> result = underTest.resolve("azure", IMAGES_BY_REGION, image, ACCOUNT_ID);

        assertThat(result).contains(GALLERY_IMAGE_ID);
    }

    @Test
    void resolveReturnsEmptyWithoutEntitlement() {
        when(image.getTags()).thenReturn(Map.of(HYPER_V_GENERATION_TAG, "2"));
        when(entitlementService.isAzureImageGalleryEnabled(ACCOUNT_ID)).thenReturn(false);

        Optional<String> result = underTest.resolve("azure", IMAGES_BY_REGION, image, ACCOUNT_ID);

        assertThat(result).isEmpty();
    }

    @Test
    void resolveReturnsEmptyForGen1ImageWithoutCheckingEntitlement() {
        when(image.getTags()).thenReturn(Map.of(HYPER_V_GENERATION_TAG, "1"));

        assertThat(underTest.resolve("azure", IMAGES_BY_REGION, image, ACCOUNT_ID)).isEmpty();
        verify(entitlementService, never()).isAzureImageGalleryEnabled(any());
    }

    @Test
    void resolveReturnsEmptyWhenGalleryKeyIsMissing() {
        assertThat(underTest.resolve("azure", Map.of("West US", "vhd"), image, ACCOUNT_ID)).isEmpty();
        verify(entitlementService, never()).isAzureImageGalleryEnabled(any());
    }

    @Test
    void findGalleryImageIgnoresGenerationAndEntitlement() {
        assertThat(underTest.findGalleryImage("AZURE", IMAGES_BY_REGION)).contains(GALLERY_IMAGE_ID);
        verify(entitlementService, never()).isAzureImageGalleryEnabled(any());
    }

    @Test
    void findGalleryImageReturnsEmptyForNonAzurePlatform() {
        assertThat(underTest.findGalleryImage("aws", IMAGES_BY_REGION)).isEmpty();
    }

    @Test
    void resolveReturnsEmptyForNonAzurePlatform() {
        assertThat(underTest.resolve("aws", IMAGES_BY_REGION, image, ACCOUNT_ID)).isEmpty();
        verify(entitlementService, never()).isAzureImageGalleryEnabled(any());
    }

    @Test
    void resolveReturnsEmptyWhenAccountIdIsNull() {
        assertThat(underTest.resolve("azure", IMAGES_BY_REGION, image, null)).isEmpty();
        verify(entitlementService, never()).isAzureImageGalleryEnabled(any());
    }
}
