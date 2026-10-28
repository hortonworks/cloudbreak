package com.sequenceiq.freeipa.service.upgrade;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anySet;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.commons.lang3.tuple.Pair;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.common.event.Acceptable;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.common.model.SeLinux;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.flow.api.model.FlowType;
import com.sequenceiq.freeipa.api.model.Backup;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.image.ImageSettingsRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.InstanceMetadataType;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.scale.VerticalScaleRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.FreeIpaUpgradeOptions;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.FreeIpaUpgradeRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.FreeIpaUpgradeResponse;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.ImageInfoResponse;
import com.sequenceiq.freeipa.api.v1.operation.model.OperationState;
import com.sequenceiq.freeipa.dto.ImageWrapper;
import com.sequenceiq.freeipa.entity.InstanceGroup;
import com.sequenceiq.freeipa.entity.InstanceMetaData;
import com.sequenceiq.freeipa.entity.Operation;
import com.sequenceiq.freeipa.entity.SecurityConfig;
import com.sequenceiq.freeipa.entity.Stack;
import com.sequenceiq.freeipa.entity.Template;
import com.sequenceiq.freeipa.flow.chain.FlowChainTriggers;
import com.sequenceiq.freeipa.flow.freeipa.upgrade.UpgradeEvent;
import com.sequenceiq.freeipa.flow.stack.migration.handler.AwsMigrationUtil;
import com.sequenceiq.freeipa.service.DefaultRootVolumeSizeProvider;
import com.sequenceiq.freeipa.service.freeipa.flow.FreeIpaFlowManager;
import com.sequenceiq.freeipa.service.image.FreeIpaImageFilterSettings;
import com.sequenceiq.freeipa.service.image.FreeipaPlatformStringTransformer;
import com.sequenceiq.freeipa.service.operation.OperationService;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.service.stack.instance.InstanceMetaDataService;
import com.sequenceiq.freeipa.service.validation.FreeIpaHyperVGenerationValidator;

@ExtendWith(MockitoExtension.class)
class UpgradeServiceTest {

    private static final String ACCOUNT_ID = "accId";

    private static final String ENVIRONMENT_CRN = "ENV_CRN";

    private static final String IMAGE_CATALOG = "cat";

    private static final String CENTOS_7 = "centos7";

    private static final String REDHAT_7 = "redhat7";

    private static final String REDHAT_8 = "redhat8";

    private static final String REDHAT_9 = "redhat9";

    @Mock
    private OperationService operationService;

    @Mock
    private StackService stackService;

    @Mock
    private FreeIpaFlowManager flowManager;

    @Mock
    private UpgradeImageService imageService;

    @Mock
    private UpgradeValidationService validationService;

    @Mock
    private InstanceMetaDataService instanceMetaDataService;

    @Mock
    private AwsMigrationUtil awsMigrationUtil;

    @Mock
    private DefaultRootVolumeSizeProvider rootVolumeSizeProvider;

    @Mock
    private FreeipaPlatformStringTransformer platformStringTransformer;

    @Mock
    private FreeIpaHyperVGenerationValidator freeIpaHyperVGenerationValidator;

    @InjectMocks
    private UpgradeService underTest;

    private final com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image selectedFreeIpaImage =
            mock(com.sequenceiq.freeipa.api.v1.freeipa.stack.model.image.Image.class);

    private final Pair<ImageWrapper, String> selectedImageWrapperAndName =
            Pair.of(ImageWrapper.ofFreeipaImage(selectedFreeIpaImage, "mockcatalog"), "selectedImageName");

