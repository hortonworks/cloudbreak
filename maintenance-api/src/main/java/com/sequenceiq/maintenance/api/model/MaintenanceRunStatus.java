package com.sequenceiq.maintenance.api.model;

public enum MaintenanceRunStatus {
    PLANNED,
    RUNNING,
    COMPLETED,
    SKIPPED,
    FAILED,
    /**
     * Closed by the run reconciler: the run was interrupted (lost dispatch, or no outcome reported in time), so whether the
     * work happened is unknown. Retried like {@link #FAILED}, but not counted as a reported failure.
     */
    CANCELLED
}
