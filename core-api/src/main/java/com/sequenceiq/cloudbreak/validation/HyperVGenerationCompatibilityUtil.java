package com.sequenceiq.cloudbreak.validation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.apache.commons.lang3.StringUtils;

import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.base.InstanceTemplateV4Base;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.StackV4Request;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.instancegroup.InstanceGroupV4Request;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.util.AzureDiskControllerTypeUtil;

public class HyperVGenerationCompatibilityUtil {

    private HyperVGenerationCompatibilityUtil() {
    }

    /**
     * Throws a {@link BadRequestException} listing every instance type of the request (and its fallback instance types, when enabled) that does not
     * support the given Hyper-V generation. An instance type for which the lookup returns empty is not blocked, as its supported generations are unknown.
     *
     * @param supportedGenerationsByInstanceType the comma separated supported Hyper-V generations of an instance type, e.g. "V1,V2"
     */
    public static void validate(StackV4Request stackRequest, String imageGeneration,
            Function<String, Optional<String>> supportedGenerationsByInstanceType, boolean fallbackEnabled) {
        validate(toCandidates(stackRequest), imageGeneration, supportedGenerationsByInstanceType, fallbackEnabled);
    }

    public static void validate(List<InstanceTypeCandidates> candidates, String imageGeneration,
            Function<String, Optional<String>> supportedGenerationsByInstanceType, boolean fallbackEnabled) {
        List<String> offenders = collectOffenders(candidates, fallbackEnabled, (instanceType, label) ->
                supportedGenerationsByInstanceType.apply(instanceType)
                        .filter(supportedGenerations -> !supportedGenerations.contains(imageGeneration))
                        .map(supportedGenerations -> String.format("%s (%s, supports %s)", instanceType, label, supportedGenerations)));
        if (!offenders.isEmpty()) {
            throw new BadRequestException(String.format("The selected image is Hyper-V generation %s, but the following instance types do not support "
                            + "it: %s. Choose a %s compatible instance type or an image of the matching generation.",
                    imageGeneration, String.join(", ", offenders), imageGeneration));
        }
    }

    /**
     * Throws a {@link BadRequestException} listing every instance type of the request (and its fallback instance types, when enabled) that only
     * supports the NVMe disk controller. Call it only when the image cannot boot on NVMe-only instance types, as a VHD based managed image cannot
     * declare NVMe support. An instance type for which the lookup returns empty is not blocked, as its disk controller types are unknown.
     *
     * @param diskControllerTypesByInstanceType the comma separated supported disk controller types of an instance type, e.g. "SCSI,NVMe"
     */
    public static void validateNoNvmeOnlyInstanceType(StackV4Request stackRequest, Function<String, Optional<String>> diskControllerTypesByInstanceType,
            boolean fallbackEnabled) {
        validateNoNvmeOnlyInstanceType(toCandidates(stackRequest), diskControllerTypesByInstanceType, fallbackEnabled);
    }

    public static void validateNoNvmeOnlyInstanceType(List<InstanceTypeCandidates> candidates,
            Function<String, Optional<String>> diskControllerTypesByInstanceType, boolean fallbackEnabled) {
        List<String> offenders = collectOffenders(candidates, fallbackEnabled, (instanceType, label) ->
                diskControllerTypesByInstanceType.apply(instanceType)
                        .filter(AzureDiskControllerTypeUtil::isNvmeOnly)
                        .map(diskControllerTypes -> String.format("%s (%s)", instanceType, label)));
        if (!offenders.isEmpty()) {
            throw new BadRequestException(String.format("The following instance types only support NVMe disk controller: %s. NVMe-only instance types "
                    + "require a Generation 2 Azure Marketplace or Azure Compute Gallery image that includes the azure-vm-utils package. "
                    + "Choose an instance type that supports SCSI disk controller.", String.join(", ", offenders)));
        }
    }

