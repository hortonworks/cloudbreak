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

import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.repository.model.EndedOccurrence;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunOccurrenceSummary;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunStatusTotals;

@Transactional(TxType.REQUIRED)
public interface MaintenanceWindowRunRepository extends JpaRepository<MaintenanceWindowRun, Long> {

    /**
     * Shared FROM/WHERE of the occurrence (run-history) queries. The inner joins drop runs without a schedule (they belong
     * to no occurrence) and expose the task's environment for the optional {@code environmentCrn} filter.
     */
    String OCCURRENCE_FROM_WHERE = """
            FROM MaintenanceWindowRun r
                JOIN r.maintenanceWindowSchedule s
                JOIN r.maintenanceWindowTask t
            WHERE r.accountId = :accountId
                AND r.resourceCrn IN :resourceCrns
                AND (:scheduleId IS NULL OR s.id = :scheduleId)
                AND (:environmentCrn IS NULL OR t.environmentCrn = :environmentCrn)
                AND (:windowStartFrom IS NULL OR r.windowStart >= :windowStartFrom)
                AND (:windowStartTo IS NULL OR r.windowStart <= :windowStartTo)
            """;

    String OCCURRENCE_STATUS_SUMS = """
            SUM(CASE WHEN r.status = :completed THEN 1L ELSE 0L END),
            SUM(CASE WHEN r.status = :failed THEN 1L ELSE 0L END),
            SUM(CASE WHEN r.status = :skipped THEN 1L ELSE 0L END),
            SUM(CASE WHEN r.status = :running THEN 1L ELSE 0L END),
            SUM(CASE WHEN r.status = :cancelled THEN 1L ELSE 0L END)
            """;

    Optional<MaintenanceWindowRun> findByMaintenanceWindowTaskIdAndWindowStart(Long maintenanceWindowTaskId, Long windowStart);

    // Most recent run for a task by occurrence (windowStart is unique per task, so no secondary tie-breaker needed).
    Optional<MaintenanceWindowRun> findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(Long maintenanceWindowTaskId);

    // Batch form of the above: the single most recent run per task (one row each, windowStart unique per task), so a
    // page of task run-statuses can be derived without a per-task query.
    @Query("SELECT r FROM MaintenanceWindowRun r WHERE r.maintenanceWindowTask.id IN :taskIds "
            + "AND r.windowStart = (SELECT MAX(r2.windowStart) FROM MaintenanceWindowRun r2 "
            + "WHERE r2.maintenanceWindowTask.id = r.maintenanceWindowTask.id)")
    List<MaintenanceWindowRun> findLatestPerTask(@Param("taskIds") Collection<Long> taskIds);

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

