package com.sequenceiq.maintenance.repository;

import java.util.List;
import java.util.Optional;

import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;

@Transactional(TxType.REQUIRED)
public interface MaintenanceWindowScheduleRepository extends JpaRepository<MaintenanceWindowSchedule, Long> {

    List<MaintenanceWindowSchedule> findByAccountIdAndArchivedFalse(String accountId);

    Optional<MaintenanceWindowSchedule> findByAccountIdAndScopeTypeAndScopeIdAndArchivedFalse(
            String accountId, MaintenanceScopeType scopeType, String scopeId);

    Optional<MaintenanceWindowSchedule> findByIdAndAccountId(Long id, String accountId);

    /**
     * Moves the upcoming-notice watermark forward only; never backwards, and without touching the optimistic-lock version,
     * so it cannot conflict with a concurrent schedule edit.
     */
    @Modifying
    @Query("""
            UPDATE MaintenanceWindowSchedule s SET s.lastUpcomingNotificationWindowStart = :windowStart
            WHERE s.id = :id AND (s.lastUpcomingNotificationWindowStart IS NULL OR s.lastUpcomingNotificationWindowStart < :windowStart)
            """)
    int advanceLastUpcomingNotificationWindowStart(@Param("id") Long id, @Param("windowStart") Long windowStart);

    /**
     * Moves the window-summary watermark forward only; see {@link #advanceLastUpcomingNotificationWindowStart}.
     */
    @Modifying
    @Query("""
            UPDATE MaintenanceWindowSchedule s SET s.lastDigestNotificationWindowStart = :windowStart
            WHERE s.id = :id AND (s.lastDigestNotificationWindowStart IS NULL OR s.lastDigestNotificationWindowStart < :windowStart)
            """)
    int advanceLastDigestNotificationWindowStart(@Param("id") Long id, @Param("windowStart") Long windowStart);
}
