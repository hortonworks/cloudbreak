package com.sequenceiq.it.cloudbreak.testcase.e2e;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalToIgnoringCase;
import static org.hamcrest.Matchers.not;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.Optional;

import jakarta.annotation.Nonnull;
import jakarta.inject.Inject;

import org.apache.commons.collections4.MapUtils;
import org.apache.commons.io.FileUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.testng.ITestResult;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Listeners;

import com.azure.resourcemanager.resources.models.ResourceGroup;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.common.model.Architecture;
import com.sequenceiq.environment.environment.dto.FreeIpaLoadBalancerType;
import com.sequenceiq.it.cloudbreak.assertion.encryption.SecretEncryptionAssertions;
import com.sequenceiq.it.cloudbreak.assertion.safelogic.SafeLogicAssertions;
import com.sequenceiq.it.cloudbreak.assertion.selinux.SELinuxAssertions;
import com.sequenceiq.it.cloudbreak.config.azure.ResourceGroupProperties;
import com.sequenceiq.it.cloudbreak.context.TestContext;
import com.sequenceiq.it.cloudbreak.dto.environment.EnvironmentTestDto;
import com.sequenceiq.it.cloudbreak.dto.freeipa.FreeIpaTestDto;
import com.sequenceiq.it.cloudbreak.dto.telemetry.TelemetryTestDto;
import com.sequenceiq.it.cloudbreak.testcase.AbstractIntegrationTest;
import com.sequenceiq.it.cloudbreak.util.azure.AzureCloudFunctionality;
import com.sequenceiq.it.cloudbreak.util.spot.SpotRetryOnceTestListener;
import com.sequenceiq.it.cloudbreak.util.spot.SpotRetryUtil;
import com.sequenceiq.it.cloudbreak.util.spot.SpotUtil;
import com.sequenceiq.it.util.CompressUtil;
import com.sequenceiq.it.util.TagsUtil;
import com.sequenceiq.it.util.imagevalidation.ImageValidatorE2ETest;
import com.sequenceiq.it.util.imagevalidation.ImageValidatorE2ETestUtil;

