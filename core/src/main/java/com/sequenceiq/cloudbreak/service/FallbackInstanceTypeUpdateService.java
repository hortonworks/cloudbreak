package com.sequenceiq.cloudbreak.service;

import static com.sequenceiq.cloudbreak.event.ResourceEvent.STACK_FALLBACK_INSTANCE_TYPES_UPDATED;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import jakarta.inject.Inject;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.api.endpoint.v4.common.StackType;
import com.sequenceiq.cloudbreak.api.endpoint.v4.stacks.request.UpdateFallbackInstanceTypesV4Request;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.crn.Crn;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.cloudbreak.domain.Template;
import com.sequenceiq.cloudbreak.domain.stack.Stack;
import com.sequenceiq.cloudbreak.domain.stack.instance.InstanceGroup;
import com.sequenceiq.cloudbreak.logger.MDCBuilder;
import com.sequenceiq.cloudbreak.service.template.TemplateService;
import com.sequenceiq.cloudbreak.structuredevent.event.CloudbreakEventService;
import com.sequenceiq.flow.core.FlowLogService;

@Service
public class FallbackInstanceTypeUpdateService {

    private static final Logger LOGGER = LoggerFactory.getLogger(FallbackInstanceTypeUpdateService.class);

    private static final String UNKNOWN_EVENT_TYPE = "UNKNOWN";

    @Inject
    private VerticalScalingValidatorService verticalScalingValidatorService;

    @Inject
    private EntitlementService entitlementService;

    @Inject
    private FlowLogService flowLogService;

    @Inject
    private TemplateService templateService;

    @Inject
    private CloudbreakEventService cloudbreakEventService;

    public void updateFallbackInstanceTypes(Stack stack, UpdateFallbackInstanceTypesV4Request request) {
        MDCBuilder.buildMdcContext(stack);
        InstanceGroup instanceGroup = verticalScalingValidatorService.getInstanceGroup(stack, request.getGroup());
        if (flowLogService.isOtherFlowRunning(stack.getId())) {
            throw new BadRequestException(String.format("Operation is running for stack '%s'. Please try again later.", stack.getName()));
        }
        Template template = templateService.get(instanceGroup.getTemplate().getId());
        List<String> requestedFallbackInstanceTypes = normalize(request.getFallbackInstanceTypes(), template.getInstanceType());
        List<String> fallbackInstanceTypes = requestedFallbackInstanceTypes.isEmpty()
                ? requestedFallbackInstanceTypes
                : validate(stack, instanceGroup, requestedFallbackInstanceTypes);
        List<String> previousFallbackInstanceTypes = template.getFallbackInstanceTypesAsList();
        if (fallbackInstanceTypes.equals(previousFallbackInstanceTypes)) {
            LOGGER.info("The fallback instance types {} of group {} do not change, skipping the update", fallbackInstanceTypes,
                    instanceGroup.getGroupName());
            return;
        }
        LOGGER.info("Replacing the fallback instance types {} of group {} with {}", previousFallbackInstanceTypes, instanceGroup.getGroupName(),
                fallbackInstanceTypes);
        template.setFallbackInstanceTypes(new Json(fallbackInstanceTypes));
        templateService.savePure(template);
        String eventType = Optional.ofNullable(stack.getStatus()).map(Enum::name).orElse(UNKNOWN_EVENT_TYPE);
        cloudbreakEventService.fireCloudbreakInstanceGroupEvent(stack.getId(), eventType, instanceGroup.getGroupName(),
                STACK_FALLBACK_INSTANCE_TYPES_UPDATED, List.of(instanceGroup.getGroupName(), String.join(", ", previousFallbackInstanceTypes),
                        String.join(", ", fallbackInstanceTypes)));
    }

    private List<String> normalize(List<String> requestedFallbackInstanceTypes, String instanceType) {
        if (requestedFallbackInstanceTypes == null) {
            return List.of();
        }
        if (requestedFallbackInstanceTypes.stream().anyMatch(StringUtils::isBlank)) {
            throw new BadRequestException("The fallback instance types must not contain empty values.");
        }
        Set<String> seenFallbackInstanceTypes = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        return requestedFallbackInstanceTypes.stream()
                .map(String::trim)
                .filter(fallback -> !fallback.equalsIgnoreCase(instanceType))
                .filter(seenFallbackInstanceTypes::add)
                .toList();
    }

    private List<String> validate(Stack stack, InstanceGroup instanceGroup, List<String> fallbackInstanceTypes) {
        String accountId = Crn.safeFromString(stack.getResourceCrn()).getAccountId();
        if (!entitlementService.isFallbackInstanceTypeEnabled(accountId)) {
            throw new BadRequestException("Fallback instance types are not enabled for this account.");
        }
        List<String> validatedFallbackInstanceTypes = verticalScalingValidatorService.validateFallbackInstanceTypes(stack, instanceGroup,
                fallbackInstanceTypes);
        if (Objects.equals(StackType.WORKLOAD, stack.getType())) {
            validateEnabledForDataHub(stack, accountId, validatedFallbackInstanceTypes);
        }
        return validatedFallbackInstanceTypes;
    }

    private void validateEnabledForDataHub(Stack stack, String accountId, List<String> fallbackInstanceTypes) {
        Set<String> distroxEnabledInstanceTypes = verticalScalingValidatorService.getDistroxEnabledInstanceTypes(stack.getArchitecture(),
                stack.getPlatformVariant(), stack.getCloudPlatform());
        List<String> notEnabledFallbacks = fallbackInstanceTypes.stream()
                .filter(fallback -> !distroxEnabledInstanceTypes.contains(fallback))
                .toList();
        if (!notEnabledFallbacks.isEmpty() && !entitlementService.enableDistroxInstanceTypesEnabled(accountId)) {
            throw new BadRequestException(String.format("The following fallback instance type(s) are not enabled for Data Hub clusters: %s.",
                    String.join(", ", notEnabledFallbacks)));
        }
    }
}
