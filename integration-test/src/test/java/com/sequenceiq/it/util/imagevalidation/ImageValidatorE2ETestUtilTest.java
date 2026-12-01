package com.sequenceiq.it.util.imagevalidation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.testng.xml.XmlSuite;
import org.testng.xml.XmlTest;

import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImageCatalogV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImageV4Response;
import com.sequenceiq.cloudbreak.api.endpoint.v4.imagecatalog.responses.ImagesV4Response;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.it.cloudbreak.action.Action;
import com.sequenceiq.it.cloudbreak.client.ImageCatalogTestClient;
import com.sequenceiq.it.cloudbreak.cloud.v4.CommonCloudProperties;
import com.sequenceiq.it.cloudbreak.cloud.v4.CommonCloudProperties.ImageValidation;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.imagecatalog.ImageCatalogTestDto;
import com.sequenceiq.it.cloudbreak.exception.TestFailException;
import com.sequenceiq.it.cloudbreak.microservice.CloudbreakClient;
import com.sequenceiq.it.cloudbreak.testcase.e2e.imagevalidation.ImageContentValidatorE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.imagevalidation.PrewarmImageValidatorE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.java.ForceJavaVersionE2ETest;
import com.sequenceiq.it.cloudbreak.testcase.e2e.sdx.SdxUpgradeTests;
import com.sequenceiq.it.util.TestNGUtil;

@ExtendWith(MockitoExtension.class)
class ImageValidatorE2ETestUtilTest {

    private static final String IMAGE_UUID = "image-uuid";

    private static final String CATALOG_NAME = "catalog-name";

    @Mock
    private TestNGUtil testNGUtil;

    @Mock
    private CommonCloudProperties commonCloudProperties;

    @Mock
    private ImageCatalogTestClient imageCatalogTestClient;

    @Mock
    private TestContext testContext;

    @Mock
    private ImageCatalogTestDto imageCatalogTestDto;

    @Mock
    private Action<ImageCatalogTestDto, CloudbreakClient> getImageCatalogAction;

    @InjectMocks
    private ImageValidatorE2ETestUtil underTest;

    @Captor
    private ArgumentCaptor<Class<?>> testClassCaptor;

    @Captor
    private ArgumentCaptor<String> methodNameCaptor;