    @ValueSource(booleans = {true, false})
    @ParameterizedTest
    void testUpgradeTriggered(boolean selinuxEnforcing) {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        ImageSettingsRequest imageSettingsRequest = new ImageSettingsRequest();
        imageSettingsRequest.setCatalog("requestCatalog");
        request.setImage(imageSettingsRequest);
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        String triggeredVariant = "triggeredVariant";

        Stack stack = mock(Stack.class);
        SecurityConfig securityConfig = mock(SecurityConfig.class);
        when(securityConfig.getSeLinux()).thenReturn(selinuxEnforcing ? SeLinux.ENFORCING : SeLinux.PERMISSIVE);
        when(stack.getSecurityConfig()).thenReturn(securityConfig);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        ImageInfoResponse currentImage = mockCurrentImage(stack, REDHAT_8);
        Operation operation = mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "flowId");
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture())).thenReturn(flowIdentifier);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(awsMigrationUtil.calculateUpgradeVariant(stack, ACCOUNT_ID)).thenReturn(triggeredVariant);
        when(awsMigrationUtil.awsVariantMigrationIsFeasible(stack, triggeredVariant)).thenReturn(true);
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        FreeIpaUpgradeResponse response = underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        assertEquals(flowIdentifier, response.getFlowIdentifier());
        assertEquals(operation.getOperationId(), response.getOperationId());
        assertEquals(currentImage, response.getOriginalImage());
        assertEquals(selectedImage, response.getTargetImage());

        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();
        assertEquals(selectedImage.getId(), upgradeEvent.getImageSettingsRequest().getId());
        assertEquals(selectedImage.getOs(), upgradeEvent.getImageSettingsRequest().getOs());
        assertEquals(selectedImage.getCatalog(), upgradeEvent.getImageSettingsRequest().getCatalog());
        assertEquals(operation.getOperationId(), upgradeEvent.getOperationId());
        assertEquals("pgw", upgradeEvent.getPrimareGwInstanceId());
        assertEquals(2, upgradeEvent.getInstanceIds().size());
        assertTrue(Set.of("im2", "im3").containsAll(upgradeEvent.getInstanceIds()));
        assertFalse(upgradeEvent.isBackupSet());
        assertTrue(upgradeEvent.isNeedMigration());
        assertEquals(triggeredVariant, upgradeEvent.getTriggeredVariant());
        assertNull(upgradeEvent.getVerticalScaleRequest());
        assertEquals(3, upgradeEvent.getInstancesOnOldImage().size());
        assertTrue(upgradeEvent.getInstancesOnOldImage().containsAll(Set.of("pgw", "im2", "im3")));

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSshPublicKeyForSelectedImage(stack, selectedImage);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(currentImage), eq(selectedImage), anySet());
        verify(freeIpaHyperVGenerationValidator).validate(stack, selectedFreeIpaImage, "selectedImageName");
        ArgumentCaptor<FreeIpaImageFilterSettings> imageFilterSettingsArgumentCaptor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        verify(imageService).selectImageWrapperAndName(imageFilterSettingsArgumentCaptor.capture());
        FreeIpaImageFilterSettings freeIpaImageFilterSettings = imageFilterSettingsArgumentCaptor.getValue();
        assertEquals("requestCatalog", freeIpaImageFilterSettings.catalog());
        if (selinuxEnforcing) {
            assertThat(freeIpaImageFilterSettings.tagFilters()).containsAllEntriesOf(Map.of("selinux-supported", "true"));
        }
    }

    @Test
    void testUpgradeTriggerFailed() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        String triggeredVariant = "triggeredVariant";

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        ImageInfoResponse currentImage = mockCurrentImage(stack, REDHAT_8);
        Operation operation = mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture())).thenThrow(new RuntimeException("bumm"));
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(awsMigrationUtil.calculateUpgradeVariant(stack, ACCOUNT_ID)).thenReturn(triggeredVariant);
        when(awsMigrationUtil.awsVariantMigrationIsFeasible(stack, triggeredVariant)).thenReturn(true);
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        assertThrows(RuntimeException.class, () -> underTest.upgradeFreeIpa(ACCOUNT_ID, request));

        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();

        assertEquals(selectedImage.getId(), upgradeEvent.getImageSettingsRequest().getId());
        assertEquals(selectedImage.getOs(), upgradeEvent.getImageSettingsRequest().getOs());
        assertEquals(selectedImage.getCatalog(), upgradeEvent.getImageSettingsRequest().getCatalog());
        assertEquals(operation.getOperationId(), upgradeEvent.getOperationId());
        assertEquals("pgw", upgradeEvent.getPrimareGwInstanceId());
        assertEquals(2, upgradeEvent.getInstanceIds().size());
        assertTrue(Set.of("im2", "im3").containsAll(upgradeEvent.getInstanceIds()));
        assertFalse(upgradeEvent.isBackupSet());
        assertTrue(upgradeEvent.isNeedMigration());
        assertEquals(triggeredVariant, upgradeEvent.getTriggeredVariant());
        assertNull(upgradeEvent.getVerticalScaleRequest());
        assertEquals(3, upgradeEvent.getInstancesOnOldImage().size());
        assertTrue(upgradeEvent.getInstancesOnOldImage().containsAll(Set.of("pgw", "im2", "im3")));

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(currentImage), eq(selectedImage), anySet());
        verify(operationService).failOperation(ACCOUNT_ID, operation.getOperationId(), "Couldn't start Freeipa upgrade flow: bumm");
    }

    @Test
    void testUpgradeTriggeredWithInstancesOnOldImage() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        String triggeredVariant = "triggeredVariant";

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        Image oldImage = Image.builder()
                .withImageName("name")
                .withOs(REDHAT_8)
                .withOsType(REDHAT_8)
                .withImageCatalogName("mockcatalog")
                .withImageId("111-222")
                .withDate("2019-10-24")
                .withCreated(1571884856L)
                .build();
        Image newImage = Image.builder()
                .withImageName("name")
                .withOs(REDHAT_8)
                .withOsType(REDHAT_8)
                .withImageCatalogName("mockcatalog")
                .withImageId("333-444")
                .withDate("2019-10-24")
                .withCreated(1571884856L)
                .build();
        allInstances.stream().filter(im -> "pgw".equalsIgnoreCase(im.getInstanceId())).forEach(im -> im.setImage(new Json(oldImage)));
        allInstances.stream().filter(im -> !"pgw".equalsIgnoreCase(im.getInstanceId())).forEach(im -> im.setImage(new Json(newImage)));
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        when(imageService.fetchCurrentImage(stack)).thenReturn(selectedImage);
        Operation operation = mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "flowId");
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture())).thenReturn(flowIdentifier);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(awsMigrationUtil.calculateUpgradeVariant(stack, ACCOUNT_ID)).thenReturn(triggeredVariant);
        when(awsMigrationUtil.awsVariantMigrationIsFeasible(stack, triggeredVariant)).thenReturn(true);
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        FreeIpaUpgradeResponse response = underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        assertEquals(flowIdentifier, response.getFlowIdentifier());
        assertEquals(operation.getOperationId(), response.getOperationId());
        assertEquals(selectedImage, response.getOriginalImage());
        assertEquals(selectedImage, response.getTargetImage());

        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();
        assertEquals(selectedImage.getId(), upgradeEvent.getImageSettingsRequest().getId());
        assertEquals(selectedImage.getOs(), upgradeEvent.getImageSettingsRequest().getOs());
        assertEquals(selectedImage.getCatalog(), upgradeEvent.getImageSettingsRequest().getCatalog());
        assertEquals(operation.getOperationId(), upgradeEvent.getOperationId());
        assertEquals("pgw", upgradeEvent.getPrimareGwInstanceId());
        assertEquals(2, upgradeEvent.getInstanceIds().size());
        assertTrue(Set.of("im2", "im3").containsAll(upgradeEvent.getInstanceIds()));
        assertTrue(upgradeEvent.isNeedMigration());
        assertEquals(triggeredVariant, upgradeEvent.getTriggeredVariant());
        assertNull(upgradeEvent.getVerticalScaleRequest());
        assertEquals(1, upgradeEvent.getInstancesOnOldImage().size());
        assertTrue(upgradeEvent.getInstancesOnOldImage().contains("pgw"));

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(selectedImage), eq(selectedImage), anySet());
        ArgumentCaptor<FreeIpaImageFilterSettings> imageFilterSettingsArgumentCaptor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        verify(imageService).selectImageWrapperAndName(imageFilterSettingsArgumentCaptor.capture());
        assertEquals("mockcatalog", imageFilterSettingsArgumentCaptor.getValue().catalog());
    }

    @Test
    void testUpgradeTriggeredWithVerticalScaleRequest() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        String triggeredVariant = "triggeredVariant";

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        InstanceGroup instanceGroup = new InstanceGroup();
        Template template = new Template();
        template.setRootVolumeSize(50);
        instanceGroup.setTemplate(template);
        instanceGroup.setGroupName("master");
        when(stack.getInstanceGroups()).thenReturn(Set.of(instanceGroup));
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        ImageInfoResponse currentImage = mockCurrentImage(stack, REDHAT_8);
        currentImage.setCatalog("catalogurl");
        Operation operation = mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "flowId");
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture())).thenReturn(flowIdentifier);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(awsMigrationUtil.calculateUpgradeVariant(stack, ACCOUNT_ID)).thenReturn(triggeredVariant);
        when(awsMigrationUtil.awsVariantMigrationIsFeasible(stack, triggeredVariant)).thenReturn(true);
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        FreeIpaUpgradeResponse response = underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        assertEquals(flowIdentifier, response.getFlowIdentifier());
        assertEquals(operation.getOperationId(), response.getOperationId());
        assertEquals(currentImage, response.getOriginalImage());
        assertEquals(selectedImage, response.getTargetImage());

        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();
        assertEquals(selectedImage.getId(), upgradeEvent.getImageSettingsRequest().getId());
        assertEquals(selectedImage.getOs(), upgradeEvent.getImageSettingsRequest().getOs());
        assertEquals(selectedImage.getCatalog(), upgradeEvent.getImageSettingsRequest().getCatalog());
        assertEquals(operation.getOperationId(), upgradeEvent.getOperationId());
        assertEquals("pgw", upgradeEvent.getPrimareGwInstanceId());
        assertEquals(2, upgradeEvent.getInstanceIds().size());
        assertTrue(Set.of("im2", "im3").containsAll(upgradeEvent.getInstanceIds()));
        assertTrue(upgradeEvent.isNeedMigration());
        assertEquals(triggeredVariant, upgradeEvent.getTriggeredVariant());
        VerticalScaleRequest verticalScaleRequest = upgradeEvent.getVerticalScaleRequest();
        assertEquals(100, verticalScaleRequest.getTemplate().getRootVolume().getSize());
        assertEquals("master", verticalScaleRequest.getGroup());
        assertNull(verticalScaleRequest.getTemplate().getInstanceType());

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(currentImage), eq(selectedImage), anySet());
        ArgumentCaptor<FreeIpaImageFilterSettings> imageFilterSettingsArgumentCaptor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        verify(imageService).selectImageWrapperAndName(imageFilterSettingsArgumentCaptor.capture());
        assertEquals("catalogurl", imageFilterSettingsArgumentCaptor.getValue().catalog());
    }

    @Test
    void testUpgradeTriggeredWithBackup() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stack.getBackup()).thenReturn(new Backup());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        ImageInfoResponse currentImage = mockCurrentImage(stack, REDHAT_8);
        currentImage.setCatalogName("catalogname");
        currentImage.setCatalog("catalogurl");
        Operation operation = mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "flowId");
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture())).thenReturn(flowIdentifier);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        FreeIpaUpgradeResponse response = underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        assertEquals(flowIdentifier, response.getFlowIdentifier());
        assertEquals(operation.getOperationId(), response.getOperationId());
        assertEquals(currentImage, response.getOriginalImage());
        assertEquals(selectedImage, response.getTargetImage());

        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();
        assertEquals(selectedImage.getId(), upgradeEvent.getImageSettingsRequest().getId());
        assertEquals(selectedImage.getOs(), upgradeEvent.getImageSettingsRequest().getOs());
        assertEquals(selectedImage.getCatalog(), upgradeEvent.getImageSettingsRequest().getCatalog());
        assertEquals(operation.getOperationId(), upgradeEvent.getOperationId());
        assertEquals("pgw", upgradeEvent.getPrimareGwInstanceId());
        assertEquals(2, upgradeEvent.getInstanceIds().size());
        assertTrue(Set.of("im2", "im3").containsAll(upgradeEvent.getInstanceIds()));
        assertTrue(upgradeEvent.isBackupSet());

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(currentImage), eq(selectedImage), anySet());
        ArgumentCaptor<FreeIpaImageFilterSettings> imageFilterSettingsArgumentCaptor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        verify(imageService).selectImageWrapperAndName(imageFilterSettingsArgumentCaptor.capture());
        assertEquals("catalogname", imageFilterSettingsArgumentCaptor.getValue().catalog());
    }

    @ParameterizedTest
    @MethodSource("osMigrationSupportSource")
    void testAwsVariantMigrationAllowedForOsUpgrade(String currentOs, String targetOs, boolean expectedMigration) {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        String triggeredVariant = "triggeredVariant";

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);

        mockCurrentImage(stack, currentOs);
        mockSelectedImage(targetOs);

        mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(awsMigrationUtil.calculateUpgradeVariant(stack, ACCOUNT_ID)).thenReturn(triggeredVariant);
        when(awsMigrationUtil.awsVariantMigrationIsFeasible(stack, triggeredVariant)).thenReturn(true);
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), any())).thenReturn(new FlowIdentifier(FlowType.FLOW, "id"));

        underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        verify(flowManager).notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture());
        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();
        assertEquals(expectedMigration, upgradeEvent.isNeedMigration(),
                String.format("Migration support mismatch for current: %s and target: %s", currentOs, targetOs));
    }

    private static Stream<Arguments> osMigrationSupportSource() {
        return Stream.of(
                Arguments.of(REDHAT_8, REDHAT_8, true),
                Arguments.of(REDHAT_8, REDHAT_9, true),
                Arguments.of(REDHAT_9, REDHAT_8, true),
                Arguments.of(REDHAT_7, REDHAT_8, false),
                Arguments.of(REDHAT_8, CENTOS_7, false),
                Arguments.of(CENTOS_7, REDHAT_8, false)
        );
    }

    private Operation mockOperation(OperationState operationState) {
        Operation operation = new Operation();
        operation.setStatus(operationState);
        operation.setOperationId("opId");
        when(operationService.startOperation(any(), any(), any(), any())).thenReturn(operation);
        return operation;
    }

    private ImageInfoResponse mockCurrentImage(Stack stack, String os) {
        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setId("111-222");
        currentImage.setOs(os);
        when(imageService.fetchCurrentImage(stack)).thenReturn(currentImage);
        return currentImage;
    }

    private ImageInfoResponse mockSelectedImage(String os) {
        ImageInfoResponse selectedImage = new ImageInfoResponse();
        selectedImage.setId("333-444");
        selectedImage.setOs(os);
        selectedImage.setCatalog("mockcatalog");
        when(imageService.selectImageWrapperAndName(any(FreeIpaImageFilterSettings.class))).thenReturn(selectedImageWrapperAndName);
        when(imageService.convertImageWrapperAndNameToImageInfoResponse(selectedImageWrapperAndName)).thenReturn(selectedImage);
        return selectedImage;
    }

    @Test
    void testImageSettingsCreatedIfMissingAndUpgradeTriggered() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setEnvironmentCrn(ENVIRONMENT_CRN);

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        ImageInfoResponse currentImage = mockCurrentImage(stack, REDHAT_8);
        Operation operation = mockOperation(OperationState.RUNNING);
        ArgumentCaptor<Acceptable> eventCaptor = ArgumentCaptor.forClass(Acceptable.class);
        FlowIdentifier flowIdentifier = new FlowIdentifier(FlowType.FLOW_CHAIN, "flowId");
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), eventCaptor.capture())).thenReturn(flowIdentifier);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        FreeIpaUpgradeResponse response = underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        assertEquals(flowIdentifier, response.getFlowIdentifier());
        assertEquals(operation.getOperationId(), response.getOperationId());
        assertEquals(currentImage, response.getOriginalImage());
        assertEquals(selectedImage, response.getTargetImage());

        UpgradeEvent upgradeEvent = (UpgradeEvent) eventCaptor.getValue();
        assertNotNull(upgradeEvent.getImageSettingsRequest());
        assertEquals(operation.getOperationId(), upgradeEvent.getOperationId());
        assertEquals("pgw", upgradeEvent.getPrimareGwInstanceId());
        assertEquals(2, upgradeEvent.getInstanceIds().size());
        assertTrue(Set.of("im2", "im3").containsAll(upgradeEvent.getInstanceIds()));

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(currentImage), eq(selectedImage), anySet());
    }

    @Test
    void testFailureWhenNoPrimaryGateway() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);

        Stack stack = mock(Stack.class);
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        ImageInfoResponse currentImage = new ImageInfoResponse();
        when(imageService.fetchCurrentImage(stack)).thenReturn(currentImage);
        Set<InstanceMetaData> allInstances = Set.of();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenThrow(new BadRequestException("No primary Gateway found"));
        when(imageService.selectImageWrapperAndName(any(FreeIpaImageFilterSettings.class))).thenReturn(selectedImageWrapperAndName);

        assertThrows(BadRequestException.class, () -> underTest.upgradeFreeIpa(ACCOUNT_ID, request));

        verify(validationService).validateStackForUpgrade(allInstances, stack);
    }

    @Test
    void testUpgradeRejectedWhenHyperVGenerationValidationFails() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        Stack stack = mock(Stack.class);
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(createValidImSet());
        mockCurrentImage(stack, REDHAT_8);
        when(imageService.selectImageWrapperAndName(any(FreeIpaImageFilterSettings.class))).thenReturn(selectedImageWrapperAndName);
        doThrow(new BadRequestException("generation mismatch")).when(freeIpaHyperVGenerationValidator)
                .validate(stack, selectedFreeIpaImage, "selectedImageName");

        assertThrows(BadRequestException.class, () -> underTest.upgradeFreeIpa(ACCOUNT_ID, request));

        verify(operationService, never()).startOperation(any(), any(), any(), any());
        verify(flowManager, never()).notify(any(String.class), any());
    }

    @Test
    void testFailureIfOperationFailedToStart() {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);

        Stack stack = mock(Stack.class);
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        Set<InstanceMetaData> allInstances = createValidImSet();
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        ImageInfoResponse selectedImage = mockSelectedImage(REDHAT_8);
        ImageInfoResponse currentImage = mockCurrentImage(stack, REDHAT_8);
        mockOperation(OperationState.REJECTED);
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());

        assertThrows(BadRequestException.class, () -> underTest.upgradeFreeIpa(ACCOUNT_ID, request));

        verify(validationService).validateStackForUpgrade(allInstances, stack);
        verify(validationService).validateSelectedImageDifferentFromCurrent(eq(currentImage), eq(selectedImage), anySet());
    }

    private InstanceMetaData createPgwIm() {
        InstanceMetaData im1 = new InstanceMetaData();
        im1.setInstanceMetadataType(InstanceMetadataType.GATEWAY_PRIMARY);
        im1.setInstanceId("pgw");
        return im1;
    }

    private Set<InstanceMetaData> createGwImSet() {
        InstanceMetaData im2 = new InstanceMetaData();
        im2.setInstanceMetadataType(InstanceMetadataType.GATEWAY);
        im2.setInstanceId("im2");
        InstanceMetaData im3 = new InstanceMetaData();
        im3.setInstanceMetadataType(InstanceMetadataType.GATEWAY);
        im3.setInstanceId("im3");
        return Set.of(im2, im3);
    }

    private Set<InstanceMetaData> createValidImSet() {
        InstanceMetaData im1 = new InstanceMetaData();
        im1.setInstanceMetadataType(InstanceMetadataType.GATEWAY_PRIMARY);
        im1.setInstanceId("pgw");
        InstanceMetaData im2 = new InstanceMetaData();
        im2.setInstanceMetadataType(InstanceMetadataType.GATEWAY);
        im2.setInstanceId("im2");
        InstanceMetaData im3 = new InstanceMetaData();
        im3.setInstanceMetadataType(InstanceMetadataType.GATEWAY);
        im3.setInstanceId("im3");
        return Set.of(im1, im2, im3);
    }

    @ValueSource(booleans = {true, false})
    @ParameterizedTest
    void testUpgradeOptionsWithCatalogSet(boolean selinuxEnforcing) {
        Stack stack = new Stack();
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setCatalog("cat2");
        currentImage.setCatalogName("catName");
        when(imageService.fetchCurrentImage(stack)).thenReturn(currentImage);
        ImageInfoResponse targetImage = new ImageInfoResponse();
        SecurityConfig securityConfig = new SecurityConfig();
        stack.setSecurityConfig(securityConfig);
        if (selinuxEnforcing) {
            securityConfig.setSeLinux(SeLinux.ENFORCING);
            when(imageService.findTargetImages(stack, "cat2", currentImage, true, Map.of("selinux-supported", "true"))).thenReturn(List.of(targetImage));
        } else {
            securityConfig.setSeLinux(SeLinux.PERMISSIVE);
            when(imageService.findTargetImages(stack, "cat2", currentImage, true, Map.of())).thenReturn(List.of(targetImage));
        }

        FreeIpaUpgradeOptions result = underTest.collectUpgradeOptions(ACCOUNT_ID, ENVIRONMENT_CRN, "cat2", true);

        assertEquals(currentImage, result.getCurrentImage());
        assertEquals(1, result.getImages().size());
        assertEquals(targetImage, result.getImages().getFirst());
    }

    @ValueSource(booleans = {true, false})
    @ParameterizedTest
    void testUpgradeOptionsCatalogFromCurrentImage(boolean selinuxEnforcing) {
        Stack stack = new Stack();
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setCatalog(IMAGE_CATALOG);
        currentImage.setCatalogName(IMAGE_CATALOG);
        when(imageService.fetchCurrentImage(stack)).thenReturn(currentImage);
        ImageInfoResponse targetImage = new ImageInfoResponse();
        SecurityConfig securityConfig = new SecurityConfig();
        stack.setSecurityConfig(securityConfig);
        if (selinuxEnforcing) {
            securityConfig.setSeLinux(SeLinux.ENFORCING);
            when(imageService.findTargetImages(stack, IMAGE_CATALOG, currentImage, true, Map.of("selinux-supported", "true"))).thenReturn(List.of(targetImage));
        } else {
            securityConfig.setSeLinux(SeLinux.PERMISSIVE);
            when(imageService.findTargetImages(stack, IMAGE_CATALOG, currentImage, true, Map.of())).thenReturn(List.of(targetImage));
        }

        FreeIpaUpgradeOptions result = underTest.collectUpgradeOptions(ACCOUNT_ID, ENVIRONMENT_CRN, null, true);

        assertEquals(currentImage, result.getCurrentImage());
        assertEquals(1, result.getImages().size());
        assertEquals(targetImage, result.getImages().getFirst());
    }

    @ValueSource(booleans = {true, false})
    @ParameterizedTest
    void testUpgradeOptionsCatalogNameFromCurrentImage(boolean selinuxEnforcing) {
        Stack stack = new Stack();
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setCatalogName(IMAGE_CATALOG);
        when(imageService.fetchCurrentImage(stack)).thenReturn(currentImage);
        ImageInfoResponse targetImage = new ImageInfoResponse();
        SecurityConfig securityConfig = new SecurityConfig();
        stack.setSecurityConfig(securityConfig);
        if (selinuxEnforcing) {
            securityConfig.setSeLinux(SeLinux.ENFORCING);
            when(imageService.findTargetImages(stack, IMAGE_CATALOG, currentImage, true, Map.of("selinux-supported", "true"))).thenReturn(List.of(targetImage));
        } else {
            securityConfig.setSeLinux(SeLinux.PERMISSIVE);
            when(imageService.findTargetImages(stack, IMAGE_CATALOG, currentImage, true, Map.of())).thenReturn(List.of(targetImage));
        }

        FreeIpaUpgradeOptions result = underTest.collectUpgradeOptions(ACCOUNT_ID, ENVIRONMENT_CRN, null, true);

        assertEquals(currentImage, result.getCurrentImage());
        assertEquals(1, result.getImages().size());
        assertEquals(targetImage, result.getImages().getFirst());
    }

    @Test
    void testCollectUpgradeOptionsDisablesMajorOsUpgradeWhenOldImageInstanceOnDifferentOs() {
        Set<InstanceMetaData> instances = Set.of(
                imWithImage("pgw", "old-1", CENTOS_7, REDHAT_7),
                imWithImage("im2", "old-2", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(instances, REDHAT_8, true);

        assertFalse(allowMajorOsUpgrade);
    }

    @Test
    void testCollectUpgradeOptionsKeepsMajorOsUpgradeWhenAllOldImageInstancesOnStackOs() {
        Set<InstanceMetaData> instances = Set.of(
                imWithImage("pgw", "old-1", REDHAT_8, REDHAT_8),
                imWithImage("im2", "old-2", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(instances, REDHAT_8, true);

        assertTrue(allowMajorOsUpgrade);
    }

    @Test
    void testCollectUpgradeOptionsDisablesMajorOsUpgradeWhenInstanceHasNoImage() {
        Set<InstanceMetaData> instances = Set.of(
                imWithoutImage("pgw"),
                imWithImage("im2", "old-2", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(instances, REDHAT_8, true);

        assertFalse(allowMajorOsUpgrade);
    }

    @Test
    void testCollectUpgradeOptionsKeepsMajorOsUpgradeWhenInstanceWithoutImageMatchesCentosStack() {
        Set<InstanceMetaData> instances = Set.of(
                imWithoutImage("pgw"),
                imWithImage("im2", "old-2", CENTOS_7, REDHAT_7));

        boolean allowMajorOsUpgrade = runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(instances, CENTOS_7, true);

        assertTrue(allowMajorOsUpgrade);
    }

    @Test
    void testCollectUpgradeOptionsKeepsRequestedValueWhenNoInstancesOnOldImage() {
        Set<InstanceMetaData> instances = Set.of(
                imWithImage("pgw", "current-id", REDHAT_8, REDHAT_8),
                imWithImage("im2", "current-id", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(instances, REDHAT_8, true);

        assertTrue(allowMajorOsUpgrade);
    }

    @Test
    void testCollectUpgradeOptionsKeepsMajorOsUpgradeDisabledWhenRequestedFalseAndInstanceOnDifferentOs() {
        Set<InstanceMetaData> instances = Set.of(
                imWithImage("pgw", "old-1", CENTOS_7, REDHAT_7),
                imWithImage("im2", "old-2", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(instances, REDHAT_8, false);

        assertFalse(allowMajorOsUpgrade);
    }

    @Test
    void testUpgradeTriggerDisablesMajorOsUpgradeWhenInstanceOnDifferentOs() {
        Set<InstanceMetaData> allInstances = Set.of(
                imWithImage("pgw", "old-1", CENTOS_7, REDHAT_7),
                imWithImage("im2", "old-2", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runUpgradeTriggerAndCaptureMajorOsUpgrade(allInstances, REDHAT_8);

        assertFalse(allowMajorOsUpgrade);
    }

    @Test
    void testUpgradeTriggerKeepsMajorOsUpgradeWhenAllOldImageInstancesOnStackOs() {
        Set<InstanceMetaData> allInstances = Set.of(
                imWithImage("pgw", "old-1", REDHAT_8, REDHAT_8),
                imWithImage("im2", "old-2", REDHAT_8, REDHAT_8));

        boolean allowMajorOsUpgrade = runUpgradeTriggerAndCaptureMajorOsUpgrade(allInstances, REDHAT_8);

        assertTrue(allowMajorOsUpgrade);
    }

    private boolean runCollectUpgradeOptionsAndCaptureMajorOsUpgrade(Set<InstanceMetaData> instances, String currentOs, Boolean requestedAllowMajorOsUpgrade) {
        Stack stack = mock(Stack.class);
        SecurityConfig securityConfig = new SecurityConfig();
        securityConfig.setSeLinux(SeLinux.PERMISSIVE);
        when(stack.getSecurityConfig()).thenReturn(securityConfig);
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(instances);
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        ImageInfoResponse currentImage = new ImageInfoResponse();
        currentImage.setId("current-id");
        currentImage.setOs(currentOs);
        when(imageService.fetchCurrentImage(stack)).thenReturn(currentImage);
        when(imageService.findTargetImages(eq(stack), eq(IMAGE_CATALOG), eq(currentImage), anyBoolean(), eq(Map.of())))
                .thenReturn(List.of(new ImageInfoResponse()));

        underTest.collectUpgradeOptions(ACCOUNT_ID, ENVIRONMENT_CRN, IMAGE_CATALOG, requestedAllowMajorOsUpgrade);

        ArgumentCaptor<Boolean> captor = ArgumentCaptor.forClass(Boolean.class);
        verify(imageService).findTargetImages(eq(stack), eq(IMAGE_CATALOG), eq(currentImage), captor.capture(), eq(Map.of()));
        return captor.getValue();
    }

    private boolean runUpgradeTriggerAndCaptureMajorOsUpgrade(Set<InstanceMetaData> allInstances, String currentOs) {
        FreeIpaUpgradeRequest request = new FreeIpaUpgradeRequest();
        request.setImage(new ImageSettingsRequest());
        request.setEnvironmentCrn(ENVIRONMENT_CRN);
        request.setAllowMajorOsUpgrade(true);

        Stack stack = mock(Stack.class);
        when(stack.getCloudPlatform()).thenReturn(CloudPlatform.MOCK.name());
        when(stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(ENVIRONMENT_CRN, ACCOUNT_ID)).thenReturn(stack);
        when(stack.getNotDeletedInstanceMetaDataSet()).thenReturn(allInstances);
        mockSelectedImage(REDHAT_8);
        mockCurrentImage(stack, currentOs);
        mockOperation(OperationState.RUNNING);
        when(flowManager.notify(eq(FlowChainTriggers.UPGRADE_TRIGGER_EVENT), any())).thenReturn(new FlowIdentifier(FlowType.FLOW, "id"));
        when(instanceMetaDataService.getPrimaryGwInstance(allInstances)).thenReturn(createPgwIm());
        when(instanceMetaDataService.getNonPrimaryGwInstances(allInstances)).thenReturn(createGwImSet());
        when(rootVolumeSizeProvider.getForPlatform(CloudPlatform.MOCK.name())).thenReturn(100);

        underTest.upgradeFreeIpa(ACCOUNT_ID, request);

        ArgumentCaptor<FreeIpaImageFilterSettings> captor = ArgumentCaptor.forClass(FreeIpaImageFilterSettings.class);
        verify(imageService).selectImageWrapperAndName(captor.capture());
        return captor.getValue().allowMajorOsUpgrade();
    }

    private InstanceMetaData imWithImage(String instanceId, String imageId, String os, String osType) {
        InstanceMetaData im = new InstanceMetaData();
        im.setInstanceId(instanceId);
        im.setImage(new Json(Image.builder()
                .withImageName("name")
                .withOs(os)
                .withOsType(osType)
                .withImageCatalogName("mockcatalog")
                .withImageId(imageId)
                .withDate("2019-10-24")
                .withCreated(1571884856L)
                .build()));
        return im;
    }

    private InstanceMetaData imWithoutImage(String instanceId) {
        InstanceMetaData im = new InstanceMetaData();
        im.setInstanceId(instanceId);
        return im;
    }
}