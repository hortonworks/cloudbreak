package com.sequenceiq.maintenance.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.sequenceiq.maintenance.domain.MaintenanceTaskKind;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;

@Transactional(TxType.REQUIRED)
public interface MaintenanceWindowTaskRepository extends JpaRepository<MaintenanceWindowTask, Long> {

    Optional<MaintenanceWindowTask> findByIdAndAccountId(Long id, String accountId);

    /**
     * Completes a ONE_SHOT task only if it is still ACTIVE, in a single conditional UPDATE. Bumps {@code version}
     * explicitly because a bulk update bypasses the persistence context's optimistic-lock increment. Returns the number
     * of rows updated: 0 means the task was deleted/disabled (or already completed) and its status must stand.
     * {@code clearAutomatically} evicts any managed copy of this task so a later read in the same transaction does not
     * return the pre-completion state this bulk update bypassed; {@code flushAutomatically} first flushes pending changes
     * so the clear (which drops the whole persistence context, not just this task) cannot discard an earlier unflushed
     * change made in the caller's transaction.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE MaintenanceWindowTask t
            SET t.status = :completed, t.completedAt = :now, t.updatedAt = :now, t.version = t.version + 1
            WHERE t.id = :id AND t.status = :active""")
    int completeIfActive(@Param("id") Long id, @Param("now") long now,
            @Param("active") MaintenanceTaskStatus active, @Param("completed") MaintenanceTaskStatus completed);

    Optional<MaintenanceWindowTask> findByIdAndStatusIn(Long id, Collection<MaintenanceTaskStatus> statuses);

    List<MaintenanceWindowTask> findByAccountIdAndIdIn(String accountId, Collection<Long> ids);

    List<MaintenanceWindowTask> findByStatusOrderByPriorityDescCreatedAtAsc(MaintenanceTaskStatus status);

    @Query("""
            SELECT t FROM MaintenanceWindowTask t
            WHERE t.accountId = :accountId
                AND (:resourceCrn IS NULL OR t.resourceCrn = :resourceCrn)
                AND (:environmentCrn IS NULL OR t.environmentCrn = :environmentCrn)
                AND (:taskType IS NULL OR t.taskType = :taskType)
                AND (:workItemId IS NULL OR t.workItemId = :workItemId)
                AND (:taskKind IS NULL OR t.taskKind = :taskKind)
                AND (:status IS NULL OR t.status = :status)
            """)
    List<MaintenanceWindowTask> findByAccountIdAndFilters(
            @Param("accountId") String accountId,
            @Param("resourceCrn") String resourceCrn,
            @Param("environmentCrn") String environmentCrn,
            @Param("taskType") String taskType,
            @Param("workItemId") String workItemId,
            @Param("taskKind") MaintenanceTaskKind taskKind,
            @Param("status") MaintenanceTaskStatus status);

    @Query("""
            SELECT t FROM MaintenanceWindowTask t
            WHERE t.accountId = :accountId
                AND (:resourceCrn IS NULL OR t.resourceCrn = :resourceCrn)
                AND (:environmentCrn IS NULL OR t.environmentCrn = :environmentCrn)
                AND (:taskType IS NULL OR t.taskType = :taskType)
                AND (:workItemId IS NULL OR t.workItemId = :workItemId)
                AND (:taskKind IS NULL OR t.taskKind = :taskKind)
                AND (:status IS NULL OR t.status = :status)
            """)
    Page<MaintenanceWindowTask> findByAccountIdAndFilters(
            @Param("accountId") String accountId,
            @Param("resourceCrn") String resourceCrn,
            @Param("environmentCrn") String environmentCrn,
            @Param("taskType") String taskType,
            @Param("workItemId") String workItemId,
            @Param("taskKind") MaintenanceTaskKind taskKind,
            @Param("status") MaintenanceTaskStatus status,
            Pageable pageable);

    @Query("""
            SELECT t FROM MaintenanceWindowTask t
            WHERE t.accountId = :accountId
                AND t.resourceCrn IN :resourceCrns
                AND (:environmentCrn IS NULL OR t.environmentCrn = :environmentCrn)
                AND (:taskType IS NULL OR t.taskType = :taskType)
                AND (:workItemId IS NULL OR t.workItemId = :workItemId)
                AND (:taskKind IS NULL OR t.taskKind = :taskKind)
                AND (:status IS NULL OR t.status = :status)
            """)
    Page<MaintenanceWindowTask> findByAccountIdAndResourceCrnInAndFilters(
            @Param("accountId") String accountId,
            @Param("resourceCrns") Collection<String> resourceCrns,
            @Param("environmentCrn") String environmentCrn,
            @Param("taskType") String taskType,
            @Param("workItemId") String workItemId,
            @Param("taskKind") MaintenanceTaskKind taskKind,
            @Param("status") MaintenanceTaskStatus status,
            Pageable pageable);

    @Query("SELECT DISTINCT t.resourceCrn FROM MaintenanceWindowTask t WHERE t.accountId = :accountId")
    List<String> findDistinctResourceCrnsByAccountId(@Param("accountId") String accountId);

    @Query("""
            SELECT t FROM MaintenanceWindowTask t
            WHERE t.accountId = :accountId
                AND t.resourceCrn = :resourceCrn
                AND t.taskType = :taskType
                AND t.workItemId = :workItemId
                AND t.status = com.sequenceiq.maintenance.domain.MaintenanceTaskStatus.ACTIVE
            """)
    Optional<MaintenanceWindowTask> findActiveByAccountIdAndResourceCrnAndTaskTypeAndWorkItemId(
            @Param("accountId") String accountId,
            @Param("resourceCrn") String resourceCrn,
            @Param("taskType") String taskType,
            @Param("workItemId") String workItemId);
}
