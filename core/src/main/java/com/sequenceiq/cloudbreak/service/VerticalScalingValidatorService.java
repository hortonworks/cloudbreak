package com.sequenceiq.cloudbreak.service;

import static com.sequenceiq.cloudbreak.cloud.model.Platform.platform;
import static com.sequenceiq.cloudbreak.cloud.model.VolumeParameterType.EPHEMERAL;
import static com.sequenceiq.cloudbreak.common.mappable.CloudPlatform.AZURE;
import static com.sequenceiq.cloudbreak.constant.AwsPlatformResourcesFilterConstants.ARCHITECTURE;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_INSTANCE_TYPE_VALIDATION_VERTICAL_SCALE_FALLBACK_INCOMPATIBLE;
import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_VERTICALSCALE_INSTANCE_TYPES_NOT_IN_TEMPLATE;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.DiskType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackDeleteVolumesRequest;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackVerticalScaleV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.template.InstanceTemplateV4Request;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.cloud.CloudConnector;
import com.sequenceiq.cloudbreak.cloud.PlatformParameters;
import com.sequenceiq.cloudbreak.cloud.init.CloudPlatformConnectors;
import com.sequenceiq.cloudbreak.cloud.model.CloudVmTypes;
import com.sequenceiq.cloudbreak.cloud.model.DiskTypes;
import com.sequenceiq.cloudbreak.cloud.model.ExtendedCloudCredential;
import com.sequenceiq.cloudbreak.cloud.model.Variant;
import com.sequenceiq.cloudbreak.cloud.model.VmType;
import com.sequenceiq.cloudbreak.cloud.model.Volume;
import com.sequenceiq.cloudbreak.cloud.model.VolumeParameterType;
import com.sequenceiq.cloudbreak.cloud.service.CloudParameterCache;
import com.sequenceiq.cloudbreak.cloud.service.CloudParameterService;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.common.mappable.CloudPlatform;
import com.sequenceiq.cloudbreak.common.type.CloudConstants;
import com.sequenceiq.cloudbreak.controller.validation.LocationService;
import com.sequenceiq.cloudbreak.controller.validation.template.TemplateValidatorAndUpdater;
import com.sequenceiq.cloudbreak.converter.spi.CredentialToExtendedCloudCredentialConverter;
import com.sequenceiq.cloudbreak.core.flow2.cluster.addvolumes.event.AddVolumesValidateEvent;
import com.sequenceiq.cloudbreak.domain.Template;
import com.sequenceiq.cloudbreak.domain.VolumeTemplate;
import com.sequenceiq.cloudbreak.domain.VolumeUsageType;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceMetaData;
import com.sequenceiq.cloudbreak.dto.credential.Credential;
import com.sequenceiq.cloudbreak.service.environment.credential.CredentialClientService;
import com.sequenceiq.cloudbreak.service.multiaz.ProviderBasedMultiAzSetupValidator;
import com.sequenceiq.cloudbreak.service.stack.InstanceGroupService;
import com.sequenceiq.cloudbreak.service.stack.StackService;
import com.sequenceiq.cloudbreak.service.verticalscale.VerticalScaleInstanceProvider;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.cloudbreak.util.EphemeralVolumeUtil;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.common.api.type.CdpResourceType;
import com.sequenceiq.common.api.type.OrchestratorType;
import com.sequenceiq.common.model.Architecture;

@Service
public class VerticalScalingValidatorService {

    private static final Logger LOGGER = LoggerFactory.getLogger(VerticalScalingValidatorService.class);

    private static final String UNKNOWN_EVENT_TYPE = "UNKNOWN";

    @Inject
    private CloudParameterService cloudParameterService;

    @Inject
    private CredentialToExtendedCloudCredentialConverter credentialToExtendedCloudCredentialConverter;

    @Inject
    private LocationService locationService;

    @Inject
    private CredentialClientService credentialService;

    @Inject
    private CredentialToExtendedCloudCredentialConverter extendedCloudCredentialConverter;

    @Inject
    private VerticalScaleInstanceProvider verticalScaleInstanceProvider;

    @Inject
    private CloudParameterCache cloudParameterCache;

