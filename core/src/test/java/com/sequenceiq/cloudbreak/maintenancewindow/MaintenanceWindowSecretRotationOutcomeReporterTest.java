package com.sequenceiq.cloudbreak.maintenancewindow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;

import java.util.function.Supplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRunReference;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowTaskEndpoint;
import com.sequenceiq.maintenance.api.v1.task.model.request.ReportMaintenanceWindowRunOutcomeRequest;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowSecretRotationOutcomeReporterTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final MaintenanceWindowRunReference RUN = new MaintenanceWindowRunReference(ACCOUNT_ID, 11L, 22L, 2);

    @Mock
    private MaintenanceWindowTaskEndpoint maintenanceWindowTaskEndpoint;

    private MockedStatic<ThreadBasedUserCrnProvider> userCrnProvider;

    private MaintenanceWindowSecretRotationOutcomeReporter underTest;

    @BeforeEach
    void setUp() {
        userCrnProvider = mockStatic(ThreadBasedUserCrnProvider.class);
        userCrnProvider.when(() -> ThreadBasedUserCrnProvider.doAsInternalActor(any(Supplier.class), eq(ACCOUNT_ID)))
                .thenAnswer(invocation -> invocation.getArgument(0, Supplier.class).get());
        underTest = new MaintenanceWindowSecretRotationOutcomeReporter(maintenanceWindowTaskEndpoint);
    }

    @AfterEach
    void tearDown() {
        userCrnProvider.close();
    }

    @Test
    void onRotationCompletedReportsCompletedRun() {
        underTest.onRotationCompleted(RUN);

        assertThat(capturedRequest().getStatus()).isEqualTo("COMPLETED");
    }

    @Test
    void onRotationFailedReportsFailedRunWithReason() {
        underTest.onRotationFailed(RUN, "rolled back");

        ReportMaintenanceWindowRunOutcomeRequest request = capturedRequest();
        assertThat(request.getStatus()).isEqualTo("FAILED");
        assertThat(request.getErrorDetail()).isEqualTo("rolled back");
    }

    private ReportMaintenanceWindowRunOutcomeRequest capturedRequest() {
        ArgumentCaptor<ReportMaintenanceWindowRunOutcomeRequest> captor = ArgumentCaptor.forClass(ReportMaintenanceWindowRunOutcomeRequest.class);
        verify(maintenanceWindowTaskEndpoint).reportRunOutcome(eq(ACCOUNT_ID), eq(11L), eq(22L), captor.capture());
        assertThat(captor.getValue().getAttempt()).isEqualTo(2);
        return captor.getValue();
    }
}
