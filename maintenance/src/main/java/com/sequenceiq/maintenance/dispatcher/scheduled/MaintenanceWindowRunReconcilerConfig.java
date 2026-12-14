package com.sequenceiq.maintenance.dispatcher.scheduled;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Settings for the job that fails maintenance window runs stuck in {@code RUNNING}. The job only runs while the
 * dispatcher itself is enabled ({@code maintenance.dispatcher.enabled}).
 */
@Component
@ConfigurationProperties(prefix = "maintenance.dispatcher.reconciler")
public class MaintenanceWindowRunReconcilerConfig {

    private static final int DEFAULT_INTERVAL_IN_MINUTES = 5;

    private static final int DEFAULT_UNACKNOWLEDGED_THRESHOLD_MINUTES = 10;

    private static final int DEFAULT_ACCEPTED_TIMEOUT_MINUTES = 1440;

    private static final int DEFAULT_BATCH_SIZE = 500;

    private boolean enabled = true;

    private int intervalInMinutes = DEFAULT_INTERVAL_IN_MINUTES;

    /**
     * How long a {@code RUNNING} run whose dispatch the submitter never acknowledged may sit before it is treated as
     * orphaned (dispatcher pod died mid-dispatch). Raised at runtime to at least the submitter connect + read timeout.
     */
    private int unacknowledgedThresholdMinutes = DEFAULT_UNACKNOWLEDGED_THRESHOLD_MINUTES;

    /**
     * How long after the submitter accepted a dispatch it may take to report the outcome before the run is failed.
     */
    private int acceptedTimeoutMinutes = DEFAULT_ACCEPTED_TIMEOUT_MINUTES;

    /**
     * Maximum number of runs of each kind expired in one pass; the rest are picked up on the next pass.
     */
    private int batchSize = DEFAULT_BATCH_SIZE;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public int getIntervalInMinutes() {
        return intervalInMinutes;
    }

    public void setIntervalInMinutes(int intervalInMinutes) {
        this.intervalInMinutes = intervalInMinutes;
    }

    public int getUnacknowledgedThresholdMinutes() {
        return unacknowledgedThresholdMinutes;
    }

    public void setUnacknowledgedThresholdMinutes(int unacknowledgedThresholdMinutes) {
        this.unacknowledgedThresholdMinutes = unacknowledgedThresholdMinutes;
    }

    public int getAcceptedTimeoutMinutes() {
        return acceptedTimeoutMinutes;
    }

    public void setAcceptedTimeoutMinutes(int acceptedTimeoutMinutes) {
        this.acceptedTimeoutMinutes = acceptedTimeoutMinutes;
    }

    public int getBatchSize() {
        return batchSize;
    }

    public void setBatchSize(int batchSize) {
        this.batchSize = batchSize;
    }
}
