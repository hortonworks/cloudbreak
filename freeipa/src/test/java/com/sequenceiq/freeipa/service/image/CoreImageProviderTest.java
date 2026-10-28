package com.sequenceiq.freeipa.service.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.ProcessingException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.ImageCatalogV4Endpoint;
import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImageV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImagesV4Response;
import com.sequenceiq.cloudbreak.common.exception.WebApplicationExceptionMessageExtractor;
import com.sequenceiq.cloudbreak.constant.AzureConstants;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image;
import com.sequenceiq.freeipa.dto.ImageWrapper;

@ExtendWith(MockitoExtension.class)
class CoreImageProviderTest {

    private static final long WORKSPACE_ID_DEFAULT = 0L;

    private static final String CATALOG_NAME = "catalog name";

    private static final String IMAGE_ID = "image id";

    private static final String REGION = "region";

    private static final String ACCOUNT_ID = "accountId";

    private static final String PLATFORM = "AWS";

    private static final String DATE = "2021-04-09";

    private static final String DESCRIPTION = "description";

    private static final String UUID = "uuid";

    private static final String OS_TYPE = "os type";

    private static final String SOURCE_IMAGE_ID = "source image id";

    private static final String VM_IMAGE_REFERENCE = "vm image";

    private static final String HYPER_V_GENERATION_TAG_VALUE = "2";

    private static final Map<String, Map<String, String>> VM_IMAGES = Collections.singletonMap(PLATFORM, Collections.singletonMap(REGION, VM_IMAGE_REFERENCE));

    @Mock
    private ImageCatalogV4Endpoint imageCatalogV4Endpoint;

    @Mock
    private WebApplicationExceptionMessageExtractor messageExtractor;

    @Mock
    private ProviderSpecificImageFilter providerSpecificImageFilter;

    @Mock
    private FreeIpaImageFilter freeIpaImageFilter;

    @InjectMocks
    private CoreImageProvider victim;

    @Test
    void shouldThrowImageNotFoundExceptionWhenCoreCannotBeReached() throws Exception {
        ProcessingException failure = new ProcessingException("Connection refused");
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenThrow(failure);

        ImageNotFoundException exception = assertThrows(ImageNotFoundException.class, () -> victim.getImage(createImageFilterSettings()));

        assertEquals("Could not get the FreeIPA images of image catalog '" + CATALOG_NAME + "'. " + failure.getMessage(), exception.getMessage());
        assertSame(failure, exception.getCause());
    }

    @Test
    void shouldPropagateFilterImageNotFoundException() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenReturn(anImagesResponse());
        String filterError = "Could not find any FreeIPA image on platform 'AWS' in region 'region' with os 'redhat9' in catalog 'catalog name'";
        ImageNotFoundException failure = new ImageNotFoundException(filterError);
        when(freeIpaImageFilter.filterImages(any(), any())).thenThrow(failure);

        ImageNotFoundException exception = assertThrows(ImageNotFoundException.class, () -> victim.getImage(createImageFilterSettings()));

