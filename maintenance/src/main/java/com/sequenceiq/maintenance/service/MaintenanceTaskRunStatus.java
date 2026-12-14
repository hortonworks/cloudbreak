package com.sequenceiq.maintenance.service;

/**
 * Derived, display-only execution status for a task's current/next maintenance occurrence. Distinct from the persisted
 * task lifecycle ({@code ACTIVE/DISABLED/COMPLETED/DELETED}) and from {@code MaintenanceRunStatus}; computed on read, not
 * stored. Surfaced as a plain String on the task response per the API's String-over-Enum convention.
 */
public enum MaintenanceTaskRunStatus {

    NOT_STARTED,
    IN_PROGRESS,
    SKIPPED,
    COMPLETED,
    FAILED,
    /**
     * The occurrence's run was interrupted and closed by the reconciler (lost dispatch or no outcome reported in time);
     * unlike {@link #FAILED}, whether the work happened is unknown. Mirrors the persisted {@code MaintenanceRunStatus#CANCELLED}.
     */
    CANCELLED
}
