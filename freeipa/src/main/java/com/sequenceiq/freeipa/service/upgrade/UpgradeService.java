package com.sequenceiq.freeipa.service.upgrade;

import static com.sequenceiq.freeipa.api.v1.operation.model.OperationState.RUNNING;
import static com.sequenceiq.freeipa.service.validation.SeLinuxValidationService.SELINUX_SUPPORTED_TAG;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.tuple.Pair;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.cloud.model.Image;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.common.model.OsType;
import com.sequenceiq.common.model.SeLinux;
import com.sequenceiq.flow.api.model.FlowIdentifier;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.image.ImageSettingsRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.InstanceTemplateRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.common.instance.VolumeRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.scale.VerticalScaleRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.FreeIpaUpgradeOptions;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.FreeIpaUpgradeRequest;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.FreeIpaUpgradeResponse;
import com.sequenceiq.freeipa.api.v1.freeipa.upgrade.model.ImageInfoResponse;
import com.sequenceiq.freeipa.api.v1.operation.model.OperationType;
import com.sequenceiq.freeipa.dto.ImageWrapper;
import com.sequenceiq.freeipa.entity.InstanceMetaData;
import com.sequenceiq.freeipa.entity.Operation;
import com.sequenceiq.freeipa.entity.SecurityConfig;
import com.sequenceiq.freeipa.entity.Stack;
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

@Service
public class UpgradeService {

    private static final Logger LOGGER = LoggerFactory.getLogger(UpgradeService.class);

    @Inject
    private OperationService operationService;

    @Inject
    private StackService stackService;

    @Inject
    private FreeIpaFlowManager flowManager;

    @Inject
    private UpgradeImageService imageService;

    @Inject
    private UpgradeValidationService validationService;

    @Inject
    private InstanceMetaDataService instanceMetaDataService;

    @Inject
    private AwsMigrationUtil awsMigrationUtil;

    @Inject
    private DefaultRootVolumeSizeProvider rootVolumeSizeProvider;

    @Inject
    private FreeipaPlatformStringTransformer platformStringTransformer;

    @Inject
    private FreeIpaHyperVGenerationValidator freeIpaHyperVGenerationValidator;

    public FreeIpaUpgradeResponse upgradeFreeIpa(String accountId, FreeIpaUpgradeRequest request) {
        FreeIpaUpgradeValidationResult result = validateFreeIpaForUpgrade(accountId, request);
        return triggerUpgrade(request, result.stack(), result.allInstances(), result.selectedImage(), result.currentImage(), accountId);
    }

    @SuppressWarnings("IllegalType")
    public FreeIpaUpgradeValidationResult validateFreeIpaForUpgrade(String accountId, FreeIpaUpgradeRequest request) {
        validationService.validateUpgradeRequest(request);
        Stack stack = stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(request.getEnvironmentCrn(), accountId);
        Set<InstanceMetaData> allInstances = stack.getNotDeletedInstanceMetaDataSet();
        validationService.validateStackForUpgrade(allInstances, stack);
        ImageInfoResponse currentImage = imageService.fetchCurrentImage(stack);
        ImageSettingsRequest imageSettingsRequest = assembleImageSettingsRequest(request, currentImage);
        FreeIpaImageFilterSettings freeIpaImageFilterSettings = createFreeIpaImageFilterSettings(stack, request, imageSettingsRequest, currentImage);
        Pair<ImageWrapper, String> selectedImageWrapperAndName = imageService.selectImageWrapperAndName(freeIpaImageFilterSettings);
        freeIpaHyperVGenerationValidator.validate(stack, selectedImageWrapperAndName.getLeft().getImage(), selectedImageWrapperAndName.getRight());
        ImageInfoResponse selectedImage = imageService.convertImageWrapperAndNameToImageInfoResponse(selectedImageWrapperAndName);
        HashSet<String> instancesOnOldImage = selectInstanceIdsWithOldImage(allInstances, selectedImage);
        validationService.validateSelectedImageDifferentFromCurrent(currentImage, selectedImage, instancesOnOldImage);
        validationService.validateSelectedImageEntitledFor(accountId, selectedImage);
        validationService.validateSelectedImageForArchitecture(currentImage, selectedImage);
        validationService.validateSshPublicKeyForSelectedImage(stack, selectedImage);
        return new FreeIpaUpgradeValidationResult(stack, allInstances, currentImage, selectedImage);
    }

