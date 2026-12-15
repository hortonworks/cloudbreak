package com.sequenceiq.maintenance.repository.model;

/**
 * One executed schedule occurrence ({@code scheduleId}, {@code windowStart}) aggregated over its task runs. Runs are unique per
 * task and window start and are reused across attempts, so {@code taskCount} is both the run count and the task count.
 * Execution bounds cover the runs that were not SKIPPED, and are {@code null} when none of them started (or finished).
 */
public record MaintenanceRunOccurrenceSummary(
        Long scheduleId,
        Long windowStart,
        Long windowEnd,
        Long windowExecutionStart,
        Long windowExecutionEnd,
        Long taskCount,
        Long completedCount,
        Long failedCount,
        Long skippedCount,
        Long runningCount,
        Long cancelledCount) {
}
