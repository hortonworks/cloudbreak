package com.sequenceiq.cloudbreak.rotation.maintenance;

import static com.sequenceiq.cloudbreak.rotation.config.PeriodicRotationProperties.MAINTENANCE_WINDOW_RUN_ID;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRotationOutcomeNotifierTest {

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:my-dh";

    private static final Map<String, String> MAINTENANCE_RUN_PROPERTIES =
            MaintenanceWindowSecretRotationSupport.maintenanceWindowAdditionalProperties(11L, 22L, 2);

    private static final MaintenanceWindowRunReference RUN = new MaintenanceWindowRunReference("acc-1", 11L, 22L, 2);

    @Mock
    private MaintenanceWindowRotationOutcomeListener listener;

    @Test
    void rotationCompletedNotifiesListenerForMaintenanceWindowRun() {
        notifier().rotationCompleted(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES);

        verify(listener).onRotationCompleted(RUN);
    }

    @Test
    void rotationFailedNotifiesListenerWithReason() {
        notifier().rotationFailed(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES, "boom");

        verify(listener).onRotationFailed(RUN, "boom");
    }

    @Test
    void rotationNotTriggeredByMaintenanceWindowIsNotReported() {
        notifier().rotationCompleted(RESOURCE_CRN, Map.of());
        notifier().rotationFailed(RESOURCE_CRN, null, "boom");

        verifyNoInteractions(listener);
    }

    @Test
    void malformedMaintenanceWindowRunIsNotReportedAndDoesNotThrow() {
        assertThatCode(() -> notifier().rotationCompleted(RESOURCE_CRN, Map.of(MAINTENANCE_WINDOW_RUN_ID, "22"))).doesNotThrowAnyException();

        verifyNoInteractions(listener);
    }

    @Test
    void invalidResourceCrnIsNotReportedAndDoesNotThrow() {
        assertThatCode(() -> notifier().rotationCompleted("not-a-crn", MAINTENANCE_RUN_PROPERTIES)).doesNotThrowAnyException();

        verifyNoInteractions(listener);
    }

    @Test
    void listenerFailureDoesNotPropagate() {
        doThrow(new IllegalStateException("maintenance service down")).when(listener).onRotationFailed(any(), any());

        assertThatCode(() -> notifier().rotationFailed(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES, "boom")).doesNotThrowAnyException();
    }

    @Test
    void missingListenerIsNoOp() {
        MaintenanceWindowRotationOutcomeNotifier underTest = new MaintenanceWindowRotationOutcomeNotifier(Optional.empty());

        assertThatCode(() -> underTest.rotationCompleted(RESOURCE_CRN, MAINTENANCE_RUN_PROPERTIES)).doesNotThrowAnyException();
    }

    private MaintenanceWindowRotationOutcomeNotifier notifier() {
        return new MaintenanceWindowRotationOutcomeNotifier(Optional.of(listener));
    }
}