    private FreeIpaImageFilterSettings createFreeIpaImageFilterSettings(Stack stack, FreeIpaUpgradeRequest request, ImageSettingsRequest imageSettingsRequest,
            ImageInfoResponse currentImage) {
        List<InstanceMetaData> instancesWithOldImage = selectInstancesWithOldImage(stack.getNotDeletedInstanceMetaDataSet(), currentImage);
        Boolean overriddenMajorOsUpgradeAllowed = overrideMajorOsUpgradeAllowed(currentImage, instancesWithOldImage, request.getAllowMajorOsUpgrade());
        if (seLinuxEnforced(stack)) {
            return new FreeIpaImageFilterSettings(imageSettingsRequest.getId(), imageSettingsRequest.getCatalog(), currentImage.getOs(),
                    imageSettingsRequest.getOs(), stack.getRegion(), platformStringTransformer.getPlatformString(stack),
                    Boolean.TRUE.equals(overriddenMajorOsUpgradeAllowed),
                    stack.getArchitecture(), Map.of(SELINUX_SUPPORTED_TAG, Boolean.TRUE.toString()), stack.getAccountId());
        } else {
            return new FreeIpaImageFilterSettings(imageSettingsRequest.getId(), imageSettingsRequest.getCatalog(), currentImage.getOs(),
                    imageSettingsRequest.getOs(), stack.getRegion(), platformStringTransformer.getPlatformString(stack),
                    Boolean.TRUE.equals(overriddenMajorOsUpgradeAllowed),
                    stack.getArchitecture(), stack.getAccountId());
        }
    }

    private boolean seLinuxEnforced(Stack stack) {
        return Optional.ofNullable(stack.getSecurityConfig())
                .map(SecurityConfig::getSeLinux)
                .orElse(SeLinux.PERMISSIVE) == SeLinux.ENFORCING;
    }

    @SuppressWarnings("IllegalType")
    private HashSet<String> selectNonPgwInstanceIds(Set<InstanceMetaData> allInstances) {
        return instanceMetaDataService.getNonPrimaryGwInstances(allInstances).stream()
                .map(InstanceMetaData::getInstanceId)
                .collect(Collectors.toCollection(HashSet::new));
    }

    private ImageSettingsRequest assembleImageSettingsRequest(FreeIpaUpgradeRequest request, ImageInfoResponse currentImage) {
        ImageSettingsRequest imageSettingsRequest = Optional.ofNullable(request.getImage()).orElseGet(ImageSettingsRequest::new);
        if (StringUtils.isBlank(imageSettingsRequest.getCatalog())) {
            imageSettingsRequest.setCatalog(Optional.ofNullable(currentImage.getCatalogName()).orElse(currentImage.getCatalog()));
        }
        return imageSettingsRequest;
    }