        assertSame(failure, exception);
        assertEquals(filterError, exception.getMessage());
    }

    @Test
    void shouldThrowImageNotFoundExceptionWithCoreErrorWhenCoreRejectsTheLookup() throws Exception {
        ForbiddenException forbidden = new ForbiddenException();
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenThrow(forbidden);
        String coreError = "Error message: \"This API is not prepared to use it in service-to-service communication.\"";
        when(messageExtractor.getErrorMessage(forbidden)).thenReturn(coreError);

        ImageNotFoundException exception = assertThrows(ImageNotFoundException.class, () -> victim.getImage(createImageFilterSettings()));
        assertEquals("Could not get the FreeIPA images of image catalog '" + CATALOG_NAME + "'. " + coreError, exception.getMessage());
        assertSame(forbidden, exception.getCause());
    }

    @Test
    void shouldReturnEmptyInCaseOfNullResponse() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null)).thenReturn(null);

        Optional<ImageWrapper> actual = victim.getImage(createImageFilterSettings());

        assertTrue(actual.isEmpty());
    }

    @Test
    void shouldReturnResult() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenReturn(anImagesResponse());
        when(freeIpaImageFilter.filterImages(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(freeIpaImageFilter.findMostRecentImage(any())).thenAnswer(invocation -> {
            List<Image> images = invocation.getArgument(0);
            return images.stream().findFirst();
        });

        Optional<ImageWrapper> actual = victim.getImage(createImageFilterSettings());

        ImageWrapper imageWrapper = actual.get();
        assertEquals(CATALOG_NAME, imageWrapper.getCatalogName());
        assertNull(imageWrapper.getCatalogUrl());

        Image image = imageWrapper.getImage();
        assertEquals(DATE, image.getDate());
        assertEquals(DESCRIPTION, image.getDescription());
        assertEquals(UUID, image.getUuid());
        assertEquals(OS_TYPE, image.getOsType());
        assertEquals(VM_IMAGE_REFERENCE, image.getImageSetsByProvider().get(PLATFORM).get(REGION));
        assertEquals(SOURCE_IMAGE_ID, image.getSourceImageId());
        assertEquals(HYPER_V_GENERATION_TAG_VALUE, image.getTags().get(AzureConstants.HYPER_V_GENERATION_TAG));
    }

    @Test
    void testGetImagesdReturnsEmptyListWhenFreeImagesNull() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenReturn(new ImagesV4Response());

        List<ImageWrapper> result = victim.getImages(createImageFilterSettings());

        assertTrue(result.isEmpty());
    }

    @Test
    void testGetImagesReturnsEmptyListInCaseOfNullResponse() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null)).thenReturn(null);

        List<ImageWrapper> result = victim.getImages(createImageFilterSettings());

        assertTrue(result.isEmpty());
    }

    @Test
    void testGetImagesThrowsImageNotFoundExceptionWithCoreError() throws Exception {
        ForbiddenException forbidden = new ForbiddenException();
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenThrow(forbidden);
        String coreError = "Error message: \"This API is not prepared to use it in service-to-service communication.\"";
        when(messageExtractor.getErrorMessage(forbidden)).thenReturn(coreError);

        ImageNotFoundException exception = assertThrows(ImageNotFoundException.class, () -> victim.getImages(createImageFilterSettings()));

        assertEquals("Could not get the FreeIPA images of image catalog '" + CATALOG_NAME + "'. " + coreError, exception.getMessage());
        assertSame(forbidden, exception.getCause());
    }

    @Test
    void testGetImagesWrapsCheckedEndpointException() throws Exception {
        Exception failure = new Exception("Core lookup failed");
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenThrow(failure);

        ImageNotFoundException exception = assertThrows(ImageNotFoundException.class, () -> victim.getImages(createImageFilterSettings()));

        assertEquals("Could not get the FreeIPA images of image catalog '" + CATALOG_NAME + "'. " + failure.getMessage(), exception.getMessage());
        assertSame(failure, exception.getCause());
    }

    @Test
    void testGetImagesThrowsImageNotFoundExceptionWhenCoreCannotBeReached() throws Exception {
        ProcessingException failure = new ProcessingException("Connection refused");
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenThrow(failure);

        ImageNotFoundException exception = assertThrows(ImageNotFoundException.class, () -> victim.getImages(createImageFilterSettings()));

        assertEquals("Could not get the FreeIPA images of image catalog '" + CATALOG_NAME + "'. " + failure.getMessage(), exception.getMessage());
        assertSame(failure, exception.getCause());
    }

    @Test
    void testGetImagesReturnsEmptyListWhenFilterThrowsImageNotFoundException() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenReturn(anImagesResponse());
        FreeIpaImageFilterSettings settings = new FreeIpaImageFilterSettings(null, CATALOG_NAME, null, null, REGION, PLATFORM, false,
                Architecture.X86_64, ACCOUNT_ID);
        when(freeIpaImageFilter.filterImages(any(), any())).thenThrow(new ImageNotFoundException("No matching FreeIPA image"));

        assertTrue(victim.getImages(settings).isEmpty());
    }

    @Test
    void testGetImagesReturnsEmptyListWhenFilterReturnsEmptyList() throws Exception {
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenReturn(anImagesResponse());
        when(freeIpaImageFilter.filterImages(any(), any())).thenReturn(List.of());

        assertTrue(victim.getImages(createImageFilterSettings()).isEmpty());
    }

    @Test
    void testGetImages() throws Exception {
        ImagesV4Response imagesV4Response = new ImagesV4Response();
        imagesV4Response.setFreeipaImages(List.of(anImageResponse()));
        when(imageCatalogV4Endpoint.getImagesByName(WORKSPACE_ID_DEFAULT, CATALOG_NAME, null, PLATFORM, null, null, false, false, null))
                .thenReturn(imagesV4Response);
        when(freeIpaImageFilter.filterImages(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

        List<ImageWrapper> result = victim.getImages(createImageFilterSettings());

        assertEquals(1, result.size());
        ImageWrapper imageWrapper = result.get(0);
        assertEquals(CATALOG_NAME, imageWrapper.getCatalogName());
        assertNull(imageWrapper.getCatalogUrl());
        Image image = imageWrapper.getImage();
        assertEquals(DATE, image.getDate());
        assertEquals(DESCRIPTION, image.getDescription());
        assertEquals(UUID, image.getUuid());
        assertEquals(OS_TYPE, image.getOsType());
        assertEquals(VM_IMAGE_REFERENCE, image.getImageSetsByProvider().get(PLATFORM).get(REGION));
    }

    private FreeIpaImageFilterSettings createImageFilterSettings() {
        return new FreeIpaImageFilterSettings(IMAGE_ID, CATALOG_NAME, null, null, REGION, PLATFORM, false, Architecture.X86_64, ACCOUNT_ID);
    }

    private ImageV4Response anImageResponse() {
        ImageV4Response response = new ImageV4Response();
        response.setDate(DATE);
        response.setDescription(DESCRIPTION);
        response.setUuid(UUID);
        response.setOsType(OS_TYPE);
        response.setImageSetsByProvider(VM_IMAGES);
        response.setSourceImageId(SOURCE_IMAGE_ID);
        response.setTags(Map.of(AzureConstants.HYPER_V_GENERATION_TAG, HYPER_V_GENERATION_TAG_VALUE));

        return response;
    }

    private ImagesV4Response anImagesResponse() {
        ImagesV4Response imagesV4Response = new ImagesV4Response();
        imagesV4Response.setFreeipaImages(List.of(anImageResponse()));
        return imagesV4Response;
    }
}
