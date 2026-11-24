package com.sequenceiq.notification.scheduled.register.dto.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class MaintenanceTaskStatusDtoTest {

    @ParameterizedTest
    @CsvSource({
            "SCHEDULED, SCHEDULED, #5555F9",
            "IN_PROGRESS, IN PROGRESS, #5555F9",
            "COMPLETED, COMPLETED, #120046",
            "SKIPPED, SKIPPED, #5F6D7E",
            "NOT_RUN, NOT RUN, #5F6D7E",
            "FAILED, FAILED, #B00020"
    })
    void statusLabelAndColorComeFromDisplayStatus(MaintenanceTaskDisplayStatus status, String expectedLabel, String expectedColor) {
        MaintenanceTaskStatusDto dto = MaintenanceTaskStatusDto.builder()
                .taskName("Secret rotation")
                .status(status)
                .detail("detail")
                .build();

        assertThat(dto.getStatus()).isEqualTo(expectedLabel);
        assertThat(dto.getStatusColor()).isEqualTo(expectedColor);
        assertThat(dto.getDetail()).isEqualTo("detail");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void blankDetailDefaultsToDash(String detail) {
        MaintenanceTaskStatusDto dto = MaintenanceTaskStatusDto.builder()
                .taskName("Secret rotation")
                .status(MaintenanceTaskDisplayStatus.COMPLETED)
                .detail(detail)
                .build();

        assertThat(dto.getDetail()).isEqualTo(MaintenanceTaskStatusDto.NO_DETAIL);
    }

    @Test
    void missingStatusIsRejected() {
        MaintenanceTaskStatusDto.Builder builder = MaintenanceTaskStatusDto.builder().taskName("Secret rotation");

        assertThrows(NullPointerException.class, builder::build);
    }

    @Test
    void equalTasksAreEqual() {
        MaintenanceTaskStatusDto first = MaintenanceTaskStatusDto.builder()
                .taskName("Secret rotation").status(MaintenanceTaskDisplayStatus.FAILED).detail("boom").build();
        MaintenanceTaskStatusDto second = MaintenanceTaskStatusDto.builder()
                .taskName("Secret rotation").status(MaintenanceTaskDisplayStatus.FAILED).detail("boom").build();

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
    }
}
