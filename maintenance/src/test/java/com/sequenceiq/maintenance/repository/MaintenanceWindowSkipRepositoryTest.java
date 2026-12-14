package com.sequenceiq.maintenance.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;

import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSkip;

/**
 * Validates the batch skip lookup ({@code findByMaintenanceWindowScheduleIdInAndWindowStartIn}) used by the list
 * run-status derivation: only exact {@code (scheduleId, windowStart)} rows match, so a windowStart belonging to a
 * different schedule in the same {@code IN} set is not mistaken for a skip.
 */
@MaintenanceJpaTest
class MaintenanceWindowSkipRepositoryTest {

    private static final String ACCOUNT_ID = "acc-1";

    @Autowired
    private MaintenanceWindowSkipRepository underTest;

    @Autowired
    private TestEntityManager em;

    @Test
    void findByScheduleIdInAndWindowStartInMatchesOnlyExactPairs() {
        MaintenanceWindowSchedule scheduleA = persistSchedule("tenant-a");
        MaintenanceWindowSchedule scheduleB = persistSchedule("tenant-b");
        MaintenanceWindowSkip skipA = persistSkip(scheduleA, 100L);
        persistSkip(scheduleB, 200L);
        em.flush();
        em.clear();

        // windowStart 200 belongs to scheduleB only: querying scheduleA with {100,200} must return just the 100 row.
        List<MaintenanceWindowSkip> matches = underTest.findByMaintenanceWindowScheduleIdInAndWindowStartIn(
                List.of(scheduleA.getId()), List.of(100L, 200L));

        assertThat(matches).extracting(MaintenanceWindowSkip::getId).containsExactly(skipA.getId());
    }

    @Test
    void findByScheduleIdInAndWindowStartInReturnsRowsAcrossMultipleSchedules() {
        MaintenanceWindowSchedule scheduleA = persistSchedule("tenant-a");
        MaintenanceWindowSchedule scheduleB = persistSchedule("tenant-b");
        MaintenanceWindowSkip skipA = persistSkip(scheduleA, 100L);
        MaintenanceWindowSkip skipB = persistSkip(scheduleB, 200L);
        em.flush();
        em.clear();

        List<MaintenanceWindowSkip> matches = underTest.findByMaintenanceWindowScheduleIdInAndWindowStartIn(
                List.of(scheduleA.getId(), scheduleB.getId()), List.of(100L, 200L));

        assertThat(matches).extracting(MaintenanceWindowSkip::getId).containsExactlyInAnyOrder(skipA.getId(), skipB.getId());
    }

    private MaintenanceWindowSchedule persistSchedule(String scopeId) {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setAccountId(ACCOUNT_ID);
        schedule.setName("schedule-" + scopeId);
        schedule.setScopeType(MaintenanceScopeType.TENANT);
        schedule.setScopeId(scopeId);
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setCreatedAt(1_000L);
        schedule.setUpdatedAt(1_000L);
        schedule.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(schedule);
    }

    private MaintenanceWindowSkip persistSkip(MaintenanceWindowSchedule schedule, long windowStart) {
        MaintenanceWindowSkip skip = new MaintenanceWindowSkip();
        skip.setMaintenanceWindowSchedule(schedule);
        skip.setWindowStart(windowStart);
        skip.setWindowEnd(windowStart + 50L);
        skip.setTimezone("UTC");
        skip.setCreatedAt(windowStart);
        skip.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(skip);
    }
}
