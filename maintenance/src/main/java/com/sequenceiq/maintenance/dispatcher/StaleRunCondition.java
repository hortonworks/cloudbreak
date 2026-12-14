package com.sequenceiq.maintenance.dispatcher;

import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;

/**
 * The staleness rule a {@link com.sequenceiq.maintenance.domain.MaintenanceRunStatus#RUNNING} run was selected under by the
 * run reconciler. It is evaluated again on the freshly read row before the run is failed: the row is reused across attempts,
 * so between selection and expiry it may have been failed and re-dispatched (fresh {@code updated_at}, no
 * {@code dispatch_accepted_at}) or accepted, and must then be left alone.
 *
 * @param accepted {@code false}: the dispatch was never acknowledged and the row is older than {@code cutoff};
 *                 {@code true}: the submitter accepted the dispatch before {@code cutoff}
 * @param cutoff   epoch millis
 */
public record StaleRunCondition(boolean accepted, long cutoff) {

    public static StaleRunCondition unacknowledgedBefore(long cutoff) {
        return new StaleRunCondition(false, cutoff);
    }

    public static StaleRunCondition acceptedBefore(long cutoff) {
        return new StaleRunCondition(true, cutoff);
    }

    public boolean matches(MaintenanceWindowRun run) {
        Long acceptedAt = run.getDispatchAcceptedAt();
        if (accepted) {
            return acceptedAt != null && acceptedAt < cutoff;
        }
        return acceptedAt == null && run.getUpdatedAt() != null && run.getUpdatedAt() < cutoff;
    }
}
