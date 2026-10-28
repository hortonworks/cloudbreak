package com.sequenceiq.freeipa.service.upgrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.ImageInfoResponse;
import com.sequenceiq.freeipa.dto.ImageWrapper;
import com.sequenceiq.freeipa.entity.ImageEntity;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.service.image.FreeIpaImageFilterSettings;
import com.sequenceiq.freeipa.service.image.FreeipaPlatformStringTransformer;
import com.sequenceiq.freeipa.service.image.ImageNotFoundException;
import com.sequenceiq.freeipa.service.image.ImageService;
import com.sequenceiq.freeipa.service.image.PreferredOsService;

@ExtendWith(MockitoExtension.class)
class UpgradeImageServiceTest {

    private static final String CATALOG_URL = "catalogURL";

    private static final String DEFAULT_OS = "redhat8";

    private static final String ACCOUNT_ID = "accountId";

    @Mock
    private FreeIpaImageFilterSettings imageFilterSettings;

    @Mock
    private ImageService imageService;

    @Mock
    private FreeipaPlatformStringTransformer platformStringTransformer;

    @Mock
    private PreferredOsService preferredOsService;

    @InjectMocks
    private UpgradeImageService underTest;

    @Test
    void testSelectImage() {
        Image image = createImage("now", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImageWrapperAndName(imageFilterSettings)).thenReturn(Pair.of(imageWrapper, "imageName"));

        ImageInfoResponse imageInfoResponse = underTest.selectImage(imageFilterSettings);

        assertEquals(imageWrapper.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image.getDate(), imageInfoResponse.getDate());
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
    }

    @Test
    void testSelectImageWrapperAndName() {
        Image image = createImage("now", "centos7");
        Pair<ImageWrapper, String> imageWrapperAndName = Pair.of(ImageWrapper.ofFreeipaImage(image, CATALOG_URL), "imageName");
        when(imageService.fetchImageWrapperAndName(imageFilterSettings)).thenReturn(imageWrapperAndName);

        Pair<ImageWrapper, String> actual = underTest.selectImageWrapperAndName(imageFilterSettings);

        assertEquals(imageWrapperAndName, actual);
    }

    @Test
    void testSelectImageReturnsTheConvertedSelectedImageWrapperAndName() {
        Image image = createImage("now", "centos7");
        when(imageService.fetchImageWrapperAndName(imageFilterSettings)).thenReturn(Pair.of(ImageWrapper.ofFreeipaImage(image, CATALOG_URL), "imageName"));

        ImageInfoResponse imageInfoResponse = underTest.selectImage(imageFilterSettings);

        assertEquals("imageName", imageInfoResponse.getImageName());
    }

    @Test
    void testCurrentImage() {
        Stack stack = new Stack();
        stack.setId(1L);
        ImageEntity imageEntity = new ImageEntity();
        imageEntity.setImageId("1234-435");
        imageEntity.setImageName("imageName");
        imageEntity.setImageCatalogUrl("catalogUrl");
        imageEntity.setImageCatalogName("catName");
        imageEntity.setOs("centos7");
        when(imageService.getByStackId(1L)).thenReturn(imageEntity);

        ImageInfoResponse imageInfoResponse = underTest.fetchCurrentImage(stack);

        assertEquals(imageEntity.getImageCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageEntity.getImageCatalogUrl(), imageInfoResponse.getCatalog());
        assertNull(imageInfoResponse.getDate());
        assertEquals(imageEntity.getImageId(), imageInfoResponse.getId());
        assertEquals(imageEntity.getOs(), imageInfoResponse.getOs());
    }

    @Test
    void testFindTargetImages() {
        Stack stack = new Stack();
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertEquals(1, targetImages.size());
        ImageInfoResponse imageInfoResponse = targetImages.get(0);
        assertEquals(imageWrapper.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image.getDate(), imageInfoResponse.getDate());
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
    }

