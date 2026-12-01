package com.sequenceiq.it.util.imagevalidation;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;

import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.testng.ITestResult;
import org.testng.util.Strings;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import com.dyngr.Polling;
import com.dyngr.core.AttemptResults;
import com.dyngr.exception.PollerStoppedException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.annotations.VisibleForTesting;
import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImageV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImagesV4Response;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.it.cloudbreak.assertion.image.ImageAssertions;
import com.sequenceiq.it.cloudbreak.client.ImageCatalogTestClient;
import com.sequenceiq.it.cloudbreak.cloud.v4.CommonCloudProperties;
import com.sequenceiq.it.cloudbreak.cloud.v4.CommonClusterManagerProperties;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.imagecatalog.ImageCatalogTestDto;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.listener.PassedTestsReporter;
import com.sequenceiq.it.cloudbreak.testcase.e2e.freeipa.FreeIpaUpgradeTests;
import com.sequenceiq.it.cloudbreak.testcase.e2e.hybrid.BasicHybridCloudE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.imagevalidation.BaseImageValidatorE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.imagevalidation.ImageContentValidatorE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.imagevalidation.PrewarmImageValidatorE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.java.ForceJavaVersionE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.l0promotion.BasicEnvironmentVirtualGroupTest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.l0promotion.MonitoringTests;
import com.sequenceiq.it.cloudbreak.testcase.e2e.sdx.SdxUpgradeTests;
import com.sequenceiq.it.util.TestNGUtil;

@Component
public class ImageValidatorE2ETestUtil {

    @VisibleForTesting
    static final Map<String, Class<?>> ALL_TESTS_FOR_FREEIPA = Map.of(
            "testAddUsersToEnvironment", BasicEnvironmentVirtualGroupTest.class,
            "testAddGroupsToEnvironment", BasicEnvironmentVirtualGroupTest.class,
            "testHAFreeIpaInstanceUpgrade", FreeIpaUpgradeTests.class,
            "testMonitoringOnEnvironment", MonitoringTests.class
    );

    @VisibleForTesting
    static final Map<String, Class<?>> ALL_TESTS_FOR_RUNTIME = Map.of(
            "testClusterProvisionWithForcedJavaVersion", ForceJavaVersionE2ETest.class,
            "testSDXUpgrade", SdxUpgradeTests.class,
            "testMonitoringOnFreeIpaSdxDistrox", MonitoringTests.class,
            "testPythonVersionsAreCorrect", ImageContentValidatorE2ETest.class,
            "testJavaVersionsAreCorrect", ImageContentValidatorE2ETest.class,
            "testOsVersionsAreCorrect", ImageContentValidatorE2ETest.class
    );

    private static final Logger LOGGER = LoggerFactory.getLogger(ImageValidatorE2ETestUtil.class);

    private static final String ADD_TESTCASE_SIGN = "+";

    private static final String SKIP_TESTCASE_SIGN = "-";

    @Inject
    private CommonCloudProperties commonCloudProperties;

    @Inject
    private CommonClusterManagerProperties commonClusterManagerProperties;

    @Inject
    private ImageCatalogTestClient imageCatalogTestClient;

    @Inject
    private TestNGUtil testNGUtil;

    @Inject
    private ImageAssertions imageAssertions;

    @Value("${integrationtest.imageValidation.type:}")
    private ImageValidationType imageValidationType;

    @Value("${integrationtest.imageValidation.runAdditionalTests:false}")
    private String runAdditionalTests;

    @Value("${integrationtest.imageValidation.imageWait.timeoutInMinutes:15}")
    private int imageWaitTimeoutInMinutes;

    @Value("${integrationtest.imageValidation.imageLookup.retryIntervalInSeconds:10}")
    private int imageLookupRetryIntervalInSeconds;

    private final Clock clock = Clock.systemUTC();

    public void setupTest(TestContext testContext) {
        createDefaultUser(testContext);
        testContext.getCloudProvider().getCloudFunctionality().cloudStorageInitialize();
        createSourceCatalogIfNotExistsAndValidateDefaultImage(testContext);
    }

    private void createDefaultUser(TestContext testContext) {
        testContext.as();
    }