    @SuppressWarnings("IllegalType")
    private FreeIpaUpgradeResponse triggerUpgrade(FreeIpaUpgradeRequest request, Stack stack, Set<InstanceMetaData> allInstances,
            ImageInfoResponse selectedImage, ImageInfoResponse currentImage, String accountId) {
        String pgwInstanceId = instanceMetaDataService.getPrimaryGwInstance(allInstances).getInstanceId();
        HashSet<String> nonPgwInstanceIds = selectNonPgwInstanceIds(allInstances);
        Operation operation = startUpgradeOperation(stack.getAccountId(), request);
        String candidateVariant = awsMigrationUtil.calculateUpgradeVariant(stack, accountId);
        boolean awsVariantMigrationFeasible = awsMigrationUtil.awsVariantMigrationIsFeasible(stack, candidateVariant);
        boolean awsVariantMigrationAllowedForOsUpgrade = awsVariantMigrationAllowedForOsUpgrade(currentImage, selectedImage);
        if (awsVariantMigrationFeasible && !awsVariantMigrationAllowedForOsUpgrade) {
            LOGGER.info("AWS variant migration is disabled during FreeIPA upgrade due to unsupported OS. " +
                            "Current image OS: [{}], target image OS: [{}].",
                    currentImage.getOs(), selectedImage.getOs());
        }
        boolean needMigration = awsVariantMigrationFeasible && awsVariantMigrationAllowedForOsUpgrade;
        String triggeredVariant = needMigration ? candidateVariant : stack.getPlatformvariant();
        int defaultRootVolumeSize = rootVolumeSizeProvider.getForPlatform(stack.getCloudPlatform());
        List<VerticalScaleRequest> verticalScaleRequests = stack.getInstanceGroups().stream()
                .filter(ig -> ig.getTemplate().getRootVolumeSize() < defaultRootVolumeSize)
                .map(ig -> {
                    VerticalScaleRequest verticalScaleRequest = new VerticalScaleRequest();
                    verticalScaleRequest.setGroup(ig.getGroupName());
                    InstanceTemplateRequest templateRequest = new InstanceTemplateRequest();
                    VolumeRequest rootVolume = new VolumeRequest();
                    rootVolume.setSize(defaultRootVolumeSize);
                    templateRequest.setRootVolume(rootVolume);
                    verticalScaleRequest.setTemplate(templateRequest);
                    return verticalScaleRequest;
                }).toList();
        HashSet<String> instancesOnOldImage = selectInstanceIdsWithOldImage(allInstances, selectedImage);
        ImageSettingsRequest imageSettingsRequest = new ImageSettingsRequest();
        imageSettingsRequest.setId(selectedImage.getId());
        imageSettingsRequest.setOs(selectedImage.getOs());
        imageSettingsRequest.setCatalog(Optional.ofNullable(selectedImage.getCatalog()).orElse(selectedImage.getCatalogName()));
        UpgradeEvent upgradeEvent = new UpgradeEvent(FlowChainTriggers.UPGRADE_TRIGGER_EVENT, stack.getId(), nonPgwInstanceIds, pgwInstanceId,
                operation.getOperationId(), imageSettingsRequest, Objects.nonNull(stack.getBackup()), needMigration, triggeredVariant,
                verticalScaleRequests.isEmpty() ? null : verticalScaleRequests.getFirst(), instancesOnOldImage);
        LOGGER.info("Trigger upgrade flow with event: {}", upgradeEvent);
        try {
            FlowIdentifier flowIdentifier = flowManager.notify(FlowChainTriggers.UPGRADE_TRIGGER_EVENT, upgradeEvent);
            return new FreeIpaUpgradeResponse(flowIdentifier, selectedImage, currentImage, operation.getOperationId());
        } catch (Exception e) {
            LOGGER.error("Couldn't start Freeipa upgrade flow", e);
            operationService.failOperation(accountId, operation.getOperationId(),
                    "Couldn't start Freeipa upgrade flow: " + e.getMessage());
            throw e;
        }
    }

    /**
     * CloudFormation -> AWS native migration is allowed only for FreeIPA clusters running on RHEL 8 or RHEL 9.
     * During an OS upgrade, migration should proceed only if both the current image and target image are RHEL-based.
     */
    private boolean awsVariantMigrationAllowedForOsUpgrade(ImageInfoResponse currentImage, ImageInfoResponse targetImage) {
        return isRhel8Or9(currentImage) && isRhel(targetImage);
    }

    private boolean isRhel8Or9(ImageInfoResponse imageInfoResponse) {
        return Optional.ofNullable(imageInfoResponse)
                .map(ImageInfoResponse::getOs)
                .flatMap(OsType::getByOsOptional)
                .filter(osType -> OsType.RHEL8 == osType || OsType.RHEL9 == osType)
                .isPresent();
    }

    private boolean isRhel(ImageInfoResponse imageInfoResponse) {
        return Optional.ofNullable(imageInfoResponse)
                .map(ImageInfoResponse::getOs)
                .flatMap(OsType::getByOsOptional)
                .map(OsType::getOsType)
                .filter(OsType::isRhel)
                .isPresent();
    }

    @SuppressWarnings("IllegalType")
    private HashSet<String> selectInstanceIdsWithOldImage(Set<InstanceMetaData> allInstances, ImageInfoResponse imageInfoResponse) {
        LOGGER.debug("Instances for image check: {} and selected image: {}", allInstances, imageInfoResponse);
        HashSet<String> instancesWithOldImage = selectInstancesWithOldImage(allInstances, imageInfoResponse).stream()
                .map(InstanceMetaData::getInstanceId)
                .collect(Collectors.toCollection(HashSet::new));
        LOGGER.info("Instances with outdated image or without image info: {}", instancesWithOldImage);
        return instancesWithOldImage;
    }

    private List<InstanceMetaData> selectInstancesWithOldImage(Set<InstanceMetaData> allInstances, ImageInfoResponse imageInfoResponse) {
        return allInstances.stream().filter(im -> {
            if (im.getImage() != null && StringUtils.isNotBlank(im.getImage().getValue())) {
                Image image = im.getImage().getUnchecked(Image.class);
                return !(Objects.equals(image.getImageId(), imageInfoResponse.getId())
                        && (Objects.equals(image.getImageCatalogName(), imageInfoResponse.getCatalog())
                        || Objects.equals(image.getImageCatalogUrl(), imageInfoResponse.getCatalog())));
            } else {
                return true;
            }
        }).toList();
    }

