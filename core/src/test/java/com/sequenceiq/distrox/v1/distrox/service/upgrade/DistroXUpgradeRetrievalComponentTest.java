package com.sequenceiq.distrox.v1.distrox.service.upgrade;

import static com.sequenceiq.cloudbreak.ImageCatalogMock.DEFAULT_IMAGE_CATALOG_PATH;
import static com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider.doAs;
import static com.sequenceiq.cloudbreak.cloud.model.catalog.ImagePackageVersion.PYTHON38;
import static com.sequenceiq.cloudbreak.common.mappable.CloudPlatform.AWS;
import static com.sequenceiq.cloudbreak.common.type.ComponentType.cdhProductDetails;
import static com.sequenceiq.cloudbreak.service.image.ImageCatalogService.CDP_DEFAULT_CATALOG_NAME;
import static com.sequenceiq.common.model.OsType.CENTOS7;
import static com.sequenceiq.common.model.OsType.RHEL8;
import static com.sequenceiq.common.model.OsType.RHEL9;
import static com.sequenceiq.distrox.api.v1.distrox.model.upgrade.DistroXUpgradeShowAvailableImages.LATEST_ONLY;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.ws.rs.core.Response;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import com.fasterxml.jackson.core.type.TypeReference;
import com.sequenceiq.cloudbreak.ImageCatalogMock;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.ResourceStatus;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.common.Status;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.InternalUpgradeSettings;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.response.upgrade.UpgradeV4Response;
import com.sequenceiq.cloudbreak.api.service.ExposedServiceCollector;
import com.sequenceiq.cloudbreak.auth.ClouderaManagerLicenseProvider;
import com.sequenceiq.cloudbreak.auth.PaywallAccessChecker;
import com.sequenceiq.cloudbreak.auth.PaywallCredentialPopulator;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.crn.AccountIdService;
import com.sequenceiq.cloudbreak.client.RestClientFactory;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerProduct;
import com.sequenceiq.cloudbreak.cloud.model.ClouderaManagerRepo;
import com.sequenceiq.cloudbreak.cloud.model.catalog.Image;
import com.sequenceiq.cloudbreak.cloud.model.catalog.ImagePackageVersion;
import com.sequenceiq.cloudbreak.cloud.model.component.StackRepoDetails;
import com.sequenceiq.cloudbreak.cluster.service.ClouderaManagerProductsProvider;
import com.sequenceiq.cloudbreak.cluster.service.ClusterComponentConfigProvider;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateGeneratorService;
import com.sequenceiq.cloudbreak.cmtemplate.CmTemplateProcessorFactory;
import com.sequenceiq.cloudbreak.cmtemplate.generator.configuration.CmTemplateGeneratorConfigurationResolver;
import com.sequenceiq.cloudbreak.cmtemplate.generator.dependencies.ServiceDependencyMatrixService;
import com.sequenceiq.cloudbreak.cmtemplate.generator.support.DeclaredVersionService;
import com.sequenceiq.cloudbreak.cmtemplate.generator.support.SupportedVersionService;
import com.sequenceiq.cloudbreak.cmtemplate.generator.template.GeneratedCmTemplateService;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.cloudbreak.common.runtime.RuntimeVersions;
import com.sequenceiq.cloudbreak.common.service.PlatformStringTransformer;
import com.sequenceiq.cloudbreak.converter.ImageToClouderaManagerRepoConverter;
import com.sequenceiq.cloudbreak.core.CloudbreakImageCatalogException;
import com.sequenceiq.cloudbreak.core.CloudbreakImageNotFoundException;
import com.sequenceiq.cloudbreak.core.flow2.service.ReactorFlowManager;
import com.sequenceiq.cloudbreak.domain.Blueprint;
import com.sequenceiq.cloudbreak.domain.BlueprintUpgradeOption;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.StackStatus;
import com.sequenceiq.cloudbreak.domain.stack.cluster.Cluster;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.domain.view.ClusterComponentView;
import com.sequenceiq.cloudbreak.dto.StackDto;
import com.sequenceiq.cloudbreak.repository.StackRepository;
import com.sequenceiq.cloudbreak.sdx.common.PlatformAwareSdxConnector;
import com.sequenceiq.cloudbreak.sdx.common.model.SdxBasicView;
import com.sequenceiq.cloudbreak.service.ComponentConfigProviderService;
import com.sequenceiq.cloudbreak.service.DefaultClouderaManagerRepoService;
import com.sequenceiq.cloudbreak.service.StackCommonService;
import com.sequenceiq.cloudbreak.service.StackMatrixService;
import com.sequenceiq.cloudbreak.service.StackTypeResolver;
import com.sequenceiq.cloudbreak.service.cluster.ClusterDBValidationService;
import com.sequenceiq.cloudbreak.service.cluster.ClusterRepairService;
import com.sequenceiq.cloudbreak.service.cluster.model.HostGroupName;
import com.sequenceiq.cloudbreak.service.cluster.model.RepairValidation;
import com.sequenceiq.cloudbreak.service.cluster.model.Result;
import com.sequenceiq.cloudbreak.service.image.CsdParcelNameMatcher;
import com.sequenceiq.cloudbreak.service.image.CurrentImagePackageProvider;
import com.sequenceiq.cloudbreak.service.image.CurrentImageUsageCondition;
import com.sequenceiq.cloudbreak.service.image.ImageCatalogService;
import com.sequenceiq.cloudbreak.service.image.ImageChangeDto;
import com.sequenceiq.cloudbreak.service.image.ImageService;
import com.sequenceiq.cloudbreak.service.image.ImageUtil;
import com.sequenceiq.cloudbreak.service.image.PreWarmParcelParser;
import com.sequenceiq.cloudbreak.service.image.StatedImage;
import com.sequenceiq.cloudbreak.service.parcel.ClouderaManagerProductTransformer;
import com.sequenceiq.cloudbreak.service.parcel.ManifestMapper;
import com.sequenceiq.cloudbreak.service.parcel.ManifestRetrieverService;
import com.sequenceiq.cloudbreak.service.parcel.ParcelAvailabilityRetrievalService;
import com.sequenceiq.cloudbreak.service.parcel.ParcelFilterService;
import com.sequenceiq.cloudbreak.service.parcel.ParcelService;
import com.sequenceiq.cloudbreak.service.runtimes.SupportedRuntimes;
import com.sequenceiq.cloudbreak.service.stack.CentralCDHVersionCoordinator;
import com.sequenceiq.cloudbreak.service.stack.InstanceGroupService;
import com.sequenceiq.cloudbreak.service.stack.InstanceMetaDataService;
import com.sequenceiq.cloudbreak.service.stack.RuntimeVersionService;
import com.sequenceiq.cloudbreak.service.stack.StackDtoService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.stack.StackStopRestrictionService;
import com.sequenceiq.cloudbreak.service.stack.StackUpgradeService;
import com.sequenceiq.cloudbreak.service.stack.StackViewService;
import com.sequenceiq.cloudbreak.service.upgrade.BaseImagePackageVersionsEnricher;
import com.sequenceiq.cloudbreak.service.upgrade.BaseImageUpgradeService;
import com.sequenceiq.cloudbreak.service.upgrade.BlockedUpgradePath;
import com.sequenceiq.cloudbreak.service.upgrade.ClusterUpgradeAvailabilityService;
import com.sequenceiq.cloudbreak.service.upgrade.ClusterUpgradeCandidateFilterService;
import com.sequenceiq.cloudbreak.service.upgrade.ClusterUpgradePropertiesFactory;
import com.sequenceiq.cloudbreak.service.upgrade.ComponentVersionComparator;
import com.sequenceiq.cloudbreak.service.upgrade.ComponentVersionProvider;
import com.sequenceiq.cloudbreak.service.upgrade.CurrentImageRetrieverService;
import com.sequenceiq.cloudbreak.service.upgrade.ImageComponentVersionsComparator;
import com.sequenceiq.cloudbreak.service.upgrade.ImageFilterParamsFactory;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradeComponents;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradeImageInfoFactory;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradeOptionsResponseFactory;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradePathRestrictionService;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradePermissionProvider;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradePreconditionService;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradeReinitiateService;
import com.sequenceiq.cloudbreak.service.upgrade.UpgradeService;
import com.sequenceiq.cloudbreak.service.upgrade.VersionComparisonContextFactory;
import com.sequenceiq.cloudbreak.service.upgrade.ccm.StackCcmUpgradeService;
import com.sequenceiq.cloudbreak.service.upgrade.image.BlueprintUpgradeOptionCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.BlueprintUpgradeOptionValidator;
import com.sequenceiq.cloudbreak.service.upgrade.image.CdhPackageLocationFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.ClouderaManagerPackageLocationFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.ClusterUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.ClusterUpgradeOsVersionFilterCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.CsdLocationFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.ImageFilterResult;
import com.sequenceiq.cloudbreak.service.upgrade.image.OsChangeService;
import com.sequenceiq.cloudbreak.service.upgrade.image.OsChangeUpgradeCondition;
import com.sequenceiq.cloudbreak.service.upgrade.image.PreWarmParcelLocationFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.CloudPlatformBasedUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.CmAndStackVersionUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.CpuArchUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.CurrentImageUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.EntitlementDrivenPackageLocationFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.IgnoredCmVersionUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.ImageFilterUpgradeService;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.ImageRegionUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.NonCmUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.OsVersionBasedUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.RuntimeDependencyBasedUpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.TargetImageIdImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.filter.UpgradeImageFilter;
import com.sequenceiq.cloudbreak.service.upgrade.image.locked.CmVersionMatcher;
import com.sequenceiq.cloudbreak.service.upgrade.image.locked.LockedComponentChecker;
import com.sequenceiq.cloudbreak.service.upgrade.image.locked.LockedComponentService;
import com.sequenceiq.cloudbreak.service.upgrade.image.locked.ParcelMatcher;
import com.sequenceiq.cloudbreak.service.upgrade.image.locked.StackVersionMatcher;
import com.sequenceiq.cloudbreak.service.upgrade.matrix.UpgradeMatrixDefinition;
import com.sequenceiq.cloudbreak.service.upgrade.matrix.UpgradeMatrixService;
import com.sequenceiq.cloudbreak.service.upgrade.sync.component.ImageReaderService;
import com.sequenceiq.cloudbreak.service.upgrade.validation.PythonVersionBasedRuntimeVersionValidator;
import com.sequenceiq.cloudbreak.service.user.UserService;
import com.sequenceiq.cloudbreak.structuredevent.CloudbreakRestRequestThreadLocalService;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.util.CdhVersionProvider;
import com.sequenceiq.cloudbreak.util.FileReaderUtils;
import com.sequenceiq.cloudbreak.workspace.model.Tenant;
import com.sequenceiq.cloudbreak.workspace.model.Workspace;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.distrox.api.v1.distrox.model.upgrade.DistroXUpgradeShowAvailableImages;
import com.sequenceiq.distrox.api.v1.distrox.model.upgrade.DistroXUpgradeV1Request;
import com.sequenceiq.distrox.api.v1.distrox.model.upgrade.DistroXUpgradeV1Response;
import com.sequenceiq.distrox.v1.distrox.StackUpgradeOperations;
import com.sequenceiq.distrox.v1.distrox.controller.DistroXUpgradeV1Controller;
import com.sequenceiq.distrox.v1.distrox.converter.ClouderaManagerRepositoryV1ToClouderaManagerRepositoryV4Converter;
import com.sequenceiq.distrox.v1.distrox.converter.ClouderaManagerV1ToClouderaManagerV4Converter;
import com.sequenceiq.distrox.v1.distrox.converter.UpgradeConverter;
import com.sequenceiq.distrox.v1.distrox.service.upgrade.rds.DistroXRdsUpgradeService;
import com.sequenceiq.distrox.v1.distrox.service.upgrade.rds.DistroXRdsUpgradeStatusService;

