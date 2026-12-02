package com.sequenceiq.cloudbreak.service.image;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.Invocation;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.core.Response.Status.Family;

import org.assertj.core.util.Lists;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.test.util.ReflectionTestUtils;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sequenceiq.cloudbreak.TestUtil;
import com.sequenceiq.cloudbreak.client.RestClientFactory;
import com.sequenceiq.cloudbreak.cloud.model.catalog.CloudbreakImageCatalogV3;
import com.sequenceiq.cloudbreak.cloud.model.catalog.CloudbreakVersion;
import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.core.CloudbreakImageCatalogException;
import com.sequenceiq.cloudbreak.service.image.catalog.ImageCatalogServiceProxy;
import com.sequenceiq.cloudbreak.service.image.catalog.model.ImageCatalogWrapper;
import com.sequenceiq.cloudbreak.service.metrics.CloudbreakMetricService;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Metrics;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

@ExtendWith(MockitoExtension.class)
public class CachedImageCatalogWrapperProviderTest {

    private static final String CB_IMAGE_CATALOG_V2_JSON = "cb-image-catalog-v2.json";

    private static final String FREEIPA_IMAGE_CATALOG_V3_JSON = "freeipa-image-catalog-v3.json";

    private static final String CB_IMAGE_CATALOG_RC_JSON = "cb-rc-image-catalog.json";

    private static final String CB_IMAGE_CATALOG_NULL_FIELD_JSON = "cb-image-catalog-null-field.json";

    private static final String CB_IMAGE_CATALOG_VALID_JSON = "cb-image-catalog-valid.json";

    private static final String CB_IMAGE_CATALOG_FILTER_NULL_IMAGES_JSON = "cb-image-catalog-filter-null-images.json";

    private static final String CB_IMAGE_CATALOG_FILTER_IMAGES_NULL_JSON = "cb-image-catalog-filter-images-null.json";

    private static final String FREEIPA_IMAGE_CATALOG_FILTER_IMAGES_NULL_JSON = "freeipa-image-catalog-filter-images-null.json";

    private static final String CB_IMAGE_CATALOG_WITHOUT_BASE_IMAGES = "cb-image-catalog-without-base-images.json";

    private static final String CB_IMAGE_CATALOG_WITHOUT_CDH_IMAGES = "cb-image-catalog-without-cdh-images.json";

    private static final List<String> RC_IMAGE_CATALOG_OS_TYPES = Lists.newArrayList("amazonlinux", "centos7", "amazonlinux2", "sles12", "ubuntu16");

    private static final List<String> CB_AMAZONLINUX_FILTER = Lists.newArrayList("amazonlinux");

    private static final List<String> CB_REDHAT7_FILTER = Lists.newArrayList("redhat7");

    private static final long CACHE_TTL_MINUTES = 15L;

    private static final String CATALOG_URL = "https://example.com/catalog.json";

    private static final String CATALOG_TYPE = "custom";

    private static final String REQUEST_METRIC = "cloudbreak.image.catalog.request";

    private static final String SERVED_METRIC = "cloudbreak.image.catalog.served";

    private static final String DOWNLOADED_BYTES_METRIC = "cloudbreak.image.catalog.downloaded.bytes";

    @InjectMocks
    private CachedImageCatalogWrapperProvider underTest;

    @Mock
    private Client clientMock;

    @Mock
    private WebTarget webTargetMock;

    @Mock
    private Invocation.Builder builderMock;

    @Mock
    private Response responseMock;

    @Mock
    private Response.StatusType statusTypeMock;

    @Mock
    private ImageCatalogServiceProxy imageCatalogServiceProxy;

    @Mock
    private RestClientFactory restClientFactory;

    @Spy
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Spy
    private final CacheManager cacheManager = new ConcurrentMapCacheManager(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE);

