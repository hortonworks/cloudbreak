package com.sequenceiq.maintenance.dispatcher;

import static com.sequenceiq.cloudbreak.common.exception.NotFoundException.notFound;

import jakarta.inject.Inject;
import jakarta.persistence.OptimisticLockException;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.dispatcher.model.MaintenanceTaskSubmitterDispatchResult;
import com.sequenceiq.maintenance.dispatcher.model.MaintenanceTaskSubmitterOutcome;
import com.sequenceiq.maintenance.dispatcher.model.TaskDispatchSkipReason;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceTaskKind;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;
import com.sequenceiq.maintenance.exception.ConflictException;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowTaskRepository;
import com.sequenceiq.maintenance.service.model.WindowOccurrence;

/**
 * Persists per-occurrence execution state in {@code maintenance_window_runs} for the maintenance
 * window dispatcher.
 */
@Service
public class MaintenanceWindowRunService {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowRunService.class);

    private final MaintenanceWindowRunRepository runRepository;

    private final MaintenanceWindowTaskRepository taskRepository;

    private final Clock clock;

    @Inject
    public MaintenanceWindowRunService(
            MaintenanceWindowRunRepository runRepository,
            MaintenanceWindowTaskRepository taskRepository,
            Clock clock) {
        this.runRepository = runRepository;
        this.taskRepository = taskRepository;
        this.clock = clock;
    }

    /**
     * Creates a new run or transitions an existing row to {@link MaintenanceRunStatus#RUNNING}.
     * Increments {@link MaintenanceWindowRun#getAttemptCount()} only when redispatching after
     * {@link MaintenanceRunStatus#FAILED} or {@link MaintenanceRunStatus#CANCELLED}; a {@link MaintenanceRunStatus#PLANNED} row
     * keeps its count.
     * Other prior statuses are rejected.
     * <p>
     * Concurrent dispatcher ticks or pods may both see no {@code priorRun} and attempt insert; the unique
     * constraint on {@code (maintenance_window_task_id, window_start)} lets one win and the loser re-reads
     * the existing row (returning it when already {@code RUNNING}, otherwise transitioning it).
     */
    @Transactional(TxType.REQUIRED)
    public MaintenanceWindowRun markRunning(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            String policyRevision,
            MaintenanceWindowRun priorRun) {
        if (priorRun == null) {
            return runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), occurrence.windowStart())
                    .map(existing -> saveRunWithRunningStatus(task, schedule, occurrence, existing))
                    .orElseGet(() -> createRunWithRunningStatusIfAbsent(task, schedule, occurrence, policyRevision));
        }
        return saveRunWithRunningStatus(task, schedule, occurrence, priorRun);
    }

    /**
     * Records a terminal {@link MaintenanceRunStatus#SKIPPED} run for a skipped occurrence when none exists yet.
     * {@link MaintenanceTaskKind#ONE_SHOT} tasks stay {@link MaintenanceTaskStatus#ACTIVE} so they may run in a
     * later window; only successful or terminally failed execution completes the registration.
     * <p>
     * Concurrent dispatcher ticks or pods may both miss the row and attempt insert; the unique constraint on
     * {@code (maintenance_window_task_id, window_start)} lets one win and the loser re-reads the existing row.
     */
    @Transactional(TxType.REQUIRED)
    public MaintenanceWindowRun recordSkipped(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            String policyRevision) {
        return recordSkipped(task, schedule, occurrence, policyRevision, null);
    }

    @Transactional(TxType.REQUIRED)
    public MaintenanceWindowRun recordSkipped(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            String policyRevision,
            TaskDispatchSkipReason skipReason) {
        return runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), occurrence.windowStart())
                .map(existing -> {
                    logSkippedRunNotWritten(task, occurrence, existing, skipReason);
                    return existing;
                })
                .orElseGet(() -> createSkippedRunIfAbsent(task, schedule, occurrence, policyRevision, skipReason));
    }

    /**
     * Applies a submitter dispatch result to the run (and, for terminal outcomes, the owning task) by id, so no entity
     * from {@link #markRunning} crosses the transaction boundary into this one.
     * <ul>
     *   <li>{@code SYNC_COMPLETED} / {@code FAILED} — delegate to {@link #applyCallbackOutcome} (the same terminal path
     *       as the {@link #completeRun} / {@link #failRun} callbacks), which loads the run and task by id inside this
     *       transaction. A report matching the status already recorded is an idempotent no-op; a conflicting status
     *       throws {@link ConflictException}. For {@link MaintenanceTaskKind#ONE_SHOT} tasks the task is completed on
     *       COMPLETED, and on FAILED unless {@code retry_within_occurrence} with attempts remaining. The in-tick path
     *       has no submitter attempt number, so it passes {@code null} (applies to the current attempt).</li>
     *   <li>{@code ASYNC_ACCEPTED} — the run stays {@link MaintenanceRunStatus#RUNNING} awaiting the completion
     *       callback; {@link #touchIfRunning} sets {@code dispatch_accepted_at}/{@code updated_at} and bumps the version
     *       only while still RUNNING, so if a callback already won the race it updates nothing. Matching no row is only
     *       benign when the run exists but has already left RUNNING; an unknown or foreign run still throws
     *       {@code NotFoundException}, matching the other outcomes.</li>
     * </ul>
     * Throws {@link IllegalStateException} if a future {@link MaintenanceTaskSubmitterOutcome} value is unhandled here.
     */
    @Transactional(TxType.REQUIRED)
    public void applySubmitterOutcome(
            String accountId, Long taskId, Long runId, MaintenanceTaskSubmitterDispatchResult result) {
        switch (result.outcome()) {
            case SYNC_COMPLETED -> applyCallbackOutcome(accountId, runId, taskId, null, MaintenanceRunStatus.COMPLETED, null);
            case ASYNC_ACCEPTED -> touchIfRunning(accountId, taskId, runId);
            case FAILED -> applyCallbackOutcome(accountId, runId, taskId, null, MaintenanceRunStatus.FAILED, result.errorDetail());
            default -> throw new IllegalStateException("Unhandled submitter outcome: " + result.outcome());
        }
        LOGGER.debug("Applied submitter outcome {} to taskId={} runId={}", result.outcome(), taskId, runId);
    }

    private void touchIfRunning(String accountId, Long taskId, Long runId) {
        if (runRepository.touchUpdatedAtIfRunning(runId, taskId, accountId, MaintenanceRunStatus.RUNNING, clock.getCurrentTimeMillis()) > 0) {
            return;
        }
        // No owned RUNNING row matched: benign only when a completion callback already terminalized this run. An unknown
        // or foreign run matches 0 rows above too, so confirm ownership here and raise the same NotFoundException the
        // SYNC/FAILED paths raise.
        runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(runId, taskId, accountId)
                .orElseThrow(notFound(String.format(
                        "Maintenance run not found for accountId=%s taskId=%s runId=%s", accountId, taskId, runId)));
        LOGGER.debug("ASYNC ack touch matched no RUNNING row for runId={}: run already terminal", runId);
    }

    /**
     * Marks a run {@link MaintenanceRunStatus#COMPLETED} and completes a {@link MaintenanceTaskKind#ONE_SHOT} task when applicable.
     * Re-reporting {@code COMPLETED} for an already completed run is an idempotent no-op (at-least-once callback retries).
     * <p>
     * Uses two repository reads: {@code findByIdAndMaintenanceWindowTaskIdAndAccountId} validates run ownership and
     * tenant scope without initializing the run's lazy task association; {@code findByIdAndAccountId(taskId)} loads
     * the task for ONE_SHOT completion.
     */
    @Transactional(TxType.REQUIRED)
    public MaintenanceWindowRun completeRun(String accountId, Long runId, Long taskId, Integer attempt) {
        return applyCallbackOutcome(accountId, runId, taskId, attempt, MaintenanceRunStatus.COMPLETED, null);
    }

    /**
     * Marks a run {@link MaintenanceRunStatus#FAILED} after async submitter work and applies ONE_SHOT task rules
     * consistent with {@link #applySubmitterOutcome} for {@code FAILED}. Re-reporting {@code FAILED} for an already
     * failed run is an idempotent no-op.
     */
    @Transactional(TxType.REQUIRED)
    public MaintenanceWindowRun failRun(String accountId, Long runId, Long taskId, Integer attempt, String errorDetail) {
        return applyCallbackOutcome(accountId, runId, taskId, attempt, MaintenanceRunStatus.FAILED, errorDetail);
    }

    /**
     * Cancels a stale {@link MaintenanceRunStatus#RUNNING} run on behalf of the run reconciler. The reconciler only knows
     * the run was interrupted, not that the work failed, so it is closed as {@link MaintenanceRunStatus#CANCELLED} rather
     * than {@link MaintenanceRunStatus#FAILED}; retry-within-occurrence and ONE_SHOT completion treat both alike.
     *
     * <p>
     * The row is reused across attempts, so {@code staleCondition} is evaluated again on the fresh row: a run that was
     * re-dispatched or accepted after the reconciler selected it no longer matches and is left alone.
     *
     * @return {@code true} if the run was cancelled; {@code false} if it is gone, no longer {@code RUNNING}, or no longer
     *     matches {@code staleCondition} (a submitter callback or a new dispatch attempt got there first)
     */
    @Transactional(TxType.REQUIRED)
    public boolean expireStaleRun(Long runId, StaleRunCondition staleCondition, String reason) {
        MaintenanceWindowRun run = runRepository.findById(runId).orElse(null);
        if (run == null || run.getStatus() != MaintenanceRunStatus.RUNNING) {
            LOGGER.debug("Stale maintenance run id={} no longer RUNNING; nothing to expire", runId);
            return false;
        }
        if (!staleCondition.matches(run)) {
            LOGGER.debug("Maintenance run id={} attemptCount={} no longer matches {}; nothing to expire",
                    runId, run.getAttemptCount(), staleCondition);
            return false;
        }
        MaintenanceWindowTask task = run.getMaintenanceWindowTask();
        LOGGER.info("Cancelling stale RUNNING maintenance run: runId={} taskId={} attemptCount={} reason={}",
                runId, task.getId(), run.getAttemptCount(), reason);
        applyTerminalOutcome(run.getAccountId(), task.getId(), run, MaintenanceRunStatus.CANCELLED, reason);
        return true;
    }

    /**
     * A non-null {@code attempt} must be the run's current attempt. The row is reused across attempts, so a late report from
     * an attempt that was expired (and possibly re-dispatched) would otherwise close the current attempt, or hit the
     * idempotent "already terminal" branch. It is checked first, so such a report is rejected with 409 either way.
     * A {@code null} attempt (submitters that do not send it) is applied to the current attempt.
     */
    private MaintenanceWindowRun applyCallbackOutcome(
            String accountId, Long runId, Long taskId, Integer attempt, MaintenanceRunStatus terminalStatus, String errorDetail) {
        MaintenanceWindowRun run = runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(runId, taskId, accountId)
                .orElseThrow(notFound(String.format(
                        "Maintenance run not found for accountId=%s taskId=%s runId=%s", accountId, taskId, runId)));
        if (attempt != null && attempt != run.getAttemptCount()) {
            throw new ConflictException(String.format(
                    "Outcome %s reported for attempt %d of run %s, but the run is on attempt %d",
                    terminalStatus, attempt, runId, run.getAttemptCount()));
        }
        MaintenanceWindowRun saved = applyTerminalOutcome(accountId, taskId, run, terminalStatus, errorDetail);
        LOGGER.debug("Applied {} to maintenance run: taskId={} runId={}", terminalStatus, taskId, runId);
        return saved;
    }

    private MaintenanceWindowRun applyTerminalOutcome(
            String accountId,
            Long taskId,
            MaintenanceWindowRun run,
            MaintenanceRunStatus terminalStatus,
            String errorDetail) {
        if (run.getStatus() == terminalStatus) {
            LOGGER.info("Outcome callback skipped for run id={}: already {}", run.getId(), terminalStatus);
            return run;
        }
        if (run.getStatus() != MaintenanceRunStatus.RUNNING) {
            throw new ConflictException(String.format(
                    "Run %s cannot transition from %s to %s", run.getId(), run.getStatus(), terminalStatus));
        }
        long now = clock.getCurrentTimeMillis();
        run.setStatus(terminalStatus);
        run.setWindowExecutionEnd(now);
        run.setErrorDetail(errorDetail);
        run.setUpdatedAt(now);
        MaintenanceWindowRun saved;
        try {
            saved = runRepository.saveAndFlush(run);
        } catch (OptimisticLockException | ObjectOptimisticLockingFailureException e) {
            throw new ConflictException("Run was modified concurrently.", e);
        }
        // Load the owning task only now that a real transition happened: idempotent re-reports and conflicting
        // transitions return/throw above without paying for the lookup.
        MaintenanceWindowTask task = taskRepository.findByIdAndAccountId(taskId, accountId)
                .orElseThrow(notFound(String.format(
                        "Maintenance task not found for accountId=%s taskId=%s", accountId, taskId)));
        if (terminalStatus == MaintenanceRunStatus.COMPLETED) {
            completeTaskIfOneShot(task, now);
        } else {
            completeOneShotIfTerminalFailure(task, run, now);
        }
        return saved;
    }

    public static String policyRevision(MaintenanceWindowSchedule schedule) {
        return schedule.getId() + ":v" + schedule.getVersion();
    }

    private MaintenanceWindowRun createRunWithRunningStatusIfAbsent(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            String policyRevision) {
        try {
            MaintenanceWindowRun saved = saveRunWithRunningStatus(
                    task, schedule, occurrence, newMaintenanceWindowRun(task, occurrence, policyRevision));
            LOGGER.debug("Created maintenance run with status RUNNING: taskId={} runId={}", task.getId(), saved.getId());
            return saved;
        } catch (DataIntegrityViolationException e) {
            MaintenanceWindowRun existing = runRepository.findByMaintenanceWindowTaskIdAndWindowStart(
                            task.getId(), occurrence.windowStart())
                    .orElseThrow(() -> e);
            if (existing.getStatus() == MaintenanceRunStatus.RUNNING) {
                LOGGER.debug("Concurrent markRunning lost insert race for taskId={} windowStart={}",
                        task.getId(), occurrence.windowStart());
                return existing;
            }
            return saveRunWithRunningStatus(task, schedule, occurrence, existing);
        }
    }

    private MaintenanceWindowRun saveRunWithRunningStatus(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            MaintenanceWindowRun run) {
        long now = clock.getCurrentTimeMillis();
        if (run.getStatus() != null) {
            validatePriorRun(run, task, occurrence);
            run.setAttemptCount(nextAttemptCount(run));
        }
        run.setMaintenanceWindowSchedule(schedule);
        run.setStatus(MaintenanceRunStatus.RUNNING);
        run.setUpdatedAt(now);
        if (run.getWindowExecutionStart() == null) {
            run.setWindowExecutionStart(now);
        }
        run.setWindowExecutionEnd(null);
        run.setErrorDetail(null);
        run.setSkipReason(null);
        run.setDispatchAcceptedAt(null);
        MaintenanceWindowRun saved = runRepository.saveAndFlush(run);
        LOGGER.debug("Marked maintenance run status RUNNING: taskId={} runId={} attemptCount={}",
                task.getId(), saved.getId(), saved.getAttemptCount());
        return saved;
    }

    private MaintenanceWindowRun newMaintenanceWindowRun(
            MaintenanceWindowTask task,
            WindowOccurrence occurrence,
            String policyRevision) {
        long now = clock.getCurrentTimeMillis();
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setMaintenanceWindowTask(task);
        run.setAccountId(task.getAccountId());
        run.setResourceCrn(task.getResourceCrn());
        run.setWindowStart(occurrence.windowStart());
        run.setWindowEnd(occurrence.windowEnd());
        run.setPolicyRevision(policyRevision);
        run.setCreatedAt(now);
        run.setAttemptCount(1);
        return run;
    }

    private MaintenanceWindowRun createSkippedRunIfAbsent(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            String policyRevision,
            TaskDispatchSkipReason skipReason) {
        try {
            MaintenanceWindowRun saved = createTerminalRun(
                    task, schedule, occurrence, policyRevision, MaintenanceRunStatus.SKIPPED, null, skipReason);
            logSkippedRunWritten(task, occurrence, saved, skipReason);
            return saved;
        } catch (DataIntegrityViolationException e) {
            MaintenanceWindowRun existing = runRepository.findByMaintenanceWindowTaskIdAndWindowStart(
                            task.getId(), occurrence.windowStart())
                    .orElseThrow(() -> e);
            logSkippedRunNotWritten(task, occurrence, existing, skipReason);
            return existing;
        }
    }

    private void logSkippedRunWritten(
            MaintenanceWindowTask task,
            WindowOccurrence occurrence,
            MaintenanceWindowRun run,
            TaskDispatchSkipReason skipReason) {
        if (skipReason == null) {
            LOGGER.info("Recorded SKIPPED maintenance run for taskId={} runId={} windowStart={}",
                    task.getId(), run.getId(), occurrence.windowStart());
        } else {
            LOGGER.info("Recorded SKIPPED maintenance run for taskId={} runId={} windowStart={} reason={}",
                    task.getId(), run.getId(), occurrence.windowStart(), skipReason);
        }
    }

    private void logSkippedRunNotWritten(
            MaintenanceWindowTask task,
            WindowOccurrence occurrence,
            MaintenanceWindowRun existing,
            TaskDispatchSkipReason skipReason) {
        if (skipReason == null) {
            LOGGER.info(
                    "SKIPPED maintenance run not written for taskId={} windowStart={}: existing runId={} status={}",
                    task.getId(), occurrence.windowStart(), existing.getId(), existing.getStatus());
        } else {
            LOGGER.info(
                    "SKIPPED maintenance run not written for taskId={} windowStart={} reason={}: existing runId={} status={}",
                    task.getId(), occurrence.windowStart(), skipReason, existing.getId(), existing.getStatus());
        }
    }

    private static void validateRunBelongsToTask(MaintenanceWindowRun run, MaintenanceWindowTask task) {
        MaintenanceWindowTask runTask = run.getMaintenanceWindowTask();
        if (runTask == null || !task.getId().equals(runTask.getId())) {
            throw new IllegalArgumentException("run does not belong to task");
        }
    }

    private int nextAttemptCount(MaintenanceWindowRun priorRun) {
        return switch (priorRun.getStatus()) {
            case FAILED, CANCELLED -> priorRun.getAttemptCount() + 1;
            case PLANNED -> priorRun.getAttemptCount();
            default -> throw new IllegalArgumentException(
                    "priorRun in status " + priorRun.getStatus() + " cannot transition to RUNNING");
        };
    }

    private static void validatePriorRun(
            MaintenanceWindowRun priorRun,
            MaintenanceWindowTask task,
            WindowOccurrence occurrence) {
        validateRunBelongsToTask(priorRun, task);
        if (priorRun.getWindowStart() != occurrence.windowStart()) {
            throw new IllegalArgumentException("priorRun does not belong to occurrence");
        }
    }

    private MaintenanceWindowRun createTerminalRun(
            MaintenanceWindowTask task,
            MaintenanceWindowSchedule schedule,
            WindowOccurrence occurrence,
            String policyRevision,
            MaintenanceRunStatus status,
            String errorDetail,
            TaskDispatchSkipReason skipReason) {
        long now = clock.getCurrentTimeMillis();
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setMaintenanceWindowTask(task);
        run.setAccountId(task.getAccountId());
        run.setResourceCrn(task.getResourceCrn());
        run.setMaintenanceWindowSchedule(schedule);
        run.setWindowStart(occurrence.windowStart());
        run.setWindowEnd(occurrence.windowEnd());
        run.setStatus(status);
        run.setPolicyRevision(policyRevision);
        run.setCreatedAt(now);
        run.setUpdatedAt(now);
        run.setWindowExecutionStart(now);
        run.setWindowExecutionEnd(now);
        run.setErrorDetail(errorDetail);
        run.setSkipReason(skipReason != null ? skipReason.name() : null);
        run.setAttemptCount(1);
        return runRepository.saveAndFlush(run);
    }

    private void completeTaskIfOneShot(MaintenanceWindowTask task, long now) {
        if (task.getTaskKind() != MaintenanceTaskKind.ONE_SHOT) {
            return;
        }
        // Complete the task only while it is still ACTIVE, in one conditional UPDATE. If the user deleted or disabled it
        // while its run was in flight, that user-set status must stand rather than being overwritten with COMPLETED;
        // doing the check and the write in a single statement also closes the read-then-write race on the task row.
        int completed = taskRepository.completeIfActive(
                task.getId(), now, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
        if (completed == 0) {
            LOGGER.info("Not completing maintenance task id={}: no longer ACTIVE", task.getId());
        }
    }

    private void completeOneShotIfTerminalFailure(MaintenanceWindowTask task, MaintenanceWindowRun run, long now) {
        if (task.getTaskKind() != MaintenanceTaskKind.ONE_SHOT) {
            return;
        }
        if (!task.isRetryWithinOccurrence()) {
            completeTaskIfOneShot(task, now);
            return;
        }
        if (run.getAttemptCount() >= task.getMaxAttemptsPerOccurrence()) {
            completeTaskIfOneShot(task, now);
        }
    }
}
