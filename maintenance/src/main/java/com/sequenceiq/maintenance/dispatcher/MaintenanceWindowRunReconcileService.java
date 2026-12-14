package com.sequenceiq.maintenance.dispatcher;

import java.time.Duration;
import java.util.List;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.dispatcher.scheduled.MaintenanceWindowRunReconcilerConfig;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;

/**
 * Cancels maintenance window runs stuck in {@link MaintenanceRunStatus#RUNNING} so the evaluator's
 * {@code DEDUP_RUNNING} gate stops blocking the occurrence (and its dependents) forever. Two cases:
 * <ul>
 *   <li><b>Unacknowledged</b> — {@code dispatch_accepted_at} is null and the row is older than the submitter HTTP
 *       timeouts allow: the dispatcher died between {@code markRunning} and {@code applySubmitterOutcome}.</li>
 *   <li><b>Accepted, no outcome</b> — the submitter returned 202 but never reported COMPLETED/FAILED within the
 *       configured timeout.</li>
 * </ul>
 * Expired runs go through {@link MaintenanceWindowRunService#expireStaleRun} and end {@link MaintenanceRunStatus#CANCELLED}, not
 * {@code FAILED}: the reconciler only knows the run was interrupted, not that the work failed. The task's
 * retry-within-occurrence policy treats both alike, so it decides whether the next dispatcher tick tries again.
 */
@Service
public class MaintenanceWindowRunReconcileService {

    static final String UNACKNOWLEDGED_REASON =
            "The maintenance run was interrupted before the dispatch outcome was recorded; the submitter may or may not "
                    + "have received the dispatch.";

    static final String NO_OUTCOME_REASON_FORMAT =
            "The submitter did not report an outcome within %d minutes of accepting the dispatch.";

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowRunReconcileService.class);

    private static final long UNACKNOWLEDGED_SAFETY_MARGIN_MS = Duration.ofMinutes(1).toMillis();

    private final MaintenanceWindowRunRepository runRepository;

    private final MaintenanceWindowRunService runService;

    private final MaintenanceWindowRunReconcilerConfig config;

    private final Clock clock;

    private final long submitterDispatchTimeoutMs;

    @Inject
    public MaintenanceWindowRunReconcileService(
            MaintenanceWindowRunRepository runRepository,
            MaintenanceWindowRunService runService,
            MaintenanceWindowRunReconcilerConfig config,
            Clock clock,
            @Value("${maintenance.dispatcher.submitter.connect-timeout-ms:30000}") long submitterConnectTimeoutMs,
            @Value("${maintenance.dispatcher.submitter.read-timeout-ms:120000}") long submitterReadTimeoutMs) {
        this.runRepository = runRepository;
        this.runService = runService;
        this.config = config;
        this.clock = clock;
        this.submitterDispatchTimeoutMs = submitterConnectTimeoutMs + submitterReadTimeoutMs;
    }

    public void reconcile() {
        long now = clock.getCurrentTimeMillis();
        Pageable batch = PageRequest.of(0, Math.max(1, config.getBatchSize()));
        StaleRunCondition unacknowledgedCondition = StaleRunCondition.unacknowledgedBefore(now - unacknowledgedThresholdMs());
        List<Long> unacknowledged = runRepository.findUnacknowledgedRunIds(
                MaintenanceRunStatus.RUNNING, unacknowledgedCondition.cutoff(), batch);
        int acceptedTimeoutMinutes = Math.max(1, config.getAcceptedTimeoutMinutes());
        StaleRunCondition acceptedCondition = StaleRunCondition.acceptedBefore(now - Duration.ofMinutes(acceptedTimeoutMinutes).toMillis());
        List<Long> acceptedWithoutOutcome = runRepository.findAcceptedRunIds(
                MaintenanceRunStatus.RUNNING, acceptedCondition.cutoff(), batch);
        if (unacknowledged.isEmpty() && acceptedWithoutOutcome.isEmpty()) {
            LOGGER.debug("Maintenance run reconciler found no stale RUNNING runs");
            return;
        }
        int expired = expire(unacknowledged, unacknowledgedCondition, UNACKNOWLEDGED_REASON)
                + expire(acceptedWithoutOutcome, acceptedCondition, String.format(NO_OUTCOME_REASON_FORMAT, acceptedTimeoutMinutes));
        LOGGER.info("Maintenance run reconciler expired {} of {} stale RUNNING run(s) ({} unacknowledged, {} accepted without outcome) in {} ms",
                expired, unacknowledged.size() + acceptedWithoutOutcome.size(), unacknowledged.size(), acceptedWithoutOutcome.size(),
                clock.getCurrentTimeMillis() - now);
    }

    /**
     * Never shorter than a dispatch can legitimately take, otherwise a slow-but-live dispatch would be failed under it.
     */
    long unacknowledgedThresholdMs() {
        long configuredMs = Duration.ofMinutes(Math.max(1, config.getUnacknowledgedThresholdMinutes())).toMillis();
        return Math.max(configuredMs, submitterDispatchTimeoutMs + UNACKNOWLEDGED_SAFETY_MARGIN_MS);
    }

    private int expire(List<Long> runIds, StaleRunCondition staleCondition, String reason) {
        int expired = 0;
        for (Long runId : runIds) {
            try {
                if (runService.expireStaleRun(runId, staleCondition, reason)) {
                    expired++;
                }
            } catch (RuntimeException e) {
                LOGGER.warn("Could not expire stale maintenance run id={} (it may have been updated concurrently); "
                        + "it is re-evaluated on the next pass", runId, e);
            }
        }
        return expired;
    }
}
