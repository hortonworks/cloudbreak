package com.sequenceiq.sdx.api.model;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.Test;

public class SdxClusterRequestMaintenanceWindowScheduleValidationTest {

    private final Validator validator;

    SdxClusterRequestMaintenanceWindowScheduleValidationTest() {
        ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @Test
    void acceptsCreateWithoutMaintenanceWindowSchedule() {
        SdxClusterRequest request = minimalRequest();
        request.setMaintenanceWindowSchedule(null);

        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void acceptsValidNestedScheduleOnCreate() {
        SdxClusterRequest request = minimalRequest();
        request.setMaintenanceWindowSchedule(weeklySchedule());

        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void rejectsInvalidNestedScheduleOnCreate() {
        SdxClusterRequest request = minimalRequest();
        SdxMaintenanceWindowScheduleRequest schedule = weeklySchedule();
        schedule.setRecurrenceKind(null);
        request.setMaintenanceWindowSchedule(schedule);

        Set<ConstraintViolation<SdxClusterRequest>> violations = validator.validate(request);

        assertTrue(violations.stream().anyMatch(v -> "maintenanceWindowSchedule.recurrenceKind".equals(v.getPropertyPath().toString())));
    }

    private static SdxClusterRequest minimalRequest() {
        SdxClusterRequest request = new SdxClusterRequest();
        request.setEnvironment("env");
        request.setClusterShape(SdxClusterShape.LIGHT_DUTY);
        return request;
    }

    private static SdxMaintenanceWindowScheduleRequest weeklySchedule() {
        SdxMaintenanceWindowScheduleRequest request = new SdxMaintenanceWindowScheduleRequest();
        request.setRecurrenceKind("WEEKLY");
        request.setDurationMinutes(60);
        request.setStartLocalTime("09:00");
        request.setDayOfWeek("MONDAY");
        return request;
    }
}
