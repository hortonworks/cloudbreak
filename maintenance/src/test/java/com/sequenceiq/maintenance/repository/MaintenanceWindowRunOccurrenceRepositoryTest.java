package com.sequenceiq.maintenance.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceTaskKind;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunOccurrenceSummary;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunStatusTotals;

/**
 * Validates the occurrence (aggregated run-history) JPQL against the real schema: the GROUP BY constructor projection,
 * the derived-table count query, the per-status sums, the fixed newest-first order and the filters.
 */
@MaintenanceJpaTest
class MaintenanceWindowRunOccurrenceRepositoryTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    private static final String OTHER_ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-2";

    private static final String DH_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String DL_CRN = "crn:cdp:datalake:us-west-1:acc-1:datalake:dl-1";

    private static final String OTHER_ENV_DH_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-2";

    private static final List<String> ALL_CRNS = List.of(DH_CRN, DL_CRN, OTHER_ENV_DH_CRN);

    @Autowired
    private MaintenanceWindowRunRepository underTest;

    @Autowired
    private TestEntityManager em;

    @Test
    void aggregatesOneRowPerOccurrenceWithStatusCountsAndExecutionBounds() {
        MaintenanceWindowSchedule schedule = persistSchedule("weekly");
        MaintenanceWindowTask dhTask = persistTask("wi-dh", DH_CRN, ENV_CRN);
        MaintenanceWindowTask dlTask = persistTask("wi-dl", DL_CRN, ENV_CRN);
        persistRun(dhTask, schedule, 1_000L, 1_500L, MaintenanceRunStatus.COMPLETED, 1_010L, 1_100L);
        persistRun(dlTask, schedule, 1_000L, 1_600L, MaintenanceRunStatus.FAILED, 1_005L, 1_200L);
        clear();

        Page<MaintenanceRunOccurrenceSummary> page = underTest.findOccurrenceSummaries(
                ACCOUNT_ID, ALL_CRNS, null, null, null, null, PageRequest.of(0, 10));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent()).containsExactly(new MaintenanceRunOccurrenceSummary(
                schedule.getId(), 1_000L, 1_600L, 1_005L, 1_200L, 2L, 1L, 1L, 0L, 0L, 0L));
    }

    @Test
    void ordersNewestWindowFirstThenScheduleIdDescAndCountsOccurrencesAcrossPages() {
        MaintenanceWindowSchedule older = persistSchedule("older");
        MaintenanceWindowSchedule newer = persistSchedule("newer");
        MaintenanceWindowTask taskA = persistTask("wi-a", DH_CRN, ENV_CRN);
        MaintenanceWindowTask taskB = persistTask("wi-b", DL_CRN, ENV_CRN);
        // Runs are unique per (task, window start), so the second schedule's run at the same window needs its own task.
        MaintenanceWindowTask taskC = persistTask("wi-c", DH_CRN, ENV_CRN);
        // Three occurrences, five runs: paging and totalElements must count occurrences, not runs.
        persistRun(taskA, older, 3_000L, 3_500L, MaintenanceRunStatus.COMPLETED, 3_000L, 3_100L);
        persistRun(taskB, older, 3_000L, 3_500L, MaintenanceRunStatus.COMPLETED, 3_000L, 3_100L);
        persistRun(taskC, newer, 3_000L, 3_500L, MaintenanceRunStatus.SKIPPED, 3_010L, 3_010L);
        persistRun(taskA, older, 1_000L, 1_500L, MaintenanceRunStatus.RUNNING, 1_000L, null);
        persistRun(taskB, older, 1_000L, 1_500L, MaintenanceRunStatus.CANCELLED, 1_000L, 1_200L);
        clear();

        Page<MaintenanceRunOccurrenceSummary> first = underTest.findOccurrenceSummaries(
                ACCOUNT_ID, ALL_CRNS, null, null, null, null, PageRequest.of(0, 2));
        Page<MaintenanceRunOccurrenceSummary> second = underTest.findOccurrenceSummaries(
                ACCOUNT_ID, ALL_CRNS, null, null, null, null, PageRequest.of(1, 2));

        assertThat(first.getTotalElements()).isEqualTo(3);
        assertThat(first.getTotalPages()).isEqualTo(2);
        assertThat(first.getContent()).extracting(MaintenanceRunOccurrenceSummary::scheduleId, MaintenanceRunOccurrenceSummary::windowStart)
                .containsExactly(
                        tuple(newer.getId(), 3_000L),
                        tuple(older.getId(), 3_000L));
        assertThat(second.getContent()).singleElement().satisfies(occurrence -> {
            assertThat(occurrence.windowStart()).isEqualTo(1_000L);
            assertThat(occurrence.runningCount()).isEqualTo(1L);
            assertThat(occurrence.cancelledCount()).isEqualTo(1L);
            assertThat(occurrence.windowExecutionEnd()).isEqualTo(1_200L);
        });
    }

    @Test
    void executionBoundsIgnoreSkippedRunsWhichTheDispatcherStampsWithTheSkipTime() {
        MaintenanceWindowSchedule mixed = persistSchedule("mixed");
        MaintenanceWindowSchedule allSkipped = persistSchedule("all-skipped");
        MaintenanceWindowTask prerequisite = persistTask("wi-pre", DH_CRN, ENV_CRN);
        MaintenanceWindowTask dependent = persistTask("wi-dep", DL_CRN, ENV_CRN);
        persistRun(prerequisite, mixed, 1_000L, 1_500L, MaintenanceRunStatus.FAILED, 1_010L, 1_100L);
        // Skipped later in the window because its prerequisite failed: must not stretch the occurrence to 1_400.
        persistRun(dependent, mixed, 1_000L, 1_500L, MaintenanceRunStatus.SKIPPED, 1_400L, 1_400L);
        persistRun(prerequisite, allSkipped, 2_000L, 2_500L, MaintenanceRunStatus.SKIPPED, 2_005L, 2_005L);
        persistRun(dependent, allSkipped, 2_000L, 2_500L, MaintenanceRunStatus.SKIPPED, 2_009L, 2_009L);
        clear();

        List<MaintenanceRunOccurrenceSummary> occurrences = underTest.findOccurrenceSummaries(
                ACCOUNT_ID, ALL_CRNS, null, null, null, null, PageRequest.of(0, 10)).getContent();

        assertThat(occurrences).containsExactly(
                new MaintenanceRunOccurrenceSummary(allSkipped.getId(), 2_000L, 2_500L, null, null, 2L, 0L, 0L, 2L, 0L, 0L),
                new MaintenanceRunOccurrenceSummary(mixed.getId(), 1_000L, 1_500L, 1_010L, 1_100L, 2L, 0L, 1L, 1L, 0L, 0L));
    }

    @Test
    void excludesUnreadableResourcesAndRunsWithoutSchedule() {
        MaintenanceWindowSchedule schedule = persistSchedule("weekly");
        MaintenanceWindowTask readable = persistTask("wi-dh", DH_CRN, ENV_CRN);
        MaintenanceWindowTask unreadable = persistTask("wi-dl", DL_CRN, ENV_CRN);
        persistRun(readable, schedule, 1_000L, 1_500L, MaintenanceRunStatus.COMPLETED, 1_000L, 1_100L);
        persistRun(unreadable, schedule, 1_000L, 1_500L, MaintenanceRunStatus.FAILED, 1_000L, 1_100L);
        persistRun(readable, null, 2_000L, 2_500L, MaintenanceRunStatus.COMPLETED, 2_000L, 2_100L);
        clear();

        Page<MaintenanceRunOccurrenceSummary> page = underTest.findOccurrenceSummaries(
                ACCOUNT_ID, List.of(DH_CRN), null, null, null, null, PageRequest.of(0, 10));
        MaintenanceRunStatusTotals totals = underTest.findOccurrenceStatusTotals(ACCOUNT_ID, List.of(DH_CRN), null, null, null, null);

        assertThat(page.getContent()).singleElement().satisfies(occurrence -> {
            assertThat(occurrence.taskCount()).isEqualTo(1L);
            assertThat(occurrence.failedCount()).isZero();
        });
        assertThat(totals).isEqualTo(new MaintenanceRunStatusTotals(1L, 1L, 0L, 0L, 0L, 0L));
    }

    @Test
    void appliesScheduleEnvironmentAndWindowStartFilters() {
        MaintenanceWindowSchedule scheduleA = persistSchedule("a");
        MaintenanceWindowSchedule scheduleB = persistSchedule("b");
        MaintenanceWindowTask envTask = persistTask("wi-env", DH_CRN, ENV_CRN);
        MaintenanceWindowTask otherEnvTask = persistTask("wi-other", OTHER_ENV_DH_CRN, OTHER_ENV_CRN);
        persistRun(envTask, scheduleA, 1_000L, 1_500L, MaintenanceRunStatus.COMPLETED, 1_000L, 1_100L);
        persistRun(envTask, scheduleA, 2_000L, 2_500L, MaintenanceRunStatus.COMPLETED, 2_000L, 2_100L);
        persistRun(envTask, scheduleB, 3_000L, 3_500L, MaintenanceRunStatus.COMPLETED, 3_000L, 3_100L);
        persistRun(otherEnvTask, scheduleA, 4_000L, 4_500L, MaintenanceRunStatus.COMPLETED, 4_000L, 4_100L);
        clear();

        assertThat(windowStarts(scheduleA.getId(), null, null, null)).containsExactly(4_000L, 2_000L, 1_000L);
        assertThat(windowStarts(null, ENV_CRN, null, null)).containsExactly(3_000L, 2_000L, 1_000L);
        assertThat(windowStarts(scheduleA.getId(), ENV_CRN, 1_500L, 2_000L)).containsExactly(2_000L);
        assertThat(underTest.findOccurrenceStatusTotals(ACCOUNT_ID, ALL_CRNS, scheduleA.getId(), ENV_CRN, null, null).taskRunCount())
                .isEqualTo(2L);
    }

    @Test
    void totalsAreZeroWhenNothingMatches() {
        assertThat(underTest.findOccurrenceStatusTotals(ACCOUNT_ID, ALL_CRNS, null, null, null, null))
                .isEqualTo(MaintenanceRunStatusTotals.empty());
        assertThat(underTest.findOccurrenceSummaries(ACCOUNT_ID, ALL_CRNS, null, null, null, null, PageRequest.of(0, 10))
                .getTotalElements()).isZero();
    }

    @Test
    void findDistinctResourceCrnsByAccountIdAndEnvironmentCrnReturnsOnlyThatEnvironmentsResources() {
        MaintenanceWindowSchedule schedule = persistSchedule("weekly");
        MaintenanceWindowTask dhTask = persistTask("wi-dh", DH_CRN, ENV_CRN);
        MaintenanceWindowTask dlTask = persistTask("wi-dl", DL_CRN, ENV_CRN);
        MaintenanceWindowTask otherEnvTask = persistTask("wi-other", OTHER_ENV_DH_CRN, OTHER_ENV_CRN);
        persistRun(dhTask, schedule, 1_000L, 1_500L, MaintenanceRunStatus.COMPLETED, 1_000L, 1_100L);
        persistRun(dhTask, schedule, 2_000L, 2_500L, MaintenanceRunStatus.COMPLETED, 2_000L, 2_100L);
        persistRun(dlTask, schedule, 1_000L, 1_500L, MaintenanceRunStatus.COMPLETED, 1_000L, 1_100L);
        persistRun(otherEnvTask, schedule, 1_000L, 1_500L, MaintenanceRunStatus.COMPLETED, 1_000L, 1_100L);
        clear();

        assertThat(underTest.findDistinctResourceCrnsByAccountIdAndEnvironmentCrn(ACCOUNT_ID, ENV_CRN))
                .containsExactlyInAnyOrder(DH_CRN, DL_CRN);
    }

    private List<Long> windowStarts(Long scheduleId, String environmentCrn, Long from, Long to) {
        return underTest.findOccurrenceSummaries(ACCOUNT_ID, ALL_CRNS, scheduleId, environmentCrn, from, to, PageRequest.of(0, 10))
                .map(MaintenanceRunOccurrenceSummary::windowStart)
                .getContent();
    }

    private void clear() {
        em.flush();
        em.clear();
    }

    private MaintenanceWindowSchedule persistSchedule(String name) {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setAccountId(ACCOUNT_ID);
        schedule.setName(name);
        schedule.setScopeType(MaintenanceScopeType.ENVIRONMENT);
        schedule.setScopeId(ENV_CRN);
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.CRON);
        schedule.setCronExpression("0 0 2 ? * SUN");
        schedule.setDurationMinutes(120);
        schedule.setCreatedAt(1_000L);
        schedule.setUpdatedAt(1_000L);
        schedule.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(schedule);
    }

    private MaintenanceWindowTask persistTask(String workItemId, String resourceCrn, String environmentCrn) {
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setAccountId(ACCOUNT_ID);
        task.setResourceCrn(resourceCrn);
        task.setEnvironmentCrn(environmentCrn);
        task.setTaskType("OS_UPGRADE");
        task.setWorkItemId(workItemId);
        task.setTaskKind(MaintenanceTaskKind.EVERY_WINDOW);
        task.setStatus(MaintenanceTaskStatus.ACTIVE);
        task.setSubmitterService("datalake");
        task.setExecutionRef(new Json(Map.of("submitter_service", "datalake")));
        task.setPriority(100);
        task.setCreatedAt(1_000L);
        task.setUpdatedAt(1_000L);
        task.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(task);
    }

    private void persistRun(MaintenanceWindowTask task, MaintenanceWindowSchedule schedule, long windowStart, long windowEnd,
            MaintenanceRunStatus status, Long executionStart, Long executionEnd) {
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setAccountId(ACCOUNT_ID);
        run.setMaintenanceWindowTask(task);
        run.setMaintenanceWindowSchedule(schedule);
        run.setResourceCrn(task.getResourceCrn());
        run.setWindowStart(windowStart);
        run.setWindowEnd(windowEnd);
        run.setStatus(status);
        run.setWindowExecutionStart(executionStart);
        run.setWindowExecutionEnd(executionEnd);
        run.setPolicyRevision("rev-1");
        run.setCreatedAt(windowStart);
        run.setUpdatedAt(windowStart);
        run.setAttemptCount(1);
        em.persistAndFlush(run);
    }
}