    @Inject
    private InstanceGroupService instanceGroupService;

    @Inject
    private ProviderBasedMultiAzSetupValidator providerBasedMultiAzSetupValidator;

    @Inject
    private EntitlementService entitlementService;

    @Inject
    private CloudPlatformConnectors cloudPlatformConnectors;

    @Inject
    private TemplateValidatorAndUpdater templateValidatorAndUpdater;

    @Inject
    private CloudbreakEventService cloudbreakEventService;

    @Autowired
    private StackService stackService;

    public void validateProviderForDelete(Stack stack, String message, boolean checkStackStopped) {
        if (!cloudParameterCache.isDeleteVolumesSupported(stack.getCloudPlatform())) {
            throw new BadRequestException(String.format("%s is not supported on %s cloudplatform", message, stack.getCloudPlatform()));
        }
        if (!stack.isStopped() && checkStackStopped) {
            //Instruction: You must stop Environment for Deleting Volumes of FreeIPA
            throw new BadRequestException(String.format("You must stop Environment for %s of %s.", message, stack.getName()));
        }
    }

    public void validateProviderForAddVolumes(Stack stack, String message) {
        if (!cloudParameterCache.isAddVolumesSupported(stack.getCloudPlatform())) {
            throw new BadRequestException(String.format("%s is not supported on %s cloudplatform", message, stack.getCloudPlatform()));
        }
    }

    public void validateProvider(Stack stack, String message, StackVerticalScaleV4Request verticalScaleV4Request) {
        if (!cloudParameterCache.isVerticalScalingSupported(stack.getCloudPlatform())) {
            throw new BadRequestException(String.format("%s is not supported on %s cloudplatform", message, stack.getCloudPlatform()));
        }

        if (!entitlementService.isVerticalScaleHaEnabled(Crn.safeFromString(stack.getResourceCrn()).getAccountId())) {
            if (!stack.isStopped()) {
                //Instruction: You must stop particular stack for vertical scaling
                throw new BadRequestException(String.format("You must stop %s for %s.", stack.getName(), message));
            }
        }
    }

    public void validateIfInstanceAvailable(String accountId, String requestedInstanceType,
            Architecture architecture, String cloudPlatformVariant, String cloudPlatform) {
        Set<String> distroxEnabledInstanceTypes = getDistroxEnabledInstanceTypes(architecture, cloudPlatformVariant, cloudPlatform);
        if (!distroxEnabledInstanceTypes.contains(requestedInstanceType) && !entitlementService.enableDistroxInstanceTypesEnabled(accountId)) {
            throw new BadRequestException("The requested instancetype: " + requestedInstanceType + " is not enabled for vertical scaling.");
        }
    }

    public Set<String> getDistroxEnabledInstanceTypes(Architecture architecture, String cloudPlatformVariant, String cloudPlatform) {
        CloudConnector cloudConnector = cloudPlatformConnectors.get(platform(cloudPlatform), Variant.variant(cloudPlatformVariant));
        return cloudConnector.parameters().getDistroxEnabledInstanceTypes(architecture);
    }

    public void validateRequest(Stack stack, StackVerticalScaleV4Request verticalScaleV4Request) {
        if (verticalScaleV4Request.getTemplate() == null) {
            throw new BadRequestException(String.format("Define an exiting instancetype to vertically scale the %s Data Hubs.", stack.getCloudPlatform()));
        }
        if (verticalScaleV4Request.getTemplate().getInstanceType() == null) {
            throw new BadRequestException(String.format("Define an exiting instancetype to vertically scale the %s Data Hubs.", stack.getCloudPlatform()));
        }
        if (anyAttachedVolumePropertyDefinedInVerticalScalingRequest(verticalScaleV4Request)) {
            throw new BadRequestException(String.format("Only instance type modification is supported on %s Data Hubs.", stack.getCloudPlatform()));
        }
        if (CloudConstants.AWS.equals(stack.getPlatformVariant()) && OrchestratorType.ONE_BY_ONE.equals(verticalScaleV4Request.getOrchestratorType())) {
            throw new BadRequestException(String.format("Clusters on the legacy AWS platform variant only support ALL_AT_ONCE vertical scaling. " +
                    "To use ONE_BY_ONE vertical scaling, please perform an OS upgrade on the cluster. Cluster CRN: %s", stack.getResourceCrn()));
        }
    }