    public void validateImageIdAndWriteToFile(TestContext testContext, ImageValidatorE2ETest e2ETest) {
        String imageId = isFreeIpaImageValidation() ? e2ETest.getFreeIpaImageId(testContext) : e2ETest.getCbImageId(testContext);
        if (Strings.isNotNullAndNotEmpty(imageId)) {
            if (testContext.getCurrentTestResult().getStatus() == ITestResult.SUCCESS) {
                String expectedImageUuid = getImageUuid();
                if (Strings.isNotNullAndNotEmpty(expectedImageUuid) && !expectedImageUuid.equalsIgnoreCase(imageId)) {
                    throw new RuntimeException("The test was successful but the image is not the expected one. Actual: " + imageId
                            + " Expected: " + expectedImageUuid);
                }
                LOGGER.info("The test was successful with this image: {}", imageId);
            }
            writeImageIdToFile(e2ETest, imageId);
        }
    }

    private void createSourceCatalogIfNotExistsAndValidateDefaultImage(TestContext testContext) {
        String imageUuid = getImageUuid();
        if (Strings.isNotNullAndNotEmpty(imageUuid) && !isFreeIpaImageValidation()) {
            createImageValidationSourceCatalog(testContext,
                    commonCloudProperties.getImageValidation().getSourceCatalogUrl(),
                    getImageCatalogName());
        }
    }

    public boolean isImageValidation() {
        return imageValidationType != null;
    }

    public boolean isFreeIpaImageValidation() {
        return imageValidationType == ImageValidationType.FREEIPA;
    }

    // TODO CB-35749 temporary workaround: retry while the image catalog cache still serves stale content without the new image
    public Optional<ImageV4Response> getImageUnderValidation(TestContext testContext) {
        String imageUuid = getImageUuid();
        if (!isImageValidation() || isFreeIpaImageValidation() || Strings.isNullOrEmpty(imageUuid)) {
            return queryImageUnderValidation(testContext);
        }
        AtomicInteger attempt = new AtomicInteger();
        Instant deadline = clock.instant().plus(Duration.ofMinutes(imageWaitTimeoutInMinutes));
        try {
            return Polling.waitPeriodly(imageLookupRetryIntervalInSeconds, TimeUnit.SECONDS)
                    .stopIfException(true)
                    .run(() -> {
                        Optional<ImageV4Response> image = queryImageUnderValidation(testContext);
                        int attemptCount = attempt.incrementAndGet();
                        if (image.isPresent()) {
                            return AttemptResults.finishWith(image);
                        } else if (clock.instant().isBefore(deadline)) {
                            LOGGER.info("Image '{}' is not found in '{}' image catalog (attempt {}), it might be served from a stale cache. "
                                    + "Retrying in {} seconds.", imageUuid, getImageCatalogName(), attemptCount, imageLookupRetryIntervalInSeconds);
                            return AttemptResults.justContinue();
                        } else {
                            LOGGER.warn("Image '{}' is not found in '{}' image catalog after {} attempts in {} minutes.", imageUuid,
                                    getImageCatalogName(), attemptCount, imageWaitTimeoutInMinutes);
                            return AttemptResults.finishWith(Optional.<ImageV4Response>empty());
                        }
                    });
        } catch (PollerStoppedException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw new TestFailException("Failed to query image for validation!", e.getCause() != null ? e.getCause() : e);
        }
    }

    private Optional<ImageV4Response> queryImageUnderValidation(TestContext testContext) {

        final String imageUuid = getImageUuid();
        ImagesV4Response imagesV4Response = null;
        if (isFreeIpaImageValidation()) {

            try {
                RestTemplate restTemplate = new RestTemplate();
                //Sadly for FreeIPA we have a URL, not a catalog name!
                String url = getImageCatalogName();
                String json = restTemplate.getForObject(url, String.class);

                ObjectMapper mapper = new ObjectMapper();
                JsonNode root = mapper.readTree(json);
                JsonNode images = root.path("images").path("freeipa-images");
                for (JsonNode image : images) {
                    if (imageUuid.equals(image.path("uuid").asText())) {
                        ImageV4Response response = new ImageV4Response();
                        response.setDefaultImage(true);
                        response.setCreated(image.path("created").asLong());
                        response.setPublished(image.path("published").asLong());
                        response.setDate(image.path("date").asText());
                        response.setDescription(image.path("description").asText());
                        response.setOs(image.path("os").asText());
                        response.setOsType(image.path("os_type").asText());
                        response.setArchitecture(image.path("architecture").asText());
                        response.setUuid(image.path("uuid").asText());
                        return Optional.of(response);
                    }
                }
                return Optional.empty();
            } catch (Exception e) {
                throw new TestFailException("Failed to query FreeIPA image for validation!");
            }

        } else {
            imagesV4Response = getImages(testContext);
            List<ImageV4Response> images = new LinkedList<>();
            images.addAll(imagesV4Response.getBaseImages());
            images.addAll(imagesV4Response.getCdhImages());
            return images.stream()
                    .filter(img -> img.getUuid().equalsIgnoreCase(imageUuid))
                    .findFirst();
        }
    }

