package com.sequenceiq.cloudbreak.rotation.maintenance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.auth.crn.CrnParseException;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;

class MaintenanceWindowSecretRotationSupportTest {

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:my-dh";

    @Test
    void resolveSecretNameUsesWorkItemIdWhenPayloadAbsent() {
        assertThat(MaintenanceWindowSecretRotationSupport.resolveSecretName("SALT_PASSWORD", null))
                .isEqualTo("SALT_PASSWORD");
    }

    @Test
    void resolveSecretNameRejectsConflictingPayload() {
        assertThatThrownBy(() -> MaintenanceWindowSecretRotationSupport.resolveSecretName(
                "SALT_PASSWORD", Map.of(MaintenanceWindowSecretRotationSupport.PAYLOAD_SECRET_NAMES, List.of("OTHER"))))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("must contain only");
    }

    @Test
    void maintenanceWindowAdditionalPropertiesSetsPeriodicRotationFlags() {
        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(10L, 20L, 2))
                .containsOnly(
                        entry("ignore-prevalidate-errors", "true"),
                        entry("maintenance-window-task-id", "10"),
                        entry("maintenance-window-run-id", "20"),
                        entry("maintenance-window-run-attempt", "2"));
    }

    @Test
    void maintenanceWindowAdditionalPropertiesOmitsMissingAttempt() {
        Map<String, String> properties = MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(10L, 20L, null);

        assertThat(properties).doesNotContainKey("maintenance-window-run-attempt");
        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN, properties))
                .contains(new MaintenanceWindowRunReference("acc-1", 10L, 20L, null));
    }

    @Test
    void maintenanceWindowRunRejectsInvalidAttempt() {
        Map<String, String> properties = Map.of(
                "maintenance-window-task-id", "10",
                "maintenance-window-run-id", "20",
                "maintenance-window-run-attempt", "x");

        assertThatThrownBy(() -> MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN, properties))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maintenance-window-run-attempt");
    }

    @Test
    void maintenanceWindowRunReadsIdsWrittenForTheRun() {
        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN,
                MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(10L, 20L, 2)))
                .contains(new MaintenanceWindowRunReference("acc-1", 10L, 20L, 2));
    }

    @Test
    void maintenanceWindowRunTakesTheAccountFromTheResourceCrnNotFromTheProperties() {
        Map<String, String> forged = Map.of(
                "maintenance-window-account-id", "other-account",
                "maintenance-window-task-id", "10",
                "maintenance-window-run-id", "20");

        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN, forged))
                .contains(new MaintenanceWindowRunReference("acc-1", 10L, 20L, null));
    }

    @Test
    void maintenanceWindowRunTakesTheAccountFromAnEnvironmentCrnForFreeIpa() {
        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(
                "crn:cdp:environments:us-west-1:acc-2:environment:env-1",
                MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(10L, 20L, 1)))
                .contains(new MaintenanceWindowRunReference("acc-2", 10L, 20L, 1));
    }

    @Test
    void maintenanceWindowRunIsEmptyWhenNotTriggeredByMaintenanceWindow() {
        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN, null)).isEmpty();
        assertThat(MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN, Map.of("other", "value"))).isEmpty();
    }

    @Test
    void maintenanceWindowRunRejectsInvalidResourceCrn() {
        assertThatThrownBy(() -> MaintenanceWindowSecretRotationSupport.maintenanceWindowRun("not-a-crn",
                MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(10L, 20L, 1)))
                .isInstanceOf(CrnParseException.class);
    }

    @Test
    void maintenanceWindowRunRejectsNonNumericId() {
        assertThatThrownBy(() -> MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(DATAHUB_CRN, Map.of(
                "maintenance-window-task-id", "x", "maintenance-window-run-id", "20")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maintenance-window-task-id");
    }

    @Test
    void withoutMaintenanceWindowPropertiesRemovesOnlyTheMaintenanceWindowKeys() {
        Map<String, String> request = new HashMap<>();
        request.put("maintenance-window-account-id", "other-account");
        request.put("maintenance-window-task-id", "10");
        request.put("maintenance-window-run-id", "20");
        request.put("maintenance-window-run-attempt", "1");
        request.put("ignore-prevalidate-errors", "true");
        request.put("CLUSTER_NAME", "cluster");
        request.put("nullValue", null);

        assertThat(MaintenanceWindowSecretRotationSupport.withoutMaintenanceWindowProperties(request))
                .containsOnly(entry("ignore-prevalidate-errors", "true"), entry("CLUSTER_NAME", "cluster"), entry("nullValue", null));
        assertThat(request).hasSize(7);
    }

    @Test
    void withoutMaintenanceWindowPropertiesKeepsNullAndEmpty() {
        assertThat(MaintenanceWindowSecretRotationSupport.withoutMaintenanceWindowProperties(null)).isNull();
        assertThat(MaintenanceWindowSecretRotationSupport.withoutMaintenanceWindowProperties(Map.of())).isEmpty();
    }

    @Test
    void failureReasonAppendsCauseMessageOrTypeWhenPresent() {
        assertThat(MaintenanceWindowSecretRotationSupport.failureReason("Rotation failed", null)).isEqualTo("Rotation failed");
        assertThat(MaintenanceWindowSecretRotationSupport.failureReason("Rotation failed", new IllegalStateException("boom")))
                .isEqualTo("Rotation failed: boom");
        assertThat(MaintenanceWindowSecretRotationSupport.failureReason("Rotation failed", new IllegalStateException()))
                .isEqualTo("Rotation failed: IllegalStateException");
    }
}
