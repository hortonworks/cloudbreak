package com.sequenceiq.maintenance.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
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

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunServiceTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final long NOW = Instant.parse("2026-01-05T16:00:00Z").toEpochMilli();

    private static final long WINDOW_START = NOW;

    private static final long WINDOW_END = Instant.parse("2026-01-05T20:00:00Z").toEpochMilli();

    private static final String INITIAL_POLICY_REVISION = "42:v1";

    private static final String UPDATED_POLICY_REVISION = "42:v5";

    private static final StaleRunCondition UNACKNOWLEDGED_BEFORE_NOW = StaleRunCondition.unacknowledgedBefore(NOW);

    @Mock
    private MaintenanceWindowRunRepository runRepository;

    @Mock
    private MaintenanceWindowTaskRepository taskRepository;

    @Mock
    private Clock clock;

    private MaintenanceWindowRunService underTest;

    private MaintenanceWindowTask task;

    private MaintenanceWindowSchedule schedule;

    private WindowOccurrence occurrence;

    @BeforeEach
    void setUp() {
        underTest = new MaintenanceWindowRunService(runRepository, taskRepository, clock);
        lenient().when(clock.getCurrentTimeMillis()).thenReturn(NOW);
        task = task(MaintenanceTaskKind.EVERY_WINDOW);
        schedule = schedule();
        occurrence = new WindowOccurrence(WINDOW_START, WINDOW_END);
        lenient().when(runRepository.saveAndFlush(any(MaintenanceWindowRun.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void markRunningCreatesNewRunWithAttemptCountOne() {
        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, INITIAL_POLICY_REVISION, null);

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(run.getAttemptCount()).isEqualTo(1);
        assertThat(run.getWindowExecutionStart()).isEqualTo(NOW);
        assertThat(run.getPolicyRevision()).isEqualTo(INITIAL_POLICY_REVISION);
    }

    @Test
    void markRunningIncrementsAttemptCountAfterFailedRetry() {
        MaintenanceWindowRun failed = priorRun(MaintenanceRunStatus.FAILED);
        failed.setAttemptCount(2);
        failed.setPolicyRevision(INITIAL_POLICY_REVISION);
        long firstAttemptStart = NOW - 60_000L;
        failed.setWindowExecutionStart(firstAttemptStart);

        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, UPDATED_POLICY_REVISION, failed);

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(run.getAttemptCount()).isEqualTo(3);
        assertThat(run.getWindowExecutionStart()).isEqualTo(firstAttemptStart);
        assertThat(run.getPolicyRevision()).isEqualTo(INITIAL_POLICY_REVISION);
    }

    @Test
    void markRunningIncrementsAttemptCountAfterCancelledRun() {
        MaintenanceWindowRun cancelled = priorRun(MaintenanceRunStatus.CANCELLED);
        cancelled.setAttemptCount(1);

        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, UPDATED_POLICY_REVISION, cancelled);

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(run.getAttemptCount()).isEqualTo(2);
    }

    @Test
    void markRunningReusesPlannedRunWithoutIncrementingAttemptCount() {
        MaintenanceWindowRun planned = priorRun(MaintenanceRunStatus.PLANNED);
        planned.setAttemptCount(1);

        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, "42:v1", planned);

        assertThat(run.getAttemptCount()).isEqualTo(1);
        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
    }

    @Test
    void markRunningRejectsMismatchedTaskId() {
        MaintenanceWindowRun priorRun = priorRun(MaintenanceRunStatus.FAILED);
        MaintenanceWindowTask otherTask = task(MaintenanceTaskKind.EVERY_WINDOW);
        otherTask.setId(999L);
        priorRun.setMaintenanceWindowTask(otherTask);

        assertThatThrownBy(() -> underTest.markRunning(task, schedule, occurrence, "42:v1", priorRun))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("run does not belong to task");
    }

    @Test
    void markRunningRejectsMismatchedWindowStart() {
        MaintenanceWindowRun priorRun = priorRun(MaintenanceRunStatus.FAILED);
        priorRun.setWindowStart(WINDOW_START + 1);

        assertThatThrownBy(() -> underTest.markRunning(task, schedule, occurrence, "42:v1", priorRun))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("priorRun does not belong to occurrence");
    }

    @Test
    void markRunningRejectsPriorRunAlreadyRunning() {
        MaintenanceWindowRun running = priorRun(MaintenanceRunStatus.RUNNING);

        assertThatThrownBy(() -> underTest.markRunning(task, schedule, occurrence, "42:v1", running))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("cannot transition to RUNNING");
    }

    @Test
    void markRunningReturnsExistingRowWhenAlreadyPresent() {
        MaintenanceWindowRun existing = priorRun(MaintenanceRunStatus.FAILED);
        existing.setAttemptCount(2);
        existing.setPolicyRevision(INITIAL_POLICY_REVISION);
        when(runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), WINDOW_START))
                .thenReturn(Optional.of(existing));

        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, UPDATED_POLICY_REVISION, null);

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(run.getAttemptCount()).isEqualTo(3);
        assertThat(run.getPolicyRevision()).isEqualTo(INITIAL_POLICY_REVISION);
    }

    @Test
    void markRunningRecoversWhenConcurrentInsertWinsRace() {
        MaintenanceWindowRun existing = priorRun(MaintenanceRunStatus.RUNNING);
        when(runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), WINDOW_START))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(runRepository.saveAndFlush(any(MaintenanceWindowRun.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, "42:v1", null);

        assertThat(run).isSameAs(existing);
    }

    @Test
    void recordSkippedCreatesSkippedRunAndKeepsOneShotTaskActive() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        when(runRepository.findByMaintenanceWindowTaskIdAndWindowStart(oneShot.getId(), WINDOW_START)).thenReturn(Optional.empty());

        MaintenanceWindowRun run = underTest.recordSkipped(
                oneShot, schedule, occurrence, "42:v1", TaskDispatchSkipReason.DEPENDENCY_SKIPPED);

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.SKIPPED);
        assertThat(run.getSkipReason()).isEqualTo(TaskDispatchSkipReason.DEPENDENCY_SKIPPED.name());
        verify(taskRepository, never()).saveAndFlush(oneShot);
        assertThat(oneShot.getStatus()).isEqualTo(MaintenanceTaskStatus.ACTIVE);
    }

    @Test
    void recordSkippedIsIdempotentWhenRunExists() {
        MaintenanceWindowRun existing = priorRun(MaintenanceRunStatus.SKIPPED);
        when(runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), WINDOW_START))
                .thenReturn(Optional.of(existing));

        MaintenanceWindowRun run = underTest.recordSkipped(
                task, schedule, occurrence, "42:v1", TaskDispatchSkipReason.DEPENDENCY_SKIPPED);

        assertThat(run).isSameAs(existing);
        verify(runRepository, never()).saveAndFlush(any());
    }

    @Test
    void recordSkippedDoesNotOverwriteExistingNonSkippedRun() {
        MaintenanceWindowRun existing = priorRun(MaintenanceRunStatus.RUNNING);
        when(runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), WINDOW_START))
                .thenReturn(Optional.of(existing));

        MaintenanceWindowRun run = underTest.recordSkipped(task, schedule, occurrence, "42:v1");

        assertThat(run).isSameAs(existing);
        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        verify(runRepository, never()).saveAndFlush(any());
    }

    @Test
    void recordSkippedRecoversWhenConcurrentInsertWinsRace() {
        MaintenanceWindowRun existing = priorRun(MaintenanceRunStatus.SKIPPED);
        when(runRepository.findByMaintenanceWindowTaskIdAndWindowStart(task.getId(), WINDOW_START))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(existing));
        when(runRepository.saveAndFlush(any(MaintenanceWindowRun.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate key"));

        MaintenanceWindowRun run = underTest.recordSkipped(
                task, schedule, occurrence, "42:v1", TaskDispatchSkipReason.DEPENDENCY_SKIPPED);

        assertThat(run).isSameAs(existing);
    }

    @Test
    void applySubmitterOutcomeSyncCompletedMarksRunAndCompletesOneShotTask() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        MaintenanceWindowRun loaded = priorRun(MaintenanceRunStatus.RUNNING);
        loaded.setId(99L);
        loaded.setMaintenanceWindowTask(oneShot);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(loaded));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));
        when(taskRepository.completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED)).thenReturn(1);

        underTest.applySubmitterOutcome(ACCOUNT_ID, oneShot.getId(), 99L,
                MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.SYNC_COMPLETED));

        // The run written is the one loaded by id in this transaction, not any detached instance from the dispatcher.
        assertThat(loaded.getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        assertThat(loaded.getWindowExecutionEnd()).isEqualTo(NOW);
        verify(runRepository).saveAndFlush(loaded);
        verify(taskRepository).completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
    }

    @Test
    void applySubmitterOutcomeAsyncAcceptedTouchesRunningRun() {
        // The conditional touch matches the RUNNING row (1 updated), so no ownership re-read and no transition happen.
        when(runRepository.touchUpdatedAtIfRunning(99L, task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, NOW)).thenReturn(1);

        underTest.applySubmitterOutcome(ACCOUNT_ID, task.getId(), 99L,
                MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.ASYNC_ACCEPTED));

        verify(runRepository).touchUpdatedAtIfRunning(99L, task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, NOW);
        verify(runRepository, never()).findByIdAndMaintenanceWindowTaskIdAndAccountId(any(), any(), any());
        verify(runRepository, never()).saveAndFlush(any());
    }

    @Test
    void applySubmitterOutcomeAsyncAcceptedIsNoOpWhenRunAlreadyTerminal() {
        // A completion callback won the race: the touch matches 0 rows, but the run still exists (now terminal), so the
        // ownership re-read succeeds and nothing else happens (no throw, no task completion).
        when(runRepository.touchUpdatedAtIfRunning(99L, task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, NOW)).thenReturn(0);
        MaintenanceWindowRun terminal = priorRun(MaintenanceRunStatus.COMPLETED);
        terminal.setId(99L);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(terminal));

        underTest.applySubmitterOutcome(ACCOUNT_ID, task.getId(), 99L,
                MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.ASYNC_ACCEPTED));

        verify(runRepository).touchUpdatedAtIfRunning(99L, task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, NOW);
        verify(taskRepository, never()).completeIfActive(anyLong(), anyLong(), any(), any());
    }

    @Test
    void applySubmitterOutcomeAsyncAcceptedThrowsNotFoundWhenRunMissing() {
        // 0 rows touched AND the run does not exist (unknown/foreign id) must surface NotFoundException like SYNC/FAILED.
        when(runRepository.touchUpdatedAtIfRunning(99L, task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, NOW)).thenReturn(0);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> underTest.applySubmitterOutcome(ACCOUNT_ID, task.getId(), 99L,
                MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.ASYNC_ACCEPTED)))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void markRunningClearsDispatchAcceptedAtOfPreviousAttempt() {
        MaintenanceWindowRun failed = priorRun(MaintenanceRunStatus.FAILED);
        failed.setDispatchAcceptedAt(NOW - 60_000L);

        MaintenanceWindowRun run = underTest.markRunning(task, schedule, occurrence, INITIAL_POLICY_REVISION, failed);

        assertThat(run.getDispatchAcceptedAt()).isNull();
    }

    @Test
    void expireStaleRunCancelsRunningRunWithReason() {
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(task.getId(), ACCOUNT_ID)).thenReturn(Optional.of(task));

        assertThat(underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale")).isTrue();

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.CANCELLED);
        assertThat(run.getErrorDetail()).isEqualTo("stale");
        assertThat(run.getWindowExecutionEnd()).isEqualTo(NOW);
        verify(runRepository).saveAndFlush(run);
    }

    @Test
    void expireStaleRunCompletesOneShotWhenRetriesExhausted() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setMaintenanceWindowTask(oneShot);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));

        underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale");

        verify(taskRepository).completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
    }

    @Test
    void expireStaleRunKeepsOneShotActiveWhenRetriesRemain() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        oneShot.setRetryWithinOccurrence(true);
        oneShot.setMaxAttemptsPerOccurrence(3);
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setMaintenanceWindowTask(oneShot);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));

        underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale");

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.CANCELLED);
        assertThat(oneShot.getStatus()).isEqualTo(MaintenanceTaskStatus.ACTIVE);
        verify(taskRepository, never()).saveAndFlush(oneShot);
    }

    @Test
    void expireStaleRunSkipsRunNoLongerRunning() {
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.COMPLETED);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));

        assertThat(underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale")).isFalse();

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        verify(runRepository, never()).saveAndFlush(any(MaintenanceWindowRun.class));
    }

    @Test
    void expireStaleRunSkipsMissingRun() {
        when(runRepository.findById(99L)).thenReturn(Optional.empty());

        assertThat(underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale")).isFalse();
    }

    @Test
    void expireStaleRunMapsOptimisticLockFailureToConflict() {
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));
        when(runRepository.saveAndFlush(run)).thenThrow(new ObjectOptimisticLockingFailureException(MaintenanceWindowRun.class, 99L));

        assertThatThrownBy(() -> underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale")).isInstanceOf(ConflictException.class);
    }

    @Test
    void expireStaleRunSkipsRunRedispatchedSinceSelection() {
        MaintenanceWindowRun run = priorRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setAttemptCount(2);
        run.setUpdatedAt(NOW);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));

        assertThat(underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale")).isFalse();

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        verify(runRepository, never()).saveAndFlush(any(MaintenanceWindowRun.class));
    }

    @Test
    void expireStaleRunSkipsUnacknowledgedRunAcceptedSinceSelection() {
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setDispatchAcceptedAt(NOW - 1L);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));

        assertThat(underTest.expireStaleRun(99L, UNACKNOWLEDGED_BEFORE_NOW, "stale")).isFalse();

        verify(runRepository, never()).saveAndFlush(any(MaintenanceWindowRun.class));
    }

    @Test
    void expireStaleRunSkipsAcceptedRunRedispatchedSinceSelection() {
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setDispatchAcceptedAt(null);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));

        assertThat(underTest.expireStaleRun(99L, StaleRunCondition.acceptedBefore(NOW), "stale")).isFalse();

        verify(runRepository, never()).saveAndFlush(any(MaintenanceWindowRun.class));
    }

    @Test
    void expireStaleRunCancelsAcceptedRunWithoutOutcome() {
        MaintenanceWindowRun run = staleRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setDispatchAcceptedAt(NOW - 60_000L);
        when(runRepository.findById(99L)).thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(task.getId(), ACCOUNT_ID)).thenReturn(Optional.of(task));

        assertThat(underTest.expireStaleRun(99L, StaleRunCondition.acceptedBefore(NOW), "stale")).isTrue();

        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.CANCELLED);
    }

    @Test
    void applySubmitterOutcomeFailedTerminalOneShotWithoutRetry() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        MaintenanceWindowRun loaded = priorRun(MaintenanceRunStatus.RUNNING);
        loaded.setId(99L);
        loaded.setAttemptCount(1);
        loaded.setMaintenanceWindowTask(oneShot);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(loaded));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));
        when(taskRepository.completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED)).thenReturn(1);

        underTest.applySubmitterOutcome(ACCOUNT_ID, oneShot.getId(), 99L, MaintenanceTaskSubmitterDispatchResult.failed("boom"));

        assertThat(loaded.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(loaded.getErrorDetail()).isEqualTo("boom");
        verify(taskRepository).completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
    }

    @Test
    void applySubmitterOutcomeFailedKeepsOneShotActiveWhenRetriesRemain() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        oneShot.setRetryWithinOccurrence(true);
        oneShot.setMaxAttemptsPerOccurrence(3);
        MaintenanceWindowRun loaded = priorRun(MaintenanceRunStatus.RUNNING);
        loaded.setId(99L);
        loaded.setAttemptCount(1);
        loaded.setMaintenanceWindowTask(oneShot);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(loaded));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));

        underTest.applySubmitterOutcome(ACCOUNT_ID, oneShot.getId(), 99L, MaintenanceTaskSubmitterDispatchResult.failed("boom"));

        assertThat(loaded.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        verify(taskRepository, never()).completeIfActive(anyLong(), anyLong(), any(), any());
    }

    @Test
    void applySubmitterOutcomeRejectsNonRunningRun() {
        MaintenanceWindowRun loaded = priorRun(MaintenanceRunStatus.COMPLETED);
        loaded.setId(99L);
        loaded.setMaintenanceWindowTask(task);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID)).thenReturn(Optional.of(loaded));

        assertThatThrownBy(() -> underTest.applySubmitterOutcome(ACCOUNT_ID, task.getId(), 99L,
                MaintenanceTaskSubmitterDispatchResult.failed("boom")))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Run 99 cannot transition from COMPLETED to FAILED");
    }

    @Test
    void applySubmitterOutcomeRejectsRunNotBelongingToTask() {
        // The run is loaded by (runId, taskId, accountId), so a run that does not belong to the task is not found.
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> underTest.applySubmitterOutcome(ACCOUNT_ID, task.getId(), 99L,
                MaintenanceTaskSubmitterDispatchResult.failed("boom")))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void completeRunMarksCompletedAndCompletesOneShotTask() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        MaintenanceWindowRun run = priorRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setMaintenanceWindowTask(oneShot);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, oneShot.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));
        when(taskRepository.completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED)).thenReturn(1);

        MaintenanceWindowRun saved = underTest.completeRun(ACCOUNT_ID, 99L, oneShot.getId(), null);

        assertThat(saved.getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        verify(taskRepository).completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
    }

    @Test
    void completeRunRejectsMismatchedAccountId() {
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), "other-account"))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> underTest.completeRun("other-account", 99L, task.getId(), null))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void completeRunMapsOptimisticLockFailureToConflict() {
        MaintenanceWindowRun run = priorRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(run));
        when(runRepository.saveAndFlush(run))
                .thenThrow(new ObjectOptimisticLockingFailureException(MaintenanceWindowRun.class, 99L));

        assertThatThrownBy(() -> underTest.completeRun(ACCOUNT_ID, 99L, task.getId(), null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Run was modified concurrently.");
    }

    @Test
    void completeRunIsIdempotentWhenAlreadyCompleted() {
        MaintenanceWindowRun completed = priorRun(MaintenanceRunStatus.COMPLETED);
        completed.setId(99L);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(completed));

        MaintenanceWindowRun saved = underTest.completeRun(ACCOUNT_ID, 99L, task.getId(), null);

        assertThat(saved).isSameAs(completed);
        verify(runRepository, never()).saveAndFlush(completed);
    }

    @Test
    void completeRunRejectsConflictingTerminalStatus() {
        MaintenanceWindowRun failed = priorRun(MaintenanceRunStatus.FAILED);
        failed.setId(99L);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(failed));

        assertThatThrownBy(() -> underTest.completeRun(ACCOUNT_ID, 99L, task.getId(), null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Run 99 cannot transition from FAILED to COMPLETED");
    }

    @Test
    void lateOutcomeForCancelledRunIsRejected() {
        MaintenanceWindowRun cancelled = priorRun(MaintenanceRunStatus.CANCELLED);
        cancelled.setId(99L);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(cancelled));

        assertThatThrownBy(() -> underTest.completeRun(ACCOUNT_ID, 99L, task.getId(), null))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Run 99 cannot transition from CANCELLED to COMPLETED");
    }

    @Test
    void failRunMarksFailedAndCompletesOneShotWhenRetriesExhausted() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        oneShot.setRetryWithinOccurrence(true);
        oneShot.setMaxAttemptsPerOccurrence(1);
        MaintenanceWindowRun run = priorRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setAttemptCount(1);
        run.setMaintenanceWindowTask(oneShot);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, oneShot.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));
        when(taskRepository.completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED)).thenReturn(1);

        MaintenanceWindowRun saved = underTest.failRun(ACCOUNT_ID, 99L, oneShot.getId(), null, "boom");

        assertThat(saved.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(saved.getErrorDetail()).isEqualTo("boom");
        assertThat(saved.getWindowExecutionEnd()).isEqualTo(NOW);
        assertThat(saved.getUpdatedAt()).isEqualTo(NOW);
        verify(runRepository).saveAndFlush(argThat(r ->
                r.getStatus() == MaintenanceRunStatus.FAILED
                        && "boom".equals(r.getErrorDetail())
                        && r.getWindowExecutionEnd() == NOW
                        && r.getUpdatedAt() == NOW));
        verify(taskRepository).completeIfActive(oneShot.getId(), NOW, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
    }

    @Test
    void failRunKeepsOneShotActiveWhenRetriesRemain() {
        MaintenanceWindowTask oneShot = task(MaintenanceTaskKind.ONE_SHOT);
        oneShot.setRetryWithinOccurrence(true);
        oneShot.setMaxAttemptsPerOccurrence(3);
        MaintenanceWindowRun run = priorRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setAttemptCount(1);
        run.setMaintenanceWindowTask(oneShot);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, oneShot.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(oneShot.getId(), ACCOUNT_ID)).thenReturn(Optional.of(oneShot));

        MaintenanceWindowRun saved = underTest.failRun(ACCOUNT_ID, 99L, oneShot.getId(), null, "boom");

        assertThat(saved.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        verify(taskRepository, never()).completeIfActive(anyLong(), anyLong(), any(), any());
    }

    @Test
    void failRunIsIdempotentWhenAlreadyFailed() {
        MaintenanceWindowRun failed = priorRun(MaintenanceRunStatus.FAILED);
        failed.setId(99L);
        failed.setErrorDetail("original");
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(failed));

        MaintenanceWindowRun saved = underTest.failRun(ACCOUNT_ID, 99L, task.getId(), null, "retry detail");

        assertThat(saved).isSameAs(failed);
        assertThat(saved.getErrorDetail()).isEqualTo("original");
        verify(runRepository, never()).saveAndFlush(failed);
    }

    @Test
    void failRunRejectsConflictingTerminalStatus() {
        MaintenanceWindowRun completed = priorRun(MaintenanceRunStatus.COMPLETED);
        completed.setId(99L);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(completed));

        assertThatThrownBy(() -> underTest.failRun(ACCOUNT_ID, 99L, task.getId(), null, "boom"))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Run 99 cannot transition from COMPLETED to FAILED");
    }

    @Test
    void completeRunRejectsReportForAttemptThatIsNoLongerCurrent() {
        MaintenanceWindowRun redispatched = priorRun(MaintenanceRunStatus.RUNNING);
        redispatched.setId(99L);
        redispatched.setAttemptCount(2);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(redispatched));

        assertThatThrownBy(() -> underTest.completeRun(ACCOUNT_ID, 99L, task.getId(), 1))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Outcome COMPLETED reported for attempt 1 of run 99, but the run is on attempt 2");
        assertThat(redispatched.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        verify(runRepository, never()).saveAndFlush(any(MaintenanceWindowRun.class));
    }

    @Test
    void failRunRejectsLateReportForExpiredAttemptInsteadOfTreatingItAsIdempotent() {
        MaintenanceWindowRun failedRetry = priorRun(MaintenanceRunStatus.FAILED);
        failedRetry.setId(99L);
        failedRetry.setAttemptCount(2);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(failedRetry));

        assertThatThrownBy(() -> underTest.failRun(ACCOUNT_ID, 99L, task.getId(), 1, "late"))
                .isInstanceOf(ConflictException.class)
                .hasMessage("Outcome FAILED reported for attempt 1 of run 99, but the run is on attempt 2");
    }

    @Test
    void completeRunAppliesReportForCurrentAttempt() {
        MaintenanceWindowRun run = priorRun(MaintenanceRunStatus.RUNNING);
        run.setId(99L);
        run.setAttemptCount(2);
        when(runRepository.findByIdAndMaintenanceWindowTaskIdAndAccountId(99L, task.getId(), ACCOUNT_ID))
                .thenReturn(Optional.of(run));
        when(taskRepository.findByIdAndAccountId(task.getId(), ACCOUNT_ID)).thenReturn(Optional.of(task));

        MaintenanceWindowRun saved = underTest.completeRun(ACCOUNT_ID, 99L, task.getId(), 2);

        assertThat(saved.getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
    }

    @Test
    void policyRevisionFormatsScheduleIdAndVersion() {
        assertThat(MaintenanceWindowRunService.policyRevision(schedule)).isEqualTo("42:v3");
    }

    private MaintenanceWindowTask task(MaintenanceTaskKind taskKind) {
        MaintenanceWindowTask entity = new MaintenanceWindowTask();
        entity.setId(7L);
        entity.setAccountId(ACCOUNT_ID);
        entity.setResourceCrn("crn:cdp:datalake:us-west-1:acc-1:datalake:dl-1");
        entity.setEnvironmentCrn("crn:cdp:environments:us-west-1:acc-1:environment:env-1");
        entity.setTaskType("TASK_A");
        entity.setWorkItemId("task-a");
        entity.setTaskKind(taskKind);
        entity.setStatus(MaintenanceTaskStatus.ACTIVE);
        entity.setRetryWithinOccurrence(false);
        entity.setMaxAttemptsPerOccurrence(1);
        return entity;
    }

    private MaintenanceWindowSchedule schedule() {
        MaintenanceWindowSchedule entity = new MaintenanceWindowSchedule();
        entity.setId(42L);
        entity.setVersion(3);
        return entity;
    }

    private MaintenanceWindowRun priorRun(MaintenanceRunStatus status) {
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setMaintenanceWindowTask(task);
        run.setAccountId(task.getAccountId());
        run.setResourceCrn(task.getResourceCrn());
        run.setWindowStart(WINDOW_START);
        run.setWindowEnd(WINDOW_END);
        run.setStatus(status);
        run.setAttemptCount(1);
        return run;
    }

    private MaintenanceWindowRun staleRun(MaintenanceRunStatus status) {
        MaintenanceWindowRun run = priorRun(status);
        run.setUpdatedAt(NOW - 60_000L);
        return run;
    }
}