@Listeners(SpotRetryOnceTestListener.class)
public abstract class AbstractE2ETest extends AbstractIntegrationTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(AbstractE2ETest.class);

    @Inject
    private SpotUtil spotUtil;

    @Inject
    private SpotRetryUtil spotRetryUtil;

    @Inject
    private TagsUtil tagsUtil;

    @Inject
    private AzureCloudFunctionality azureCloudFunctionality;

    @Inject
    private ResourceGroupProperties resourceGroupProperties;

    @Inject
    private SafeLogicAssertions safeLogicAssertions;

    @Inject
    private SecretEncryptionAssertions secretEncryptionAssertions;

    @Inject
    private SELinuxAssertions selinuxAssertions;

    @Inject
    private ImageValidatorE2ETestUtil imageValidatorE2ETestUtil;

    @Override
    protected void setupTest(ITestResult testResult) {
        boolean shouldUseSpotInstances = spotUtil.shouldUseSpotInstancesForTest(testResult.getMethod().getConstructorOrMethod().getMethod());
        boolean retried = spotRetryUtil.isRetried(testResult.getMethod());
        spotUtil.setUseSpotInstances(shouldUseSpotInstances && !retried);
        createResourceGroup((TestContext) testResult.getParameters()[0]);
    }

    @Override
    protected void setupTest(TestContext testContext) {
        initializeTest(testContext);
        createDefaultEnvironment(testContext);
    }

    protected void initializeTest(TestContext testContext) {
        createDefaultUser(testContext);
        createDefaultCredential(testContext);
        initializeAzureMarketplaceTermsPolicy(testContext);
    }

    @AfterMethod
    public void tearDownAbstract(Object[] data) {
        TestContext testContext = (TestContext) data[0];
        validateImageIdAndWriteToFile(testContext);
        if (MapUtils.isEmpty(testContext.getExceptionMap())) {
            validateTags(testContext);
            validateSELinux(testContext);
            validateSafeLogic(testContext);
            validateSecretEncryption(testContext);
        }
        compressSELinuxReportDirectory();
        spotUtil.setUseSpotInstances(Boolean.FALSE);
    }

    /**
     * Runs the enabled SSH based validations (SELinux, SafeLogic and secret encryption) right now, then disables them for the teardown.
     * Use it when the instances are terminated during the test (e.g. by a cascading delete): call it right before the deletion,
     * so the validations are run against the live instances and are not repeated in the teardown.
     * If a validation fails, the exception is recorded by the test chain and the later steps are skipped.
     *
     * @param testContext the test context of the running test, should not be null
     */
    protected void runSshValidationsAndSkipThemInTeardown(TestContext testContext) {
        validateSELinux(testContext);
        validateSafeLogic(testContext);
        validateSecretEncryption(testContext);
        testContext.setValidateSelinux(false);
        testContext.skipSafeLogicValidation();
        testContext.skipSecretEncryptionValidation();
    }

    private void validateImageIdAndWriteToFile(TestContext testContext) {
        if (this instanceof ImageValidatorE2ETest imageValidatorE2ETest) {
            try {
                imageValidatorE2ETestUtil.validateImageIdAndWriteToFile(testContext, imageValidatorE2ETest);
            } catch (Exception e) {
                LOGGER.error("Error during image ID validation and writing to file: {}", e.getMessage(), e);
            }
        }
    }

    private void validateTags(TestContext testContext) {
        LOGGER.info("Validating default tags on the created and tagged test resources...");
        testContext.getResourceNames().values().forEach(value -> tagsUtil.verifyTags(value, testContext));
    }

    private void validateSELinux(TestContext testContext) {
        if (testContext.getSELinuxValidation()) {
            LOGGER.info("Validating SELinux on the created resources...");
            selinuxAssertions.validateAllExisting(testContext, false);
        }
    }

    private void compressSELinuxReportDirectory() {
        Path reportDir = Paths.get(SELinuxAssertions.SELINUX_REPORT_DIRECTORY);
        if (Files.isDirectory(reportDir)) {
            try {
                CompressUtil.compressDirectoryToTarGz(reportDir);
                FileUtils.deleteDirectory(reportDir.toFile());
            } catch (IOException e) {
                LOGGER.warn("Error during compression of SELinux report directory. " +
                        "(Possibly race-condition on the deletion of the report directory after compression.)", e);
            }
        } else {
            LOGGER.info("There was no SELinux report directory to compress.");
        }
    }

    private void validateSafeLogic(TestContext testContext) {
        if (testContext.getSafeLogicValidation()) {
            LOGGER.info("Validating SafeLogic installation of created resources...");
            safeLogicAssertions.validate(testContext);
        }
    }

    private void validateSecretEncryption(TestContext testContext) {
        if (testContext.getSecretEncryptionValidation() && testContext.isSecretEncryptionEnabled()) {
            LOGGER.info("Validating secret encryption on the created resources...");
            secretEncryptionAssertions.validateAllExisting(testContext);
        }
    }

    /**
     * Overrides the integration test environment creation with setting Telemetry up for E2E resources by default.
     *
     * @param testContext Spring offers ApplicationContextAware interface to provide configuration of the Integration Test ApplicationContext.
     *                    Should not be null!
     */
    @Override
    protected void createDefaultEnvironment(TestContext testContext) {
        createEnvironment(testContext, Boolean.TRUE, testContext.getCloudProvider().getFreeIpaDefaultNodeCount());
    }

    protected void createEnvironment(TestContext testContext, Boolean createFreeIpa, int freeIpaInstanceCount) {
        createEnvironment(testContext, createFreeIpa, freeIpaInstanceCount, Optional.empty());
    }

    protected void createEnvironment(TestContext testContext, Boolean createFreeIpa, int freeIpaInstanceCount,
        Optional<FreeIpaLoadBalancerType> loadBalancerType) {
        setUpEnvironmentTestDto(testContext, createFreeIpa, freeIpaInstanceCount, loadBalancerType)
                .when(getEnvironmentTestClient().create())
                .awaitForCreationFlow()
                .when(getEnvironmentTestClient().describe())
                .validate();
        if (createFreeIpa) {
            testContext
                    .given(FreeIpaTestDto.class)
                    .when(getFreeIpaTestClient().describe())
                    .validate();
        }
    }

    protected EnvironmentTestDto setUpEnvironmentTestDto(TestContext testContext, Boolean createFreeIpa, int freeIpaInstanceCount) {
        return setUpEnvironmentTestDto(testContext, createFreeIpa, freeIpaInstanceCount, Optional.empty());
    }

    protected EnvironmentTestDto setUpEnvironmentTestDto(TestContext testContext, Boolean createFreeIpa, int freeIpaInstanceCount,
        Optional<FreeIpaLoadBalancerType> loadBalancerType) {
        return testContext
                .given("telemetry", TelemetryTestDto.class)
                .withLogging()
                .withReportClusterLogs()
                .given(EnvironmentTestDto.class)
                .withTelemetry("telemetry")
                .withCreateFreeIpaLoadBalancer(loadBalancerType)
                .withResourceEncryption(testContext.isResourceEncryptionEnabled())
                .withFreeIpaNodes(freeIpaInstanceCount)
                .withCreateFreeIpa(createFreeIpa);
    }

    protected void createEnvironmentWithFreeIpa(TestContext testContext, Architecture architecture) {
        createResourceGroup(testContext);
        super.createEnvironmentWithFreeIpa(testContext, architecture);
    }

    @Override
    protected void createDefaultDatalake(TestContext testContext) {
        createResourceGroup(testContext);
        super.createDefaultDatalake(testContext);
    }

    @Override
    protected void createDatalakeWithVersion(TestContext testContext, String runtimeVersion) {
        createResourceGroup(testContext);
        super.createDatalakeWithVersion(testContext, runtimeVersion);
    }

    @Override
    protected void createDefaultDatahub(TestContext testContext) {
        createResourceGroup(testContext);
        super.createDefaultDatahub(testContext);
    }

    @Override
    protected void createStorageOptimizedDatahub(TestContext testContext) {
        createResourceGroup(testContext);
        super.createStorageOptimizedDatahub(testContext);
    }

    /**
     * Given Cloud Platform is the only supported one for the test. (Invoked in the 'setupTest')
     * <p>
     * If the actual Cloud provider is different as the provided one, it throws {@link AssertionError}.
     *
     * @param cloudPlatform the supported Cloud Platform. (Must not be null)
     */
    protected void assertSupportedCloudPlatform(@Nonnull CloudPlatform cloudPlatform) {
        String cloudProvider = commonCloudProperties().getCloudProvider();
        assertThat(
                String.format("The only supported cloud provider for this test is [%s]. Actual cloud provider is [%s].",
                        cloudPlatform.name(), cloudProvider),
                cloudProvider,
                equalToIgnoringCase(cloudPlatform.name()));
    }

    /**
     * Given Cloud Platform is not supported for the test. (Invoked in the 'setupTest')
     * <p>
     * If the actual Cloud provider is the same as the provided one, it throws {@link AssertionError}.
     *
     * @param cloudPlatform the NOT supported cloud platform. (Must not be null)
     */
    protected void assertNotSupportedCloudPlatform(@Nonnull CloudPlatform cloudPlatform) {
        String cloudProvider = commonCloudProperties().getCloudProvider();
        assertThat(
                String.format("The [%s] cloud provider is NOT supported for this test!", cloudProvider),
                cloudProvider,
                not(equalToIgnoringCase(cloudPlatform.name())));
    }

    protected String getBaseLocationForPreTermination(TestContext testContext) {
        return testContext.getCloudProvider().getBaseLocationForPreTermination();
    }

    protected void createResourceGroup(TestContext testContext) {
        String cloudProvider = commonCloudProperties().getCloudProvider();

        if (CloudPlatform.AZURE.name().equalsIgnoreCase(cloudProvider)) {
            Map<String, String> tags = Map.of("owner", testContext.getActingUserOwnerTag(),
                    "creation-timestamp", testContext.getCreationTimestampTag());
            ResourceGroup temporaryResourceGroup = azureCloudFunctionality.createResourceGroup(resourceGroupProperties.getResourceGroupName(), tags);
            LOGGER.info("The temporary single resource group '{}' for E2E tests has been provisioned with status '{}' before test has been started!",
                    temporaryResourceGroup.name(), temporaryResourceGroup.provisioningState());
        } else {
            LOGGER.info("Cloud provider is '{}' for E2E tests. So do not need to check then create E2E test resource group for Azure.", cloudProvider);
        }
    }
}
