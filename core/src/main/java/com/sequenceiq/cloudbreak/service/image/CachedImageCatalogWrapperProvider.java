package com.sequenceiq.cloudbreak.service.image;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.Invocation.Builder;
import jakarta.ws.rs.client.WebTarget;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;
import jakarta.ws.rs.core.Response.Status.Family;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.util.concurrent.Striped;
import com.sequenceiq.cloudbreak.client.RestClientFactory;
import com.sequenceiq.cloudbreak.cloud.model.catalog.CloudbreakImageCatalogV3;
import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.cloud.model.catalog.Images;
import com.sequenceiq.cloudbreak.core.CloudbreakImageCatalogException;
import com.sequenceiq.cloudbreak.service.image.catalog.ImageCatalogServiceProxy;
import com.sequenceiq.cloudbreak.service.image.catalog.model.ImageCatalogMetaData;
import com.sequenceiq.cloudbreak.service.image.catalog.model.ImageCatalogWrapper;
import com.sequenceiq.cloudbreak.service.metrics.CloudbreakMetricService;
import com.sequenceiq.cloudbreak.service.metrics.CloudbreakMetricTag;
import com.sequenceiq.cloudbreak.service.metrics.MetricType;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;

@Component
public class CachedImageCatalogWrapperProvider {

    @VisibleForTesting
    static final String IMAGE_CATALOG_CACHE = "imageCatalogCache";

    private static final Logger LOGGER = LoggerFactory.getLogger(CachedImageCatalogWrapperProvider.class);

    private static final String CATALOG_DEFAULT = "default";

    private static final String CATALOG_CUSTOM = "custom";

    private static final String CATALOG_FILE = "file";

    private static final String REQUEST_INITIAL = "initial";

    private static final String REQUEST_MODIFIED = "modified";

    private static final String REQUEST_NOT_MODIFIED = "not_modified";

    private static final String REQUEST_ERROR = "error";

    private static final String SERVED_FROM_CACHE = "cache";

    private static final String SERVED_REVALIDATED = "revalidated";

    private static final String SERVED_FETCHED = "fetched";

    private static final String SERVED_STALE_ON_ERROR = "stale_on_error";

    private static final int CACHE_UPDATE_LOCK_STRIPES = 16;

    private final Striped<Lock> cacheUpdateLocks = Striped.lazyWeakLock(CACHE_UPDATE_LOCK_STRIPES);

    @Value("${cb.etc.config.dir:}")
    private String etcConfigDir;

    @Value("#{'${cb.enabled.linux.types}'.split(',')}")
    private List<String> enabledLinuxTypes;

    @Value("${cb.image.catalog.url:}")
    private String defaultCatalogUrl;

    @Value("${cb.freeipa.image.catalog.url:}")
    private String defaultFreeIpaCatalogUrl;

    @Inject
    private ObjectMapper objectMapper;

    @Inject
    private ImageCatalogServiceProxy imageCatalogServiceProxy;

    @Inject
    private RestClientFactory restClientFactory;

    @Inject
    private CacheManager cacheManager;

    @Inject
    private CloudbreakMetricService metricService;

