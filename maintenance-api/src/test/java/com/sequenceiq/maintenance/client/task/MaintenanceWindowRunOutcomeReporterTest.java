package com.sequenceiq.maintenance.client.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.function.Supplier;

import jakarta.ws.rs.ProcessingException;
import jakarta.ws.rs.WebApplicationException;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowTaskEndpoint;
import com.sequenceiq.maintenance.api.v1.task.model.request.ReportMaintenanceWindowRunOutcomeRequest;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunOutcomeReporterTest {

    private static final String ACCOUNT_ID = "acc-12345";

    private static final Long TASK_ID = 11L;

    private static final Long RUN_ID = 22L;

    private static final Integer ATTEMPT = 2;

    @Mock
    private MaintenanceWindowTaskEndpoint maintenanceWindowTaskEndpoint;

    private MockedStatic<ThreadBasedUserCrnProvider> userCrnProvider;

    private MaintenanceWindowRunOutcomeReporter underTest;

    @BeforeEach
    void setUp() {
        userCrnProvider = mockStatic(ThreadBasedUserCrnProvider.class);
        userCrnProvider.when(() -> ThreadBasedUserCrnProvider.doAsInternalActor(any(Supplier.class), eq(ACCOUNT_ID)))
                .thenAnswer(invocation -> invocation.getArgument(0, Supplier.class).get());
        underTest = new MaintenanceWindowRunOutcomeReporter(maintenanceWindowTaskEndpoint);
    }

    @AfterEach
    void tearDown() {
        userCrnProvider.close();
    }

    @Test
    void reportCompletedSendsCompletedStatusWithoutErrorDetail() {
        underTest.reportCompleted(ACCOUNT_ID, TASK_ID, RUN_ID, ATTEMPT);

        ReportMaintenanceWindowRunOutcomeRequest request = captureRequest();
        assertThat(request.getStatus()).isEqualTo("COMPLETED");
        assertThat(request.getErrorDetail()).isNull();
    }

    @Test
    void reportFailedSendsFailedStatusWithErrorDetail() {
        underTest.reportFailed(ACCOUNT_ID, TASK_ID, RUN_ID, ATTEMPT, "rotation failed");

        ReportMaintenanceWindowRunOutcomeRequest request = captureRequest();
        assertThat(request.getStatus()).isEqualTo("FAILED");
        assertThat(request.getErrorDetail()).isEqualTo("rotation failed");
    }

    @Test
    void reportFailedTruncatesErrorDetailToApiLimit() {
        underTest.reportFailed(ACCOUNT_ID, TASK_ID, RUN_ID, ATTEMPT, "x".repeat(MaintenanceWindowRunOutcomeReporter.MAX_ERROR_DETAIL_LENGTH + 10));

        assertThat(captureRequest().getErrorDetail()).hasSize(MaintenanceWindowRunOutcomeReporter.MAX_ERROR_DETAIL_LENGTH);
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 409, 500})
    void reportSwallowsHttpFailures(int httpStatus) {
        when(maintenanceWindowTaskEndpoint.reportRunOutcome(eq(ACCOUNT_ID), eq(TASK_ID), eq(RUN_ID), any()))
                .thenThrow(new WebApplicationException(httpStatus));

        assertThatCode(() -> underTest.reportCompleted(ACCOUNT_ID, TASK_ID, RUN_ID, ATTEMPT)).doesNotThrowAnyException();
    }

    @Test
    void reportSwallowsTransportFailures() {
        when(maintenanceWindowTaskEndpoint.reportRunOutcome(eq(ACCOUNT_ID), eq(TASK_ID), eq(RUN_ID), any()))
                .thenThrow(new ProcessingException("connection reset"));

        assertThatCode(() -> underTest.reportFailed(ACCOUNT_ID, TASK_ID, RUN_ID, ATTEMPT, "boom")).doesNotThrowAnyException();
    }

    private ReportMaintenanceWindowRunOutcomeRequest captureRequest() {
        ArgumentCaptor<ReportMaintenanceWindowRunOutcomeRequest> captor = ArgumentCaptor.forClass(ReportMaintenanceWindowRunOutcomeRequest.class);
        verify(maintenanceWindowTaskEndpoint).reportRunOutcome(eq(ACCOUNT_ID), eq(TASK_ID), eq(RUN_ID), captor.capture());
        assertThat(captor.getValue().getAttempt()).isEqualTo(ATTEMPT);
        return captor.getValue();
    }
}