    private ImagesV4Response getImages(TestContext testContext) {
        return getImages(testContext, getImageCatalogName());
    }

    private ImagesV4Response getImages(TestContext testContext, String catalogName) {
        testContext
                .given(ImageCatalogTestDto.class)
                    .withName(catalogName)
                .when(imageCatalogTestClient.getV4WithAllImages())
                .validate();
        return testContext.get(ImageCatalogTestDto.class).getResponse().getImages();
    }

    public String getImageCatalogName() {
        return isFreeIpaImageValidation()
                ? commonCloudProperties.getImageValidation().getFreeIpaImageCatalog()
                : commonCloudProperties.getImageValidation().getSourceCatalogName();
    }

    public String getImageUuid() {
        return isFreeIpaImageValidation()
                ? commonCloudProperties.getImageValidation().getFreeIpaImageUuid()
                : commonCloudProperties.getImageValidation().getImageUuid();
    }

    public Architecture getArchitecture(TestContext testContext) {
        Optional<ImageV4Response> imageUnderValidation = getImageUnderValidation(testContext);
        String architecture = imageUnderValidation.isPresent() ? imageUnderValidation.get().getArchitecture() : null;
        return Architecture.fromStringWithFallback(architecture);
    }

    private void createImageValidationSourceCatalog(TestContext testContext, String url, String name) {
        testContext
                .given(ImageCatalogTestDto.class)
                    .withUrl(url)
                    .withName(name)
                    .withoutCleanup()
                .when(imageCatalogTestClient.createIfNotExistV4())
                .then(imageAssertions.validateContainsImage(getImageUuid()))
                .validate();
    }

    private void writeImageIdToFile(ImageValidatorE2ETest e2ETest, String imageId) {
        try {
            File file = new File("ImageId-" + e2ETest.getClass().getSimpleName());
            FileUtils.writeStringToFile(file, "IMAGE_ID=" + imageId, StandardCharsets.UTF_8);
        } catch (IOException e) {
            LOGGER.error("Writing image id to file failed: ", e);
        }
    }

    public ImageV4Response getUpgradeSourceImage(TestContext testContext) {
        ImageV4Response imageUnderValidation = getImageUnderValidation(testContext).orElseThrow();
        String runtimeVersion = shouldValidateWithSameRuntime(imageUnderValidation)
                ? imageUnderValidation.getVersion()
                : commonClusterManagerProperties.getUpgrade().getMatrix().get(imageUnderValidation.getVersion());
        if (runtimeVersion == null) {
            throw new TestFailException("Upgrade matrix entry is not defined for image version " + imageUnderValidation.getVersion());
        }
        Architecture architecture = Architecture.fromStringWithFallback(imageUnderValidation.getArchitecture());
        String validatedReleaseVersion = imageUnderValidation.getTags().get("release-version");
        return getImages(testContext, "cdp-default").getCdhImages().stream()
                .filter(img -> img.getCreated() < imageUnderValidation.getCreated())
                .filter(img -> Objects.equals(imageUnderValidation.getImageSetsByProvider().keySet(), img.getImageSetsByProvider().keySet()))
                .filter(img -> Objects.equals(imageUnderValidation.getOs(), img.getOs()))
                .filter(img -> Objects.equals(architecture, Architecture.fromStringWithFallback(img.getArchitecture())))
                .filter(img -> Objects.equals(runtimeVersion, img.getVersion()))
                .filter(img -> compareVersions(img.getTags().get("release-version"), validatedReleaseVersion) > 0)
                .max(Comparator.comparing(ImageV4Response::getCreated))
                .orElseThrow(() -> new TestFailException("No upgrade source image found for " + imageUnderValidation.getUuid()));
    }

    public static int compareVersions(String version1, String version2) {

        // We might be comparing images with missing release-id, even if it's highly unlikely.
        if (Strings.isNullOrEmpty(version1) && Strings.isNotNullAndNotEmpty(version2)) {
            return -1;
        } else if (Strings.isNullOrEmpty(version2) && Strings.isNotNullAndNotEmpty(version1)) {
            return 1;
        } else if (Strings.isNullOrEmpty(version1) && Strings.isNullOrEmpty(version2)) {
            return 0;
        }

        String[] levels1 = version1.split("\\.");
        String[] levels2 = version2.split("\\.");
        int maxLength = Math.max(levels1.length, levels2.length);
        for (int i = 0; i < maxLength; i++) {
            int v1 = i < levels1.length ? Integer.parseInt(levels1[i]) : 0;
            int v2 = i < levels2.length ? Integer.parseInt(levels2[i]) : 0;
            if (v1 < v2) {
                return -1;
            }
            if (v1 > v2) {
                return 1;
            }
        }
        return 0;
    }