@ExtendWith({SpringExtension.class, MockitoExtension.class})
// LENIENT because this class has stubs that STRICT_STUBS rejects; Boot 4 dropped the listener that
// used to apply lenient stubbing (CB-35263).
@MockitoSettings(strictness = Strictness.LENIENT)
@TestPropertySource(properties = {
        "cb.stoprestriction.restrictedCloudPlatform=AWS",
        "cb.runtimes.latest=7.3.2"
})
public class DistroXUpgradeRetrievalComponentTest {

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:1234:user:1";

    private static final String CLUSTER_CRN = "crn:cdp:datahub:us-west-1:Hortonworks:cluster:bdecadf7-fb39-4bef-85c4-0cdb9e203111";

    private static final String AWS_BASE_IMAGE_ID = "41efe767-7598-4ed6-b3b2-2e93c17811cf";

    private static final String CLUSTER_NAME = "test-cluster";

    private static final Long STACK_ID = 1L;

    private static final long WORKSPACE_ID = 12L;

    private static final String REGION = "eu-central-1";

    private static final String CLOUD_PLATFORM = AWS.name();

    private final ImageCatalogMock imageCatalogMock = new ImageCatalogMock();

    private final Stack stack = createStack();

    private final StackDto mockStackDto = createMockStackDto();

