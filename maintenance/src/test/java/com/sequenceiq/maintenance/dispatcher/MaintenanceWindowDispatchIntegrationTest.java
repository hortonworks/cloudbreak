package com.sequenceiq.maintenance.dispatcher;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.DayOfWeek;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskDependencyRequest;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskRequest;
import com.sequenceiq.maintenance.api.v1.task.model.request.ReportMaintenanceWindowRunOutcomeRequest;
import com.sequenceiq.maintenance.api.v1.task.model.request.UpdateMaintenanceWindowTaskRequest;
import com.sequenceiq.maintenance.dispatcher.model.MaintenanceTaskSubmitterDispatchResult;
import com.sequenceiq.maintenance.dispatcher.model.MaintenanceTaskSubmitterOutcome;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSkip;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;
import com.sequenceiq.maintenance.exception.ConflictException;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowScheduleRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowSkipRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowTaskRepository;
import com.sequenceiq.maintenance.service.MaintenanceOccurrenceCalculator;
import com.sequenceiq.maintenance.service.MaintenanceWindowRunConverter;
import com.sequenceiq.maintenance.service.MaintenanceWindowRunReportService;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleEligibilityService;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskConverter;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskRegistrationTxService;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskRunStatusResolver;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskService;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskValidator;
import com.sequenceiq.maintenance.service.model.WindowOccurrence;
import com.sequenceiq.maintenance.util.MaintenanceTaskResourceScope;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;

/**
 * End-to-end wiring of the maintenance-window dispatch engine: register a task through the real service, seed an
 * effective schedule, drive {@link MaintenanceWindowDispatchTickService#tick()} against a fixed {@link Clock}, stub the
 * submitter seam ({@link MaintenanceTaskSubmitterClient}) and assert the resulting {@code maintenance_window_run} state.
 * Only the remote submitter HTTP call is mocked; eligibility, occurrence resolution, the dispatch evaluator and the run
 * lifecycle are the real beans.
 * <p>
 * All three submitter outcomes are exercised against the real schema: {@code ASYNC_ACCEPTED} (run stays RUNNING, then
 * the real {@link MaintenanceWindowRunReportService#reportOutcome} callback completes/fails it), {@code SYNC_COMPLETED}
 * and submitter {@code FAILED} (the dispatcher's own {@code applySubmitterOutcome} persists the terminal state in a
 * second transaction). Because {@code tick()} intentionally swallows per-task exceptions, {@link #assertNoTickErrors()}
 * runs after every test so a dispatch step that throws and is logged cannot pass unnoticed.
 */