    public void validateInstanceType(Stack stack, StackVerticalScaleV4Request verticalScaleV4Request, boolean notify) {
        InstanceGroup instanceGroup = getInstanceGroup(stack, verticalScaleV4Request.getGroup());
        String requestedInstanceType = verticalScaleV4Request.getTemplate().getInstanceType();
        InstanceTypeCompatibilityContext compatibilityContext = createInstanceTypeCompatibilityContext(stack, instanceGroup);
        List<String> currentInstanceTypes = compatibilityContext.currentInstanceTypes();
        List<String> instanceTypesNotInTemplate = findInstanceTypesNotInTemplate(currentInstanceTypes, instanceGroup.getTemplate());
        if (!instanceTypesNotInTemplate.isEmpty()) {
            LOGGER.info("There are instance types {} in the group {} that are not present in the template, validating the vertical scale against all " +
                    "of the current instance types {}.", instanceTypesNotInTemplate, instanceGroup.getGroupName(), currentInstanceTypes);
            if (notify) {
                notifyAboutInstanceTypesNotInTemplate(stack, instanceGroup, instanceTypesNotInTemplate);
            }
        }
        try {
            verticalScaleInstanceProvider.validateInstanceTypeForVerticalScaling(
                    stack.getCloudPlatform(),
                    compatibilityContext.currentInstances(),
                    getInstances(compatibilityContext.zone(), List.of(requestedInstanceType), compatibilityContext.allVmTypes()),
                    compatibilityContext.instanceGroupAvailabilityZones(),
                    compatibilityContext.additionalProperties()
            );
        } catch (BadRequestException e) {
            if (instanceTypesNotInTemplate.isEmpty()) {
                throw e;
            }
            throw new BadRequestException(String.format("The instance type(s) %s of the instances in host group '%s' are not among the expected " +
                            "instance types %s, so the requested instance type must be compatible with all instance types currently in use (%s). %s",
                    String.join(", ", instanceTypesNotInTemplate), instanceGroup.getGroupName(),
                    String.join(", ", getTemplateInstanceTypes(instanceGroup.getTemplate())), String.join(", ", currentInstanceTypes),
                    e.getMessage()), e);
        }
        keepCurrentFallbacksInRequestIfInstanceTypeUnchanged(instanceGroup, verticalScaleV4Request);
        Function<String, Optional<String>> incompatibilityFinder = fallbackIncompatibilityFinder(stack.getCloudPlatform(), compatibilityContext);
        removeIncompatibleFallbacksFromRequest(stack, instanceGroup, verticalScaleV4Request, currentInstanceTypes, incompatibilityFinder, notify);
    }

    public List<String> validateFallbackInstanceTypes(Stack stack, InstanceGroup instanceGroup, List<String> fallbackInstanceTypes) {
        InstanceTypeCompatibilityContext compatibilityContext = createInstanceTypeCompatibilityContext(stack, instanceGroup);
        Function<String, Optional<String>> incompatibilityFinder = fallbackIncompatibilityFinder(stack.getCloudPlatform(), compatibilityContext);
        Map<String, String> incompatibleFallbacks = new LinkedHashMap<>();
        fallbackInstanceTypes.forEach(fallback -> incompatibilityFinder.apply(fallback).ifPresent(reason -> incompatibleFallbacks.put(fallback, reason)));
        if (!incompatibleFallbacks.isEmpty()) {
            LOGGER.info("Fallback instance types of group {} cannot replace the current instance types {}: {}", instanceGroup.getGroupName(),
                    compatibilityContext.currentInstanceTypes(), incompatibleFallbacks);
            throw new BadRequestException(String.format("The following fallback instance type(s) cannot replace the instance type(s) currently in use (%s) " +
                            "in host group '%s': %s.", String.join(", ", compatibilityContext.currentInstanceTypes()), instanceGroup.getGroupName(),
                    formatWithReasons(incompatibleFallbacks)));
        }
        return fallbackInstanceTypes.stream()
                .map(fallback -> getInstances(compatibilityContext.zone(), List.of(fallback), compatibilityContext.allVmTypes()).getFirst()
                        .map(VmType::getValue)
                        .orElse(fallback))
                .toList();
    }

