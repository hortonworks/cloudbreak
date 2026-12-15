package com.sequenceiq.maintenance.repository.model;

/**
 * Task run counts by status across every occurrence matching a run-history filter.
 */
public record MaintenanceRunStatusTotals(
        Long taskRunCount,
        Long completedCount,
        Long failedCount,
        Long skippedCount,
        Long runningCount,
        Long cancelledCount) {

    public static MaintenanceRunStatusTotals empty() {
        return new MaintenanceRunStatusTotals(0L, 0L, 0L, 0L, 0L, 0L);
    }
}
