package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSkip;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowSkipRepository;
import com.sequenceiq.maintenance.service.model.MaintenanceWindowResourceIdentity;
import com.sequenceiq.maintenance.service.model.WindowOccurrence;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowTaskRunStatusTxResolverTest {

    private static final long NOW = 1_735_689_600_000L;

    private static final long CURRENT_WINDOW_START = NOW - 600_000L;

    private static final long NEXT_WINDOW_START = NOW + 3_600_000L;

    private static final long SCHEDULE_ID = 10L;

    private static final long TASK_ID = 1L;

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String OTHER_RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-2";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    @Mock
    private MaintenanceWindowScheduleEligibilityService eligibilityService;

    @Mock
    private MaintenanceOccurrenceCalculator occurrenceCalculator;

    @Mock
    private MaintenanceWindowRunRepository runRepository;

    @Mock
    private MaintenanceWindowSkipRepository skipRepository;

    @Mock
    private Clock clock;

    @InjectMocks
    private MaintenanceWindowTaskRunStatusTxResolver underTest;

    private MaintenanceWindowSchedule schedule;

    @BeforeEach
    void setUp() {
        schedule = new MaintenanceWindowSchedule();
        schedule.setId(SCHEDULE_ID);
        lenient().when(clock.getCurrentTimeMillis()).thenReturn(NOW);
    }

    @Test
    void notStartedWhenNoApplicableSchedule() {
        when(eligibilityService.resolveEffectiveSchedule(any())).thenReturn(Optional.empty());

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.NOT_STARTED);
        verify(occurrenceCalculator, never()).findOccurrenceContaining(any(), anyLong());
    }

    @Test
    void inProgressWhenCurrentWindowRunIsRunning() {
        currentWindowActive();
        latestRun(TASK_ID, MaintenanceRunStatus.RUNNING, CURRENT_WINDOW_START);

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.IN_PROGRESS);
    }

    @Test
    void completedWhenCurrentWindowRunCompleted() {
        currentWindowActive();
        latestRun(TASK_ID, MaintenanceRunStatus.COMPLETED, CURRENT_WINDOW_START);

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.COMPLETED);
    }

    @Test
    void failedWhenCurrentWindowRunFailed() {
        currentWindowActive();
        latestRun(TASK_ID, MaintenanceRunStatus.FAILED, CURRENT_WINDOW_START);

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.FAILED);
    }

    @Test
    void cancelledRunShowsCancelled() {
        // A reconciler-cancelled (interrupted) run surfaces as its own CANCELLED display state, distinct from FAILED.
        currentWindowActive();
        latestRun(TASK_ID, MaintenanceRunStatus.CANCELLED, CURRENT_WINDOW_START);

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.CANCELLED);
    }

    @Test
    void skippedWhenCurrentWindowHasNoRunButIsSkipped() {
        currentWindowActive();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID)).thenReturn(Optional.empty());
        when(skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(any(), any()))
                .thenReturn(List.of(skip(SCHEDULE_ID, CURRENT_WINDOW_START)));

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.SKIPPED);
    }

    @Test
    void notStartedWhenCurrentWindowHasNoRunAndNoSkip() {
        currentWindowActive();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID)).thenReturn(Optional.empty());

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.NOT_STARTED);
    }

    @Test
    void betweenWindowsShowsMostRecentPastRunWhenNextNotSkipped() {
        // No window in progress, a past run exists and the next window is not skipped: the last outcome stays visible.
        betweenWindows();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID))
                .thenReturn(Optional.of(run(MaintenanceRunStatus.COMPLETED, CURRENT_WINDOW_START)));

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.COMPLETED);
    }

    @Test
    void betweenWindowsSkippedWhenNextIsSkippedEvenWithPastRun() {
        // The user skipped the upcoming window: forward-looking intent wins over the previous window's COMPLETED.
        betweenWindows();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID))
                .thenReturn(Optional.of(run(MaintenanceRunStatus.COMPLETED, CURRENT_WINDOW_START)));
        when(skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(any(), any()))
                .thenReturn(List.of(skip(SCHEDULE_ID, NEXT_WINDOW_START)));

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.SKIPPED);
    }

    @Test
    void betweenWindowsSkippedWhenTaskNeverRanAndNextIsSkipped() {
        betweenWindows();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID)).thenReturn(Optional.empty());
        when(skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(any(), any()))
                .thenReturn(List.of(skip(SCHEDULE_ID, NEXT_WINDOW_START)));

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.SKIPPED);
    }

    @Test
    void betweenWindowsStaleRunningShowsNotStartedInsteadOfInProgress() {
        // A RUNNING run from a past window with no active window now is stale: IN_PROGRESS would stick forever.
        betweenWindows();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID))
                .thenReturn(Optional.of(run(MaintenanceRunStatus.RUNNING, CURRENT_WINDOW_START)));

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.NOT_STARTED);
    }

    @Test
    void betweenWindowsNotStartedWhenTaskNeverRanAndNextNotSkipped() {
        betweenWindows();
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID)).thenReturn(Optional.empty());

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.NOT_STARTED);
    }

    @Test
    void notStartedWhenScheduleHasNoCurrentOrUpcomingOccurrenceAndTaskNeverRan() {
        when(eligibilityService.resolveEffectiveSchedule(any())).thenReturn(Optional.of(schedule));
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW)).thenReturn(Optional.empty());
        when(occurrenceCalculator.findNextUpcomingOccurrence(schedule, NOW)).thenReturn(Optional.empty());
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID)).thenReturn(Optional.empty());

        assertThat(underTest.derive(task(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.NOT_STARTED);
    }

    @Test
    void deriveAllReturnsEmptyForEmptyInput() {
        assertThat(underTest.deriveAll(List.of())).isEmpty();
    }

    @Test
    void deriveAllResolvesSharedScheduleOnceAndMapsEachTaskStatus() {
        // Two tasks on the same (resource, environment) must resolve the schedule once, then each gets its own run.
        when(eligibilityService.resolveEffectiveSchedule(any())).thenReturn(Optional.of(schedule));
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW))
                .thenReturn(Optional.of(new WindowOccurrence(CURRENT_WINDOW_START, NOW + 600_000L)));
        when(occurrenceCalculator.findNextUpcomingOccurrence(schedule, NOW)).thenReturn(Optional.empty());
        when(runRepository.findLatestPerTask(List.of(1L, 2L))).thenReturn(List.of(
                run(1L, MaintenanceRunStatus.RUNNING, CURRENT_WINDOW_START),
                run(2L, MaintenanceRunStatus.COMPLETED, CURRENT_WINDOW_START)));
        when(skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(any(), any())).thenReturn(List.of());

        Map<Long, MaintenanceTaskRunStatus> result = underTest.deriveAll(List.of(task(1L, RESOURCE_CRN), task(2L, RESOURCE_CRN)));

        assertThat(result).containsEntry(1L, MaintenanceTaskRunStatus.IN_PROGRESS).containsEntry(2L, MaintenanceTaskRunStatus.COMPLETED);
        verify(eligibilityService, times(1)).resolveEffectiveSchedule(any());
    }

    @Test
    void deriveAllDegradesOneFailingTaskButResolvesSiblings() {
        when(eligibilityService.resolveEffectiveSchedule(any())).thenAnswer(invocation -> {
            MaintenanceWindowResourceIdentity identity = invocation.getArgument(0);
            if (identity.resourceCrn().equals(RESOURCE_CRN)) {
                throw new IllegalStateException("boom");
            }
            return Optional.of(schedule);
        });
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW)).thenReturn(Optional.empty());
        when(occurrenceCalculator.findNextUpcomingOccurrence(schedule, NOW)).thenReturn(Optional.empty());
        when(runRepository.findLatestPerTask(List.of(1L, 2L))).thenReturn(List.of(
                run(2L, MaintenanceRunStatus.COMPLETED, CURRENT_WINDOW_START)));

        Map<Long, MaintenanceTaskRunStatus> result = underTest.deriveAll(List.of(task(1L, RESOURCE_CRN), task(2L, OTHER_RESOURCE_CRN)));

        assertThat(result).containsEntry(1L, MaintenanceTaskRunStatus.NOT_STARTED).containsEntry(2L, MaintenanceTaskRunStatus.COMPLETED);
    }

    @Test
    void deriveAllIsolatesScheduleWhoseOccurrenceExpansionThrows() {
        // A schedule that fails to expand (e.g. invalid persisted cron) must degrade only its own tasks, not the page.
        MaintenanceWindowSchedule good = new MaintenanceWindowSchedule();
        good.setId(20L);
        when(eligibilityService.resolveEffectiveSchedule(any())).thenAnswer(invocation -> {
            MaintenanceWindowResourceIdentity identity = invocation.getArgument(0);
            return Optional.of(identity.resourceCrn().equals(RESOURCE_CRN) ? schedule : good);
        });
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW)).thenThrow(new IllegalStateException("bad cron"));
        when(occurrenceCalculator.findOccurrenceContaining(good, NOW))
                .thenReturn(Optional.of(new WindowOccurrence(CURRENT_WINDOW_START, NOW + 600_000L)));
        when(occurrenceCalculator.findNextUpcomingOccurrence(good, NOW)).thenReturn(Optional.empty());
        when(runRepository.findLatestPerTask(List.of(1L, 2L)))
                .thenReturn(List.of(run(2L, MaintenanceRunStatus.RUNNING, CURRENT_WINDOW_START)));
        when(skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(any(), any())).thenReturn(List.of());

        Map<Long, MaintenanceTaskRunStatus> result = underTest.deriveAll(List.of(task(1L, RESOURCE_CRN), task(2L, OTHER_RESOURCE_CRN)));

        assertThat(result).containsEntry(1L, MaintenanceTaskRunStatus.NOT_STARTED).containsEntry(2L, MaintenanceTaskRunStatus.IN_PROGRESS);
    }

    @Test
    void completedTaskShowsLastRunOutcomeWithoutWindowLogic() {
        // A completed task will not run again: show its final outcome, never window-derived NOT_STARTED/SKIPPED.
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID))
                .thenReturn(Optional.of(run(MaintenanceRunStatus.COMPLETED, CURRENT_WINDOW_START)));

        assertThat(underTest.derive(completedTask(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.COMPLETED);
        verifyNoInteractions(eligibilityService);
        verify(occurrenceCalculator, never()).findOccurrenceContaining(any(), anyLong());
    }

    @Test
    void completedTaskNeverRanShowsNotStarted() {
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(TASK_ID)).thenReturn(Optional.empty());

        assertThat(underTest.derive(completedTask(TASK_ID))).isEqualTo(MaintenanceTaskRunStatus.NOT_STARTED);
    }

    @Test
    void deriveAllShowsCompletedTaskOutcomeNotWindowState() {
        // Active window present, but a completed task's last run is from an earlier window: show FAILED, not NOT_STARTED.
        when(eligibilityService.resolveEffectiveSchedule(any())).thenReturn(Optional.of(schedule));
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW))
                .thenReturn(Optional.of(new WindowOccurrence(CURRENT_WINDOW_START, NOW + 600_000L)));
        when(occurrenceCalculator.findNextUpcomingOccurrence(schedule, NOW)).thenReturn(Optional.empty());
        when(runRepository.findLatestPerTask(List.of(1L)))
                .thenReturn(List.of(run(1L, MaintenanceRunStatus.FAILED, CURRENT_WINDOW_START - 86_400_000L)));
        when(skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(any(), any())).thenReturn(List.of());

        assertThat(underTest.deriveAll(List.of(completedTask(1L)))).containsEntry(1L, MaintenanceTaskRunStatus.FAILED);
    }

    private void currentWindowActive() {
        when(eligibilityService.resolveEffectiveSchedule(any())).thenReturn(Optional.of(schedule));
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW))
                .thenReturn(Optional.of(new WindowOccurrence(CURRENT_WINDOW_START, NOW + 600_000L)));
    }

    private void betweenWindows() {
        when(eligibilityService.resolveEffectiveSchedule(any())).thenReturn(Optional.of(schedule));
        when(occurrenceCalculator.findOccurrenceContaining(schedule, NOW)).thenReturn(Optional.empty());
        when(occurrenceCalculator.findNextUpcomingOccurrence(schedule, NOW))
                .thenReturn(Optional.of(new WindowOccurrence(NEXT_WINDOW_START, NEXT_WINDOW_START + 600_000L)));
    }

    private void latestRun(long taskId, MaintenanceRunStatus status, long windowStart) {
        when(runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(taskId))
                .thenReturn(Optional.of(run(status, windowStart)));
    }

    private MaintenanceWindowSkip skip(long scheduleId, long windowStart) {
        MaintenanceWindowSchedule skippedSchedule = new MaintenanceWindowSchedule();
        skippedSchedule.setId(scheduleId);
        MaintenanceWindowSkip skip = new MaintenanceWindowSkip();
        skip.setMaintenanceWindowSchedule(skippedSchedule);
        skip.setWindowStart(windowStart);
        return skip;
    }

    private MaintenanceWindowRun run(MaintenanceRunStatus status, long windowStart) {
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setStatus(status);
        run.setWindowStart(windowStart);
        return run;
    }

    private MaintenanceWindowRun run(long taskId, MaintenanceRunStatus status, long windowStart) {
        MaintenanceWindowRun run = run(status, windowStart);
        run.setMaintenanceWindowTask(task(taskId));
        return run;
    }

    private MaintenanceWindowTask task(long id) {
        return task(id, RESOURCE_CRN);
    }

    private MaintenanceWindowTask completedTask(long id) {
        MaintenanceWindowTask task = task(id, RESOURCE_CRN);
        task.setStatus(MaintenanceTaskStatus.COMPLETED);
        return task;
    }

    private MaintenanceWindowTask task(long id, String resourceCrn) {
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setId(id);
        task.setAccountId("acc-1");
        task.setResourceCrn(resourceCrn);
        task.setEnvironmentCrn(ENV_CRN);
        return task;
    }
}