    private Operation startUpgradeOperation(String accountId, FreeIpaUpgradeRequest request) {
        Operation operation = operationService.startOperation(accountId, OperationType.UPGRADE, List.of(request.getEnvironmentCrn()), List.of());
        if (RUNNING != operation.getStatus()) {
            LOGGER.warn("Upgrade operation couldn't be started: {}", operation);
            throw new BadRequestException("Upgrade operation couldn't be started with: " + operation.getError());
        }
        return operation;
    }

    public FreeIpaUpgradeOptions collectUpgradeOptions(String accountId, String environmentCrn, String catalog, Boolean allowMajorOsUpgrade) {
        Stack stack = stackService.getByEnvironmentCrnAndAccountIdWithListsAndMdcContext(environmentCrn, accountId);
        Map<String, String> tagFilters = new HashMap<>();
        if (SeLinux.ENFORCING.equals(stack.getSecurityConfig().getSeLinux())) {
            tagFilters.put(SELINUX_SUPPORTED_TAG, Boolean.TRUE.toString());
        }
        ImageInfoResponse currentImage = imageService.fetchCurrentImage(stack);
        String catalogForRequest = Optional.ofNullable(catalog).or(() -> Optional.ofNullable(currentImage.getCatalog())).orElse(currentImage.getCatalogName());
        List<ImageInfoResponse> targetImages = getTargetImages(catalogForRequest, stack, currentImage, allowMajorOsUpgrade, tagFilters);
        return createFreeIpaUpgradeOptions(targetImages, currentImage);
    }

    private FreeIpaUpgradeOptions createFreeIpaUpgradeOptions(List<ImageInfoResponse> targetImages, ImageInfoResponse currentImage) {
        FreeIpaUpgradeOptions freeIpaUpgradeOptions = new FreeIpaUpgradeOptions();
        freeIpaUpgradeOptions.setImages(targetImages);
        freeIpaUpgradeOptions.setCurrentImage(currentImage);
        return freeIpaUpgradeOptions;
    }

    private List<ImageInfoResponse> getTargetImages(String catalog, Stack stack, ImageInfoResponse currentImage,
            Boolean allowMajorOsUpgrade, Map<String, String> tagFilters) {
        LOGGER.debug("Using ImageSettingsRequest to query for possible target images: {}", catalog);
        List<InstanceMetaData> instancesWithOldImage = selectInstancesWithOldImage(stack.getNotDeletedInstanceMetaDataSet(), currentImage);
        Boolean overriddenMajorOsUpgradeAllowed = overrideMajorOsUpgradeAllowed(currentImage, instancesWithOldImage, allowMajorOsUpgrade);
        List<ImageInfoResponse> targetImages = imageService.findTargetImages(stack, catalog, currentImage, overriddenMajorOsUpgradeAllowed, tagFilters);
        if (targetImages.isEmpty()) {
            LOGGER.debug("Target image is empty, if there is any instance on old image, return with current image");
            return instancesWithOldImage.isEmpty() ? List.of() : List.of(currentImage);
        } else {
            LOGGER.debug("Found target images: {}", targetImages);
            return targetImages;
        }
    }

    private Boolean overrideMajorOsUpgradeAllowed(ImageInfoResponse currentImage, List<InstanceMetaData> instancesWithOldImage, Boolean allowMajorOsUpgrade) {
        if (instancesWithOldImage.isEmpty()) {
            LOGGER.debug("No instances with old image, returning allowMajorOsUpgrade: {}", allowMajorOsUpgrade);
            return allowMajorOsUpgrade;
        } else {
            OsType currentStackOs = OsType.getByOsOptional(currentImage.getOs()).orElse(OsType.CENTOS7);
            boolean allInstancesOnSameOsAsStack = instancesWithOldImage.stream()
                    .map(im -> {
                        if (im.getImage() != null && StringUtils.isNotBlank(im.getImage().getValue())) {
                            Image image = im.getImage().getUnchecked(Image.class);
                            return OsType.getByOsTypeStringWithCentos7Fallback(image.getOsType());
                        } else {
                            return OsType.CENTOS7;
                        }
                    }).allMatch(currentStackOs::equals);
            LOGGER.debug("Current stack os: [{}], allInstancesOnSameOsAsStack: [{}], allowMajorOsUpgrade: [{}]",
                    currentStackOs, allInstancesOnSameOsAsStack, allowMajorOsUpgrade);
            return allInstancesOnSameOsAsStack ? allowMajorOsUpgrade : Boolean.FALSE;
        }
    }
}