    private boolean shouldValidateWithSameRuntime(ImageV4Response imageUnderValidation) {
        return isRhel9InitialVersion(imageUnderValidation) || isRhel8InitialVersion(imageUnderValidation)
                || isArm64InitialVersion(imageUnderValidation);
    }

    private boolean isRhel9InitialVersion(ImageV4Response imageUnderValidation) {
        return OsType.RHEL9.getOs().equalsIgnoreCase(imageUnderValidation.getOs())
                && "7.3.2".equals(imageUnderValidation.getVersion());
    }

    private boolean isRhel8InitialVersion(ImageV4Response imageUnderValidation) {
        return OsType.RHEL8.getOs().equalsIgnoreCase(imageUnderValidation.getOs())
                && "7.2.17".equals(imageUnderValidation.getVersion());
    }

    private boolean isArm64InitialVersion(ImageV4Response imageUnderValidation) {
        return Architecture.ARM64.equals(Architecture.fromStringWithFallback(imageUnderValidation.getArchitecture()))
                && "7.3.1".equals(imageUnderValidation.getVersion());
    }

    public List<XmlSuite> getSuites() {
        XmlSuite suite = testNGUtil.createSuite("Image validation test suite");
        XmlTest basicTests = testNGUtil.createTest(suite, "Basic tests", true);

        if (imageValidationType == null) {
            throw new IllegalStateException("integrationtest.imageValidation.type must not be null");
        }
        switch (imageValidationType) {
            case BASE -> {
                if (commonCloudProperties.isYcloudTest()) {
                    testNGUtil.addTestCase(basicTests, BasicHybridCloudE2ETest.class, "testHybridSdx");
                } else {
                    testNGUtil.addTestCase(basicTests, BaseImageValidatorE2ETest.class, "testProvisioningWithBaseImage");
                }
            }
            case FREEIPA -> {
                addTestCase(basicTests);
                if (!"none".equalsIgnoreCase(runAdditionalTests)) {
                    XmlTest additionalTests = testNGUtil.createTest(suite, "Additional FreeIPA tests", false);
                    ALL_TESTS_FOR_FREEIPA.forEach((k, v) -> {
                        addTestCaseIfRequested(additionalTests, v, k);
                    });
                }
            }
            case RUNTIME -> {
                addTestCase(basicTests);
                if (!"none".equalsIgnoreCase(runAdditionalTests)) {
                    XmlTest additionalTests = testNGUtil.createTest(suite, "Additional Runtime tests", false);
                    ALL_TESTS_FOR_RUNTIME.forEach((k, v) -> {
                        addTestCaseIfRequested(additionalTests, v, k);
                    });
                }
            }
            default -> throw new IllegalStateException("Unknown image validation type: " + imageValidationType);
        }
        return List.of(suite);
    }

    private void addTestCase(XmlTest xmlTest) {
        addTestCaseIfRequested(xmlTest, PrewarmImageValidatorE2ETest.class, "testCreateInternalSdxAndDistrox");
    }

    private void addTestCaseIfRequested(XmlTest xmlTest, Class<?> testClass, String methodName) {
        if (runAdditionalTests != null) {
            String[] runAdditionalTestsArray = runAdditionalTests.split(",");
            if (runAdditionalTests.contains(ADD_TESTCASE_SIGN)) {
                if (Arrays.stream(runAdditionalTestsArray).map(String::trim).anyMatch(s -> s.equals(ADD_TESTCASE_SIGN + methodName))) {
                    LOGGER.info("Adding test case {}::{}", testClass.getSimpleName(), methodName);
                    testNGUtil.addTestCase(xmlTest, testClass, methodName);
                }
                return;
            }
            if (Arrays.stream(runAdditionalTestsArray).map(String::trim).anyMatch(s -> s.equals(SKIP_TESTCASE_SIGN + methodName))
                    || "none".equalsIgnoreCase(runAdditionalTests)) {
                LOGGER.debug("Skipping ignored test case {}::{}", testClass.getSimpleName(), methodName);
                return;
            }
        }
        if (!PassedTestsReporter.isAlreadyPassedTest(testClass, methodName)) {
            LOGGER.info("Adding test case {}::{}", testClass.getSimpleName(), methodName);
            testNGUtil.addTestCase(xmlTest, testClass, methodName);
        } else {
            LOGGER.debug("Skipping already passed test case {}::{}", testClass.getSimpleName(), methodName);
        }
    }
}
