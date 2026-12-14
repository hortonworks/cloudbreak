package com.sequenceiq.maintenance.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.test.context.jdbc.Sql;

import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceTaskKind;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;

/**
 * Validates the paged/filtered run-history JPQL (the {@code maintenanceWindowTask.id} / {@code maintenanceWindowSchedule.id}
 * navigations, the nullable-parameter guards, the count query and the {@code windowStart, id} sort used by
 * {@code MaintenanceWindowRunController}) against the real schema with seeded rows — not just that the JPQL parses, but
 * that the filters, {@code totalElements} and the deterministic order across a page boundary actually hold.
 */
@MaintenanceJpaTest
@Sql(scripts = "/sql/maintenance_window_version_defaults.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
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
        return persistRun(task, resourceCrn, windowStart, status, null);
    }

    /**
     * The {@code @Version} column is DB-defaulted ({@code insertable = false}), so a seeded row cannot be saved a second time here:
     * {@code dispatchAcceptedAt} is set before the single insert.
     */
    private MaintenanceWindowRun persistRun(MaintenanceWindowTask task, String resourceCrn, long windowStart, MaintenanceRunStatus status,
            Long dispatchAcceptedAt) {
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setAccountId(ACCOUNT_ID);
        run.setMaintenanceWindowTask(task);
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