    public ImageCatalogWrapper getImageCatalogWrapper(String catalogUrl) throws CloudbreakImageCatalogException {
        if (Objects.isNull(catalogUrl)) {
            throw new CloudbreakImageCatalogException("Unable to fetch image catalog. The catalogUrl is null.");
        }
        Cache cache = getImageCatalogCache();
        CachedImageCatalog cachedImageCatalog = cache.get(catalogUrl, CachedImageCatalog.class);
        String catalogType = getCatalogType(catalogUrl);
        if (cachedImageCatalog != null && cachedImageCatalog.etag() == null) {
            LOGGER.debug("ImageCatalog '{}' is served from cache.", catalogUrl);
            metricService.incrementMetricCounter(MetricType.IMAGE_CATALOG_SERVED,
                    CloudbreakMetricTag.CATALOG_TYPE.name(), catalogType,
                    CloudbreakMetricTag.SOURCE.name(), SERVED_FROM_CACHE);
            return cachedImageCatalog.imageCatalogWrapper();
        }
        try {
            CachedImageCatalog imageCatalog = fetchImageCatalog(catalogUrl, catalogType, cachedImageCatalog);
            String source = imageCatalog == cachedImageCatalog ? SERVED_REVALIDATED : SERVED_FETCHED;
            metricService.incrementMetricCounter(MetricType.IMAGE_CATALOG_SERVED,
                    CloudbreakMetricTag.CATALOG_TYPE.name(), catalogType,
                    CloudbreakMetricTag.SOURCE.name(), source);
            return putIfUnchanged(cache, catalogUrl, cachedImageCatalog, imageCatalog).imageCatalogWrapper();
        } catch (CloudbreakImageCatalogException e) {
            if (cachedImageCatalog == null) {
                throw e;
            }
            LOGGER.warn("Failed to revalidate ImageCatalog '{}', serving the cached version (ETag: {}).", catalogUrl, cachedImageCatalog.etag(), e);
            metricService.incrementMetricCounter(MetricType.IMAGE_CATALOG_SERVED,
                    CloudbreakMetricTag.CATALOG_TYPE.name(), catalogType,
                    CloudbreakMetricTag.SOURCE.name(), SERVED_STALE_ON_ERROR);
            return cachedImageCatalog.imageCatalogWrapper();
        }
    }

    private CachedImageCatalog putIfUnchanged(Cache cache, String catalogUrl, CachedImageCatalog expected, CachedImageCatalog imageCatalog) {
        Lock lock = cacheUpdateLocks.get(catalogUrl);
        lock.lock();
        try {
            CachedImageCatalog current = cache.get(catalogUrl, CachedImageCatalog.class);
            if (current == expected) {
                cache.put(catalogUrl, imageCatalog);
                return imageCatalog;
            }
            LOGGER.debug("ImageCatalog '{}' has been updated concurrently (ETag: {}), not overwriting it with ETag: {}.", catalogUrl,
                    current == null ? null : current.etag(), imageCatalog.etag());
            return current == null ? imageCatalog : current;
        } finally {
            lock.unlock();
        }
    }

    private String getCatalogType(String catalogUrl) {
        if (!catalogUrl.startsWith("http")) {
            return CATALOG_FILE;
        }
        return catalogUrl.equals(defaultCatalogUrl) || catalogUrl.equals(defaultFreeIpaCatalogUrl) ? CATALOG_DEFAULT : CATALOG_CUSTOM;
    }

    private Cache getImageCatalogCache() {
        Cache cache = cacheManager.getCache(IMAGE_CATALOG_CACHE);
        if (cache == null) {
            throw new IllegalStateException(String.format("Cache '%s' is not configured.", IMAGE_CATALOG_CACHE));
        }
        return cache;
    }

