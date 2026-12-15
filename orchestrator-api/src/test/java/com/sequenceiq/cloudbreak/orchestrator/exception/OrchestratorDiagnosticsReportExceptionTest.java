package com.sequenceiq.cloudbreak.orchestrator.exception;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.Test;

import com.sequenceiq.cloudbreak.orchestrator.model.OrchestratorDiagnosticsResult;

class OrchestratorDiagnosticsReportExceptionTest {

    private static final OrchestratorDiagnosticsResult FAIL =
            new OrchestratorDiagnosticsResult("disk", OrchestratorDiagnosticsResult.STATUS_FAIL, "disk full", List.of("10.0.0.1", "10.0.0.2"));

    private static final OrchestratorDiagnosticsResult WARN =
            new OrchestratorDiagnosticsResult("ntp", OrchestratorDiagnosticsResult.STATUS_WARN, "clock skew", List.of("10.0.0.3"));

    private static final OrchestratorDiagnosticsResult OK =
            new OrchestratorDiagnosticsResult("dns", OrchestratorDiagnosticsResult.STATUS_OK, "fine", List.of());

    private static final OrchestratorDiagnosticsResult SKIPPED =
            new OrchestratorDiagnosticsResult("cm", OrchestratorDiagnosticsResult.STATUS_SKIPPED, "not applicable", List.of());

    @Test
    void reportListsOnlyTheProblems() {
        OrchestratorDiagnosticsReportException underTest = new OrchestratorDiagnosticsReportException(List.of(FAIL, OK, WARN, SKIPPED));

        assertThat(underTest.getMessage()).isEqualTo("Diagnostics found problems:"
                + "\n  disk [fail] disk full nodes=[10.0.0.1, 10.0.0.2]"
                + "\n  ntp [warn] clock skew nodes=[10.0.0.3]");
    }

    @Test
    void reportWithoutProblems() {
        assertThat(new OrchestratorDiagnosticsReportException(List.of(OK, SKIPPED)).getMessage()).isEqualTo("Diagnostics found no problems (2 checks)");
        assertThat(new OrchestratorDiagnosticsReportException(List.of()).getMessage()).isEqualTo("Diagnostics found no problems (0 checks)");
        assertThat(new OrchestratorDiagnosticsReportException(null).getMessage()).isEqualTo("Diagnostics found no problems (0 checks)");
    }

    @Test
    void reportHasNoStackTraceAndIsNotSuppressible() {
        OrchestratorDiagnosticsReportException underTest = new OrchestratorDiagnosticsReportException(List.of(FAIL));
        underTest.addSuppressed(new RuntimeException("ignored"));

        assertThat(underTest.getStackTrace()).isEmpty();
        assertThat(underTest.getSuppressed()).isEmpty();
    }

    @Test
    void stackTraceOfTheFailureContainsTheSuppressedReport() {
        CloudbreakOrchestratorFailedException failure = new CloudbreakOrchestratorFailedException("failed", new RuntimeException("cause"));
        failure.addSuppressed(new OrchestratorDiagnosticsReportException(List.of(FAIL)));

        String stackTrace = ExceptionUtils.getStackTrace(new RuntimeException(failure));

        assertThat(stackTrace).contains("Suppressed: " + OrchestratorDiagnosticsReportException.class.getName() + ": Diagnostics found problems:")
                .contains("\n  disk [fail] disk full nodes=[10.0.0.1, 10.0.0.2]");
    }
}