    @Test
    void testFindTargetImagesNoNewerImage() {
        Stack stack = new Stack();
        Image image = createImage("2021-07-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertTrue(targetImages.isEmpty());
    }

    @Test
    void testFindTargetImagesImageWithSameId() {
        ReflectionTestUtils.setField(underTest, UpgradeImageService.class, "defaultOs", "centos7", String.class);
        Stack stack = new Stack();
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId(image.getUuid());

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertTrue(targetImages.isEmpty());
    }

    @Test
    void testFindTargetImagesCurrentImageMissingDate() {
        ReflectionTestUtils.setField(underTest, UpgradeImageService.class, "defaultOs", "centos7", String.class);
        Stack stack = new Stack();
        stack.setCloudPlatform("AWS");
        stack.setRegion("reg");
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));
        ArgumentCaptor<FreeIpaImageFilterSettings> captor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        Image currentImageFromCatalog = createImage("2021-08-01", "centos7");
        ImageWrapper currentImageWrapperFromCatalog = ImageWrapper.ofFreeipaImage(currentImageFromCatalog, "asdf");
        when(imageService.getImage(captor.capture())).thenReturn(currentImageWrapperFromCatalog);
        when(preferredOsService.getPreferredOs(any())).thenReturn("centos7");

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setId("222-333");
        currentImage.setCatalog("cat");
        currentImage.setCatalogName("catName");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertEquals(1, targetImages.size());
        ImageInfoResponse imageInfoResponse = targetImages.get(0);
        assertEquals(imageWrapper.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image.getDate(), imageInfoResponse.getDate());
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
        FreeIpaImageFilterSettings settingsRequest = captor.getValue();
        assertEquals(currentImage.getCatalog(), settingsRequest.catalog());
        assertEquals(currentImage.getId(), settingsRequest.currentImageId());
        assertEquals(currentImage.getOs(), settingsRequest.currentOs());
        assertEquals(stack.getRegion(), settingsRequest.region());
        assertEquals(stack.getCloudPlatform().toLowerCase(), settingsRequest.platform());
    }

    @Test
    void testFindTargetImagesCurrentImageMissingDateAndNoDateFromCatalog() {
        ReflectionTestUtils.setField(underTest, UpgradeImageService.class, "defaultOs", "centos7", String.class);
        Stack stack = new Stack();
        stack.setCloudPlatform("AWS");
        stack.setRegion("reg");
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));
        ArgumentCaptor<FreeIpaImageFilterSettings> captor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        Image currentImageFromCatalog = createImage(null, "centos7");
        ImageWrapper currentImageWrapperFromCatalog = ImageWrapper.ofFreeipaImage(currentImageFromCatalog, "asdf");
        when(imageService.getImage(captor.capture())).thenReturn(currentImageWrapperFromCatalog);

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setId("222-333");
        currentImage.setCatalogName("cat");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertTrue(targetImages.isEmpty());
        FreeIpaImageFilterSettings settingsRequest = captor.getValue();
        assertEquals(currentImage.getCatalogName(), settingsRequest.catalog());
        assertEquals(currentImage.getId(), settingsRequest.currentImageId());
        assertEquals(currentImage.getOs(), settingsRequest.currentOs());
        assertEquals(stack.getRegion(), settingsRequest.region());
        assertEquals(stack.getCloudPlatform().toLowerCase(), settingsRequest.platform());
    }

    @Test
    void testFindTargetImagesCurrentImageMissingDateAndNoImageFoundInCatalog() {
        Stack stack = new Stack();
        stack.setCloudPlatform("AWS");
        stack.setRegion("reg");
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));
        ArgumentCaptor<FreeIpaImageFilterSettings> captor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        when(imageService.getImage(captor.capture())).thenThrow(new ImageNotFoundException("Image not found"));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setId("222-333");
        currentImage.setCatalogName("cat");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertTrue(targetImages.isEmpty());
        FreeIpaImageFilterSettings settingsRequest = captor.getValue();
        assertEquals(currentImage.getCatalogName(), settingsRequest.catalog());
        assertEquals(currentImage.getId(), settingsRequest.currentImageId());
        assertEquals(currentImage.getOs(), settingsRequest.currentOs());
        assertEquals(stack.getRegion(), settingsRequest.region());
        assertEquals(stack.getCloudPlatform().toLowerCase(), settingsRequest.platform());
    }

    @Test
    void testFindTargetImagesImageWithWrongDateFormatIgnored() {
        Stack stack = new Stack();
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        Image image2 = createImage("20210901", "centos7");
        ImageWrapper imageWrapper2 = ImageWrapper.ofFreeipaImage(image2, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true)))
                .thenReturn(List.of(Pair.of(imageWrapper, "imageName"), Pair.of(imageWrapper2, "imageName2")));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertEquals(1, targetImages.size());
        ImageInfoResponse imageInfoResponse = targetImages.get(0);
        assertEquals(imageWrapper.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image.getDate(), imageInfoResponse.getDate());
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
    }

    @Test
    void testFindTargetImagesRhel8Added() {
        Stack stack = new Stack();
        stack.setAccountId(ACCOUNT_ID);
        stack.setRegion("region");
        stack.setArchitecture(Architecture.X86_64);
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));
        setDefaultOsToRhel8();
        when(platformStringTransformer.getPlatformString(stack)).thenReturn("aws");
        FreeIpaImageFilterSettings imageFilterSettings = new FreeIpaImageFilterSettings(null, CATALOG_URL, DEFAULT_OS, DEFAULT_OS,
                stack.getRegion(), "aws", false, Architecture.X86_64, ACCOUNT_ID);
        Image rhel8 = createImage("2012-09-01", DEFAULT_OS);
        when(imageService.fetchImageWrapperAndName(imageFilterSettings)).thenReturn(Pair.of(ImageWrapper.ofFreeipaImage(rhel8, CATALOG_URL), "rhel8Image"));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertEquals(2, targetImages.size());
        ImageInfoResponse imageInfoResponse = targetImages.get(0);
        assertEquals(imageWrapper.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image.getDate(), imageInfoResponse.getDate());
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
        ImageInfoResponse imageInfoResponse2 = targetImages.get(1);
        assertNull(imageInfoResponse2.getCatalogName());
        assertEquals(CATALOG_URL, imageInfoResponse2.getCatalog());
        assertEquals(rhel8.getDate(), imageInfoResponse2.getDate());
        assertEquals(rhel8.getUuid(), imageInfoResponse2.getId());
        assertEquals(rhel8.getOs(), imageInfoResponse2.getOs());
    }

    @Test
    void testFindTargetImagesRhel8NotAdded() {
        Stack stack = new Stack();
        stack.setRegion("region");
        Image image = createImage("2021-09-01", DEFAULT_OS);
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(false))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));
        setDefaultOsToRhel8();

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, false);

        assertEquals(1, targetImages.size());
        ImageInfoResponse imageInfoResponse = targetImages.get(0);
        assertEquals(imageWrapper.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image.getDate(), imageInfoResponse.getDate());
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
    }

    @Test
    void testFindTargetImagesDefaultOsNotAddedWhenMajorOsUpgradeDisallowed() {
        Stack stack = new Stack();
        stack.setRegion("region");
        stack.setArchitecture(Architecture.X86_64);
        Image image = createImage("2021-09-01", "centos7");
        ImageWrapper imageWrapper = ImageWrapper.ofFreeipaImage(image, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(false))).thenReturn(List.of(Pair.of(imageWrapper, "imageName")));
        setDefaultOsToRhel8();

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> targetImages = underTest.findTargetImages(stack, CATALOG_URL, currentImage, false);

        assertEquals(1, targetImages.size());
        ImageInfoResponse imageInfoResponse = targetImages.get(0);
        assertEquals(image.getUuid(), imageInfoResponse.getId());
        assertEquals(image.getOs(), imageInfoResponse.getOs());
    }

    @Test
    void testFindTargetImagesWithTagFilters() {
        Stack stack = mock(Stack.class);
        stack.setRegion("region");
        Image image1 = createImage("2021-09-01", DEFAULT_OS, Map.of("tag1", "value1"));
        ImageWrapper imageWrapper1 = ImageWrapper.ofFreeipaImage(image1, CATALOG_URL);
        Image image2 = createImage("2021-09-01", DEFAULT_OS, Map.of("tag1", "not-value1", "tag2", "value2"));
        ImageWrapper imageWrapper2 = ImageWrapper.ofFreeipaImage(image2, CATALOG_URL);
        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(false)))
                .thenReturn(List.of(Pair.of(imageWrapper1, "imageName1"), Pair.of(imageWrapper2, "imageName2")));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-21");
        currentImage.setId("111-222");

        List<ImageInfoResponse> result = underTest.findTargetImages(stack, CATALOG_URL, currentImage, false, Map.of("tag1", "value1", "tag2", "value2"));

        assertThat(result).hasSize(1);
        ImageInfoResponse imageInfoResponse = result.getFirst();
        assertEquals(imageWrapper1.getCatalogName(), imageInfoResponse.getCatalogName());
        assertEquals(imageWrapper1.getCatalogUrl(), imageInfoResponse.getCatalog());
        assertEquals(image1.getDate(), imageInfoResponse.getDate());
        assertEquals(image1.getUuid(), imageInfoResponse.getId());
    }

    /**
     * To ensure {@link UpgradeImageService#fetchDefaultOsImageIfNotPresentInTargets} is updated
     * More fresh image must have higher ordinal or the method should be updated
     */
    @Test
    void testOsTypeOrdinal() {
        assertEquals(0, OsType.CENTOS7.ordinal());
        assertEquals(1, OsType.RHEL8.ordinal());
        assertEquals(2, OsType.RHEL9.ordinal());
        assertEquals(3, OsType.values().length);
    }

    private Image createImage(String date, String os) {
        return createImage(date, os, Map.of());
    }

    private Image createImage(String date, String os, Map<String, String> tags) {
        return new Image(123L, date, "desc", os, UUID.randomUUID().toString(), Map.of(), "magicOs", Map.of(), false, "x86_64", tags);
    }

    private void setDefaultOsToRhel8() {
        ReflectionTestUtils.setField(underTest, UpgradeImageService.class, "defaultOs", DEFAULT_OS, String.class);
    }

    @Test
    void findTargetImagesPrefersLatestCreatedRegardlessOfOrder() {
        Image older = new Image(100L, "2021-09-01", null, DEFAULT_OS, "image-z", Map.of(), null, Map.of(), true, "x86_64");
        Image newer = new Image(200L, "2021-09-01", null, DEFAULT_OS, "image-a", Map.of(), null, Map.of(), true, "x86_64");

        assertTargetImageRegardlessOfOrder(older, newer);
    }

    @Test
    void findTargetImagesBreaksCreatedTieByUuidRegardlessOfOrder() {
        Image first = new Image(200L, "2021-09-01", null, DEFAULT_OS, "image-a", Map.of(), null, Map.of(), true, "x86_64");
        Image last = new Image(200L, "2021-09-01", null, DEFAULT_OS, "image-z", Map.of(), null, Map.of(), true, "x86_64");

        assertTargetImageRegardlessOfOrder(first, last);
    }

    @Test
    void findTargetImagesPreservesDatePriorityOverCreated() {
        Image olderDate = new Image(200L, "2021-09-01", null, DEFAULT_OS, "image-z", Map.of(), null, Map.of(), true, "x86_64");
        Image newerDate = new Image(100L, "2021-10-01", null, DEFAULT_OS, "image-a", Map.of(), null, Map.of(), true, "x86_64");

        assertTargetImageRegardlessOfOrder(olderDate, newerDate);
    }

    private void assertTargetImageRegardlessOfOrder(Image other, Image expected) {
        setDefaultOsToRhel8();
        Stack stack = new Stack();
        Pair<ImageWrapper, String> otherWrapper = Pair.of(ImageWrapper.ofFreeipaImage(other, CATALOG_URL), other.getUuid());
        Pair<ImageWrapper, String> expectedWrapper = Pair.of(ImageWrapper.ofFreeipaImage(expected, CATALOG_URL), expected.getUuid());
        when(imageService.fetchImagesWrapperAndName(stack, CATALOG_URL, DEFAULT_OS, false))
                .thenReturn(List.of(otherWrapper, expectedWrapper), List.of(expectedWrapper, otherWrapper));
        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-01");
        currentImage.setId("current-image");
        currentImage.setOs(DEFAULT_OS);

        assertThat(underTest.findTargetImages(stack, CATALOG_URL, currentImage, false))
                .extracting(ImageInfoResponse::getId).containsExactly(expected.getUuid());
        assertThat(underTest.findTargetImages(stack, CATALOG_URL, currentImage, false))
                .extracting(ImageInfoResponse::getId).containsExactly(expected.getUuid());
    }

    @Test
    void testFindTargetImagesReturnsLatestPerOs() {
        ReflectionTestUtils.setField(underTest, UpgradeImageService.class, "defaultOs", "centos7", String.class);
        Stack stack = new Stack();
        Image centosOld = createImage("2021-09-01", "centos7");
        Image centosNew = createImage("2021-10-01", "centos7");
        Image rhelOld = createImage("2021-07-01", "redhat8");
        Image rhelNew = createImage("2021-09-15", "redhat8");

        when(imageService.fetchImagesWrapperAndName(eq(stack), any(), any(), eq(true))).thenReturn(List.of(
                Pair.of(ImageWrapper.ofFreeipaImage(centosOld, CATALOG_URL), "centosOld"),
                Pair.of(ImageWrapper.ofFreeipaImage(centosNew, CATALOG_URL), "centosNew"),
                Pair.of(ImageWrapper.ofFreeipaImage(rhelOld, CATALOG_URL), "rhelOld"),
                Pair.of(ImageWrapper.ofFreeipaImage(rhelNew, CATALOG_URL), "rhelNew")
        ));

        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setDate("2021-08-01");
        currentImage.setId("111-222");
        currentImage.setOs("centos7");

        List<ImageInfoResponse> result = underTest.findTargetImages(stack, CATALOG_URL, currentImage, true);

        assertEquals(2, result.size());
        assertThat(result).extracting(ImageInfoResponse::getDate).containsExactlyInAnyOrder("2021-10-01", "2021-09-15");
        assertThat(result).extracting(ImageInfoResponse::getOs).containsExactlyInAnyOrder("centos7", "redhat8");
    }
}