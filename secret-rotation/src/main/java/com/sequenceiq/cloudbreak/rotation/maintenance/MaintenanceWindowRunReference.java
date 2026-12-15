package com.sequenceiq.cloudbreak.rotation.maintenance;

/**
 * Identifies the maintenance window run that triggered a secret rotation flow.
 *
 * @param attempt the run's attempt the rotation belongs to; {@code null} if the dispatch did not carry one
 */
public record MaintenanceWindowRunReference(String accountId, Long taskId, Long runId, Integer attempt) {
}