    private CachedImageCatalog fetchImageCatalog(String catalogUrl, String catalogType, CachedImageCatalog cachedImageCatalog)
            throws CloudbreakImageCatalogException {
        try {
            long started = System.currentTimeMillis();
            String content;
            String etag = null;
            if (catalogUrl.startsWith("http")) {
                Client client = restClientFactory.getOrCreateWithFollowRedirectsAndSecureForS3(catalogUrl);
                WebTarget target = client.target(catalogUrl);
                long requestStarted = System.nanoTime();
                String requestResult = REQUEST_ERROR;
                try (Response response = sendRequest(target, cachedImageCatalog)) {
                    etag = response.getHeaderString(HttpHeaders.ETAG);
                    if (isNotModified(response, cachedImageCatalog, etag)) {
                        LOGGER.debug("ImageCatalog '{}' is not modified (status: {}, ETag: {}), served from cache.",
                                catalogUrl, response.getStatus(), cachedImageCatalog.etag());
                        requestResult = REQUEST_NOT_MODIFIED;
                        return cachedImageCatalog;
                    }
                    validateResponseStatus(target, response);
                    content = readResponse(target, response);
                    requestResult = cachedImageCatalog == null ? REQUEST_INITIAL : REQUEST_MODIFIED;
                    metricService.incrementMetricCounter(MetricType.IMAGE_CATALOG_DOWNLOADED_BYTES, getDownloadedBytes(response, content),
                            CloudbreakMetricTag.CATALOG_TYPE.name(), catalogType);
                } finally {
                    metricService.recordTimerMetric(MetricType.IMAGE_CATALOG_REQUEST, Duration.ofNanos(System.nanoTime() - requestStarted),
                            CloudbreakMetricTag.CATALOG_TYPE.name(), catalogType,
                            CloudbreakMetricTag.RESULT.name(), requestResult);
                }
            } else {
                content = readCatalogFromFile(catalogUrl);
            }
            CloudbreakImageCatalogV3 catalog = objectMapper.readValue(content, CloudbreakImageCatalogV3.class);
            if (Objects.nonNull(catalog)) {
                imageCatalogServiceProxy.validate(catalog);
                cleanAndValidateMaps(catalog);
                catalog = filterImagesByOsType(catalog);
                ImageCatalogMetaData metaData = imageCatalogServiceProxy.getImageCatalogMetaData(catalog);
                long timeOfParse = System.currentTimeMillis() - started;
                LOGGER.debug("ImageCatalog has been get and parsed from '{}' and took '{}' ms.", catalogUrl, timeOfParse);
                return new CachedImageCatalog(etag, new ImageCatalogWrapper(catalog, metaData));
            }
            throw new CloudbreakImageCatalogException(String.format("Failed to read the content of '%s' as an image catalog.", catalogUrl));
        } catch (RuntimeException e) {
            throw new CloudbreakImageCatalogException(String.format("Failed to get image catalog: %s from %s", e.getMessage(), catalogUrl), e);
        } catch (JsonMappingException e) {
            throw new CloudbreakImageCatalogException(e.getMessage(), e);
        } catch (IOException e) {
            throw new CloudbreakImageCatalogException(String.format("Failed to read image catalog from file: '%s'", catalogUrl), e);
        }
    }

    private CloudbreakImageCatalogV3 filterImagesByOsType(CloudbreakImageCatalogV3 catalog) {
        LOGGER.debug("Filtering images by OS type {}", getEnabledLinuxTypes());
        if (CollectionUtils.isEmpty(getEnabledLinuxTypes())) {
            return catalog;
        }

        Images catalogImages = catalog.getImages();

        List<Image> filteredBaseImages = filterImages(catalogImages.getBaseImages(), enabledOsPredicate());
        List<Image> filteredCdhImages = filterImages(catalogImages.getCdhImages(), enabledOsPredicate());
        List<Image> filteredFreeipaImages = filterImages(catalogImages.getFreeIpaImages(), enabledOsPredicate());

        Images images = new Images(filteredBaseImages, filteredCdhImages, filteredFreeipaImages);
        return new CloudbreakImageCatalogV3(images, catalog.getVersions());
    }

    private List<Image> filterImages(List<Image> imageList, Predicate<Image> predicate) {
        Map<Boolean, List<Image>> partitionedImages = Optional.ofNullable(imageList).orElse(Collections.emptyList()).stream()
                .collect(Collectors.partitioningBy(predicate));
        if (hasFiltered(partitionedImages)) {
            LOGGER.debug("Used filter linuxTypes: | {} | Images filtered: {}",
                    getEnabledLinuxTypes(),
                    partitionedImages.get(false).stream().map(Image::shortDescriptionFormat).collect(Collectors.joining(", ")));
        }
        return partitionedImages.get(true);
    }

    private boolean hasFiltered(Map<Boolean, List<Image>> partitioned) {
        return !partitioned.get(false).isEmpty();
    }

    private Predicate<Image> enabledOsPredicate() {
        return img -> getEnabledLinuxTypes().stream().anyMatch(img.getOs()::equalsIgnoreCase);
    }

    private List<String> getEnabledLinuxTypes() {
        return enabledLinuxTypes.stream().filter(StringUtils::isNoneBlank).collect(Collectors.toList());
    }

