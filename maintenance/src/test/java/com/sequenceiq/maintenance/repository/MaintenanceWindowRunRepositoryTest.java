package com.sequenceiq.maintenance.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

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

/**
 * Validates the paged/filtered run-history JPQL (the {@code maintenanceWindowTask.id} / {@code maintenanceWindowSchedule.id}
 * navigations, the nullable-parameter guards, the count query and the {@code windowStart, id} sort used by
 * {@code MaintenanceWindowRunController}) against the real schema with seeded rows — not just that the JPQL parses, but
 * that the filters, {@code totalElements} and the deterministic order across a page boundary actually hold.
 */
@MaintenanceJpaTest
class MaintenanceWindowRunRepositoryTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String OTHER_DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-2";

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "windowStart", "id");

    @Autowired
    private MaintenanceWindowRunRepository underTest;

    @Autowired
    private TestEntityManager em;

    @Test
    void findByAccountIdAndFiltersReturnsOnlyMatchingStatusWithCorrectTotal() {
        // Two tasks: the run table is unique on (task_id, window_start), so the two window_start=200 rows need distinct tasks.
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, DATAHUB_CRN, 200L, MaintenanceRunStatus.FAILED);
        persistRun(taskA, OTHER_DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        // Page size 1 keeps the first page full, so the total comes from the derived count query (what this PR relies
        // on) rather than from Spring Data's content-size shortcut when the page is shorter than requested.
        Page<MaintenanceWindowRun> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, MaintenanceRunStatus.COMPLETED, null, null,
                PageRequest.of(0, 1, NEWEST_FIRST));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).allMatch(run -> run.getStatus() == MaintenanceRunStatus.COMPLETED);
    }

    @Test
    void findByAccountIdAndFiltersOrdersByWindowStartThenIdDescAcrossPages() {
        // Two tasks: the run table is unique on (task_id, window_start), so the two window_start=200 rows need distinct tasks.
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        MaintenanceWindowRun newest = persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED);
        MaintenanceWindowRun tieLowerId = persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.COMPLETED);
        MaintenanceWindowRun tieHigherId = persistRun(taskB, DATAHUB_CRN, 200L, MaintenanceRunStatus.FAILED);
        MaintenanceWindowRun oldest = persistRun(taskA, OTHER_DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        Page<MaintenanceWindowRun> firstPage = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(0, 2, NEWEST_FIRST));
        Page<MaintenanceWindowRun> secondPage = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(1, 2, NEWEST_FIRST));

        assertThat(firstPage.getTotalElements()).isEqualTo(4);
        assertThat(firstPage.getTotalPages()).isEqualTo(2);
        // windowStart DESC, and the two equal windowStart=200 rows are broken by id DESC — deterministic across the boundary
        assertThat(firstPage.getContent()).extracting(MaintenanceWindowRun::getId)
                .containsExactly(newest.getId(), tieHigherId.getId());
        assertThat(secondPage.getContent()).extracting(MaintenanceWindowRun::getId)
                .containsExactly(tieLowerId.getId(), oldest.getId());
    }

    @Test
    void findByAccountIdAndFiltersCompilesWithOnlyAccountId() {
        Page<MaintenanceWindowRun> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(0, 20, NEWEST_FIRST));

        assertThat(page.getTotalElements()).isZero();
    }

    @Test
    void findByAccountIdAndResourceCrnInAndFiltersRestrictsPageAndCountToGivenCrns() {
        MaintenanceWindowTask taskA = persistTask("wi-1");
        persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.FAILED);
        persistRun(taskA, OTHER_DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        // Page size 1 keeps the first page full, so the total comes from the derived count query rather than from
        // Spring Data's content-size shortcut; this is what covers the IN :resourceCrns count.
        Page<MaintenanceWindowRun> page = underTest.findByAccountIdAndResourceCrnInAndFilters(
                ACCOUNT_ID, List.of(DATAHUB_CRN), null, null, null, null, null,
                PageRequest.of(0, 1, NEWEST_FIRST));

        // The unreadable resource's run is excluded from both the page and the count, so paging stays exact.
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).allMatch(run -> DATAHUB_CRN.equals(run.getResourceCrn()));
    }

    @Test
    void findLatestPerTaskReturnsTheNewestRunPerTaskAndIgnoresTasksNotRequested() {
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        MaintenanceWindowTask taskC = persistTask("wi-3");
        persistRun(taskA, DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        MaintenanceWindowRun latestA = persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.FAILED);
        MaintenanceWindowRun latestB = persistRun(taskB, DATAHUB_CRN, 200L, MaintenanceRunStatus.RUNNING);
        persistRun(taskC, DATAHUB_CRN, 500L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        List<MaintenanceWindowRun> latest = underTest.findLatestPerTask(List.of(taskA.getId(), taskB.getId()));

        assertThat(latest).extracting(MaintenanceWindowRun::getId)
                .containsExactlyInAnyOrder(latestA.getId(), latestB.getId());
    }

    @Test
    void findDistinctResourceCrnsByAccountIdReturnsEachResourceOnce() {
        MaintenanceWindowTask taskA = persistTask("wi-1");
        persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.FAILED);
        persistRun(taskA, OTHER_DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        assertThat(underTest.findDistinctResourceCrnsByAccountId(ACCOUNT_ID))
                .containsExactlyInAnyOrder(DATAHUB_CRN, OTHER_DATAHUB_CRN);
    }

    @Test
    void findUnacknowledgedRunIdsReturnsOnlyOldRunningRunsWithoutAcceptanceOldestFirst() {
        MaintenanceWindowTask task = persistTask("wi-1");
        MaintenanceWindowRun newer = persistRun(task, DATAHUB_CRN, 200L, MaintenanceRunStatus.RUNNING);
        MaintenanceWindowRun older = persistRun(task, DATAHUB_CRN, 100L, MaintenanceRunStatus.RUNNING);
        persistRun(task, DATAHUB_CRN, 300L, MaintenanceRunStatus.RUNNING);
        persistRun(task, DATAHUB_CRN, 50L, MaintenanceRunStatus.FAILED);
        persistRun(task, DATAHUB_CRN, 150L, MaintenanceRunStatus.RUNNING, 150L);
        em.clear();

        assertThat(underTest.findUnacknowledgedRunIds(MaintenanceRunStatus.RUNNING, 250L, PageRequest.of(0, 10)))
                .containsExactly(older.getId(), newer.getId());
        assertThat(underTest.findUnacknowledgedRunIds(MaintenanceRunStatus.RUNNING, 250L, PageRequest.of(0, 1)))
                .containsExactly(older.getId());
    }

    @Test
    void findAcceptedRunIdsReturnsOnlyRunningRunsAcceptedBeforeCutoff() {
        MaintenanceWindowTask task = persistTask("wi-1");
        MaintenanceWindowRun acceptedLongAgo = persistRun(task, DATAHUB_CRN, 100L, MaintenanceRunStatus.RUNNING, 100L);
        persistRun(task, DATAHUB_CRN, 200L, MaintenanceRunStatus.RUNNING, 900L);
        persistRun(task, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED, 100L);
        persistRun(task, DATAHUB_CRN, 400L, MaintenanceRunStatus.RUNNING);
        em.clear();

        assertThat(underTest.findAcceptedRunIds(MaintenanceRunStatus.RUNNING, 500L, PageRequest.of(0, 10)))
                .containsExactly(acceptedLongAgo.getId());
    }

    @Test
    void findByAccountIdAndFiltersByTaskIdReturnsOnlyThatTasksRuns() {
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, OTHER_DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        Page<MaintenanceWindowRun> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, taskA.getId(), null, null, null, null, null, PageRequest.of(0, 10, NEWEST_FIRST));

        // Filtering by taskId must not leak another task's runs (cross-resource disclosure guard).
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).allMatch(run -> taskA.getId().equals(run.getMaintenanceWindowTask().getId()));
    }

    @Test
    void findByAccountIdAndFiltersByWindowStartRangeIsInclusiveOnBothBounds() {
        MaintenanceWindowTask taskA = persistTask("wi-1");
        persistRun(taskA, DATAHUB_CRN, 100L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, DATAHUB_CRN, 400L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        Page<MaintenanceWindowRun> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, 200L, 300L, PageRequest.of(0, 10, NEWEST_FIRST));

        assertThat(page.getContent()).extracting(MaintenanceWindowRun::getWindowStart)
                .containsExactly(300L, 200L);
    }

    @Test
    void findByAccountIdAndFiltersByScheduleIdReturnsOnlyThatSchedulesRuns() {
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowSchedule scheduleA = persistSchedule("sched-a");
        MaintenanceWindowSchedule scheduleB = persistSchedule("sched-b");
        persistRun(taskA, DATAHUB_CRN, 300L, MaintenanceRunStatus.COMPLETED, scheduleA);
        persistRun(taskA, DATAHUB_CRN, 200L, MaintenanceRunStatus.COMPLETED, scheduleB);
        em.flush();
        em.clear();

        Page<MaintenanceWindowRun> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, scheduleA.getId(), null, null, null, null, PageRequest.of(0, 10, NEWEST_FIRST));

        assertThat(page.getTotalElements()).isEqualTo(1);
        assertThat(page.getContent().get(0).getMaintenanceWindowSchedule().getId()).isEqualTo(scheduleA.getId());
    }

    @Test
    void touchUpdatedAtIfRunningUpdatesOnlyRunningRows() {
        MaintenanceWindowTask task = persistTask("wi-1");
        MaintenanceWindowRun running = persistRun(task, DATAHUB_CRN, 300L, MaintenanceRunStatus.RUNNING);
        MaintenanceWindowRun completed = persistRun(task, OTHER_DATAHUB_CRN, 200L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();
        int runningVersionBefore = underTest.findById(running.getId()).orElseThrow().getVersion();
        em.clear();

        // The ASYNC ack touch is a no-op once a completion callback has already terminalized the run.
        assertThat(underTest.touchUpdatedAtIfRunning(running.getId(), task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, 999_000L))
                .isEqualTo(1);
        assertThat(underTest.touchUpdatedAtIfRunning(completed.getId(), task.getId(), ACCOUNT_ID, MaintenanceRunStatus.RUNNING, 999_000L))
                .isEqualTo(0);
        em.clear();

        MaintenanceWindowRun touched = underTest.findById(running.getId()).orElseThrow();
        assertThat(touched.getUpdatedAt()).isEqualTo(999_000L);
        // dispatch_accepted_at is set so the reconciler does not cancel this accepted run, and the version is bumped so a
        // reconciler holding the pre-ack copy cannot overwrite it.
        assertThat(touched.getDispatchAcceptedAt()).isEqualTo(999_000L);
        assertThat(touched.getVersion()).isEqualTo(runningVersionBefore + 1);
        assertThat(underTest.findById(completed.getId()).orElseThrow().getUpdatedAt()).isEqualTo(200L);
    }

    @Test
    void touchUpdatedAtIfRunningDoesNotTouchARunningRunOfAnotherTaskOrAccount() {
        MaintenanceWindowTask task = persistTask("wi-1");
        MaintenanceWindowRun running = persistRun(task, DATAHUB_CRN, 300L, MaintenanceRunStatus.RUNNING);
        em.flush();
        em.clear();

        // Right run id but wrong task / wrong account: must match 0 rows and leave updated_at untouched.
        assertThat(underTest.touchUpdatedAtIfRunning(running.getId(), task.getId() + 1, ACCOUNT_ID, MaintenanceRunStatus.RUNNING, 999_000L))
                .isEqualTo(0);
        assertThat(underTest.touchUpdatedAtIfRunning(running.getId(), task.getId(), "other-account", MaintenanceRunStatus.RUNNING, 999_000L))
                .isEqualTo(0);
        em.clear();

        assertThat(underTest.findById(running.getId()).orElseThrow().getUpdatedAt()).isNotEqualTo(999_000L);
    }

    private MaintenanceWindowSchedule persistSchedule(String name) {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setAccountId(ACCOUNT_ID);
        schedule.setName(name);
        schedule.setScopeType(MaintenanceScopeType.TENANT);
        schedule.setScopeId(ACCOUNT_ID);
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("02:00");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);
        schedule.setArchived(false);
        schedule.setCreatedAt(1_000L);
        schedule.setUpdatedAt(1_000L);
        schedule.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(schedule);
    }

    private MaintenanceWindowTask persistTask(String workItemId) {
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setAccountId(ACCOUNT_ID);
        task.setResourceCrn(DATAHUB_CRN);
        task.setEnvironmentCrn("crn:cdp:environments:us-west-1:acc-1:environment:env-1");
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

    private MaintenanceWindowRun persistRun(MaintenanceWindowTask task, String resourceCrn, long windowStart, MaintenanceRunStatus status) {
        return persistRun(task, resourceCrn, windowStart, status, null, null);
    }

    private MaintenanceWindowRun persistRun(MaintenanceWindowTask task, String resourceCrn, long windowStart, MaintenanceRunStatus status,
            Long dispatchAcceptedAt) {
        return persistRun(task, resourceCrn, windowStart, status, dispatchAcceptedAt, null);
    }

    private MaintenanceWindowRun persistRun(MaintenanceWindowTask task, String resourceCrn, long windowStart, MaintenanceRunStatus status,
            MaintenanceWindowSchedule schedule) {
        return persistRun(task, resourceCrn, windowStart, status, null, schedule);
    }

    /**
     * Canonical builder; {@code dispatchAcceptedAt} and {@code schedule} are optional. The {@code @Version} column is
     * DB-defaulted ({@code insertable = false}), so these values are set on the single insert.
     */
    private MaintenanceWindowRun persistRun(MaintenanceWindowTask task, String resourceCrn, long windowStart, MaintenanceRunStatus status,
            Long dispatchAcceptedAt, MaintenanceWindowSchedule schedule) {
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setAccountId(ACCOUNT_ID);
        run.setMaintenanceWindowTask(task);
        run.setMaintenanceWindowSchedule(schedule);
        run.setResourceCrn(resourceCrn);
        run.setWindowStart(windowStart);
        run.setWindowEnd(windowStart + 50L);
        run.setStatus(status);
        run.setPolicyRevision("rev-1");
        run.setCreatedAt(windowStart);
        run.setUpdatedAt(windowStart);
        run.setAttemptCount(1);
        run.setDispatchAcceptedAt(dispatchAcceptedAt);
        return em.persistAndFlush(run);
    }
}
