package com.sequenceiq.cloudbreak.orchestrator.model;

import java.util.List;

/**
 * Provider-neutral outcome of one orchestrator diagnostics check. The status is kept as a String to stay forward compatible with new statuses.
 */
public record OrchestratorDiagnosticsResult(String id, String status, String message, List<String> nodes) {

    public static final String STATUS_OK = "ok";

    public static final String STATUS_WARN = "warn";

    public static final String STATUS_FAIL = "fail";

    public static final String STATUS_SKIPPED = "skipped";

    public static final String STATUS_ERROR = "error";

    public OrchestratorDiagnosticsResult {
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
    }

    public static OrchestratorDiagnosticsResult error(String id, String message) {
        return new OrchestratorDiagnosticsResult(id, STATUS_ERROR, message, List.of());
    }

    /**
     * A result is a problem unless it is ok or skipped; a missing status counts as a problem.
     */
    public boolean isProblem() {
        return !STATUS_OK.equals(status) && !STATUS_SKIPPED.equals(status);
    }
}