    public InstanceGroup getInstanceGroup(Stack stack, String groupName) {
        return stack.getInstanceGroups()
                .stream()
                .filter(instanceGroup -> instanceGroup.getGroupName().equals(groupName))
                .findFirst()
                .orElseThrow(() -> new BadRequestException(String.format("Define a group which exists in Cluster. It can be [%s].",
                        stack.getInstanceGroups()
                                .stream()
                                .map(InstanceGroup::getGroupName)
                                .collect(Collectors.joining(", ")))));
    }

    private InstanceTypeCompatibilityContext createInstanceTypeCompatibilityContext(Stack stack, InstanceGroup instanceGroup) {
        boolean validateMultiAz = stack.isMultiAz() && providerBasedMultiAzSetupValidator.getAvailabilityZoneConnector(stack) != null;
        Set<String> instanceGroupAvailabilityZones = validateMultiAz
                ? instanceGroupService.findAvailabilityZonesByStackIdAndGroupId(instanceGroup.getId())
                : null;
        List<String> currentInstanceTypes = getCurrentInstanceTypes(instanceGroup);
        Credential credential = credentialService.getByEnvironmentCrn(stack.getEnvironmentCrn());
        ExtendedCloudCredential cloudCredential = credentialToExtendedCloudCredentialConverter.convert(credential);
        Json attributes = instanceGroup.getTemplate().getAttributes();
        CloudVmTypes allVmTypes = cloudParameterService.getVmTypesV2(
                cloudCredential,
                stack.getRegion(),
                stack.getPlatformVariant(),
                CdpResourceType.DEFAULT,
                Map.of(ARCHITECTURE, Architecture.ALL_ARCHITECTURE));
        String zoneForLookup = resolveZone(stack.getAvailabilityZone(), instanceGroupAvailabilityZones, allVmTypes.getCloudVmResponses(), stack.getRegion());
        List<Optional<VmType>> currentInstances = getInstances(zoneForLookup, currentInstanceTypes, allVmTypes);
        Map<String, Object> additionalProperties = attributes == null ? Map.of() : attributes.getMap();
        return new InstanceTypeCompatibilityContext(currentInstanceTypes, currentInstances, zoneForLookup, allVmTypes, instanceGroupAvailabilityZones,
                additionalProperties);
    }

    private void keepCurrentFallbacksInRequestIfInstanceTypeUnchanged(InstanceGroup instanceGroup, StackVerticalScaleV4Request verticalScaleV4Request) {
        InstanceTemplateV4Request requestedTemplate = verticalScaleV4Request.getTemplate();
        if (requestedTemplate.getFallbackInstanceTypes() == null
                && StringUtils.equalsIgnoreCase(requestedTemplate.getInstanceType(), instanceGroup.getTemplate().getInstanceType())) {
            List<String> currentFallbackInstanceTypes = instanceGroup.getTemplate().getFallbackInstanceTypesAsList();
            LOGGER.info("The instance type {} of group {} does not change and no fallback instance types were requested, keeping the current ones: {}",
                    requestedTemplate.getInstanceType(), instanceGroup.getGroupName(), currentFallbackInstanceTypes);
            requestedTemplate.setFallbackInstanceTypes(new ArrayList<>(currentFallbackInstanceTypes));
        }
    }

    private List<String> getCurrentInstanceTypes(InstanceGroup instanceGroup) {
        List<String> providerInstanceTypes = collectProviderInstanceTypes(instanceGroup);
        return providerInstanceTypes.isEmpty() ? List.of(instanceGroup.getTemplate().getInstanceType()) : providerInstanceTypes;
    }