    @Query("""
            SELECT r FROM MaintenanceWindowRun r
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

    /**
     * All runs of one occurrence of a schedule, across every task that ran (or was skipped) in it, with their task loaded.
     */
    @Query("""
            SELECT r FROM MaintenanceWindowRun r JOIN FETCH r.maintenanceWindowTask
            WHERE r.maintenanceWindowSchedule.id = :scheduleId AND r.windowStart = :windowStart
            ORDER BY r.id
            """)
    List<MaintenanceWindowRun> findWithTaskByScheduleIdAndWindowStart(@Param("scheduleId") Long scheduleId, @Param("windowStart") Long windowStart);

    /**
     * Occurrences of non-archived schedules that ended in {@code [endedAfter, endedBefore]} and whose window summary has not been
     * sent yet (window start after the schedule's digest watermark), oldest first per schedule, bounded by {@code pageable}.
     * <p>
     * One row per occurrence: runs of the same window can carry different window ends when the schedule's duration changed while
     * it was open, so the latest end is used. Filtering on {@code endedAfter} per run selects the same occurrences as filtering
     * on their latest end, and lets the {@code window_end} index serve the lookback bound.
     * <ul>
     *   <li>Occurrences that ended before {@code endedAfter} are dropped on purpose: the watermarks start empty, so the lookback
     *       keeps the first pass from summarising every past window, and a summary that much later is no longer useful.</li>
     *   <li>"Ended" means the scheduled window end. A returned occurrence can still have PLANNED or RUNNING runs; the caller must
     *       check that it is settled and stop at the first unsettled occurrence of a schedule, so the forward-only watermark never
     *       passes it.</li>
     *   <li>A page cut-off is safe: with the oldest-first order and the forward-only watermark, the rest is returned next time.</li>
     * </ul>
     */
    @Query("""
            SELECT new com.sequenceiq.maintenance.repository.model.EndedOccurrence(s.id, r.windowStart, MAX(r.windowEnd))
            FROM MaintenanceWindowRun r JOIN r.maintenanceWindowSchedule s
            WHERE s.archived = false
                AND r.windowEnd >= :endedAfter
                AND (s.lastDigestNotificationWindowStart IS NULL OR r.windowStart > s.lastDigestNotificationWindowStart)
            GROUP BY s.id, r.windowStart
            HAVING MAX(r.windowEnd) <= :endedBefore
            ORDER BY s.id, r.windowStart
            """)
    List<EndedOccurrence> findEndedOccurrencesWithoutDigest(
            @Param("endedAfter") Long endedAfter,
            @Param("endedBefore") Long endedBefore,
            Pageable pageable);

    @Query("SELECT DISTINCT r.resourceCrn FROM MaintenanceWindowRun r WHERE r.accountId = :accountId")
    List<String> findDistinctResourceCrnsByAccountId(@Param("accountId") String accountId);

    /**
     * Records the {@code ASYNC_ACCEPTED} dispatch ack on a still-RUNNING run: sets {@code dispatch_accepted_at} and
     * {@code updated_at} and bumps the optimistic-lock version. A single conditional statement, so a completion callback
     * that already terminalized the run simply updates 0 rows.
     * <p>
     * {@code dispatch_accepted_at} must be set here: the reconciler cancels RUNNING runs whose {@code dispatch_accepted_at}
     * is still null, so without it every accepted run would be cancelled. The explicit {@code version} bump replaces the
     * one {@code saveAndFlush} used to do before this became a bulk update: a reconciler that loaded the run before this
     * ack would otherwise be able to save CANCELLED afterwards and write {@code dispatch_accepted_at} back to null; with
     * the bump its stale copy fails the optimistic-lock check instead.
     * <p>
     * {@code clearAutomatically} evicts any managed copy so a later read in the same transaction does not return the
     * pre-ack state this bulk update bypassed; {@code flushAutomatically} first flushes pending changes so the clear
     * (which drops the whole persistence context, not just this run) cannot discard an earlier unflushed change made in
     * the caller's transaction.
     * <p>
     * Scoped by task and account (not just run id) so it never touches a run belonging to another task or tenant: a
     * mismatched (account, task, run) triple matches 0 rows and the caller falls through to the ownership-checking
     * lookup, which raises the same NotFoundException the other outcomes do.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE MaintenanceWindowRun r SET r.updatedAt = :now, r.dispatchAcceptedAt = :now, r.version = r.version + 1 "
            + "WHERE r.id = :id AND r.maintenanceWindowTask.id = :taskId AND r.accountId = :accountId AND r.status = :running")
    int touchUpdatedAtIfRunning(@Param("id") Long id, @Param("taskId") Long taskId, @Param("accountId") String accountId,
            @Param("running") MaintenanceRunStatus running, @Param("now") long now);

    @Query("SELECT DISTINCT r.resourceCrn FROM MaintenanceWindowRun r WHERE r.accountId = :accountId "
            + "AND r.maintenanceWindowTask.environmentCrn = :environmentCrn")
    List<String> findDistinctResourceCrnsByAccountIdAndEnvironmentCrn(
            @Param("accountId") String accountId, @Param("environmentCrn") String environmentCrn);

    /**
     * Run history aggregated to one row per executed occurrence (schedule, window start) over the runs of
     * {@code resourceCrns}, newest window first. Pass an unsorted {@code pageable}: the order is fixed here, and the page
     * count is the number of occurrences, not runs.
     * <p>
     * Execution bounds ignore SKIPPED runs: the dispatcher stamps a skipped run's execution start and end with the skip
     * time, which would otherwise give an all-skipped occurrence a duration and stretch a mixed one to a late skip.
     */
    @Query(value = "SELECT new com.sequenceiq.maintenance.repository.model.MaintenanceRunOccurrenceSummary("
            + "s.id, r.windowStart, MAX(r.windowEnd), "
            + "MIN(CASE WHEN r.status <> :skipped THEN r.windowExecutionStart END), "
            + "MAX(CASE WHEN r.status <> :skipped THEN r.windowExecutionEnd END), COUNT(r), "
            + OCCURRENCE_STATUS_SUMS + ") "
            + OCCURRENCE_FROM_WHERE
            + " GROUP BY s.id, r.windowStart ORDER BY r.windowStart DESC, s.id DESC",
            countQuery = "SELECT COUNT(*) FROM (SELECT s.id AS scheduleId, r.windowStart AS windowStart "
                    + OCCURRENCE_FROM_WHERE
                    + " GROUP BY s.id, r.windowStart) o")
    Page<MaintenanceRunOccurrenceSummary> findOccurrenceSummaries(
            @Param("accountId") String accountId,
            @Param("resourceCrns") Collection<String> resourceCrns,
            @Param("scheduleId") Long scheduleId,
            @Param("environmentCrn") String environmentCrn,
            @Param("windowStartFrom") Long windowStartFrom,
            @Param("windowStartTo") Long windowStartTo,
            @Param("completed") MaintenanceRunStatus completed,
            @Param("failed") MaintenanceRunStatus failed,
            @Param("skipped") MaintenanceRunStatus skipped,
            @Param("running") MaintenanceRunStatus running,
            @Param("cancelled") MaintenanceRunStatus cancelled,
            Pageable pageable);

    default Page<MaintenanceRunOccurrenceSummary> findOccurrenceSummaries(String accountId, Collection<String> resourceCrns, Long scheduleId,
            String environmentCrn, Long windowStartFrom, Long windowStartTo, Pageable pageable) {
        return findOccurrenceSummaries(accountId, resourceCrns, scheduleId, environmentCrn, windowStartFrom, windowStartTo,
                MaintenanceRunStatus.COMPLETED, MaintenanceRunStatus.FAILED, MaintenanceRunStatus.SKIPPED,
                MaintenanceRunStatus.RUNNING, MaintenanceRunStatus.CANCELLED, pageable);
    }

    /**
     * Task run counts by status over every occurrence {@link #findOccurrenceSummaries} matches (all pages).
     */
    @Query("SELECT new com.sequenceiq.maintenance.repository.model.MaintenanceRunStatusTotals(COUNT(r), "
            + "COALESCE(SUM(CASE WHEN r.status = :completed THEN 1L ELSE 0L END), 0L), "
            + "COALESCE(SUM(CASE WHEN r.status = :failed THEN 1L ELSE 0L END), 0L), "
            + "COALESCE(SUM(CASE WHEN r.status = :skipped THEN 1L ELSE 0L END), 0L), "
            + "COALESCE(SUM(CASE WHEN r.status = :running THEN 1L ELSE 0L END), 0L), "
            + "COALESCE(SUM(CASE WHEN r.status = :cancelled THEN 1L ELSE 0L END), 0L)) "
            + OCCURRENCE_FROM_WHERE)
    MaintenanceRunStatusTotals findOccurrenceStatusTotals(
            @Param("accountId") String accountId,
            @Param("resourceCrns") Collection<String> resourceCrns,
            @Param("scheduleId") Long scheduleId,
            @Param("environmentCrn") String environmentCrn,
            @Param("windowStartFrom") Long windowStartFrom,
            @Param("windowStartTo") Long windowStartTo,
            @Param("completed") MaintenanceRunStatus completed,
            @Param("failed") MaintenanceRunStatus failed,
            @Param("skipped") MaintenanceRunStatus skipped,
            @Param("running") MaintenanceRunStatus running,
            @Param("cancelled") MaintenanceRunStatus cancelled);

    default MaintenanceRunStatusTotals findOccurrenceStatusTotals(String accountId, Collection<String> resourceCrns, Long scheduleId,
            String environmentCrn, Long windowStartFrom, Long windowStartTo) {
        return findOccurrenceStatusTotals(accountId, resourceCrns, scheduleId, environmentCrn, windowStartFrom, windowStartTo,
                MaintenanceRunStatus.COMPLETED, MaintenanceRunStatus.FAILED, MaintenanceRunStatus.SKIPPED,
                MaintenanceRunStatus.RUNNING, MaintenanceRunStatus.CANCELLED);
    }
}