    @Spy
    private final CloudbreakMetricService metricService = new CloudbreakMetricService();

    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        meterRegistry = new SimpleMeterRegistry();
        Metrics.addRegistry(meterRegistry);
    }

    @AfterEach
    void tearDown() {
        Metrics.globalRegistry.clear();
        Metrics.removeRegistry(meterRegistry);
        meterRegistry.close();
    }

    @Test
    public void testReadImageCatalogFromFile() throws Exception {

        String path = getPath(CB_IMAGE_CATALOG_V2_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        CloudbreakImageCatalogV3 catalog = underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_V2_JSON).getImageCatalog();

        assertNotNull(catalog);
        Optional<CloudbreakVersion> ver = catalog.getVersions().getCloudbreakVersions().stream().findFirst();
        assertTrue(ver.isPresent(), "Check that the parsed ImageCatalog contains the desired version of Cloudbreak.");
        List<String> imageIds = ver.get().getImageIds();
        assertNotNull(imageIds);
        Optional<String> imageIdOptional = imageIds.stream().findFirst();
        assertTrue(imageIdOptional.isPresent(), "Check that the parsed ImageCatalog contains image reference for the Cloudbreak version.");
        String imageId = imageIdOptional.get();
        boolean baseImageFound = false;
        if (catalog.getImages().getBaseImages() != null) {
            baseImageFound = catalog.getImages().getBaseImages().stream().anyMatch(i -> i.getUuid().equals(imageId));
        }
        assertTrue(baseImageFound, "Check that the parsed ImageCatalog contains image for the Cloudbreak version.");
    }

    @Test
    void testReadImageCatalogFromFileOutsideOfConfigDir(@TempDir Path tempDir) throws Exception {
        Path configDir = Files.createDirectory(tempDir.resolve("conf"));
        Files.copy(TestUtil.getFilePath(getClass(), CB_IMAGE_CATALOG_V2_JSON), tempDir.resolve(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "etcConfigDir", configDir.toString());

        CloudbreakImageCatalogException exception = assertThrows(CloudbreakImageCatalogException.class,
                () -> underTest.getImageCatalogWrapper("../" + CB_IMAGE_CATALOG_V2_JSON));

        assertEquals("Failed to read image catalog from file: '../" + CB_IMAGE_CATALOG_V2_JSON + "'", exception.getMessage());
        assertEquals("Image catalog file '../" + CB_IMAGE_CATALOG_V2_JSON + "' is outside of the config directory.", exception.getCause().getMessage());
        verifyNoInteractions(restClientFactory, imageCatalogServiceProxy);
    }

    @Test
    public void testImageCatalogErrorWhenNull() {
        String path = getPath(CB_IMAGE_CATALOG_NULL_FIELD_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());
        String errorMessage = getErrorMessage(CB_IMAGE_CATALOG_NULL_FIELD_JSON);

        String expected = "Missing required creator property 'images' (index 0)";
        assertTrue(errorMessage.startsWith(expected), "Check that the 'images' field is missing");

    }

    @Test
    void testImageCatalogErrorWhenCatalogUrlIsNull() {
        CloudbreakImageCatalogException exception = assertThrows(CloudbreakImageCatalogException.class,
                () -> underTest.getImageCatalogWrapper(null));

        assertEquals("Unable to fetch image catalog. The catalogUrl is null.", exception.getMessage());
        verifyNoInteractions(cacheManager, restClientFactory);
    }

    @Test
    void testImageCatalogErrorWhenCacheIsNotConfigured() {
        doReturn(null).when(cacheManager).getCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE);

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> underTest.getImageCatalogWrapper(CATALOG_URL));

        assertEquals("Cache 'imageCatalogCache' is not configured.", exception.getMessage());
        verifyNoInteractions(restClientFactory);
    }

    @Test
    void testHttpImageCatalogErrorWhenContentIsNull() {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn("null");

        CloudbreakImageCatalogException exception = assertThrows(CloudbreakImageCatalogException.class,
                () -> underTest.getImageCatalogWrapper(CATALOG_URL));

        assertEquals(String.format("Failed to read the content of '%s' as an image catalog.", CATALOG_URL), exception.getMessage());
        verifyNoInteractions(imageCatalogServiceProxy);
    }

    @Test
    void testHttpImageCatalogErrorWhenResponseCannotBeProcessed() {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(webTargetMock.getUri()).thenReturn(URI.create(CATALOG_URL));
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenThrow(new ProcessingException("Unexpected end of stream"));

        CloudbreakImageCatalogException exception = assertThrows(CloudbreakImageCatalogException.class,
                () -> underTest.getImageCatalogWrapper(CATALOG_URL));

        assertEquals(String.format("Failed to process image catalog from '%s' due to: 'Unexpected end of stream'", CATALOG_URL),
                exception.getMessage());
        verifyNoInteractions(imageCatalogServiceProxy);
    }

    @Test
    void testEvictImageCatalogCacheErrorWhenCacheIsNotConfigured() {
        doReturn(null).when(cacheManager).getCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE);

        IllegalStateException exception = assertThrows(IllegalStateException.class,
                () -> underTest.evictImageCatalogCache(CATALOG_URL));

        assertEquals("Cache 'imageCatalogCache' is not configured.", exception.getMessage());
    }

    private String getPath(String catalogUrl) {
        try {
            return TestUtil.getFilePath(getClass(), catalogUrl).getParent().toString();
        } catch (Exception e) {
            throw new RuntimeException(String.format("Catalog JSON cannot be read: %s", catalogUrl), e);
        }
    }

    @Test
    public void testImageCatalogValid() throws CloudbreakImageCatalogException {
        String path = getPath(CB_IMAGE_CATALOG_VALID_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());
        underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_VALID_JSON);
    }

    @Test
    public void testImageCatalogFilterNothing() throws CloudbreakImageCatalogException, IOException {
        String path = getPath(CB_IMAGE_CATALOG_RC_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        CloudbreakImageCatalogV3 actualCatalog = underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_RC_JSON).getImageCatalog();

        List<String> actualOsTypes = getImageCatalogOses(actualCatalog);
        assertEquals(RC_IMAGE_CATALOG_OS_TYPES, actualOsTypes);

        ObjectMapper objectMapper = new ObjectMapper();
        CloudbreakImageCatalogV3 expectedCatalog =
                objectMapper.readValue(Paths.get(path, CB_IMAGE_CATALOG_RC_JSON).toFile(), CloudbreakImageCatalogV3.class);

        assertEquals(mapToUuid(expectedCatalog.getImages().getBaseImages()), mapToUuid(actualCatalog.getImages().getBaseImages()));
        assertEquals(mapToUuid(expectedCatalog.getImages().getCdhImages()), mapToUuid(actualCatalog.getImages().getCdhImages()));
    }

    private List<String> mapToUuid(List<Image> imageList) {
        return imageList.stream()
                .map(Image::getUuid)
                .collect(Collectors.toList());
    }

    @Test
    public void testCbImageCatalogFilterToAmazonlinux() throws CloudbreakImageCatalogException, IOException {
        String path = getPath(CB_IMAGE_CATALOG_V2_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", CB_AMAZONLINUX_FILTER);

        CloudbreakImageCatalogV3 actualCatalog = underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_V2_JSON).getImageCatalog();

        List<String> actualOsTypes = getImageCatalogOses(actualCatalog);
        assertEquals(CB_AMAZONLINUX_FILTER, actualOsTypes);

        ObjectMapper objectMapper = new ObjectMapper();
        CloudbreakImageCatalogV3 expectedCatalog = objectMapper.readValue(Paths.get(path, CB_IMAGE_CATALOG_V2_JSON).toFile(), CloudbreakImageCatalogV3.class);

        assertEquals(mapToUuid(expectedCatalog.getImages().getBaseImages()), mapToUuid(actualCatalog.getImages().getBaseImages()));
        assertEquals(mapToUuid(Collections.emptyList()), mapToUuid(actualCatalog.getImages().getCdhImages()));
        assertEquals(3, expectedCatalog.getImages().getCdhImages().size());
    }

    @Test
    public void testFreeipaImageCatalogFilterToRedhat7() throws CloudbreakImageCatalogException, IOException {
        String path = getPath(FREEIPA_IMAGE_CATALOG_V3_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", CB_REDHAT7_FILTER);

        CloudbreakImageCatalogV3 actualCatalog = underTest.getImageCatalogWrapper(FREEIPA_IMAGE_CATALOG_V3_JSON).getImageCatalog();

        assertEquals(mapToUuid(Collections.emptyList()), mapToUuid(actualCatalog.getImages().getBaseImages()));
        assertEquals(mapToUuid(Collections.emptyList()), mapToUuid(actualCatalog.getImages().getCdhImages()));
        assertEquals(1, actualCatalog.getImages().getFreeIpaImages().size());
        assertEquals("81851893-8340-411d-afb7-e1b55107fb10", actualCatalog.getImages().getFreeIpaImages().get(0).getUuid());
    }

    private List<String> getImageCatalogOses(CloudbreakImageCatalogV3 actualCatalog) {
        return actualCatalog.getImages().getBaseImages().stream()
                .map(Image::getOs)
                .distinct()
                .collect(Collectors.toList());
    }

    @Test
    public void testHttpImageCatalogValid() throws CloudbreakImageCatalogException, IOException {
        String path = getPath(CB_IMAGE_CATALOG_VALID_JSON);
        String catalogUrl = CATALOG_URL;

        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(catalogUrl)).thenReturn(clientMock);
        when(clientMock.target(catalogUrl)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn(Files.readString(Paths.get(path, CB_IMAGE_CATALOG_V2_JSON)));

        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        CloudbreakImageCatalogV3 actualCatalog = underTest.getImageCatalogWrapper(catalogUrl).getImageCatalog();

        CloudbreakImageCatalogV3 expectedCatalog = objectMapper.readValue(Paths.get(path, CB_IMAGE_CATALOG_V2_JSON).toFile(), CloudbreakImageCatalogV3.class);

        assertEquals(mapToUuid(expectedCatalog.getImages().getBaseImages()), mapToUuid(actualCatalog.getImages().getBaseImages()));
        assertEquals(mapToUuid(expectedCatalog.getImages().getCdhImages()), mapToUuid(actualCatalog.getImages().getCdhImages()));

    }

    @Test
    public void testHttpImageCatalogNotValidJson() {
        String path = getPath(CB_IMAGE_CATALOG_VALID_JSON);
        String catalogUrl = CATALOG_URL;

        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(catalogUrl)).thenReturn(clientMock);
        when(clientMock.target(catalogUrl)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn("image catalog");

        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        assertThrows(CloudbreakImageCatalogException.class, () -> underTest.getImageCatalogWrapper(catalogUrl));
    }

    @Test
    public void testImageCatalogFilterNullImages() throws CloudbreakImageCatalogException {
        String path = getPath(CB_IMAGE_CATALOG_FILTER_NULL_IMAGES_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        CloudbreakImageCatalogV3 imageCatalogV2 = underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_FILTER_NULL_IMAGES_JSON).getImageCatalog();
        assertEquals(1L, imageCatalogV2.getImages().getBaseImages().get(0).getImageSetsByProvider().values().size());
    }

    @Test
    public void testCbImageCatalogFilterImagesNull() throws CloudbreakImageCatalogException {
        String path = getPath(CB_IMAGE_CATALOG_FILTER_IMAGES_NULL_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        assertThrows(CloudbreakImageCatalogException.class, () -> underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_FILTER_IMAGES_NULL_JSON));
    }

    @Test
    public void testFreeipaImageCatalogFilterImagesNull() throws CloudbreakImageCatalogException {
        String path = getPath(FREEIPA_IMAGE_CATALOG_FILTER_IMAGES_NULL_JSON);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        assertThrows(CloudbreakImageCatalogException.class, () -> underTest.getImageCatalogWrapper(FREEIPA_IMAGE_CATALOG_FILTER_IMAGES_NULL_JSON));
    }

    @Test
    public void testImageCatalogWithoutBaseImages() throws CloudbreakImageCatalogException {
        String path = getPath(CB_IMAGE_CATALOG_WITHOUT_BASE_IMAGES);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        CloudbreakImageCatalogV3 imageCatalogV2 = underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_WITHOUT_BASE_IMAGES).getImageCatalog();
        assertNotNull(imageCatalogV2.getImages().getBaseImages());
    }

    @Test
    public void testImageCatalogWithoutCdhImages() throws CloudbreakImageCatalogException {
        String path = getPath(CB_IMAGE_CATALOG_WITHOUT_CDH_IMAGES);
        ReflectionTestUtils.setField(underTest, "etcConfigDir", path);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        CloudbreakImageCatalogV3 imageCatalogV2 = underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_WITHOUT_CDH_IMAGES).getImageCatalog();
        assertNotNull(imageCatalogV2.getImages().getCdhImages());
    }

    @Test
    void testHttpImageCatalogWithoutEtagIsNotRevalidated() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, second);
        verify(builderMock, times(1)).get();
    }

    @Test
    void testHttpImageCatalogIsReloadedAfterEviction() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.evictImageCatalogCache(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertNotSame(first, second);
        verify(builderMock, times(2)).get();
        verify(responseMock, times(2)).readEntity(String.class);
    }

    @Test
    void testCachedImageCatalogIsServedOnConnectionError() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock).thenThrow(new ProcessingException("Connection refused"));
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, second);
        verify(builderMock, times(2)).get();
    }

    @Test
    void testCachedImageCatalogIsServedOnServerError() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(webTargetMock.getUri()).thenReturn(URI.create(CATALOG_URL));
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL, Family.SERVER_ERROR);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", null);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, second);
        verify(builderMock, times(2)).get();
        verify(responseMock, times(1)).readEntity(String.class);
        verify(responseMock, times(2)).close();
    }

    @Test
    void testHttpImageCatalogFetchFailsWhenNothingIsCached() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock).thenThrow(new ProcessingException("Connection refused"));
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.evictImageCatalogCache(CATALOG_URL);

        assertThrows(CloudbreakImageCatalogException.class, () -> underTest.getImageCatalogWrapper(CATALOG_URL));
    }

    @Test
    void testHttpImageCatalogIsServedFromCacheWhenEtagIsNotChanged() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(responseMock.getStatus()).thenReturn(Status.OK.getStatusCode());
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, second);
        verify(builderMock, times(2)).get();
        verify(responseMock, times(1)).readEntity(String.class);
    }

    @Test
    void testHttpImageCatalogIsServedFromCacheWhenServerResponds304() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatus()).thenReturn(Status.NOT_MODIFIED.getStatusCode());
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", null);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, second);
        verify(builderMock, times(2)).get();
        verify(builderMock, times(1)).header(eq(HttpHeaders.IF_NONE_MATCH), any());
        verify(builderMock).header(HttpHeaders.IF_NONE_MATCH, "\"etag-1\"");
        verify(responseMock, times(1)).readEntity(String.class);
    }

    @Test
    void testCacheEntryIsRefreshedWhenServerResponds304() throws Exception {
        Cache imageCatalogCache = spyImageCatalogCache();
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatus()).thenReturn(Status.NOT_MODIFIED.getStatusCode());
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", null);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        verify(imageCatalogCache, times(2)).put(eq(CATALOG_URL), any());
    }

    @Test
    void testCacheEntryIsRefreshedWhenEtagIsNotChanged() throws Exception {
        Cache imageCatalogCache = spyImageCatalogCache();
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(responseMock.getStatus()).thenReturn(Status.OK.getStatusCode());
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        verify(imageCatalogCache, times(2)).put(eq(CATALOG_URL), any());
    }

    @Test
    void testCacheEntryIsNotRefreshedWhenRevalidationFails() throws Exception {
        Cache imageCatalogCache = spyImageCatalogCache();
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock).thenThrow(new ProcessingException("Connection refused"));
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        verify(imageCatalogCache, times(1)).put(eq(CATALOG_URL), any());
    }

    @Test
    void testDelayedNotModifiedResponseDoesNotOverwriteConcurrentlyUpdatedCatalog() throws Exception {
        Response initialResponse = okResponse("\"etag-1\"");
        Response notModifiedResponse = notModifiedResponseFor("\"etag-1\"");
        Response modifiedResponse = okResponse("\"etag-2\"");
        Response revalidatedResponse = notModifiedResponseFor("\"etag-2\"");
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        ImageCatalogWrapper[] concurrentlyServed = new ImageCatalogWrapper[1];
        when(builderMock.get())
                .thenReturn(initialResponse)
                .thenAnswer(invocation -> {
                    // While this revalidation is in flight, another request fetches and caches the modified catalog.
                    concurrentlyServed[0] = underTest.getImageCatalogWrapper(CATALOG_URL);
                    return notModifiedResponse;
                })
                .thenReturn(modifiedResponse)
                .thenReturn(revalidatedResponse);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper initial = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper servedByDelayedRequest = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper servedAfterwards = underTest.getImageCatalogWrapper(CATALOG_URL);

        ImageCatalogWrapper modified = concurrentlyServed[0];
        assertNotSame(initial, modified);
        assertSame(modified, servedByDelayedRequest);
        assertSame(modified, servedAfterwards);
        verify(builderMock).header(HttpHeaders.IF_NONE_MATCH, "\"etag-2\"");
    }

    @Test
    void testInFlightRevalidationDoesNotRestoreConcurrentlyEvictedCatalog() throws Exception {
        Response initialResponse = okResponse("\"etag-1\"");
        Response notModifiedResponse = notModifiedResponseFor("\"etag-1\"");
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get())
                .thenReturn(initialResponse)
                .thenAnswer(invocation -> {
                    underTest.evictImageCatalogCache(CATALOG_URL);
                    return notModifiedResponse;
                });
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper initial = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper servedByInFlightRequest = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(initial, servedByInFlightRequest);
        assertNull(cacheManager.getCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE).get(CATALOG_URL));
    }

    @Test
    void testServerErrorWithSameEtagIsNotTreatedAsSuccessfulRevalidation() throws Exception {
        Cache imageCatalogCache = spyImageCatalogCache();
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(webTargetMock.getUri()).thenReturn(URI.create(CATALOG_URL));
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatus()).thenReturn(Status.INTERNAL_SERVER_ERROR.getStatusCode());
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL, Family.SERVER_ERROR);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, second);
        verify(imageCatalogCache, times(1)).put(eq(CATALOG_URL), any());
        verify(responseMock, times(1)).readEntity(String.class);
        assertEquals(1L, requestCount("error"));
        assertEquals(0L, requestCount("not_modified"));
        assertEquals(1.0, servedCount("stale_on_error"));
        assertEquals(0.0, servedCount("revalidated"));
    }

    @Test
    void testHttpImageCatalogIsReloadedWhenEtagIsChanged() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(responseMock.getStatus()).thenReturn(Status.OK.getStatusCode());
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", "\"etag-2\"", "\"etag-2\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);
        ImageCatalogWrapper third = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertNotSame(first, second);
        assertSame(second, third);
        verify(builderMock, times(3)).get();
        verify(responseMock, times(2)).readEntity(String.class);
    }

    @Test
    void testCachedImageCatalogExpiresAfterTtl() throws Exception {
        AtomicLong nanoTime = useImageCatalogCacheWithTicker();
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        nanoTime.addAndGet(TimeUnit.MINUTES.toNanos(CACHE_TTL_MINUTES + 1));
        ImageCatalogWrapper second = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertNotSame(first, second);
        verify(builderMock, never()).header(eq(HttpHeaders.IF_NONE_MATCH), any());
        verify(responseMock, times(2)).readEntity(String.class);
    }

    @Test
    void testRevalidationExtendsCachedImageCatalogTtl() throws Exception {
        AtomicLong nanoTime = useImageCatalogCacheWithTicker();
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatus()).thenReturn(Status.NOT_MODIFIED.getStatusCode());
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", null);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        ImageCatalogWrapper first = underTest.getImageCatalogWrapper(CATALOG_URL);
        nanoTime.addAndGet(TimeUnit.MINUTES.toNanos(CACHE_TTL_MINUTES - 5));
        underTest.getImageCatalogWrapper(CATALOG_URL);
        nanoTime.addAndGet(TimeUnit.MINUTES.toNanos(CACHE_TTL_MINUTES - 5));
        ImageCatalogWrapper third = underTest.getImageCatalogWrapper(CATALOG_URL);

        assertSame(first, third);
        verify(builderMock, times(2)).header(HttpHeaders.IF_NONE_MATCH, "\"etag-1\"");
        verify(responseMock, times(1)).readEntity(String.class);
    }

    @Test
    void testCatalogUrlWithQueryParametersIsFetched() throws Exception {
        String catalogUrlWithQuery = "https://cloudbreak-imagecatalog.s3.amazonaws.com/v3-prod-cb-image-catalog.json?catalog-name=custom";
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(catalogUrlWithQuery)).thenReturn(clientMock);
        when(clientMock.target(catalogUrlWithQuery)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        assertNotNull(underTest.getImageCatalogWrapper(catalogUrlWithQuery).getImageCatalog());
        verify(clientMock).target(catalogUrlWithQuery);
    }

    @Test
    void testMetricsWhenServerResponds304() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatus()).thenReturn(Status.NOT_MODIFIED.getStatusCode());
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", null);
        String content = readCatalog(CB_IMAGE_CATALOG_V2_JSON);
        when(responseMock.readEntity(String.class)).thenReturn(content);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        assertEquals(1L, requestCount("initial"));
        assertEquals(1L, requestCount("not_modified"));
        assertEquals(0L, requestCount("modified"));
        assertEquals(1.0, servedCount("fetched"));
        assertEquals(1.0, servedCount("revalidated"));
        assertEquals(content.getBytes(StandardCharsets.UTF_8).length, downloadedBytes());
    }

    @Test
    void testMetricsWhenEtagIsChanged() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"", "\"etag-2\"");
        when(responseMock.getLength()).thenReturn(1000);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        assertEquals(1L, requestCount("initial"));
        assertEquals(1L, requestCount("modified"));
        assertEquals(2.0, servedCount("fetched"));
        assertEquals(2000.0, downloadedBytes());
    }

    @Test
    void testMetricsWhenRevalidationFails() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock).thenThrow(new ProcessingException("Connection refused"));
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.getHeaderString(HttpHeaders.ETAG)).thenReturn("\"etag-1\"");
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        assertEquals(1L, requestCount("initial"));
        assertEquals(1L, requestCount("error"));
        assertEquals(1.0, servedCount("fetched"));
        assertEquals(1.0, servedCount("stale_on_error"));
    }

    @Test
    void testMetricsWhenImageCatalogHasNoEtag() throws Exception {
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(responseMock);
        when(responseMock.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(responseMock.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);
        underTest.getImageCatalogWrapper(CATALOG_URL);

        assertEquals(1L, requestCount("initial"));
        assertEquals(1.0, servedCount("fetched"));
        assertEquals(1.0, servedCount("cache"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"defaultCatalogUrl", "defaultFreeIpaCatalogUrl"})
    void testMetricsUseDefaultCatalogTypeForDefaultCatalogUrl(String defaultCatalogUrlField) throws Exception {
        Response response = okResponse("\"etag-1\"");
        when(restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(CATALOG_URL)).thenReturn(clientMock);
        when(clientMock.target(CATALOG_URL)).thenReturn(webTargetMock);
        when(webTargetMock.request()).thenReturn(builderMock);
        when(builderMock.get()).thenReturn(response);
        ReflectionTestUtils.setField(underTest, defaultCatalogUrlField, CATALOG_URL);
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CATALOG_URL);

        assertEquals(1.0, meterRegistry.get(SERVED_METRIC).tag("CATALOG_TYPE", "default").tag("SOURCE", "fetched").counter().count());
        assertEquals(1L, meterRegistry.get(REQUEST_METRIC).tag("CATALOG_TYPE", "default").tag("RESULT", "initial").timer().count());
        assertEquals(0.0, servedCount("fetched"));
    }

    @Test
    void testMetricsWhenImageCatalogIsReadFromFile() throws Exception {
        ReflectionTestUtils.setField(underTest, "etcConfigDir", getPath(CB_IMAGE_CATALOG_V2_JSON));
        ReflectionTestUtils.setField(underTest, "enabledLinuxTypes", Collections.emptyList());

        underTest.getImageCatalogWrapper(CB_IMAGE_CATALOG_V2_JSON);

        assertEquals(1.0, meterRegistry.get(SERVED_METRIC).tag("CATALOG_TYPE", "file").tag("SOURCE", "fetched").counter().count());
        assertTrue(meterRegistry.find(REQUEST_METRIC).timers().isEmpty());
    }

    private long requestCount(String result) {
        Timer timer = meterRegistry.find(REQUEST_METRIC).tag("CATALOG_TYPE", CATALOG_TYPE).tag("RESULT", result).timer();
        return timer == null ? 0L : timer.count();
    }

    private double servedCount(String source) {
        Counter counter = meterRegistry.find(SERVED_METRIC).tag("CATALOG_TYPE", CATALOG_TYPE).tag("SOURCE", source).counter();
        return counter == null ? 0.0 : counter.count();
    }

    private double downloadedBytes() {
        Counter counter = meterRegistry.find(DOWNLOADED_BYTES_METRIC).tag("CATALOG_TYPE", CATALOG_TYPE).counter();
        return counter == null ? 0.0 : counter.count();
    }

    private AtomicLong useImageCatalogCacheWithTicker() {
        AtomicLong nanoTime = new AtomicLong();
        Cache imageCatalogCache = new CaffeineCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE, Caffeine.newBuilder()
                .ticker(nanoTime::get)
                .executor(Runnable::run)
                .expireAfterWrite(CACHE_TTL_MINUTES, TimeUnit.MINUTES)
                .build());
        doReturn(imageCatalogCache).when(cacheManager).getCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE);
        return nanoTime;
    }

    private Response okResponse(String etag) throws IOException {
        Response response = mock(Response.class);
        when(response.getStatusInfo()).thenReturn(statusTypeMock);
        when(statusTypeMock.getFamily()).thenReturn(Family.SUCCESSFUL);
        when(response.getHeaderString(HttpHeaders.ETAG)).thenReturn(etag);
        when(response.readEntity(String.class)).thenReturn(readCatalog(CB_IMAGE_CATALOG_V2_JSON));
        return response;
    }

    private Response notModifiedResponseFor(String etag) {
        Response response = mock(Response.class);
        when(response.getStatus()).thenReturn(Status.NOT_MODIFIED.getStatusCode());
        when(response.getHeaderString(HttpHeaders.ETAG)).thenReturn(etag);
        return response;
    }

    private Cache spyImageCatalogCache() {
        Cache imageCatalogCache = spy(cacheManager.getCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE));
        doReturn(imageCatalogCache).when(cacheManager).getCache(CachedImageCatalogWrapperProvider.IMAGE_CATALOG_CACHE);
        return imageCatalogCache;
    }

    private String readCatalog(String catalogFile) throws IOException {
        return Files.readString(Paths.get(getPath(catalogFile), catalogFile));
    }

    private String getErrorMessage(String catalogUrl) {
        String errorMessage = "";
        try {
            underTest.getImageCatalogWrapper(catalogUrl);
        } catch (CloudbreakImageCatalogException e) {
            errorMessage = e.getMessage();
        }

        return errorMessage;
    }
}