    private List<String> collectProviderInstanceTypes(InstanceGroup instanceGroup) {
        return instanceGroup.getNotDeletedAndNotZombieInstanceMetaDataSet().stream()
                .map(InstanceMetaData::getProviderInstanceType)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(() -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER)))
                .stream()
                .toList();
    }

    private List<String> findInstanceTypesNotInTemplate(List<String> providerInstanceTypes, Template template) {
        Set<String> templateInstanceTypesLowerCase = template.getAllInstanceTypesLowerCase();
        return providerInstanceTypes.stream()
                .filter(instanceType -> !templateInstanceTypesLowerCase.contains(instanceType.toLowerCase(Locale.ROOT)))
                .toList();
    }

    private void notifyAboutInstanceTypesNotInTemplate(Stack stack, InstanceGroup instanceGroup, List<String> instanceTypesNotInTemplate) {
        cloudbreakEventService.fireCloudbreakInstanceGroupEvent(stack.getId(), eventType(stack), instanceGroup.getGroupName(),
                STACK_VERTICALSCALE_INSTANCE_TYPES_NOT_IN_TEMPLATE,
                List.of(instanceGroup.getGroupName(), String.join(", ", instanceTypesNotInTemplate),
                        String.join(", ", getTemplateInstanceTypes(instanceGroup.getTemplate()))));
    }

    private List<String> getTemplateInstanceTypes(Template template) {
        return getAllInstanceTypes(template.getInstanceType(), template.getFallbackInstanceTypesAsList());
    }

    private String eventType(Stack stack) {
        return stack.getStatus() == null ? UNKNOWN_EVENT_TYPE : stack.getStatus().name();
    }

    private List<String> getAllInstanceTypes(String instanceType, List<String> fallbackInstanceTypes) {
        List<String> result = new ArrayList<>();
        if (instanceType != null) {
            result.add(instanceType);
            if (fallbackInstanceTypes != null) {
                result.addAll(fallbackInstanceTypes);
            }
        }
        return result;
    }

    private Function<String, Optional<String>> fallbackIncompatibilityFinder(String cloudPlatform, InstanceTypeCompatibilityContext compatibilityContext) {
        return fallback -> verticalScaleInstanceProvider.findVerticalScaleIncompatibility(
                cloudPlatform,
                compatibilityContext.currentInstances(),
                getInstances(compatibilityContext.zone(), List.of(fallback), compatibilityContext.allVmTypes()).getFirst(),
                compatibilityContext.instanceGroupAvailabilityZones(),
                compatibilityContext.additionalProperties(),
                CdpResourceType.DEFAULT);
    }

    private String formatWithReasons(Map<String, String> instanceTypesWithReasons) {
        return instanceTypesWithReasons.entrySet().stream()
                .map(entry -> String.format("%s (%s)", entry.getKey(), StringUtils.removeEnd(entry.getValue(), ".")))
                .collect(Collectors.joining("; "));
    }

    private void removeIncompatibleFallbacksFromRequest(Stack stack, InstanceGroup instanceGroup, StackVerticalScaleV4Request verticalScaleV4Request,
            List<String> currentInstanceTypes, Function<String, Optional<String>> incompatibilityFinder, boolean notify) {
        InstanceTemplateV4Request requestedTemplate = verticalScaleV4Request.getTemplate();
        List<String> requestedFallbackInstanceTypes = requestedTemplate.getFallbackInstanceTypes();
        if (requestedFallbackInstanceTypes != null && !requestedFallbackInstanceTypes.isEmpty()) {
            requestedTemplate.setFallbackInstanceTypes(filterFallbackInstanceTypes(stack, instanceGroup, requestedTemplate.getInstanceType(),
                    requestedFallbackInstanceTypes, currentInstanceTypes, incompatibilityFinder, notify));
        }
    }

    private List<String> filterFallbackInstanceTypes(Stack stack, InstanceGroup instanceGroup, String requestedInstanceType, List<String> fallbackInstanceTypes,
            List<String> currentInstanceTypes, Function<String, Optional<String>> incompatibilityFinder, boolean notify) {
        List<String> keptFallbacks = new ArrayList<>();
        Map<String, String> droppedFallbacks = new LinkedHashMap<>();
        fallbackInstanceTypes.stream()
                .filter(fallback -> !fallback.equals(requestedInstanceType))
                .distinct()
                .forEach(fallback -> incompatibilityFinder.apply(fallback)
                        .ifPresentOrElse(reason -> droppedFallbacks.put(fallback, reason), () -> keptFallbacks.add(fallback)));
        if (!droppedFallbacks.isEmpty()) {
            LOGGER.info("Fallback instance types of group {} cannot replace the current instance types {}, dropping them from the vertical scale request: {}",
                    instanceGroup.getGroupName(), currentInstanceTypes, droppedFallbacks);
            if (notify) {
                cloudbreakEventService.fireCloudbreakInstanceGroupEvent(stack.getId(), eventType(stack), instanceGroup.getGroupName(),
                        STACK_INSTANCE_TYPE_VALIDATION_VERTICAL_SCALE_FALLBACK_INCOMPATIBLE,
                        List.of(instanceGroup.getGroupName(), String.join(", ", currentInstanceTypes), formatWithReasons(droppedFallbacks)));
            }
        }
        return keptFallbacks;
    }

    private boolean anyAttachedVolumePropertyDefinedInVerticalScalingRequest(StackVerticalScaleV4Request verticalScaleV4Request) {
        return verticalScaleV4Request.getTemplate().getEphemeralVolume() != null
                || verticalScaleV4Request.getTemplate().getRootVolume() != null
                || (verticalScaleV4Request.getTemplate().getAttachedVolumes() != null && !verticalScaleV4Request.getTemplate().getAttachedVolumes().isEmpty())
                || verticalScaleV4Request.getTemplate().getTemporaryStorage() != null;
    }

    private List<Optional<VmType>> getInstances(String zone, List<String> instanceTypes, CloudVmTypes allVmTypes) {
        Set<VmType> vmTypesInZone = allVmTypes.getCloudVmResponses().get(zone);
        if (vmTypesInZone == null) {
            throw new BadRequestException(String.format("No VM types found for zone '%s'.", zone));
        }
        return instanceTypes.stream()
                .map(instanceType -> vmTypesInZone.stream()
                        .filter(vmType -> vmType.getValue().equalsIgnoreCase(instanceType))
                        .findFirst())
                .collect(Collectors.toList());
    }

    private String resolveZone(String stackAvailabilityZone, Set<String> instanceGroupAvailabilityZones,
            Map<String, Set<VmType>> cloudVmResponses, String region) {
        if (StringUtils.isNotBlank(stackAvailabilityZone)) {
            LOGGER.debug("Using stack-level availability zone '{}' for VM type lookup.", stackAvailabilityZone);
            return stackAvailabilityZone;
        }
        Set<String> availableZonesFromProvider = cloudVmResponses.keySet();
        Optional<String> instanceGroupZone = instanceGroupAvailabilityZones == null ? Optional.empty()
                : instanceGroupAvailabilityZones.stream()
                .filter(availableZonesFromProvider::contains)
                .findFirst();
        if (instanceGroupZone.isPresent()) {
            LOGGER.debug("Using instance group availability zone '{}' for VM type lookup.", instanceGroupZone.get());
            return instanceGroupZone.get();
        }
        String fallbackZone = availableZonesFromProvider.contains(region)
                ? region
                : availableZonesFromProvider.stream().findFirst().orElse(region);
        LOGGER.debug("No availability zone matched a provider VM type key, falling back to '{}' for VM type lookup.", fallbackZone);
        return fallbackZone;
    }

    public void validateInstanceTypeForDeletingDisks(Stack stack, StackDeleteVolumesRequest deleteRequest) {
        Template template = getInstanceGroup(stack, deleteRequest.getGroup()).getTemplate();
        Set<VolumeTemplate> volumeTemplates = template.getVolumeTemplates();
        boolean hasLocalSsdVolume = volumeTemplates != null && volumeTemplates.stream()
                .anyMatch(EphemeralVolumeUtil::volumeIsEphemeralWhichMustBeProvisioned);
        boolean hasInstanceStorage = template.getInstanceStorageCount() != null && template.getInstanceStorageCount() > 0;
        if (!hasLocalSsdVolume && !hasInstanceStorage) {
            throw new BadRequestException("Deleting disks is only supported on instances with instance storage");
        }
    }

    public void validateEntitlementForDelete(Stack stack) {
        if (CloudPlatform.valueOf(stack.getCloudPlatform()) == AZURE
                && !entitlementService.azureDeleteDiskEnabled(Crn.safeFromString(stack.getResourceCrn()).getAccountId())) {
            throw new BadRequestException("Deleting Disk for Azure is not enabled for this account");
        }
    }

    public void validateEntitlementForAddVolumes(Stack stack) {
        if (CloudPlatform.valueOf(stack.getCloudPlatform()) == AZURE
                && !entitlementService.azureAddDiskEnabled(Crn.safeFromString(stack.getResourceCrn()).getAccountId())) {
            throw new BadRequestException("Adding Disk for Azure is not enabled for this account");
        }
    }

    public ValidationResult validateAddVolumesRequest(Stack stack, AddVolumesValidateEvent addVolumesRequest) {
        ValidationResult.ValidationResultBuilder validationBuilder = ValidationResult.builder();

        Optional<InstanceGroup> instanceGroupOptional = stack.getInstanceGroups()
                .stream()
                .filter(e -> e.getGroupName().equalsIgnoreCase(addVolumesRequest.getInstanceGroup()))
                .findFirst();
        if (instanceGroupOptional.isPresent()) {
            InstanceGroup instanceGroup = instanceGroupOptional.get();
            VolumeTemplate volumeTemplate = new VolumeTemplate();
            volumeTemplate.setVolumeCount(addVolumesRequest.getNumberOfDisks().intValue());
            volumeTemplate.setVolumeSize(addVolumesRequest.getSize().intValue());
            volumeTemplate.setVolumeType(addVolumesRequest.getType());
            instanceGroup.getTemplate().setVolumeTemplates(Set.of(volumeTemplate));
            templateValidatorAndUpdater.validateGroupForVerticalScale(
                    credentialService.getByEnvironmentCrn(stack.getEnvironmentCrn()),
                    instanceGroup,
                    stack,
                    CdpResourceType.DATAHUB,
                    validationBuilder
            );
        }
        return validationBuilder.build();
    }

    public ValidationResult validateAddVolumesRequest(Stack stack, List<Volume> volumesToBeUpdated, String group, String diskType, String volumeType,
            int size) {
        ValidationResult.ValidationResultBuilder validationBuilder = ValidationResult.builder();

        Optional<InstanceGroup> instanceGroupOptional = stack.getInstanceGroups()
                .stream()
                .filter(e -> e.getGroupName().equalsIgnoreCase(group))
                .findFirst();

        CloudConnector cloudConnector = cloudPlatformConnectors.get(platform(
                        stack.getCloudPlatform()),
                Variant.variant(stack.getPlatformVariant()));
        PlatformParameters parameters = cloudConnector.parameters();
        DiskTypes diskTypes = parameters.diskTypes();

        if (!volumesToBeUpdated.isEmpty() && instanceGroupOptional.isPresent()) {
            InstanceGroup instanceGroup = instanceGroupOptional.get();
            boolean databaseDisk = diskType != null && diskType.equalsIgnoreCase(DiskType.DATABASE_DISK.name());

            for (VolumeTemplate template : instanceGroup.getTemplate().getVolumeTemplates()) {
                VolumeParameterType volumeParameterType = diskTypes.diskMapping().get(template.getVolumeType());
                if (databaseDisk && template.getUsageType() == VolumeUsageType.DATABASE) {
                    template.setVolumeSize(size);
                } else if (!databaseDisk) {
                    if (!EPHEMERAL.equals(volumeParameterType)) {
                        if (StringUtils.isNotBlank(volumeType)) {
                            template.setVolumeType(volumeType);
                        }
                        template.setVolumeSize(size);
                    }
                }
            }

            templateValidatorAndUpdater.validateGroupForVerticalScale(
                    credentialService.getByEnvironmentCrn(stack.getEnvironmentCrn()),
                    instanceGroup,
                    stack,
                    CdpResourceType.DATAHUB,
                    validationBuilder
            );
        }
        return validationBuilder.build();
    }

    private record InstanceTypeCompatibilityContext(List<String> currentInstanceTypes, List<Optional<VmType>> currentInstances, String zone,
            CloudVmTypes allVmTypes, Set<String> instanceGroupAvailabilityZones, Map<String, Object> additionalProperties) {
    }
}