    @Inject
    private DistroXUpgradeV1Controller distroXUpgradeV1Controller;

    @Inject
    private ClusterUpgradeAvailabilityService clusterUpgradeAvailabilityService;

    @Inject
    private BaseImageUpgradeService baseImageUpgradeService;

    @MockitoBean
    private EntitlementService entitlementService;

    @MockitoBean
    private StackService stackService;

    @MockitoBean
    @Qualifier("stackViewServiceDeprecated")
    private StackViewService stackViewService;

    @MockitoBean
    private PlatformAwareSdxConnector platformAwareSdxConnector;

    @MockitoBean
    private ClusterDBValidationService clusterDBValidationService;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private UpgradeService upgradeService;

    @MockitoBean
    private InstanceGroupService instanceGroupService;

    @MockitoBean
    private UpgradePreconditionService upgradePreconditionService;

    @MockitoBean
    private ClusterComponentConfigProvider clusterComponentConfigProvider;

    @MockitoBean
    private ImageCatalogService imageCatalogService;

    @MockitoBean
    private ImageService imageService;

    @MockitoBean
    private ClusterRepairService clusterRepairService;

    @MockitoBean
    private ParcelService parcelService;

    @MockitoBean
    private InstanceMetaDataService instanceMetaDataService;

    @MockitoBean
    private CurrentImageUsageCondition currentImageUsageCondition;

    @MockitoBean
    private RuntimeVersionService runtimeVersionService;

    @MockitoBean
    private StackStopRestrictionService stackStopRestrictionService;

    @MockitoBean
    private ComponentConfigProviderService componentConfigProviderService;

    @MockitoBean
    private StackDtoService stackDtoService;

    @MockitoBean
    private ClusterUpgradePropertiesFactory clusterUpgradePropertiesFactory;

    @MockitoBean
    private StackRepository stackRepository;

    @MockitoBean
    private ExposedServiceCollector exposedServiceCollector;

    @MockitoBean
    private CurrentImagePackageProvider currentImagePackageProvider;

    @MockitoBean
    private StackMatrixService stackMatrixService;

    @MockitoBean
    private PaywallCredentialPopulator paywallCredentialPopulator;

    @MockitoBean
    private DistroXRdsUpgradeService rdsUpgradeService;

    @MockitoBean
    private DistroXRdsUpgradeStatusService rdsUpgradeStatusService;

    @MockitoBean
    private StackCcmUpgradeService stackCcmUpgradeService;

    @MockitoBean
    private CloudbreakEventService cloudbreakEventService;

    @MockitoBean
    private ParcelAvailabilityRetrievalService parcelAvailabilityRetrievalService;

    @MockitoBean
    private UpgradeReinitiateService upgradeReinitiateService;

    @MockitoBean
    private StackCommonService stackCommonService;

    @MockitoBean
    private ReactorFlowManager reactorFlowManager;

    @MockitoBean
    private ClouderaManagerLicenseProvider clouderaManagerLicenseProvider;

    @MockitoBean
    private StackUpgradeService stackUpgradeService;

    @Mock
    private Response parcelAvailabilityResponse;

    @BeforeEach
    public void before() throws CloudbreakImageCatalogException {
        when(clusterDBValidationService.isGatewayRepairEnabled(any())).thenReturn(true);
        when(entitlementService.isDifferentDataHubAndDataLakeVersionAllowed(anyString())).thenReturn(false);
        when(stackService.getByNameOrCrnInWorkspace(any(), any())).thenReturn(stack);
        when(stackDtoService.getById(STACK_ID)).thenReturn(mockStackDto);
        when(platformAwareSdxConnector.getSdxBasicViewByEnvironmentCrn(any())).thenReturn(
                Optional.of(SdxBasicView.builder().withName(CLUSTER_NAME).build()));
        when(imageCatalogService.getAllCdhImages(any(), any(), any(), any())).thenReturn(imageCatalogMock.getAllCdhImages(CLOUD_PLATFORM));
        when(currentImagePackageProvider.currentInstancesContainsPackage(STACK_ID, imageCatalogMock.getAllCdhImages(CLOUD_PLATFORM), PYTHON38)).thenReturn(
                true);
        when(currentImageUsageCondition.isCurrentImageUsedOnInstances(any(), any(), any())).thenReturn(true);
    }