    private Response sendRequest(WebTarget target, CachedImageCatalog cachedImageCatalog) {
        Builder request = target.request();
        if (cachedImageCatalog != null) {
            request.header(HttpHeaders.IF_NONE_MATCH, cachedImageCatalog.etag());
        }
        return request.get();
    }

    private boolean isNotModified(Response response, CachedImageCatalog cachedImageCatalog, String etag) {
        if (cachedImageCatalog == null) {
            return false;
        }
        int status = response.getStatus();
        return status == Status.NOT_MODIFIED.getStatusCode()
                || (status == Status.OK.getStatusCode() && cachedImageCatalog.etag().equals(etag));
    }

    private void validateResponseStatus(WebTarget target, Response response) throws CloudbreakImageCatalogException {
        if (!response.getStatusInfo().getFamily().equals(Family.SUCCESSFUL)) {
            throw new CloudbreakImageCatalogException(String.format("Failed to get image catalog from '%s' due to: '%s'",
                    target.getUri().toString(), response.getStatusInfo().getReasonPhrase()));
        }
    }

    private String readResponse(WebTarget target, Response response) throws CloudbreakImageCatalogException {
        try {
            return response.readEntity(String.class);
        } catch (ProcessingException e) {
            throw new CloudbreakImageCatalogException(String.format("Failed to process image catalog from '%s' due to: '%s'",
                    target.getUri().toString(), e.getMessage()));
        }
    }

    private long getDownloadedBytes(Response response, String content) {
        int contentLength = response.getLength();
        return contentLength > 0 ? contentLength : content.getBytes(StandardCharsets.UTF_8).length;
    }

    public void evictImageCatalogCache(String catalogUrl) {
        Cache cache = getImageCatalogCache();
        Lock lock = cacheUpdateLocks.get(catalogUrl);
        lock.lock();
        try {
            cache.evict(catalogUrl);
        } finally {
            lock.unlock();
        }
    }

    private String readCatalogFromFile(String catalogUrl) throws IOException {
        Path configDir = new File(etcConfigDir).toPath().toAbsolutePath().normalize();
        Path customCatalogFile = new File(etcConfigDir, catalogUrl).toPath().toAbsolutePath().normalize();
        if (!customCatalogFile.startsWith(configDir)) {
            LOGGER.warn("Image catalog file '{}' is outside of the config directory '{}'.", customCatalogFile, configDir);
            throw new IOException(String.format("Image catalog file '%s' is outside of the config directory.", catalogUrl));
        }
        return FileReaderUtils.readFileFromPath(customCatalogFile);
    }

    private void cleanAndValidateMaps(CloudbreakImageCatalogV3 catalog) throws CloudbreakImageCatalogException {
        if (Objects.isNull(catalog.getImages())) {
            throw new CloudbreakImageCatalogException("Images are missing from the image catalog.");
        }

        boolean baseImagesValidate = cleanAndAllIsEmpty(catalog.getImages().getBaseImages());
        boolean cdhImagesValidate = cleanAndAllIsEmpty(catalog.getImages().getCdhImages());
        boolean freeipaImagesValidate = cleanAndAllIsEmpty(catalog.getImages().getFreeIpaImages());

        if (!catalog.getImages().getFreeIpaImages().isEmpty()) {
            if (freeipaImagesValidate) {
                throw new CloudbreakImageCatalogException("Freeipa images are empty or every items equals NULL");
            }
        } else {
            if (baseImagesValidate && cdhImagesValidate) {
                throw new CloudbreakImageCatalogException("Base and CDH images are empty or every items equals NULL");
            }
        }
    }

    private boolean cleanAndAllIsEmpty(List<Image> images) {
        return images.stream()
                .peek(i -> i.getImageSetsByProvider().values().removeIf(Objects::isNull))
                .allMatch(i -> i.getImageSetsByProvider().isEmpty());
    }

    private record CachedImageCatalog(String etag, ImageCatalogWrapper imageCatalogWrapper) {
    }
}
