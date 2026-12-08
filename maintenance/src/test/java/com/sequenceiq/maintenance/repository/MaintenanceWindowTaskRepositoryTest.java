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

import com.sequenceiq.cloudbreak.common.json.Json;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.domain.MaintenanceTaskKind;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;

/**
 * Validates the paged/filtered task-list JPQL (the nullable-parameter guards, the count query and the {@code createdAt, id}
 * sort used by {@code MaintenanceWindowTaskController}) against the real schema with seeded rows — not just that the JPQL
 * parses, but that a filter narrows the result, {@code totalElements} is correct and the order across a page boundary is
 * deterministic when {@code createdAt} ties.
 */
@MaintenanceJpaTest
class MaintenanceWindowTaskRepositoryTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String OTHER_DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-2";

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt", "id");

    @Autowired
    private MaintenanceWindowTaskRepository underTest;

    @Autowired
    private TestEntityManager em;

    @Test
    void findByAccountIdAndFiltersNarrowsByTaskTypeWithCorrectTotal() {
        persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-1", 300L);
        persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-2", 200L);
        persistTask(DATAHUB_CRN, "CM_UPGRADE", "wi-3", 200L);
        persistTask(OTHER_DATAHUB_CRN, "OS_UPGRADE", "wi-4", 100L);
        em.flush();
        em.clear();

        Page<MaintenanceWindowTask> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, "OS_UPGRADE", null, null, null,
                PageRequest.of(0, 10, NEWEST_FIRST));

        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).allMatch(task -> "OS_UPGRADE".equals(task.getTaskType()));
    }

    @Test
    void findByAccountIdAndFiltersOrdersByCreatedAtThenIdDescAcrossPages() {
        MaintenanceWindowTask newest = persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-1", 300L);
        MaintenanceWindowTask tieLowerId = persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-2", 200L);
        MaintenanceWindowTask tieHigherId = persistTask(DATAHUB_CRN, "CM_UPGRADE", "wi-3", 200L);
        MaintenanceWindowTask oldest = persistTask(OTHER_DATAHUB_CRN, "OS_UPGRADE", "wi-4", 100L);
        em.flush();
        em.clear();

        Page<MaintenanceWindowTask> firstPage = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(0, 2, NEWEST_FIRST));
        Page<MaintenanceWindowTask> secondPage = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(1, 2, NEWEST_FIRST));

        assertThat(firstPage.getTotalElements()).isEqualTo(4);
        assertThat(firstPage.getTotalPages()).isEqualTo(2);
        // createdAt DESC, and the two equal createdAt=200 rows are broken by id DESC — deterministic across the boundary
        assertThat(firstPage.getContent()).extracting(MaintenanceWindowTask::getId)
                .containsExactly(newest.getId(), tieHigherId.getId());
        assertThat(secondPage.getContent()).extracting(MaintenanceWindowTask::getId)
                .containsExactly(tieLowerId.getId(), oldest.getId());
    }

    @Test
    void findByAccountIdAndFiltersCompilesWithOnlyAccountId() {
        Page<MaintenanceWindowTask> page = underTest.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(0, 20, NEWEST_FIRST));

        assertThat(page.getTotalElements()).isZero();
    }

    @Test
    void findByAccountIdAndResourceCrnInAndFiltersRestrictsPageAndCountToGivenCrns() {
        persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-1", 300L);
        persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-2", 200L);
        persistTask(OTHER_DATAHUB_CRN, "OS_UPGRADE", "wi-3", 100L);
        em.flush();
        em.clear();

        Page<MaintenanceWindowTask> page = underTest.findByAccountIdAndResourceCrnInAndFilters(
                ACCOUNT_ID, List.of(DATAHUB_CRN), null, null, null, null, null,
                PageRequest.of(0, 10, NEWEST_FIRST));

        // The unreadable resource's row is excluded from both the page and the count, so paging stays exact.
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).allMatch(task -> DATAHUB_CRN.equals(task.getResourceCrn()));
    }

    @Test
    void findDistinctResourceCrnsByAccountIdReturnsEachResourceOnce() {
        persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-1", 300L);
        persistTask(DATAHUB_CRN, "CM_UPGRADE", "wi-2", 200L);
        persistTask(OTHER_DATAHUB_CRN, "OS_UPGRADE", "wi-3", 100L);
        em.flush();
        em.clear();

        assertThat(underTest.findDistinctResourceCrnsByAccountId(ACCOUNT_ID))
                .containsExactlyInAnyOrder(DATAHUB_CRN, OTHER_DATAHUB_CRN);
    }

    @Test
    void completeIfActiveCompletesActiveTaskBumpsVersionAndReturnsOne() {
        MaintenanceWindowTask task = persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-1", 300L);
        Integer versionBefore = task.getVersion();
        em.clear();

        int updated = underTest.completeIfActive(
                task.getId(), 5_000L, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
        em.clear();

        assertThat(updated).isEqualTo(1);
        MaintenanceWindowTask reloaded = underTest.findById(task.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(MaintenanceTaskStatus.COMPLETED);
        assertThat(reloaded.getCompletedAt()).isEqualTo(5_000L);
        assertThat(reloaded.getUpdatedAt()).isEqualTo(5_000L);
        // The bulk update bypasses the persistence context, so it must bump @Version itself or optimistic locking breaks.
        assertThat(reloaded.getVersion()).isEqualTo(versionBefore + 1);
    }

    @Test
    void completeIfActiveLeavesNonActiveTaskUnchanged() {
        MaintenanceWindowTask task = persistTask(DATAHUB_CRN, "OS_UPGRADE", "wi-1", 300L);
        task.setStatus(MaintenanceTaskStatus.DISABLED);
        em.flush();
        Integer versionAfterDisable = task.getVersion();
        em.clear();

        int updated = underTest.completeIfActive(
                task.getId(), 5_000L, MaintenanceTaskStatus.ACTIVE, MaintenanceTaskStatus.COMPLETED);
        em.clear();

        // A task the user deleted/disabled while its run was in flight must keep that status, not be overwritten.
        assertThat(updated).isZero();
        MaintenanceWindowTask reloaded = underTest.findById(task.getId()).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(MaintenanceTaskStatus.DISABLED);
        assertThat(reloaded.getVersion()).isEqualTo(versionAfterDisable);
    }

    private MaintenanceWindowTask persistTask(String resourceCrn, String taskType, String workItemId, long createdAt) {
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setAccountId(ACCOUNT_ID);
        task.setResourceCrn(resourceCrn);
        task.setEnvironmentCrn(ENVIRONMENT_CRN);
        task.setTaskType(taskType);
        task.setWorkItemId(workItemId);
        task.setTaskKind(MaintenanceTaskKind.EVERY_WINDOW);
        task.setStatus(MaintenanceTaskStatus.ACTIVE);
        task.setSubmitterService("datalake");
        task.setExecutionRef(new Json(Map.of("submitter_service", "datalake")));
        task.setPriority(100);
        task.setCreatedAt(createdAt);
        task.setUpdatedAt(createdAt);
        task.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(task);
    }
}
