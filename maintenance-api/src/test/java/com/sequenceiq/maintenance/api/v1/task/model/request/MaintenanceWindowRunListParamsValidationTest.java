package com.sequenceiq.maintenance.api.v1.task.model.request;

import static com.sequenceiq.maintenance.api.validation.ValidationTestUtil.validator;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;

import org.junit.jupiter.api.Test;

class MaintenanceWindowRunListParamsValidationTest {

    private final Validator validator = validator();

    @Test
    void acceptsEmptyFilters() {
        assertThat(validator.validate(new MaintenanceWindowRunListParams())).isEmpty();
    }

    @Test
    void acceptsFullyPopulatedFilters() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setTaskId(1L);
        params.setScheduleId(2L);
        params.setResourceCrn("crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1");
        params.setStatus("RUNNING");
        params.setWindowStartFrom(1000L);
        params.setWindowStartTo(2000L);

        assertThat(validator.validate(params)).isEmpty();
    }

    @Test
    void acceptsEqualWindowStartBounds() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setWindowStartFrom(1000L);
        params.setWindowStartTo(1000L);

        assertThat(validator.validate(params)).isEmpty();
    }

    @Test
    void acceptsOnlyWindowStartFrom() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setWindowStartFrom(1000L);

        assertThat(validator.validate(params)).isEmpty();
    }

    @Test
    void acceptsOnlyWindowStartTo() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setWindowStartTo(2000L);

        assertThat(validator.validate(params)).isEmpty();
    }

    @Test
    void rejectsWindowStartFromAfterTo() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setWindowStartFrom(2000L);
        params.setWindowStartTo(1000L);

        Set<ConstraintViolation<MaintenanceWindowRunListParams>> violations = validator.validate(params);

        assertThat(violations).anyMatch(v -> "windowStartRangeValid".equals(v.getPropertyPath().toString()));
    }

    @Test
    void rejectsInvalidStatus() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setStatus("ACTIVE");

        Set<ConstraintViolation<MaintenanceWindowRunListParams>> violations = validator.validate(params);

        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().endsWith("status"));
    }

    @Test
    void rejectsZeroTaskId() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setTaskId(0L);

        Set<ConstraintViolation<MaintenanceWindowRunListParams>> violations = validator.validate(params);

        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().endsWith("taskId"));
    }

    @Test
    void rejectsNegativeScheduleId() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setScheduleId(-1L);

        Set<ConstraintViolation<MaintenanceWindowRunListParams>> violations = validator.validate(params);

        assertThat(violations).anyMatch(v -> v.getPropertyPath().toString().endsWith("scheduleId"));
    }
}
