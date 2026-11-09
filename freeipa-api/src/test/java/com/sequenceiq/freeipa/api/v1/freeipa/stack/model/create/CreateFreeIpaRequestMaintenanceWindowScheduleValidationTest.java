package com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.Test;

class CreateFreeIpaRequestMaintenanceWindowScheduleValidationTest {

    private final Validator validator;

    CreateFreeIpaRequestMaintenanceWindowScheduleValidationTest() {
        ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @Test
    void acceptsCreateWithoutMaintenanceWindowSchedule() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        request.setMaintenanceWindowSchedule(null);

        assertTrue(validator.validate(request).stream()
                .noneMatch(v -> v.getPropertyPath().toString().startsWith("maintenanceWindowSchedule")));
    }

    @Test
    void acceptsValidNestedScheduleOnCreate() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        request.setMaintenanceWindowSchedule(weeklySchedule());

        assertTrue(validator.validate(request).stream()
                .noneMatch(v -> v.getPropertyPath().toString().startsWith("maintenanceWindowSchedule")));
    }

    @Test
    void rejectsInvalidNestedScheduleOnCreate() {
        CreateFreeIpaRequest request = new CreateFreeIpaRequest();
        FreeIpaMaintenanceWindowScheduleRequest schedule = weeklySchedule();
        schedule.setRecurrenceKind(null);
        request.setMaintenanceWindowSchedule(schedule);

        Set<ConstraintViolation<CreateFreeIpaRequest>> violations = validator.validate(request);

        assertTrue(violations.stream().anyMatch(v -> "maintenanceWindowSchedule.recurrenceKind".equals(v.getPropertyPath().toString())));
    }

    private static FreeIpaMaintenanceWindowScheduleRequest weeklySchedule() {
        FreeIpaMaintenanceWindowScheduleRequest request = new FreeIpaMaintenanceWindowScheduleRequest();
        request.setRecurrenceKind("WEEKLY");
        request.setDurationMinutes(60);
        request.setStartLocalTime("09:00");
        request.setDayOfWeek("MONDAY");
        return request;
    }
}
