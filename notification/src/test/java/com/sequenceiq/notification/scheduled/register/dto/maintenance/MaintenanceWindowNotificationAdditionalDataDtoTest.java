package com.sequenceiq.notification.scheduled.register.dto.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class MaintenanceWindowNotificationAdditionalDataDtoTest {

    @Test
    void builderMapsKindLowercaseAndOutcomeColor() {
        MaintenanceWindowNotificationAdditionalDataDto dto = baseBuilder()
                .outcome("Completed with 1 failure", MaintenanceTaskDisplayStatus.FAILED)
                .build();

        assertThat(dto.getKind()).isEqualTo("digest");
        assertThat(dto.getOutcomeSummary()).isEqualTo("Completed with 1 failure");
        assertThat(dto.getOutcomeColor()).isEqualTo("#B00020");
        assertThat(dto.getName()).isEqualTo("my-dh-cluster");
        assertThat(dto.getCrn()).isEqualTo("crn");
    }

    @Test
    void tasksAreCopiedDefensively() {
        List<MaintenanceTaskStatusDto> tasks = new ArrayList<>();
        tasks.add(task());
        MaintenanceWindowNotificationAdditionalDataDto dto = baseBuilder().tasks(tasks).build();

        tasks.add(task());

        assertThat(dto.getTasks()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "kind", "mainTitle", "headline", "resourceType", "windowString"})
    void missingRequiredFieldIsRejected(String field) {
        MaintenanceWindowNotificationAdditionalDataDto.Builder builder = baseBuilder();
        switch (field) {
            case "name" -> builder.name(null);
            case "kind" -> builder.kind(null);
            case "mainTitle" -> builder.mainTitle(null);
            case "headline" -> builder.headline(null);
            case "resourceType" -> builder.resourceType(null);
            case "windowString" -> builder.windowString(null);
            default -> throw new IllegalArgumentException(field);
        }

        NullPointerException exception = assertThrows(NullPointerException.class, builder::build);

        assertThat(exception).hasMessage(field + " must not be null");
    }

    @Test
    void toStringSeparatesBaseFields() {
        String text = baseBuilder().build().toString();

        assertThat(text).contains("controlPlaneUrl='url', BasedNotificationRegisterDto{name='my-dh-cluster'");
    }

    @Test
    void equalDtosAreEqual() {
        MaintenanceWindowNotificationAdditionalDataDto first = baseBuilder().addTask(task()).build();
        MaintenanceWindowNotificationAdditionalDataDto second = baseBuilder().addTask(task()).build();

        assertThat(first).isEqualTo(second).hasSameHashCodeAs(second);
        assertThat(first).isNotEqualTo(baseBuilder().kind(MaintenanceNotificationKind.UPCOMING).build());
    }

    private MaintenanceWindowNotificationAdditionalDataDto.Builder baseBuilder() {
        return MaintenanceWindowNotificationAdditionalDataDto.builder()
                .name("my-dh-cluster")
                .crn("crn")
                .kind(MaintenanceNotificationKind.DIGEST)
                .mainTitle("Maintenance Completed")
                .headline("Scheduled maintenance completed")
                .resourceType("Data Hub")
                .environmentName("my-env")
                .windowString("window")
                .recurrence("Every Sunday 02:00 UTC")
                .nextWindowString("next")
                .controlPlaneUrl("url");
    }

    private MaintenanceTaskStatusDto task() {
        return MaintenanceTaskStatusDto.builder().taskName("Secret rotation").status(MaintenanceTaskDisplayStatus.COMPLETED).build();
    }
}