    @Test
    public void testCatalogHasImageFromAllOsTypes() {
        List<Image> images = imageCatalogMock.getAllCdhImages(CLOUD_PLATFORM);
        for (OsType osType : OsType.values()) {
            if (images.stream().noneMatch(image -> osType.matches(image.getOs(), image.getOsType()))) {
                fail(String.format("No test image is find for %s operating system.", osType));
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = StackType.class, names = {"DATALAKE", "WORKLOAD"})
    void baseImageOffersSameRuntimeCandidateWithNewerBuild(StackType stackType)
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        stack.setType(stackType);
        when(mockStackDto.getType()).thenReturn(stackType);
        Image currentImage = imageCatalogMock.getImage("8b9cd122-ae16-4941-a3af-66fa3e8a55bd");
        setupCurrentImageAndCatalog(currentImage);
        ClouderaManagerProduct cdh = new ClouderaManagerProduct().withName("CDH").withVersion("7.2.17-1.cdh7.2.17.p700.56405232");
        when(parcelService.getParcelComponentsByBlueprint(stack)).thenReturn(Set.of(createClusterComponent(cdh)));
        InstanceMetaData instance = new InstanceMetaData();
        instance.setImage(new Json(com.sequenceiq.cloudbreak.cloud.model.Image.builder()
                .withPackageVersions(Map.of(ImagePackageVersion.STACK.getKey(), "7.2.16")).build()));
        when(instanceMetaDataService.getNotDeletedAndNotZombieInstanceMetadataByStackId(STACK_ID)).thenReturn(Set.of(instance));
        when(clusterComponentConfigProvider.getCdhProduct(stack.getClusterId())).thenReturn(Optional.of(cdh));
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(stack.getClusterId()))
                .thenReturn(new ClouderaManagerRepo().withVersion("7.11.0").withBuildNumber("55447511"));

        UpgradeV4Response actual = doAs(USER_CRN, () -> clusterUpgradeAvailabilityService.checkForUpgrades(stack, false, false,
                InternalUpgradeSettings.builder().build(), false, null));

        assertEquals("56405232", actual.getCurrent().getComponentVersions().getCdpGBN());
        assertEquals("55447511", actual.getCurrent().getComponentVersions().getCmGBN());
        assertTrue(actual.getUpgradeCandidates().stream().anyMatch(image -> "d45e1ab0-0de6-4c8b-8417-18e3ec30a325".equals(image.getImageId())),
                actual.getReason());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void baseImageClusterCanStartPrewarmedUpgradeAndPreparation(boolean preparation)
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image baseImageWithPython38 = imageCatalogMock.getImage("8b9cd122-ae16-4941-a3af-66fa3e8a55bd");
        setupCurrentImageAndCatalog(baseImageWithPython38);
        ClouderaManagerProduct cdh = new ClouderaManagerProduct().withName("CDH").withVersion("7.2.16-1.cdh7.2.16.p100.41000000");
        when(parcelService.getParcelComponentsByBlueprint(stack)).thenReturn(Set.of(createClusterComponent(cdh)));
        when(clusterComponentConfigProvider.getCdhProduct(stack.getClusterId())).thenReturn(Optional.of(cdh));
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(stack.getClusterId()))
                .thenReturn(new ClouderaManagerRepo().withVersion("7.7.1").withBuildNumber("40000000"));
        when(componentConfigProviderService.getImage(STACK_ID)).thenReturn(createCurrentModelImage(baseImageWithPython38));
        when(entitlementService.isInternalRepositoryForUpgradeAllowed(anyString())).thenReturn(true);
        when(stackDtoService.getByNameOrCrn(any(), anyString())).thenReturn(mockStackDto);
        when(mockStackDto.getCluster()).thenReturn(stack.getCluster());
        DistroXUpgradeV1Request request = new DistroXUpgradeV1Request();
        request.setImageId("d45e1ab0-0de6-4c8b-8417-18e3ec30a325");
        request.setLockComponents(false);
        ImageChangeDto imageChange = new ImageChangeDto(STACK_ID, request.getImageId(), CDP_DEFAULT_CATALOG_NAME, DEFAULT_IMAGE_CATALOG_PATH);
        when(stackCommonService.createImageChangeDto(any(), any(), any())).thenReturn(imageChange);

