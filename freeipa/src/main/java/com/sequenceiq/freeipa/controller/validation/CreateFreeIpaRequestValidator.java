package com.sequenceiq.freeipa.controller.validation;

import java.util.Optional;

import jakarta.inject.Inject;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.validation.ValidationResult;
import com.sequenceiq.cloudbreak.validation.ValidationResult.ValidationResultBuilder;
import com.sequenceiq.cloudbreak.validation.Validator;
import com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create.CreateFreeIpaRequest;
import com.sequenceiq.freeipa.maintenancewindow.FreeIpaMaintenanceWindowScheduleService;
import com.sequenceiq.freeipa.service.image.SupportedOsService;
import com.sequenceiq.freeipa.service.stack.StackService;
import com.sequenceiq.freeipa.util.CrnService;
import com.sequenceiq.maintenance.api.v1.schedule.validation.MaintenanceWindowValidationMessages;

@Component
public class CreateFreeIpaRequestValidator implements Validator<CreateFreeIpaRequest> {

    @Inject
    private StackService stackService;

    @Inject
    private CrnService crnService;

    @Inject
    private SupportedOsService supportedOsService;

    @Value("${freeipa.max.instances}")
    private int maxInstances;

    @Value("${freeipa.max.instance.groups}")
    private int maxInstanceGroups;

    @Inject
    private Optional<FreeIpaMaintenanceWindowScheduleService> maintenanceScheduleService;

    @Inject
    private EntitlementService entitlementService;

    @Override
    public ValidationResult validate(CreateFreeIpaRequest subject) {
        String accountId = crnService.getCurrentAccountId();
        ValidationResultBuilder validationBuilder = ValidationResult.builder();
        if (CollectionUtils.isEmpty(subject.getInstanceGroups())) {
            validationBuilder.error("FreeIPA request must contain at least one instance group.");
        } else {
            validateInstanceGroups(subject, validationBuilder);
        }

        if (!stackService.findAllByEnvironmentCrnAndAccountId(subject.getEnvironmentCrn(), accountId).isEmpty()) {
            validationBuilder.error("FreeIPA already exists in environment");
        }

        if (subject.getImage() != null && !supportedOsService.isSupported(subject.getImage().getOs())) {
            validationBuilder.error(String.format("Requested FreeIPA os '%s' is not supported", subject.getImage().getOs()));
        }

        if (subject.getMaintenanceWindowSchedule() != null) {
            if (maintenanceScheduleService.isEmpty()) {
                validationBuilder.error(MaintenanceWindowValidationMessages.NOT_CONFIGURED_VALIDATION_ERROR);
            } else if (!entitlementService.isMaintenanceWindowEnabled(accountId)) {
                validationBuilder.error(MaintenanceWindowValidationMessages.NOT_ENTITLED_VALIDATION_ERROR);
            }
        }

        return validationBuilder.build();
    }

    private void validateInstanceGroups(CreateFreeIpaRequest subject, ValidationResultBuilder validationBuilder) {
        int nodesPerInstanceGroup = subject.getInstanceGroups().get(0).getNodeCount();
        if (subject.getInstanceGroups().stream().anyMatch(ig -> ig.getNodeCount() != nodesPerInstanceGroup || ig.getNodeCount() < 1)) {
            validationBuilder.error("All instance groups in the FreeIPA request must contain the same number of nodes per instance group " +
                    "and there must be at least 1 instance per instance group.");
        }
        if (nodesPerInstanceGroup * subject.getInstanceGroups().size() > maxInstances) {
            validationBuilder.error(String.format("FreeIPA request must contain at most %d instances.", maxInstances));
        }
        if (subject.getInstanceGroups().size() > maxInstanceGroups) {
            validationBuilder.error(String.format("FreeIPA request must contain at most %d instance groups.", maxInstanceGroups));
        }
    }
}
