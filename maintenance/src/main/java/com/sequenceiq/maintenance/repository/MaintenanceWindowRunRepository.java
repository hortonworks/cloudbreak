package com.sequenceiq.maintenance.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;

@Transactional(TxType.REQUIRED)
public interface MaintenanceWindowRunRepository extends JpaRepository<MaintenanceWindowRun, Long> {

    Optional<MaintenanceWindowRun> findByMaintenanceWindowTaskIdAndWindowStart(Long maintenanceWindowTaskId, Long windowStart);

    Optional<MaintenanceWindowRun> findByIdAndMaintenanceWindowTaskIdAndAccountId(
            Long id, Long maintenanceWindowTaskId, String accountId);

    /**
     * Overlapping run for a prerequisite task relative to a dependent {@code [windowStart, windowEnd)} occurrence.
     * Predicate matches {@link com.sequenceiq.maintenance.service.model.WindowOccurrence#overlaps} half-open semantics:
     * {@code windowStart < dependentEnd && windowEnd > dependentStart}. {@code LessThan}/{@code GreaterThan} are strict —
     * do not widen to inclusive bounds without revisiting {@code WindowOccurrence}.
     * <p>
     * {@code OrderByWindowStartDesc} picks the most recently <em>started</em> overlapping row when several qualify
     * (e.g. schedule moved: older COMPLETED run still overlaps while a newer RUNNING run also overlaps). The newer
     * run is the current attempt; dependents wait on it rather than treating the stale completed row as satisfaction.
     */
    Optional<MaintenanceWindowRun> findFirstByMaintenanceWindowTaskIdAndWindowStartLessThanAndWindowEndGreaterThanOrderByWindowStartDesc(
            Long maintenanceWindowTaskId, Long windowStartLessThan, Long windowEndGreaterThan);

    List<MaintenanceWindowRun> findByMaintenanceWindowTaskId(Long maintenanceWindowTaskId);

    List<MaintenanceWindowRun> findByResourceCrn(String resourceCrn);

    List<MaintenanceWindowRun> findByAccountId(String accountId);

    List<MaintenanceWindowRun> findByStatus(MaintenanceRunStatus status);

    /**
     * Ids of runs in {@code status} whose dispatch was never acknowledged by the submitter and that have not been
     * touched since {@code updatedBefore} — oldest first, bounded by {@code pageable}.
     */
    @Query("""
            SELECT r.id FROM MaintenanceWindowRun r
            WHERE r.status = :status
                AND r.dispatchAcceptedAt IS NULL
                AND r.updatedAt < :updatedBefore
            ORDER BY r.updatedAt ASC, r.id ASC
            """)
    List<Long> findUnacknowledgedRunIds(
            @Param("status") MaintenanceRunStatus status,
            @Param("updatedBefore") Long updatedBefore,
            Pageable pageable);

    /**
     * Ids of runs in {@code status} that the submitter accepted before {@code acceptedBefore} — oldest first, bounded by
     * {@code pageable}.
     */
    @Query("""
            SELECT r.id FROM MaintenanceWindowRun r
            WHERE r.status = :status
                AND r.dispatchAcceptedAt < :acceptedBefore
            ORDER BY r.dispatchAcceptedAt ASC, r.id ASC
            """)
    List<Long> findAcceptedRunIds(
            @Param("status") MaintenanceRunStatus status,
            @Param("acceptedBefore") Long acceptedBefore,
            Pageable pageable);

    @Query(value = """
            SELECT r FROM MaintenanceWindowRun r
            WHERE r.accountId = :accountId
                AND (:taskId IS NULL OR r.maintenanceWindowTask.id = :taskId)
                AND (:scheduleId IS NULL OR r.maintenanceWindowSchedule.id = :scheduleId)
                AND (:resourceCrn IS NULL OR r.resourceCrn = :resourceCrn)
                AND (:status IS NULL OR r.status = :status)
                AND (:windowStartFrom IS NULL OR r.windowStart >= :windowStartFrom)
                AND (:windowStartTo IS NULL OR r.windowStart <= :windowStartTo)
            """,
            countQuery = """
            SELECT COUNT(r) FROM MaintenanceWindowRun r
            WHERE r.accountId = :accountId
                AND (:taskId IS NULL OR r.maintenanceWindowTask.id = :taskId)
                AND (:scheduleId IS NULL OR r.maintenanceWindowSchedule.id = :scheduleId)
                AND (:resourceCrn IS NULL OR r.resourceCrn = :resourceCrn)
                AND (:status IS NULL OR r.status = :status)
                AND (:windowStartFrom IS NULL OR r.windowStart >= :windowStartFrom)
                AND (:windowStartTo IS NULL OR r.windowStart <= :windowStartTo)
            """)
    Page<MaintenanceWindowRun> findByAccountIdAndFilters(
            @Param("accountId") String accountId,
            @Param("taskId") Long taskId,
            @Param("scheduleId") Long scheduleId,
            @Param("resourceCrn") String resourceCrn,
            @Param("status") MaintenanceRunStatus status,
            @Param("windowStartFrom") Long windowStartFrom,
            @Param("windowStartTo") Long windowStartTo,
            Pageable pageable);

    @Query(value = """
            SELECT r FROM MaintenanceWindowRun r
            WHERE r.accountId = :accountId
                AND r.resourceCrn IN :resourceCrns
                AND (:taskId IS NULL OR r.maintenanceWindowTask.id = :taskId)
                AND (:scheduleId IS NULL OR r.maintenanceWindowSchedule.id = :scheduleId)
                AND (:status IS NULL OR r.status = :status)
                AND (:windowStartFrom IS NULL OR r.windowStart >= :windowStartFrom)
                AND (:windowStartTo IS NULL OR r.windowStart <= :windowStartTo)
            """,
            countQuery = """
            SELECT COUNT(r) FROM MaintenanceWindowRun r
            WHERE r.accountId = :accountId
                AND r.resourceCrn IN :resourceCrns
                AND (:taskId IS NULL OR r.maintenanceWindowTask.id = :taskId)
                AND (:scheduleId IS NULL OR r.maintenanceWindowSchedule.id = :scheduleId)
                AND (:status IS NULL OR r.status = :status)
                AND (:windowStartFrom IS NULL OR r.windowStart >= :windowStartFrom)
                AND (:windowStartTo IS NULL OR r.windowStart <= :windowStartTo)
            """)
    Page<MaintenanceWindowRun> findByAccountIdAndResourceCrnInAndFilters(
            @Param("accountId") String accountId,
            @Param("resourceCrns") Collection<String> resourceCrns,
            @Param("taskId") Long taskId,
            @Param("scheduleId") Long scheduleId,
            @Param("status") MaintenanceRunStatus status,
            @Param("windowStartFrom") Long windowStartFrom,
            @Param("windowStartTo") Long windowStartTo,
            Pageable pageable);

    @Query("SELECT DISTINCT r.resourceCrn FROM MaintenanceWindowRun r WHERE r.accountId = :accountId")
    List<String> findDistinctResourceCrnsByAccountId(@Param("accountId") String accountId);
}