    @ParameterizedTest
    @MethodSource("imageValidationTypeAndCloudPlatform")
    void getSuitesTestMethodsExist(ImageValidationType imageValidationType, CloudPlatform cloudPlatform) throws NoSuchMethodException {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "all");
        ReflectionTestUtils.setField(underTest, "imageValidationType", imageValidationType);
        lenient().when(commonCloudProperties.getCloudProvider()).thenReturn(cloudPlatform.getDislayName());
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());
        doNothing().when(testNGUtil).addTestCase(any(), testClassCaptor.capture(), methodNameCaptor.capture());

        underTest.getSuites();

        for (int i = 0; i < testClassCaptor.getAllValues().size(); i++) {
            Class<?> testClass = testClassCaptor.getAllValues().get(i);
            String methodName = methodNameCaptor.getAllValues().get(i);
            if (Arrays.stream(testClass.getMethods()).noneMatch(method -> methodName.equalsIgnoreCase(method.getName()))) {
                fail(String.format("Non-existent test is part of imagevalidation suite: %s.%s", testClass.getSimpleName(), methodName));
            }
        }
    }

    @Test
    void getSuitesShouldNotAddTestCasesWithNone() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "none");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());

        underTest.getSuites();

        verify(testNGUtil, never()).addTestCase(any(), any(), any());
    }

    @Test
    void getSuitesShouldAddAllTestCasesWithAll() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "all");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());
        doNothing().when(testNGUtil).addTestCase(any(), testClassCaptor.capture(), methodNameCaptor.capture());

        underTest.getSuites();

        assertEquals(ImageValidatorE2ETestUtil.ALL_TESTS_FOR_RUNTIME.size() + 1, methodNameCaptor.getAllValues().size(), "All test methods should be added.");
        assertTrue(testClassCaptor.getAllValues().contains(PrewarmImageValidatorE2ETest.class));
        assertTrue(methodNameCaptor.getAllValues().contains("testCreateInternalSdxAndDistrox"));
        ImageValidatorE2ETestUtil.ALL_TESTS_FOR_RUNTIME.forEach((k, v) -> {
            assertTrue(testClassCaptor.getAllValues().contains(v));
            assertTrue(methodNameCaptor.getAllValues().contains(k));
        });
    }

    @Test
    void getSuitesShouldAddAllTestCasesWithAllFreeipa() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "all");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.FREEIPA);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());
        doNothing().when(testNGUtil).addTestCase(any(), testClassCaptor.capture(), methodNameCaptor.capture());

        underTest.getSuites();

        assertEquals(ImageValidatorE2ETestUtil.ALL_TESTS_FOR_FREEIPA.size() + 1, methodNameCaptor.getAllValues().size(), "All test methods should be added.");
        assertTrue(testClassCaptor.getAllValues().contains(PrewarmImageValidatorE2ETest.class));
        assertTrue(methodNameCaptor.getAllValues().contains("testCreateInternalSdxAndDistrox"));
        ImageValidatorE2ETestUtil.ALL_TESTS_FOR_FREEIPA.forEach((k, v) -> {
            assertTrue(testClassCaptor.getAllValues().contains(v));
            assertTrue(methodNameCaptor.getAllValues().contains(k));
        });
    }

    @Test
    void getSuitesShouldAddOnlyTestCasesWithPlusOptions() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "+testSDXUpgrade,+testPythonVersionsAreCorrect");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());
        doNothing().when(testNGUtil).addTestCase(any(), testClassCaptor.capture(), methodNameCaptor.capture());

        underTest.getSuites();

        assertEquals(2, methodNameCaptor.getAllValues().size(), "Only the selected test methods should be added.");
        assertTrue(testClassCaptor.getAllValues().contains(SdxUpgradeTests.class));
        assertTrue(methodNameCaptor.getAllValues().contains("testSDXUpgrade"));
        assertTrue(testClassCaptor.getAllValues().contains(ImageContentValidatorE2ETest.class));
        assertTrue(methodNameCaptor.getAllValues().contains("testPythonVersionsAreCorrect"));
    }

    @Test
    void getSuitesShouldNotAddTestCasesWithMinusOption() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "-testSDXUpgrade,-testClusterProvisionWithForcedJavaVersion");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());
        doNothing().when(testNGUtil).addTestCase(any(), testClassCaptor.capture(), methodNameCaptor.capture());

        underTest.getSuites();

        assertEquals(ImageValidatorE2ETestUtil.ALL_TESTS_FOR_RUNTIME.size() + 1 - 2,
                methodNameCaptor.getAllValues().size(),
                "None of the negated test methods should be added.");
        assertFalse(testClassCaptor.getAllValues().contains(SdxUpgradeTests.class));
        assertFalse(methodNameCaptor.getAllValues().contains("testSDXUpgrade"));
        assertFalse(testClassCaptor.getAllValues().contains(ForceJavaVersionE2ETest.class));
        assertFalse(methodNameCaptor.getAllValues().contains("testClusterProvisionWithForcedJavaVersion"));
    }

    @Test
    void getSuitesShouldNotAddTestCaseWithOnlySubStringEquality() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "+testSDXUpgradeContinuesWithSomething");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());

        underTest.getSuites();

        verify(testNGUtil, never()).addTestCase(any(), any(), any());
    }

    @Test
    void getSuitesShouldNotSkipTestCaseWithOnlySubStringEquality() {
        ReflectionTestUtils.setField(underTest, "runAdditionalTests", "-testSDXUpgradeContinuesWithSomething");
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        when(testNGUtil.createSuite(any())).thenReturn(new XmlSuite());
        when(testNGUtil.createTest(any(), any(), anyBoolean())).thenReturn(new XmlTest());
        doNothing().when(testNGUtil).addTestCase(any(), testClassCaptor.capture(), methodNameCaptor.capture());

        underTest.getSuites();

        assertEquals(ImageValidatorE2ETestUtil.ALL_TESTS_FOR_RUNTIME.size() + 1, methodNameCaptor.getAllValues().size(), "All test methods should be added.");
        assertTrue(testClassCaptor.getAllValues().contains(PrewarmImageValidatorE2ETest.class));
        assertTrue(methodNameCaptor.getAllValues().contains("testCreateInternalSdxAndDistrox"));
        ImageValidatorE2ETestUtil.ALL_TESTS_FOR_RUNTIME.forEach((k, v) -> {
            assertTrue(testClassCaptor.getAllValues().contains(v));
            assertTrue(methodNameCaptor.getAllValues().contains(k));
        });
    }

    @Test
    void getImageUnderValidationReturnsImageOnFirstAttempt() {
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        ReflectionTestUtils.setField(underTest, "imageLookupRetryIntervalInSeconds", 0);
        ReflectionTestUtils.setField(underTest, "imageWaitTimeoutInMinutes", 15);
        ImageV4Response image = new ImageV4Response();
        image.setUuid(IMAGE_UUID);
        ImagesV4Response images = new ImagesV4Response();
        images.setBaseImages(List.of());
        images.setCdhImages(List.of(image));
        ImageCatalogV4Response response = new ImageCatalogV4Response();
        response.setImages(images);
        ImageValidation imageValidation = new ImageValidation();
        imageValidation.setImageUuid(IMAGE_UUID);
        imageValidation.setSourceCatalogName(CATALOG_NAME);
        when(commonCloudProperties.getImageValidation()).thenReturn(imageValidation);
        when(imageCatalogTestClient.getV4WithAllImages()).thenReturn(getImageCatalogAction);
        when(imageCatalogTestDto.when(getImageCatalogAction)).thenReturn(imageCatalogTestDto);
        when(imageCatalogTestDto.withName(any())).thenReturn(imageCatalogTestDto);
        when(testContext.given(ImageCatalogTestDto.class)).thenReturn(imageCatalogTestDto);
        when(testContext.get(ImageCatalogTestDto.class)).thenReturn(imageCatalogTestDto);
        when(imageCatalogTestDto.getResponse()).thenReturn(response);

        Optional<ImageV4Response> result = underTest.getImageUnderValidation(testContext);

        assertThat(result).contains(image);
        verify(imageCatalogTestDto, times(1)).validate();
    }

    @Test
    void getImageUnderValidationRetriesUntilImageAppearsInCatalog() {
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        ReflectionTestUtils.setField(underTest, "imageLookupRetryIntervalInSeconds", 0);
        ReflectionTestUtils.setField(underTest, "imageWaitTimeoutInMinutes", 15);
        ImageV4Response cachedImage = new ImageV4Response();
        cachedImage.setUuid("cached-image");
        ImagesV4Response cachedImages = new ImagesV4Response();
        cachedImages.setBaseImages(List.of());
        cachedImages.setCdhImages(List.of(cachedImage));
        ImageCatalogV4Response cachedResponse = new ImageCatalogV4Response();
        cachedResponse.setImages(cachedImages);
        ImageV4Response image = new ImageV4Response();
        image.setUuid(IMAGE_UUID);
        ImagesV4Response images = new ImagesV4Response();
        images.setBaseImages(List.of());
        images.setCdhImages(List.of(cachedImage, image));
        ImageCatalogV4Response response = new ImageCatalogV4Response();
        response.setImages(images);
        ImageValidation imageValidation = new ImageValidation();
        imageValidation.setImageUuid(IMAGE_UUID);
        imageValidation.setSourceCatalogName(CATALOG_NAME);
        when(commonCloudProperties.getImageValidation()).thenReturn(imageValidation);
        when(imageCatalogTestClient.getV4WithAllImages()).thenReturn(getImageCatalogAction);
        when(imageCatalogTestDto.when(getImageCatalogAction)).thenReturn(imageCatalogTestDto);
        when(imageCatalogTestDto.withName(any())).thenReturn(imageCatalogTestDto);
        when(testContext.given(ImageCatalogTestDto.class)).thenReturn(imageCatalogTestDto);
        when(testContext.get(ImageCatalogTestDto.class)).thenReturn(imageCatalogTestDto);
        when(imageCatalogTestDto.getResponse())
                .thenReturn(cachedResponse)
                .thenReturn(cachedResponse)
                .thenReturn(response);

        Optional<ImageV4Response> result = underTest.getImageUnderValidation(testContext);

        assertThat(result).contains(image);
        verify(imageCatalogTestDto, times(3)).validate();
    }

    @Test
    void getImageUnderValidationFailsAfterTimeout() {
        ReflectionTestUtils.setField(underTest, "imageValidationType", ImageValidationType.RUNTIME);
        ReflectionTestUtils.setField(underTest, "imageLookupRetryIntervalInSeconds", 0);
        ReflectionTestUtils.setField(underTest, "imageWaitTimeoutInMinutes", 15);
        Clock clock = mock(Clock.class);
        Instant start = Instant.parse("2026-12-01T10:00:00Z");
        when(clock.instant()).thenReturn(
                start,
                start.plus(Duration.ofMinutes(1)),
                start.plus(Duration.ofMinutes(2)),
                start.plus(Duration.ofMinutes(3)),
                start.plus(Duration.ofMinutes(4)),
                start.plus(Duration.ofMinutes(5)),
                start.plus(Duration.ofMinutes(15)));
        ReflectionTestUtils.setField(underTest, "clock", clock);
        ImageV4Response cachedImage = new ImageV4Response();
        cachedImage.setUuid("cached-image");
        ImagesV4Response cachedImages = new ImagesV4Response();
        cachedImages.setBaseImages(List.of());
        cachedImages.setCdhImages(List.of(cachedImage));
        ImageCatalogV4Response cachedResponse = new ImageCatalogV4Response();
        cachedResponse.setImages(cachedImages);
        ImageValidation imageValidation = new ImageValidation();
        imageValidation.setImageUuid(IMAGE_UUID);
        imageValidation.setSourceCatalogName(CATALOG_NAME);
        when(commonCloudProperties.getImageValidation()).thenReturn(imageValidation);
        when(imageCatalogTestClient.getV4WithAllImages()).thenReturn(getImageCatalogAction);
        when(imageCatalogTestDto.when(getImageCatalogAction)).thenReturn(imageCatalogTestDto);
        when(imageCatalogTestDto.withName(any())).thenReturn(imageCatalogTestDto);
        when(testContext.given(ImageCatalogTestDto.class)).thenReturn(imageCatalogTestDto);
        when(testContext.get(ImageCatalogTestDto.class)).thenReturn(imageCatalogTestDto);
        when(imageCatalogTestDto.getResponse()).thenReturn(cachedResponse);

        TestFailException exception = assertThrows(TestFailException.class, () -> underTest.getImageUnderValidation(testContext));

        assertEquals("Image 'image-uuid' is not found in 'catalog-name' image catalog after 6 attempts in 15 minutes.", exception.getMessage());
        verify(imageCatalogTestDto, times(6)).validate();
    }

    static Stream<Arguments> imageValidationTypeAndCloudPlatform() {
        Stream.Builder<Arguments> argumentBuilder = Stream.builder();
        for (ImageValidationType imageValidationType : ImageValidationType.values()) {
            for (CloudPlatform cloudPlatform : CloudPlatform.values()) {
                argumentBuilder.add(Arguments.of(imageValidationType, cloudPlatform));
            }
        }
        return argumentBuilder.build();
    }

}
