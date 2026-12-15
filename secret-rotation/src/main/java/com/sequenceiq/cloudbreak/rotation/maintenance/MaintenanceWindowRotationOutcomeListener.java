package com.sequenceiq.cloudbreak.rotation.maintenance;

/**
 * Receives the terminal outcome of a secret rotation flow that a maintenance window run triggered.
 * <p>
 * Each submitter service implements this to report the outcome back to the maintenance service. The secret rotation
 * flow calls it at most once per flow, and only for flows started by a maintenance window run.
 */
public interface MaintenanceWindowRotationOutcomeListener {

    void onRotationCompleted(MaintenanceWindowRunReference run);

    void onRotationFailed(MaintenanceWindowRunReference run, String reason);
}