@MaintenanceJpaTest
@Import({
        MaintenanceWindowDispatchTickService.class,
        MaintenanceWindowTaskDispatchEvaluator.class,
        MaintenanceWindowRunService.class,
        MaintenanceWindowScheduleEligibilityService.class,
        MaintenanceOccurrenceCalculator.class,
        MaintenanceTaskResourceScope.class,
        MaintenanceWindowRunReportService.class,
        MaintenanceWindowRunConverter.class,
        MaintenanceWindowTaskService.class,
        MaintenanceWindowTaskRegistrationTxService.class,
        MaintenanceWindowTaskValidator.class,
        MaintenanceWindowTaskConverter.class
})
@Sql(scripts = "/sql/maintenance_window_task_one_active_per_work_item.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MaintenanceWindowDispatchIntegrationTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String ACTOR = "crn:altus:iam:us-west-1:acc-1:user:1";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String FREEIPA_CRN = "crn:cdp:freeipa:us-west-1:acc-1:freeipa:ipa-1";

    private static final String TASK_TYPE = "SECRET_ROTATION";

    // WEEKLY SUNDAY 02:00 UTC / 120 min: the occurrence is [Sun 02:00, Sun 04:00) UTC on 2026-01-04.
    private static final long IN_WINDOW = Instant.parse("2026-01-04T02:30:00Z").toEpochMilli();

    // Half-open occurrence boundaries: windowStart is inclusive, windowEnd is exclusive.
    private static final long AT_WINDOW_START = Instant.parse("2026-01-04T02:00:00Z").toEpochMilli();

    private static final long AT_WINDOW_END = Instant.parse("2026-01-04T04:00:00Z").toEpochMilli();

    // Sunday 10:30: inside a tenant 10:00-12:00 window but outside the resource 02:00-04:00 window.
    private static final long TENANT_WINDOW_OPEN = Instant.parse("2026-01-04T10:30:00Z").toEpochMilli();

    private static final long WITHIN_COOLDOWN = Instant.parse("2026-01-04T02:35:00Z").toEpochMilli();

    private static final long AFTER_COOLDOWN = Instant.parse("2026-01-04T02:50:00Z").toEpochMilli();

    private static final long OUTSIDE_WINDOW = Instant.parse("2026-01-04T05:00:00Z").toEpochMilli();

    // The following week's occurrence of the WEEKLY SUNDAY 02:00 schedule: [Sun 2026-01-11 02:00, 04:00).
    private static final long NEXT_WINDOW = Instant.parse("2026-01-11T02:30:00Z").toEpochMilli();

    @Autowired
    private MaintenanceWindowDispatchTickService dispatchTickService;

    @Autowired
    private MaintenanceWindowTaskService taskService;

    @Autowired
    private MaintenanceWindowRunReportService runReportService;

    @Autowired
    private MaintenanceOccurrenceCalculator occurrenceCalculator;

    @Autowired
    private MaintenanceWindowTaskRepository taskRepository;

    @Autowired
    private MaintenanceWindowRunRepository runRepository;

    @Autowired
    private MaintenanceWindowScheduleRepository scheduleRepository;

    @Autowired
    private MaintenanceWindowSkipRepository skipRepository;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private MaintenanceTaskSubmitterClient submitterClient;

    // Run-status derivation has its own unit test (MaintenanceWindowTaskRunStatusResolverTest); mock it here so this
    // dispatch slice doesn't need the run-status dependency graph, which it never exercises.
    @MockitoBean
    private MaintenanceWindowTaskRunStatusResolver runStatusResolver;

    // Attached to the (process-wide) tick-service logger per test; relies on this class running its tests sequentially
    // (the default) - do not enable method-level parallel execution here or concurrent tests would share the appender.
    private ListAppender<ILoggingEvent> tickLogAppender;

    @BeforeEach
    void setUp() {
        runRepository.deleteAll();
        skipRepository.deleteAll();
        taskRepository.deleteAll();
        scheduleRepository.deleteAll();
        fixClock(IN_WINDOW);
        tickLogAppender = new ListAppender<>();
        tickLogAppender.start();
        ((Logger) LoggerFactory.getLogger(MaintenanceWindowDispatchTickService.class)).addAppender(tickLogAppender);
    }

    @AfterEach
    void assertNoTickErrors() {
        Logger tickLogger = (Logger) LoggerFactory.getLogger(MaintenanceWindowDispatchTickService.class);
        tickLogger.detachAppender(tickLogAppender);
        // tick() swallows per-task RuntimeExceptions and only logs them at ERROR; a dispatch step that throws (e.g. the
        // applySubmitterOutcome optimistic-lock regression) would otherwise leave every assertion green. Fail loudly.
        assertThat(tickLogAppender.list)
                .filteredOn(event -> event.getLevel() == Level.ERROR)
                .as("dispatcher tick logged ERROR(s): %s", tickLogAppender.list)
                .isEmpty();
    }

    // ----- A. dispatch + callback ----------------------------------------------------------------

    @Test
    void registerDispatchThenCompletedCallbackCompletesRunAndOneShotTask() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();
        MaintenanceWindowRun running = singleRun(taskId);
        assertThat(running.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(running.getAttemptCount()).isEqualTo(1);
        assertThat(taskStatus(taskId)).isEqualTo("ACTIVE");

        report(taskId, running.getId(), "COMPLETED", null);

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        assertThat(taskStatus(taskId)).isEqualTo("COMPLETED");
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void dispatchThenFailedCallbackMarksRunFailedWithErrorDetail() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "FAILED", "rotation failed");

        MaintenanceWindowRun failed = singleRun(taskId);
        assertThat(failed.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(failed.getErrorDetail()).isEqualTo("rotation failed");
    }

    // ----- A2. submitter terminal outcomes applied by the dispatcher (SYNC completion / invoke failure) ----------

    @Test
    void syncCompletedSubmitterCompletesRunAndOneShotTaskInOneTick() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptSync();

        dispatchTickService.tick();

        // No async callback: the submitter's HTTP 200 (SYNC_COMPLETED) completes the run and the ONE_SHOT task in-tick
        // via applySubmitterOutcome - the path that silently left the run RUNNING before the detached-run @Version fix.
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        assertThat(taskStatus(taskId)).isEqualTo("COMPLETED");
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void submitterInvokeFailureMarksRunFailedAndCompletesOneShot() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        submitterFails("submitter returned 500");

        dispatchTickService.tick();

        MaintenanceWindowRun run = singleRun(taskId);
        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(run.getErrorDetail()).isEqualTo("submitter returned 500");
        assertThat(taskStatus(taskId)).isEqualTo("COMPLETED");
    }

    @Test
    void submitterInvokeFailureDrivesRetryWithinOccurrence() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", true, 2, 0);
        submitterFails("submitter unreachable");

        dispatchTickService.tick();
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(singleRun(taskId).getAttemptCount()).isEqualTo(1);
        assertThat(taskStatus(taskId)).isEqualTo("ACTIVE");

        // A submitter-reported failure (not an async callback) is the real-world retry trigger; the next tick redispatches.
        dispatchTickService.tick();
        assertThat(singleRun(taskId).getAttemptCount()).isEqualTo(2);
        verify(submitterClient, times(2)).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void terminalCallbackDoesNotResurrectDeletedTask() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();
        Long runId = singleRun(taskId).getId();
        taskService.delete(ACCOUNT_ID, taskId, ACTOR);
        assertThat(taskStatus(taskId)).isEqualTo("DELETED");

        report(taskId, runId, "COMPLETED", null);

        // The in-flight run still completes, but the soft-deleted task must stay DELETED, not be resurrected to COMPLETED.
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        assertThat(taskStatus(taskId)).isEqualTo("DELETED");
    }

    @Test
    void inTickSyncCompletionDoesNotCompleteTaskDeletedDuringDispatch() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        // The task is deleted between the tick's snapshot and the submitter outcome applied in-tick (SYNC_COMPLETED).
        when(submitterClient.invokeExecuteCallback(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            taskService.delete(ACCOUNT_ID, taskId, ACTOR);
            return MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.SYNC_COMPLETED);
        });

        dispatchTickService.tick();

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        assertThat(taskStatus(taskId)).isEqualTo("DELETED");
    }

    @Test
    void inTickFailureDoesNotCompleteTaskDisabledDuringDispatch() {
        seedTenantSchedule();
        // ONE_SHOT, retry off: a submitter FAILED would normally complete the task; a DISABLED status must stand.
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        when(submitterClient.invokeExecuteCallback(any(), any(), any(), any(), any())).thenAnswer(invocation -> {
            disableTask(taskId);
            return MaintenanceTaskSubmitterDispatchResult.failed("boom");
        });

        dispatchTickService.tick();

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(taskStatus(taskId)).isEqualTo("DISABLED");
    }

    // ----- B. retry_within_occurrence & FAILED redispatch ----------------------------------------

    @Test
    void retryWithinOccurrenceRedispatchesFailedRunInSameWindow() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", true, 2, 0);
        acceptAsync();

        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "FAILED", "attempt 1 failed");
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);

        dispatchTickService.tick();
        MaintenanceWindowRun retried = singleRun(taskId);
        assertThat(retried.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(retried.getAttemptCount()).isEqualTo(2);

        report(taskId, retried.getId(), "COMPLETED", null);
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        verify(submitterClient, times(2)).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void retryExhaustedHitsRetryNotAllowedGateForEveryWindowTask() {
        seedTenantSchedule();
        // EVERY_WINDOW stays ACTIVE after terminal failure, so the post-exhaustion tick actually reaches the
        // evaluator's RETRY_NOT_ALLOWED gate (a ONE_SHOT task would self-complete and leave 0 ACTIVE tasks to evaluate).
        Long taskId = registerTask("secret-1", "EVERY_WINDOW", true, 2, 0, null);
        acceptAsync();

        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "FAILED", "attempt 1 failed");
        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "FAILED", "attempt 2 failed");
        assertThat(singleRun(taskId).getAttemptCount()).isEqualTo(2);

        // Attempts exhausted (2/2): RETRY_NOT_ALLOWED defers; no attempt 3, no new run row, task still ACTIVE.
        dispatchTickService.tick();

        MaintenanceWindowRun run = singleRun(taskId);
        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(run.getAttemptCount()).isEqualTo(2);
        assertThat(taskStatus(taskId)).isEqualTo("ACTIVE");
        verify(submitterClient, times(2)).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void retryDisabledHitsRetryNotAllowedGateForEveryWindowTask() {
        seedTenantSchedule();
        Long taskId = registerTask("secret-1", "EVERY_WINDOW", false, 1, 0, null);
        acceptAsync();

        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "FAILED", "failed");

        // Retry disabled: the still-ACTIVE EVERY_WINDOW task reaches RETRY_NOT_ALLOWED - no attempt 2.
        dispatchTickService.tick();

        assertThat(singleRun(taskId).getAttemptCount()).isEqualTo(1);
        assertThat(taskStatus(taskId)).isEqualTo("ACTIVE");
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void retryCooldownDefersRedispatchUntilCooldownElapses() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", true, 3, 10);
        acceptAsync();

        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "FAILED", "failed at 02:30");

        // Within the 10-minute cooldown: no redispatch.
        fixClock(WITHIN_COOLDOWN);
        dispatchTickService.tick();
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.FAILED);
        assertThat(singleRun(taskId).getAttemptCount()).isEqualTo(1);
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());

        // After the cooldown, still inside the window: redispatch as attempt 2.
        fixClock(AFTER_COOLDOWN);
        dispatchTickService.tick();
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(singleRun(taskId).getAttemptCount()).isEqualTo(2);
        verify(submitterClient, times(2)).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    // ----- C. skip-next & outside-window / no-schedule deferral ----------------------------------

    @Test
    void skippedOccurrenceRecordsSkippedRunWithoutDispatching() {
        MaintenanceWindowSchedule schedule = seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        seedSkipForCurrentOccurrence(schedule);

        dispatchTickService.tick();

        MaintenanceWindowRun run = singleRun(taskId);
        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.SKIPPED);
        assertThat(run.getSkipReason()).isEqualTo("SCHEDULE_OCCURRENCE_SKIPPED");
        verify(submitterClient, never()).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void outsideWindowDefersSilentlyWithNoRun() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        fixClock(OUTSIDE_WINDOW);

        dispatchTickService.tick();

        assertThat(runRepository.findByMaintenanceWindowTaskId(taskId)).isEmpty();
        verify(submitterClient, never()).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void noEffectiveScheduleDefersSilentlyWithNoRun() {
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);

        dispatchTickService.tick();

        assertThat(runRepository.findByMaintenanceWindowTaskId(taskId)).isEmpty();
        verify(submitterClient, never()).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    // ----- D. dedup / callback idempotency -----------------------------------------------------------------------

    @Test
    void secondTickInSameWindowDoesNotRedispatchRunningRun() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();
        dispatchTickService.tick();

        MaintenanceWindowRun run = singleRun(taskId);
        assertThat(run.getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(run.getAttemptCount()).isEqualTo(1);
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void everyWindowTaskIsNotRedispatchedAfterCompletedInSameWindow() {
        seedTenantSchedule();
        Long taskId = registerTask("secret-1", "EVERY_WINDOW", false, 1, 0, null);
        acceptAsync();

        dispatchTickService.tick();
        report(taskId, singleRun(taskId).getId(), "COMPLETED", null);
        // EVERY_WINDOW tasks are never completed; they stay ACTIVE for the next window.
        assertThat(taskStatus(taskId)).isEqualTo("ACTIVE");

        dispatchTickService.tick();

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void reportOutcomeIsIdempotentThenRejectsConflictingTerminalTransition() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();
        dispatchTickService.tick();
        Long runId = singleRun(taskId).getId();

        report(taskId, runId, "COMPLETED", null);
        report(taskId, runId, "COMPLETED", null);
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);

        assertThatThrownBy(() -> report(taskId, runId, "FAILED", "late failure"))
                .isInstanceOf(ConflictException.class);
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
    }

    // ----- E. dependency ordering --------------------------------------------------------------------------------

    @Test
    void dependentDefersUntilPrerequisiteCompletesThenDispatches() {
        seedTenantSchedule();
        Long prerequisite = registerOneShotTask("secret-a", false, 1, 0);
        Long dependent = registerTask("secret-b", "ONE_SHOT", false, 1, 0, dependency("secret-a"));
        acceptAsync();

        dispatchTickService.tick();
        // Prerequisite dispatched (RUNNING); dependent defers silently until its prerequisite COMPLETES.
        assertThat(singleRun(prerequisite).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(runRepository.findByMaintenanceWindowTaskId(dependent)).isEmpty();

        report(prerequisite, singleRun(prerequisite).getId(), "COMPLETED", null);
        dispatchTickService.tick();

        assertThat(singleRun(dependent).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
    }

    @Test
    void dependentSkippedWhenPrerequisiteTerminallyFailed() {
        seedTenantSchedule();
        Long prerequisite = registerOneShotTask("secret-a", false, 1, 0);
        Long dependent = registerTask("secret-b", "ONE_SHOT", false, 1, 0, dependency("secret-a"));
        acceptAsync();

        dispatchTickService.tick();
        report(prerequisite, singleRun(prerequisite).getId(), "FAILED", "prerequisite failed");

        dispatchTickService.tick();

        MaintenanceWindowRun dependentRun = singleRun(dependent);
        assertThat(dependentRun.getStatus()).isEqualTo(MaintenanceRunStatus.SKIPPED);
        assertThat(dependentRun.getSkipReason()).isEqualTo("DEPENDENCY_FAILED");
    }

    // ----- F. scope precedence (resource > environment > tenant) -------------------------------------------------

    @Test
    void resourceScopeScheduleWinsOverTenantForDispatch() {
        // DATAHUB-scope schedule brackets IN_WINDOW (Sun 02:30); the tenant schedule's window (10:00) is closed then.
        MaintenanceWindowSchedule datahub =
                seedWeeklySchedule(MaintenanceScopeType.DATAHUB, DATAHUB_CRN, "dh-weekly", DayOfWeek.SUNDAY, "02:00", 120);
        seedWeeklySchedule(MaintenanceScopeType.TENANT, ACCOUNT_ID, "tenant-weekly", DayOfWeek.SUNDAY, "10:00", 120);
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();

        // Dispatch happened against the resource-scope schedule (its window is open at 02:30; the tenant window is not).
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(singleRun(taskId).getPolicyRevision()).startsWith(datahub.getId() + ":");
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void environmentScopeScheduleWinsOverTenantForDispatch() {
        // ENVIRONMENT-scope schedule is open at 02:30; the tenant schedule (10:00) is closed then.
        MaintenanceWindowSchedule environment =
                seedWeeklySchedule(MaintenanceScopeType.ENVIRONMENT, ENV_CRN, "env-weekly", DayOfWeek.SUNDAY, "02:00", 120);
        seedWeeklySchedule(MaintenanceScopeType.TENANT, ACCOUNT_ID, "tenant-weekly", DayOfWeek.SUNDAY, "10:00", 120);
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(singleRun(taskId).getPolicyRevision()).startsWith(environment.getId() + ":");
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void resourceScopeScheduleWinsOverEnvironmentForDispatch() {
        // Resource (DATAHUB) is open at 02:30; the environment schedule (10:00) is closed then - resource must win.
        MaintenanceWindowSchedule datahub =
                seedWeeklySchedule(MaintenanceScopeType.DATAHUB, DATAHUB_CRN, "dh-weekly", DayOfWeek.SUNDAY, "02:00", 120);
        seedWeeklySchedule(MaintenanceScopeType.ENVIRONMENT, ENV_CRN, "env-weekly", DayOfWeek.SUNDAY, "10:00", 120);
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(singleRun(taskId).getPolicyRevision()).startsWith(datahub.getId() + ":");
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void moreSpecificScheduleWinsOutrightEvenWhenItsWindowIsClosed() {
        seedWeeklySchedule(MaintenanceScopeType.DATAHUB, DATAHUB_CRN, "dh-weekly", DayOfWeek.SUNDAY, "02:00", 120);
        seedWeeklySchedule(MaintenanceScopeType.TENANT, ACCOUNT_ID, "tenant-weekly", DayOfWeek.SUNDAY, "10:00", 120);
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        fixClock(TENANT_WINDOW_OPEN);

        dispatchTickService.tick();

        // The DATAHUB schedule wins outright; its window is closed at 10:30, so nothing dispatches and the open
        // tenant window is never consulted (most-specific-scope-wins, no merge).
        assertThat(runRepository.findByMaintenanceWindowTaskId(taskId)).isEmpty();
        verify(submitterClient, never()).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    // ----- G. recurrence variety & half-open occurrence boundaries -----------------------------------------------

    @Test
    void cronScheduleDispatchesWhenOccurrenceOpen() {
        // Quartz cron: Sundays at 02:00 → occurrence [Sun 02:00, Sun 04:00) matches IN_WINDOW (Sun 02:30).
        seedCronTenantSchedule("0 0 2 ? * SUN *", 120);
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();

        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void dispatchesAtExactWindowStartInclusiveLowerBound() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();
        fixClock(AT_WINDOW_START);

        dispatchTickService.tick();

        // now == windowStart: the half-open [start, end) occurrence includes it, so the task dispatches.
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void doesNotDispatchAtExactWindowEndExclusiveUpperBound() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        fixClock(AT_WINDOW_END);

        dispatchTickService.tick();

        // now == windowEnd: the half-open occurrence excludes it, so there is no active occurrence and no dispatch.
        assertThat(runRepository.findByMaintenanceWindowTaskId(taskId)).isEmpty();
        verify(submitterClient, never()).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    // ----- H. implicit platform ordering (FreeIPA → Datalake → Datahub, no explicit depends_on) ------------------

    @Test
    void datahubTaskDefersBehindImplicitFreeipaPrerequisiteUntilItCompletes() {
        seedTenantSchedule();
        // Same environment, no explicit depends_on: FreeIPA (tier 0) implicitly orders before Datahub (tier 2).
        Long freeipa = registerTask("secret-ipa", FREEIPA_CRN, "freeipa", "EVERY_WINDOW", false, 1, 0, null);
        Long datahub = registerTask("secret-dh", DATAHUB_CRN, "cloudbreak", "ONE_SHOT", false, 1, 0, null);
        acceptAsync();

        dispatchTickService.tick();
        // FreeIPA dispatches; the Datahub task defers silently (IMPLICIT_PLATFORM_ORDERING writes no run row).
        assertThat(singleRun(freeipa).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(runRepository.findByMaintenanceWindowTaskId(datahub)).isEmpty();

        report(freeipa, singleRun(freeipa).getId(), "COMPLETED", null);
        dispatchTickService.tick();

        // The FreeIPA prerequisite is COMPLETED in the same window, so the Datahub task is released.
        assertThat(singleRun(datahub).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);
        assertThat(singleRun(freeipa).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
    }

    // ----- I. window end: no new dispatch, in-flight run still completes -----------------------------------------

    @Test
    void inFlightRunningRunCompletesViaCallbackAfterWindowEndWithoutNewDispatch() {
        seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        acceptAsync();

        dispatchTickService.tick();
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);

        // Window has ended: a further tick starts no new work, and the in-flight RUNNING run is left untouched.
        fixClock(OUTSIDE_WINDOW);
        dispatchTickService.tick();
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.RUNNING);

        // The async callback still completes the run even though the window has closed.
        report(taskId, singleRun(taskId).getId(), "COMPLETED", null);
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.COMPLETED);
        verify(submitterClient, times(1)).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    // ----- J. cross-window behavior (dedup key is per-occurrence, not per-task) ----------------------------------

    @Test
    void everyWindowTaskGetsFreshRunInTheNextOccurrence() {
        seedTenantSchedule();
        Long taskId = registerTask("secret-1", "EVERY_WINDOW", false, 1, 0, null);
        acceptAsync();

        dispatchTickService.tick();
        Long firstRunId = singleRun(taskId).getId();
        report(taskId, firstRunId, "COMPLETED", null);

        // Next weekly occurrence (the following Sunday): a COMPLETED prior-occurrence run must not block a new dispatch.
        fixClock(NEXT_WINDOW);
        dispatchTickService.tick();

        List<MaintenanceWindowRun> runs = runRepository.findByMaintenanceWindowTaskId(taskId);
        assertThat(runs).hasSize(2);
        assertThat(runs).anyMatch(r -> r.getId().equals(firstRunId) && r.getStatus() == MaintenanceRunStatus.COMPLETED);
        assertThat(runs).anyMatch(r -> !r.getId().equals(firstRunId) && r.getStatus() == MaintenanceRunStatus.RUNNING);
        verify(submitterClient, times(2)).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    @Test
    void oneShotTaskSkippedInOneWindowStillDispatchesInTheNext() {
        MaintenanceWindowSchedule schedule = seedTenantSchedule();
        Long taskId = registerOneShotTask("secret-1", false, 1, 0);
        seedSkipForCurrentOccurrence(schedule);
        acceptAsync();

        dispatchTickService.tick();
        assertThat(singleRun(taskId).getStatus()).isEqualTo(MaintenanceRunStatus.SKIPPED);
        // A skipped occurrence must not complete the ONE_SHOT task; it stays ACTIVE for the next window.
        assertThat(taskStatus(taskId)).isEqualTo("ACTIVE");

        fixClock(NEXT_WINDOW);
        dispatchTickService.tick();

        List<MaintenanceWindowRun> runs = runRepository.findByMaintenanceWindowTaskId(taskId);
        assertThat(runs).hasSize(2);
        assertThat(runs).anyMatch(r -> r.getStatus() == MaintenanceRunStatus.SKIPPED);
        assertThat(runs).anyMatch(r -> r.getStatus() == MaintenanceRunStatus.RUNNING);
        verify(submitterClient).invokeExecuteCallback(any(), any(), any(), any(), any());
    }

    // ----- K. dispatch ordering (priority DESC) ------------------------------------------------------------------

    @Test
    void dispatchesHigherPriorityTaskBeforeLowerPriorityInSameTick() {
        seedTenantSchedule();
        // Registered out of priority order; all three dispatch in one tick (same DATAHUB scope, no deps/implicit tier).
        registerPrioritizedTask("secret-mid", 200);
        registerPrioritizedTask("secret-high", 300);
        registerPrioritizedTask("secret-low", 100);
        acceptAsync();

        dispatchTickService.tick();

        // findByStatusOrderByPriorityDescCreatedAtAsc drives dispatch order: priority 300 -> 200 -> 100.
        InOrder inOrder = inOrder(submitterClient);
        inOrder.verify(submitterClient)
                .invokeExecuteCallback(argThat(t -> "secret-high".equals(t.getWorkItemId())), any(), any(), any(), any());
        inOrder.verify(submitterClient)
                .invokeExecuteCallback(argThat(t -> "secret-mid".equals(t.getWorkItemId())), any(), any(), any(), any());
        inOrder.verify(submitterClient)
                .invokeExecuteCallback(argThat(t -> "secret-low".equals(t.getWorkItemId())), any(), any(), any(), any());
    }

    // ----- helpers ------------------------------------------------------------------------------------------------

    private void registerPrioritizedTask(String workItemId, int priority) {
        MaintenanceWindowTaskRequest request = new MaintenanceWindowTaskRequest();
        request.setResourceCrn(DATAHUB_CRN);
        request.setEnvironmentCrn(ENV_CRN);
        request.setTaskType(TASK_TYPE);
        request.setWorkItemId(workItemId);
        request.setTaskKind("ONE_SHOT");
        request.setSubmitterService("cloudbreak");
        request.setExecutionRef(Map.of("submitter_service", "cloudbreak", "execute_path", "/api/v1/internal/maintenance-tasks/execute"));
        request.setTaskPayload(Map.of("secretId", workItemId));
        request.setPriority(priority);
        request.setRetryWithinOccurrence(false);
        request.setMaxAttemptsPerOccurrence(1);
        taskService.register(request, ACCOUNT_ID, ACTOR);
    }

    private void fixClock(long epochMillis) {
        lenient().when(clock.getCurrentTimeMillis()).thenReturn(epochMillis);
        lenient().when(clock.getCurrentInstant()).thenReturn(Instant.ofEpochMilli(epochMillis));
    }

    private void acceptAsync() {
        when(submitterClient.invokeExecuteCallback(any(), any(), any(), any(), any()))
                .thenReturn(MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.ASYNC_ACCEPTED));
    }

    private void acceptSync() {
        when(submitterClient.invokeExecuteCallback(any(), any(), any(), any(), any()))
                .thenReturn(MaintenanceTaskSubmitterDispatchResult.success(MaintenanceTaskSubmitterOutcome.SYNC_COMPLETED));
    }

    private void submitterFails(String errorDetail) {
        when(submitterClient.invokeExecuteCallback(any(), any(), any(), any(), any()))
                .thenReturn(MaintenanceTaskSubmitterDispatchResult.failed(errorDetail));
    }

    private MaintenanceWindowSchedule seedTenantSchedule() {
        return seedWeeklySchedule(MaintenanceScopeType.TENANT, ACCOUNT_ID, "tenant-weekly", DayOfWeek.SUNDAY, "02:00", 120);
    }

    private MaintenanceWindowSchedule seedWeeklySchedule(MaintenanceScopeType scopeType, String scopeId, String name,
            DayOfWeek dayOfWeek, String startLocalTime, int durationMinutes) {
        MaintenanceWindowSchedule schedule = baseSchedule(scopeType, scopeId, name);
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setDayOfWeek(dayOfWeek);
        schedule.setStartLocalTime(startLocalTime);
        schedule.setDurationMinutes(durationMinutes);
        return scheduleRepository.save(schedule);
    }

    private MaintenanceWindowSchedule seedCronTenantSchedule(String cronExpression, int durationMinutes) {
        MaintenanceWindowSchedule schedule = baseSchedule(MaintenanceScopeType.TENANT, ACCOUNT_ID, "tenant-cron");
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.CRON);
        schedule.setCronExpression(cronExpression);
        schedule.setDurationMinutes(durationMinutes);
        return scheduleRepository.save(schedule);
    }

    private MaintenanceWindowSchedule baseSchedule(MaintenanceScopeType scopeType, String scopeId, String name) {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setAccountId(ACCOUNT_ID);
        schedule.setName(name);
        schedule.setScopeType(scopeType);
        schedule.setScopeId(scopeId);
        schedule.setTimezone("UTC");
        schedule.setArchived(false);
        schedule.setCreatedAt(IN_WINDOW);
        schedule.setUpdatedAt(IN_WINDOW);
        schedule.setCreatedBy(ACTOR);
        schedule.setUpdatedBy(ACTOR);
        return schedule;
    }

    private void seedSkipForCurrentOccurrence(MaintenanceWindowSchedule schedule) {
        WindowOccurrence occurrence = occurrenceCalculator.findOccurrenceContaining(schedule, IN_WINDOW).orElseThrow();
        MaintenanceWindowSkip skip = new MaintenanceWindowSkip();
        skip.setMaintenanceWindowSchedule(schedule);
        skip.setWindowStart(occurrence.windowStart());
        skip.setWindowEnd(occurrence.windowEnd());
        skip.setTimezone("UTC");
        skip.setCreatedAt(IN_WINDOW);
        skip.setCreatedBy(ACTOR);
        skipRepository.save(skip);
    }

    private Long registerOneShotTask(String workItemId, boolean retryWithinOccurrence, int maxAttempts, int cooldownMinutes) {
        return registerTask(workItemId, "ONE_SHOT", retryWithinOccurrence, maxAttempts, cooldownMinutes, null);
    }

    private Long registerTask(String workItemId, String taskKind, boolean retryWithinOccurrence, int maxAttempts,
            int cooldownMinutes, MaintenanceWindowTaskDependencyRequest dependsOn) {
        return registerTask(workItemId, DATAHUB_CRN, "cloudbreak", taskKind, retryWithinOccurrence, maxAttempts, cooldownMinutes, dependsOn);
    }

    private Long registerTask(String workItemId, String resourceCrn, String submitterService, String taskKind,
            boolean retryWithinOccurrence, int maxAttempts, int cooldownMinutes, MaintenanceWindowTaskDependencyRequest dependsOn) {
        MaintenanceWindowTaskRequest request = new MaintenanceWindowTaskRequest();
        request.setResourceCrn(resourceCrn);
        request.setEnvironmentCrn(ENV_CRN);
        request.setTaskType(TASK_TYPE);
        request.setWorkItemId(workItemId);
        request.setTaskKind(taskKind);
        request.setSubmitterService(submitterService);
        request.setExecutionRef(Map.of("submitter_service", submitterService, "execute_path", "/api/v1/internal/maintenance-tasks/execute"));
        request.setTaskPayload(Map.of("secretId", workItemId));
        request.setRetryWithinOccurrence(retryWithinOccurrence);
        request.setMaxAttemptsPerOccurrence(maxAttempts);
        request.setRetryCooldownMinutes(cooldownMinutes);
        request.setDependsOn(dependsOn);
        return taskService.register(request, ACCOUNT_ID, ACTOR).response().getId();
    }

    private MaintenanceWindowTaskDependencyRequest dependency(String workItemId) {
        MaintenanceWindowTaskDependencyRequest dependsOn = new MaintenanceWindowTaskDependencyRequest();
        dependsOn.setResourceCrn(DATAHUB_CRN);
        dependsOn.setTaskType(TASK_TYPE);
        dependsOn.setWorkItemId(workItemId);
        return dependsOn;
    }

    private void report(Long taskId, Long runId, String status, String errorDetail) {
        ReportMaintenanceWindowRunOutcomeRequest request = new ReportMaintenanceWindowRunOutcomeRequest();
        request.setStatus(status);
        request.setErrorDetail(errorDetail);
        runReportService.reportOutcome(ACCOUNT_ID, taskId, runId, request);
    }

    private MaintenanceWindowRun singleRun(Long taskId) {
        List<MaintenanceWindowRun> runs = runRepository.findByMaintenanceWindowTaskId(taskId);
        assertThat(runs).hasSize(1);
        return runs.get(0);
    }

    private String taskStatus(Long taskId) {
        MaintenanceWindowTask task = taskRepository.findById(taskId).orElseThrow();
        return task.getStatus().name();
    }

    private void disableTask(Long taskId) {
        UpdateMaintenanceWindowTaskRequest request = new UpdateMaintenanceWindowTaskRequest();
        request.setStatus("DISABLED");
        taskService.update(ACCOUNT_ID, taskId, request, ACTOR);
    }
}