        doAs(USER_CRN, () -> preparation
                ? distroXUpgradeV1Controller.prepareClusterUpgradeByName(CLUSTER_NAME, request)
                : distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, request));

        if (preparation) {
            verify(reactorFlowManager).triggerClusterUpgradePreparation(STACK_ID, imageChange, "7.2.17");
        } else {
            verify(reactorFlowManager).triggerDistroXUpgrade(STACK_ID, imageChange, false, false, null, false, "7.2.17");
        }
    }

    @ParameterizedTest
    @EnumSource(value = StackType.class, names = {"DATALAKE", "WORKLOAD"})
    void baseImageClusterCanSelectBaseImageWithRequestedComponents(StackType stackType)
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        stack.setType(stackType);
        com.sequenceiq.cloudbreak.cloud.model.Image currentImage = com.sequenceiq.cloudbreak.cloud.model.Image.builder()
                .withImageId(AWS_BASE_IMAGE_ID).withImageCatalogName(CDP_DEFAULT_CATALOG_NAME).withOsType("centos7").build();
        when(componentConfigProviderService.getImage(STACK_ID)).thenReturn(currentImage);
        when(clusterComponentConfigProvider.getCdhProduct(stack.getClusterId()))
                .thenReturn(Optional.of(new ClouderaManagerProduct().withName("CDH").withVersion("7.2.16-1.cdh7.2.16.p100.41000000")));
        when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(stack.getClusterId()))
                .thenReturn(new ClouderaManagerRepo().withVersion("7.7.1").withBuildNumber("40000000"));
        Image latestBaseImage = imageCatalogMock.getImage("8b9cd122-ae16-4941-a3af-66fa3e8a55bd");
        when(imageCatalogService.getLatestBaseImage(any())).thenReturn(createStatedImage(latestBaseImage));
        UpgradeComponents components = new UpgradeComponents(
                new ClouderaManagerRepo().withVersion("7.11.0-55447511").withBaseUrl("https://build/cm/"),
                List.of(new ClouderaManagerProduct().withName("CDH").withVersion("7.2.17-1.cdh7.2.17.p700.56405233")
                        .withParcel("https://build/cdh/")));

        ImageChangeDto actual = baseImageUpgradeService.createImageChangeDto(stack, components);

        assertEquals(latestBaseImage.getUuid(), actual.getImageId());
        assertSame(components, actual.getComponents());
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = ImagePackageVersion.class, names = {"CM", "STACK"})
    void baseImageWithMissingInstalledVersionReturnsReasonForDataLake(ImagePackageVersion availableVersion)
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        stack.setType(StackType.DATALAKE);
        setupCurrentImageAndCatalog(imageCatalogMock.getImage(AWS_BASE_IMAGE_ID));
        if (availableVersion == ImagePackageVersion.CM) {
            when(clusterComponentConfigProvider.getClouderaManagerRepoDetails(stack.getClusterId()))
                    .thenReturn(new ClouderaManagerRepo().withVersion("7.11.0"));
        } else if (availableVersion == ImagePackageVersion.STACK) {
            when(clusterComponentConfigProvider.getCdhProduct(stack.getClusterId()))
                    .thenReturn(Optional.of(new ClouderaManagerProduct().withName("CDH").withVersion("7.2.17-1.cdh7.2.17.p700.56405232")));
        }

        UpgradeV4Response actual = clusterUpgradeAvailabilityService.checkForUpgrades(stack, false, true,
                InternalUpgradeSettings.builder().build(), false, null);

        assertTrue(actual.getUpgradeCandidates().isEmpty());
        assertEquals("Cannot determine the installed Cloudera Manager and Runtime versions of the cluster.", actual.getReason());
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7216() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.16", CLOUD_PLATFORM, CENTOS7);
        setupImageCatalogMocks(currentCatalogImage);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(1, actual);
        assertUpgradeCandidate(actual, "d45e1ab0-0de6-4c8b-8417-18e3ec30a325", "7.2.17 runtime upgrade");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7216WithoutPython() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.16", CLOUD_PLATFORM, CENTOS7);
        setupImageCatalogMocks(currentCatalogImage);
        when(currentImageUsageCondition.isCurrentImageUsedOnInstances(any(), any(), any())).thenReturn(false);
        when(currentImagePackageProvider.currentInstancesContainsPackage(STACK_ID, imageCatalogMock.getAllCdhImages(CLOUD_PLATFORM), PYTHON38))
                .thenReturn(false);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(1, actual);
        assertUpgradeCandidate(actual, "ef21e621-b3e6-422b-9ab3-bfc01bbd86b8", "7.2.16 OS upgrade candidate for the current image");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7217p700RedHat() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.17", CLOUD_PLATFORM, RHEL8);
        setupImageCatalogMocks(currentCatalogImage);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(2, actual);
        assertUpgradeCandidate(actual, "75415669-5646-476d-94ed-02af05cdfaed", "7.2.18 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2.0 RHel8 Base Release");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7217RedHatAndInternalTenantEnabled() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.17", CLOUD_PLATFORM, RHEL8);
        setupImageCatalogMocks(currentCatalogImage);
        when(entitlementService.internalTenant(anyString())).thenReturn(true);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(3, actual);
        assertUpgradeCandidate(actual, "75415669-5646-476d-94ed-02af05cdfaed", "7.2.18 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "f51d0f62-24a2-450c-91f3-78dadf9e5952", "7.3.1 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2.0 RHel8 Base Release");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7217RedHatAndInternalTenantAndInternalReposiotryIsEnabled()
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.17", CLOUD_PLATFORM, RHEL8);
        setupImageCatalogMocks(currentCatalogImage);
        when(entitlementService.internalTenant(anyString())).thenReturn(true);
        when(entitlementService.isInternalRepositoryForUpgradeAllowed(any())).thenReturn(true);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(3, actual);
        assertUpgradeCandidate(actual, "9a751193-9721-4a28-87e2-14a9946cc129", "7.2.18 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "f51d0f62-24a2-450c-91f3-78dadf9e5952", "7.3.1 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2.0 RHel8 Base Release");
    }

    @Test
    void testUpgradeClusterByNameOsUpgradeWhenTheCurrentIs732RedHat8ToRedHat9() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("a2c1c0bb-fda3-4c74-9060-4740a7aa25f7");
        setupImageCatalogMocks(currentCatalogImage);
        when(entitlementService.isEntitledToUseOS(any(), any())).thenReturn(Boolean.TRUE);
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(RHEL8));
        Result<Map<HostGroupName, Set<InstanceMetaData>>, RepairValidation> validationResult = mock(Result.class);
        when(validationResult.isError()).thenReturn(Boolean.FALSE);
        when(clusterRepairService.repairWithDryRun(STACK_ID)).thenReturn(validationResult);
        enableOs(Set.of(CENTOS7, RHEL8, RHEL9));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(any())).thenReturn(parcelAvailabilityResponse);
        when(parcelAvailabilityResponse.getStatus()).thenReturn(200);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller
                .upgradeClusterByName(CLUSTER_NAME, createRequestWithLockComponent(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(1, actual);
        assertUpgradeCandidate(actual, "3fc06a2c-828e-458e-a0dd-39a151033fa7", "7.3.2.0 RHEL9 Base Release");
    }

    @Test
    void testUpgradeClusterByNameOsUpgradeWhenTheCurrentIs732RedHat8ToRedHat9AndLockComponentsIsFalse()
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("a2c1c0bb-fda3-4c74-9060-4740a7aa25f7");
        setupImageCatalogMocks(currentCatalogImage);
        when(entitlementService.isEntitledToUseOS(any(), any())).thenReturn(Boolean.TRUE);
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(RHEL8));
        Result<Map<HostGroupName, Set<InstanceMetaData>>, RepairValidation> validationResult = mock(Result.class);
        when(validationResult.isError()).thenReturn(Boolean.FALSE);
        when(clusterRepairService.repairWithDryRun(STACK_ID)).thenReturn(validationResult);
        enableOs(Set.of(CENTOS7, RHEL8, RHEL9));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(any())).thenReturn(parcelAvailabilityResponse);
        when(parcelAvailabilityResponse.getStatus()).thenReturn(200);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller
                .upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(1, actual);
        assertUpgradeCandidate(actual, "e2ab188c-2e4e-45ca-b1e4-cdc1e000ea48", "7.3.2.100 RHEL9 Base Release");
    }

    @Test
    void testUpgradeClusterByNameOsUpgradeWhenTheCurrentIs732RedHat8ToRedHat9NotEnabled()
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("a2c1c0bb-fda3-4c74-9060-4740a7aa25f7");
        setupImageCatalogMocks(currentCatalogImage);
        disableOs(Set.of(RHEL9));
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(RHEL8));
        Result<Map<HostGroupName, Set<InstanceMetaData>>, RepairValidation> validationResult = mock(Result.class);
        when(validationResult.isError()).thenReturn(Boolean.FALSE);
        when(clusterRepairService.repairWithDryRun(STACK_ID)).thenReturn(validationResult);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller
                .upgradeClusterByName(CLUSTER_NAME, createRequestWithLockComponent(LATEST_ONLY)));

        assertEquals("There are no eligible images to upgrade with the same OS version.", actual.reason());
        assertUpgradeCandidateNumber(0, actual);
    }

    @Test
    void testUpgradeClusterByNameOsUpgradeWhenTheCurrentIs732RedHat9ToRedHat9() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("3fc06a2c-828e-458e-a0dd-39a151033fa7");
        setupImageCatalogMocks(currentCatalogImage);
        enableOs(Set.of(CENTOS7, RHEL8, RHEL9));
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(RHEL9));
        Result<Map<HostGroupName, Set<InstanceMetaData>>, RepairValidation> validationResult = mock(Result.class);
        when(validationResult.isError()).thenReturn(Boolean.FALSE);
        when(clusterRepairService.repairWithDryRun(STACK_ID)).thenReturn(validationResult);

        DistroXUpgradeV1Request request = createRequest(LATEST_ONLY);
        request.setImageId("e2ab188c-2e4e-45ca-b1e4-cdc1e000ea48");
        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller
                .upgradeClusterByName(CLUSTER_NAME, request));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(1, actual);
        assertUpgradeCandidate(actual, "e2ab188c-2e4e-45ca-b1e4-cdc1e000ea48", "7.3.2.0 RHEL9 Base Release");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7217p200RedHatAndInternalTenantDisabled()
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("e40a5467-4237-4c86-a6d5-ab3639024cd6");
        ClouderaManagerProduct clouderaManagerProduct = new ClouderaManagerProduct();
        clouderaManagerProduct.setName("test");
        clouderaManagerProduct.setVersion("7.2.17");
        setupImageCatalogMocks(currentCatalogImage);
        when(entitlementService.internalTenant(anyString())).thenReturn(false);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(4, actual);
        assertUpgradeCandidate(actual, "75f7822d-8ee6-4203-bb55-c8b7e3b059db", "7.2.17 RedHat patch upgrade");
        assertUpgradeCandidate(actual, "75415669-5646-476d-94ed-02af05cdfaed", "7.2.18 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "f51d0f62-24a2-450c-91f3-78dadf9e5952", "7.3.1 RedHat runtime upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2.0 RHel8 Base Release");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7217WithoutOsUpgrade() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.17", CLOUD_PLATFORM, CENTOS7);
        setupImageCatalogMocks(currentCatalogImage);
        when(currentImageUsageCondition.isCurrentImageUsedOnInstances(any(), any(), any())).thenReturn(false);
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(CENTOS7));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(any())).thenReturn(parcelAvailabilityResponse);
        when(parcelAvailabilityResponse.getStatus()).thenReturn(200);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(4, actual);
        assertUpgradeCandidate(actual, "d45e1ab0-0de6-4c8b-8417-18e3ec30a325", "7.2.17 OS upgrade candidate for the current image");
        assertUpgradeCandidate(actual, "75f7822d-8ee6-4203-bb55-c8b7e3b059db", "7.2.17 RedHat OS upgrade");
        assertUpgradeCandidate(actual, "75415669-5646-476d-94ed-02af05cdfaed", "7.2.18 RedHat OS upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2 RedHat OS upgrade");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7217Centos() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.17", CLOUD_PLATFORM, CENTOS7);
        setupImageCatalogMocks(currentCatalogImage);
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(CENTOS7));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(any())).thenReturn(parcelAvailabilityResponse);
        when(parcelAvailabilityResponse.getStatus()).thenReturn(200);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(3, actual);
        assertUpgradeCandidate(actual, "75f7822d-8ee6-4203-bb55-c8b7e3b059db", "7.2.17 RedHat OS upgrade");
        assertUpgradeCandidate(actual, "75415669-5646-476d-94ed-02af05cdfaed", "7.2.18 RedHat OS upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2 RedHat OS upgrade");
    }

    @Test
    void testUpgradeClusterByNameShouldSkipACandidateWhereTheParcelIsNotAvailableForTheCurrentOs()
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Response parcelAvailabilityErrorResponse = mock(Response.class);
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.17", CLOUD_PLATFORM, CENTOS7);
        setupImageCatalogMocks(currentCatalogImage);
        when(currentImageUsageCondition.getOSUsedByInstances(STACK_ID)).thenReturn(Set.of(CENTOS7));
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(any())).thenReturn(parcelAvailabilityResponse);
        when(parcelAvailabilityRetrievalService.getHeadResponseForParcel(
                argThat(url -> url != null && url.equals("https://archive.cloudera.com/p/cm-public/7.12.0.400-57266911/redhat7/yum/")))).thenReturn(
                parcelAvailabilityErrorResponse);
        when(parcelAvailabilityResponse.getStatus()).thenReturn(200);
        when(parcelAvailabilityErrorResponse.getStatus()).thenReturn(404);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty(), actual.reason());
        assertUpgradeCandidateNumber(2, actual);
        assertUpgradeCandidate(actual, "75f7822d-8ee6-4203-bb55-c8b7e3b059db", "7.2.17 RedHat OS upgrade");
        assertUpgradeCandidate(actual, "a2c1c0bb-fda3-4c74-9060-4740a7aa25f7", "7.3.2 RedHat OS upgrade");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentIs7212() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getLatestImageByRuntimeAndPlatformAndOs("7.2.12", CLOUD_PLATFORM, CENTOS7);
        setupImageCatalogMocks(currentCatalogImage);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty());
        assertUpgradeCandidateNumber(4, actual);
        assertUpgradeCandidate(actual, "ddf985e2-781a-40e7-b4d0-17673b306bad", "7.2.14 runtime upgrade");
        assertUpgradeCandidate(actual, "21ef3ca1-51e5-4d97-880e-06998c51c707", "7.2.15 runtime upgrade");
        assertUpgradeCandidate(actual, "ef21e621-b3e6-422b-9ab3-bfc01bbd86b8", "7.2.16 runtime upgrade");
        assertUpgradeCandidate(actual, "d45e1ab0-0de6-4c8b-8417-18e3ec30a325", "7.2.17 runtime upgrade");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentImageIsArmImage() throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("d5d3e04f-3484-4909-b5d3-c109b84526b2");
        setupImageCatalogMocks(currentCatalogImage);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertTrue(actual.reason().isEmpty());
        assertUpgradeCandidateNumber(1, actual);
        assertUpgradeCandidate(actual, "d82010cc-271d-4095-a6d1-91d08c0d06fb", "");
    }

    @Test
    void testUpgradeClusterByNameWhenTheCurrentImageIsArmImageAndOnlyX86HasNewerImage()
            throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        Image currentCatalogImage = imageCatalogMock.getImage("d82010cc-271d-4095-a6d1-91d08c0d06fb");
        setupImageCatalogMocks(currentCatalogImage);

        DistroXUpgradeV1Response actual = doAs(USER_CRN, () -> distroXUpgradeV1Controller.upgradeClusterByName(CLUSTER_NAME, createRequest(LATEST_ONLY)));

        assertUpgradeCandidateNumber(0, actual);
    }

    private void assertUpgradeCandidateNumber(int expected, DistroXUpgradeV1Response actual) {
        assertEquals(expected, actual.upgradeCandidates().size(), String.format("Upgrade candidates: %s", actual));
    }

    private void setupImageCatalogMocks(Image currentCatalogImage) throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        setupCurrentImageAndCatalog(currentCatalogImage);
        ClouderaManagerProduct cdh = new ClouderaManagerProduct().withName("CDH")
                .withVersion(currentCatalogImage.getStackDetails().getRepo().getStack().get(StackRepoDetails.REPOSITORY_VERSION));
        when(parcelService.getParcelComponentsByBlueprint(stack)).thenReturn(Set.of(createClusterComponent(cdh)));
    }

    private void setupCurrentImageAndCatalog(Image currentCatalogImage) throws CloudbreakImageNotFoundException, CloudbreakImageCatalogException {
        ImageFilterResult imageFilterResult = imageCatalogMock.getAvailableImages(currentCatalogImage.getUuid(), CLOUD_PLATFORM);
        com.sequenceiq.cloudbreak.cloud.model.Image currentModelImage = createCurrentModelImage(currentCatalogImage);
        when(imageService.getImage(STACK_ID)).thenReturn(currentModelImage);
        when(imageCatalogService.getImage(any(), any(), any(), any())).thenReturn(createStatedImage(currentCatalogImage));
        when(imageCatalogService.getImageFilterResult(any(), any(), any(), anyBoolean(), any())).thenReturn(imageFilterResult);
    }

    private ClusterComponentView createClusterComponent(ClouderaManagerProduct cdh) {
        ClusterComponentView clusterComponentView = new ClusterComponentView();
        clusterComponentView.setName(cdh.getName());
        clusterComponentView.setComponentType(cdhProductDetails());
        clusterComponentView.setAttributes(new Json(cdh));
        return clusterComponentView;
    }

    private void assertUpgradeCandidate(DistroXUpgradeV1Response actual, String imageId, String description) {
        assertTrue(actual.upgradeCandidates().stream().anyMatch(image -> image.getImageId().equals(imageId)),
                String.format("%s not found with image id %s. The available candidates: %s", description, imageId, actual));
    }

    private StatedImage createStatedImage(com.sequenceiq.cloudbreak.cloud.model.catalog.Image currentCatalogImage) {
        return StatedImage.statedImage(currentCatalogImage, DEFAULT_IMAGE_CATALOG_PATH, CDP_DEFAULT_CATALOG_NAME);
    }

    private com.sequenceiq.cloudbreak.cloud.model.Image createCurrentModelImage(Image currentCatalogImage) {
        return com.sequenceiq.cloudbreak.cloud.model.Image.builder()
                .withImageName(currentCatalogImage.getImageSetsByProvider().get(CLOUD_PLATFORM.toLowerCase()).get(REGION))
                .withImageId(currentCatalogImage.getUuid())
                .withImageCatalogUrl(DEFAULT_IMAGE_CATALOG_PATH)
                .withImageCatalogName(CDP_DEFAULT_CATALOG_NAME)
                .build();
    }

    private Stack createStack() {
        Tenant tenant = new Tenant();
        tenant.setName("tenant");

        Workspace workspace = new Workspace();
        workspace.setId(WORKSPACE_ID);
        workspace.setName("default-workspace");
        workspace.setTenant(tenant);

        Blueprint blueprint = new Blueprint();
        blueprint.setStatus(ResourceStatus.DEFAULT);
        blueprint.setBlueprintUpgradeOption(BlueprintUpgradeOption.ENABLED);

        Cluster cluster = new Cluster();
        cluster.setBlueprint(blueprint);
        cluster.setId(STACK_ID);
        cluster.setName(CLUSTER_NAME);
        cluster.setRangerRazEnabled(false);

        StackStatus stackStatus = new StackStatus();
        stackStatus.setStatus(Status.AVAILABLE);

        Stack stack = new Stack();
        stack.setId(STACK_ID);
        stack.setName(CLUSTER_NAME);
        stack.setType(StackType.WORKLOAD);
        stack.setCloudPlatform(CLOUD_PLATFORM);
        stack.setStackStatus(stackStatus);
        stack.setWorkspace(workspace);
        stack.setCluster(cluster);
        stack.setRegion(REGION);
        return stack;
    }

    private StackDto createMockStackDto() {
        StackDto stackDto = mock(StackDto.class);
        when(stackDto.getResourceCrn()).thenReturn(CLUSTER_CRN);
        when(stackDto.getId()).thenReturn(STACK_ID);
        when(stackDto.getName()).thenReturn("stack-name");
        when(stackDto.getWorkspaceId()).thenReturn(WORKSPACE_ID);
        when(stackDto.getType()).thenReturn(StackType.WORKLOAD);
        when(stackDto.getStack()).thenReturn(stack);
        when(stackDto.getBlueprint()).thenReturn(stack.getCluster().getBlueprint());
        return stackDto;
    }

    private DistroXUpgradeV1Request createRequest(DistroXUpgradeShowAvailableImages showAvailableImages) {
        DistroXUpgradeV1Request request = new DistroXUpgradeV1Request();
        request.setShowAvailableImages(showAvailableImages);
        return request;
    }

    private void disableOs(Set<OsType> disabledOses) {
        for (OsType osType : OsType.values()) {
            lenient().when(entitlementService.isEntitledToUseOS(any(), eq(osType))).thenReturn(!disabledOses.contains(osType));
        }
    }

    private void enableOs(Set<OsType> enabledOses) {
        for (OsType osType : OsType.values()) {
            lenient().when(entitlementService.isEntitledToUseOS(any(), eq(osType))).thenReturn(enabledOses.contains(osType));
        }
    }

    private DistroXUpgradeV1Request createRequestWithLockComponent(DistroXUpgradeShowAvailableImages showAvailableImages) {
        DistroXUpgradeV1Request request = new DistroXUpgradeV1Request();
        request.setShowAvailableImages(showAvailableImages);
        request.setLockComponents(Boolean.TRUE);
        return request;
    }

    @TestConfiguration
    @Import(value = {
            DistroXUpgradeV1Controller.class,
            UpgradeConverter.class,
            ClouderaManagerV1ToClouderaManagerV4Converter.class,
            ClouderaManagerRepositoryV1ToClouderaManagerRepositoryV4Converter.class,
            AccountIdService.class,
            CloudbreakRestRequestThreadLocalService.class,
            DistroXUpgradeAvailabilityService.class,
            StackUpgradeOperations.class,
            DistroXUpgradeResponseFilterService.class,
            ClusterUpgradeAvailabilityService.class,
            BaseImagePackageVersionsEnricher.class,
            BaseImageUpgradeService.class,
            CurrentImageRetrieverService.class,
            ClusterUpgradeCandidateFilterService.class,
            ClusterUpgradeImageFilter.class,
            StackRepository.class,
            CentralCDHVersionCoordinator.class,
            BlueprintUpgradeOptionValidator.class,
            CmTemplateProcessorFactory.class,
            BlueprintUpgradeOptionCondition.class,
            ImageFilterUpgradeService.class,
            CpuArchUpgradeImageFilter.class,
            ImageUtil.class,
            CloudPlatformBasedUpgradeImageFilter.class,
            CmAndStackVersionUpgradeImageFilter.class,
            CurrentImageUpgradeImageFilter.class,
            EntitlementDrivenPackageLocationFilter.class,
            IgnoredCmVersionUpgradeImageFilter.class,
            ImageRegionUpgradeImageFilter.class,
            NonCmUpgradeImageFilter.class,
            OsVersionBasedUpgradeImageFilter.class,
            RuntimeDependencyBasedUpgradeImageFilter.class,
            TargetImageIdImageFilter.class,
            UpgradeOptionsResponseFactory.class,
            ComponentVersionProvider.class,
            PlatformStringTransformer.class,
            ImageFilterParamsFactory.class,
            ClouderaManagerProductsProvider.class,
            ClouderaManagerProductTransformer.class,
            PreWarmParcelParser.class,
            CsdParcelNameMatcher.class,
            ParcelFilterService.class,
            ImageComponentVersionsComparator.class,
            OsChangeService.class,
            LockedComponentChecker.class,
            ManifestMapper.class,
            StackVersionMatcher.class,
            CmVersionMatcher.class,
            ParcelMatcher.class,
            UpgradeImageInfoFactory.class,
            UpgradePermissionProvider.class,
            ComponentVersionComparator.class,
            UpgradeMatrixService.class,
            UpgradeMatrixDefinition.class,
            SupportedRuntimes.class,
            RuntimeVersions.class,
            PythonVersionBasedRuntimeVersionValidator.class,
            LockedComponentService.class,
            CmTemplateGeneratorService.class,
            SupportedVersionService.class,
            ServiceDependencyMatrixService.class,
            GeneratedCmTemplateService.class,
            DeclaredVersionService.class,
            CmTemplateGeneratorConfigurationResolver.class,
            CmTemplateProcessorFactory.class,
            ImageReaderService.class,
            DefaultClouderaManagerRepoService.class,
            StackTypeResolver.class,
            ImageToClouderaManagerRepoConverter.class,
            RestClientFactory.class,
            ManifestRetrieverService.class,
            CloudbreakRestRequestThreadLocalService.class,
            VersionComparisonContextFactory.class,
            CdhVersionProvider.class,
            UpgradePathRestrictionService.class,
            OsChangeUpgradeCondition.class,
            CdhPackageLocationFilter.class,
            CsdLocationFilter.class,
            ClouderaManagerPackageLocationFilter.class,
            PreWarmParcelLocationFilter.class,
            ClusterUpgradeOsVersionFilterCondition.class,
            DistroXUpgradeService.class,
            PaywallAccessChecker.class,
            DistroXUpgradeImageSelector.class
    })
    static class Config {

        @Inject
        private Set<UpgradeImageFilter> upgradeImageFilters;

        @Bean
        public List<UpgradeImageFilter> orderedUpgradeImageFilters() {
            return upgradeImageFilters.stream()
                    .sorted(Comparator.comparingInt(UpgradeImageFilter::getFilterOrderNumber))
                    .collect(Collectors.toList());
        }

        @Bean
        public List<BlockedUpgradePath> blockedUpgradePaths() throws IOException {
            String json = FileReaderUtils.readFileFromClasspathQuietly("definitions/upgrade-path-restrictions.json");
            return JsonUtil.readValue(json, new TypeReference<>() {
            });
        }

    }
}