    /**
     * Throws a {@link BadRequestException} for the first instance group whose primary and fallback instance types do not all share the same NVMe-only
     * status, as the device paths stored for the primary instance type would be wrong if the deployment falls back to a type with a different disk
     * controller. Does nothing when fallback is disabled. An instance type for which the lookup returns empty is skipped, as its disk controller types
     * are unknown.
     *
     * @param diskControllerTypesByInstanceType the comma separated supported disk controller types of an instance type, e.g. "SCSI,NVMe"
     */
    public static void validateConsistentDiskControllerTypes(StackV4Request stackRequest,
            Function<String, Optional<String>> diskControllerTypesByInstanceType, boolean fallbackEnabled) {
        validateConsistentDiskControllerTypes(toCandidates(stackRequest), diskControllerTypesByInstanceType, fallbackEnabled);
    }

    public static void validateConsistentDiskControllerTypes(List<InstanceTypeCandidates> candidates,
            Function<String, Optional<String>> diskControllerTypesByInstanceType, boolean fallbackEnabled) {
        if (!fallbackEnabled) {
            return;
        }
        for (InstanceTypeCandidates candidate : candidates) {
            Map<String, Boolean> nvmeOnlyByKnownInstanceType = new LinkedHashMap<>();
            for (String instanceType : collectInstanceTypes(candidate)) {
                diskControllerTypesByInstanceType.apply(instanceType)
                        .ifPresent(diskControllerTypes ->
                                nvmeOnlyByKnownInstanceType.put(instanceType, AzureDiskControllerTypeUtil.isNvmeOnly(diskControllerTypes)));
            }
            if (nvmeOnlyByKnownInstanceType.containsValue(true) && nvmeOnlyByKnownInstanceType.containsValue(false)) {
                throw new BadRequestException(String.format("Instance group %s mixes NVMe-only and SCSI-capable instance types in its fallback list: %s. "
                                + "Primary and fallback instance types must either all be NVMe-only or all support SCSI.",
                        candidate.groupName(), String.join(", ", nvmeOnlyByKnownInstanceType.keySet())));
            }
        }
    }

    private static List<InstanceTypeCandidates> toCandidates(StackV4Request stackRequest) {
        List<InstanceTypeCandidates> candidates = new ArrayList<>();
        for (InstanceGroupV4Request instanceGroup : Optional.ofNullable(stackRequest.getInstanceGroups()).orElse(List.of())) {
            InstanceTemplateV4Base template = instanceGroup.getTemplate();
            if (template == null) {
                continue;
            }
            candidates.add(new InstanceTypeCandidates(instanceGroup.getName(), template.getInstanceType(),
                    Optional.ofNullable(template.getFallbackInstanceTypes()).orElse(List.of())));
        }
        return candidates;
    }

    private static List<String> collectInstanceTypes(InstanceTypeCandidates candidate) {
        String instanceType = candidate.instanceType();
        List<String> instanceTypes = new ArrayList<>();
        if (StringUtils.isNotBlank(instanceType)) {
            instanceTypes.add(instanceType);
        }
        Optional.ofNullable(candidate.fallbackInstanceTypes()).orElse(List.of()).stream()
                .filter(StringUtils::isNotBlank)
                .filter(fallback -> !fallback.equals(instanceType))
                .distinct()
                .forEach(instanceTypes::add);
        return instanceTypes;
    }

    private static List<String> collectOffenders(List<InstanceTypeCandidates> candidates, boolean fallbackEnabled,
            BiFunction<String, String, Optional<String>> offenderDescriber) {
        List<String> offenders = new ArrayList<>();
        for (InstanceTypeCandidates candidate : candidates) {
            String instanceType = candidate.instanceType();
            if (StringUtils.isNotBlank(instanceType)) {
                offenderDescriber.apply(instanceType, candidate.groupName()).ifPresent(offenders::add);
            }
            if (fallbackEnabled) {
                Optional.ofNullable(candidate.fallbackInstanceTypes()).orElse(List.of()).stream()
                        .filter(StringUtils::isNotBlank)
                        .filter(fallback -> !fallback.equals(instanceType))
                        .distinct()
                        .forEach(fallback -> offenderDescriber.apply(fallback, candidate.groupName() + " fallback").ifPresent(offenders::add));
            }
        }
        return offenders;
    }
}
