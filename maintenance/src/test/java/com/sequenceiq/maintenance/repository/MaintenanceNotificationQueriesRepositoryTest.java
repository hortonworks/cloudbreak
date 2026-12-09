package com.sequenceiq.maintenance.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.util.ReflectionTestUtils;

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
import com.sequenceiq.maintenance.repository.model.EndedOccurrence;

/**
 * The notification job's queries against the real schema: ended occurrences without a summary, the runs of one occurrence and the
 * monotonic watermark updates.
 */
@MaintenanceJpaTest
@Sql(scripts = {"/sql/maintenance_window_version_defaults.sql", "/sql/maintenance_window_schedule_version_default.sql"},
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
class MaintenanceNotificationQueriesRepositoryTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final Pageable ALL = PageRequest.ofSize(100);

    @Autowired
    private MaintenanceWindowRunRepository runRepository;

    @Autowired
    private MaintenanceWindowScheduleRepository scheduleRepository;

    @Autowired
    private TestEntityManager em;

    @Test
    void endedOccurrencesAreDistinctOrderedAndBoundedByTheLookback() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        persistRun(taskA, schedule, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, schedule, 1_000L, 2_000L, MaintenanceRunStatus.FAILED);
        persistRun(taskA, schedule, 5_000L, 6_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, schedule, 100L, 200L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, schedule, 9_000L, 10_000L, MaintenanceRunStatus.RUNNING);
        em.flush();
        em.clear();

        List<EndedOccurrence> occurrences = runRepository.findEndedOccurrencesWithoutDigest(500L, 7_000L, ALL);

        assertThat(occurrences).containsExactly(
                new EndedOccurrence(schedule.getId(), 1_000L, 2_000L),
                new EndedOccurrence(schedule.getId(), 5_000L, 6_000L));
    }

    @Test
    void oneEndedOccurrencePerWindowStartWithTheLatestEnd() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        // the schedule's duration was changed while the window was open
        persistRun(taskA, schedule, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, schedule, 1_000L, 3_000L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        assertThat(runRepository.findEndedOccurrencesWithoutDigest(0L, 7_000L, ALL))
                .containsExactly(new EndedOccurrence(schedule.getId(), 1_000L, 3_000L));
        assertThat(runRepository.findEndedOccurrencesWithoutDigest(0L, 2_500L, ALL)).isEmpty();
    }

    @Test
    void endedOccurrencesStartAfterTheDigestWatermark() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        MaintenanceWindowTask task = persistTask("wi-1");
        persistRun(task, schedule, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(task, schedule, 5_000L, 6_000L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        scheduleRepository.advanceLastDigestNotificationWindowStart(schedule.getId(), 1_000L);

        assertThat(runRepository.findEndedOccurrencesWithoutDigest(0L, 7_000L, ALL))
                .containsExactly(new EndedOccurrence(schedule.getId(), 5_000L, 6_000L));
    }

    @Test
    void endedOccurrenceWithRunsOnBothSidesOfTheLookbackIsReturnedOnceWithTheLatestEnd() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        persistRun(taskA, schedule, 100L, 400L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, schedule, 100L, 600L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        assertThat(runRepository.findEndedOccurrencesWithoutDigest(500L, 7_000L, ALL))
                .containsExactly(new EndedOccurrence(schedule.getId(), 100L, 600L));
        assertThat(runRepository.findEndedOccurrencesWithoutDigest(700L, 7_000L, ALL)).isEmpty();
    }

    @Test
    void endedOccurrencesOfArchivedSchedulesAreExcluded() {
        MaintenanceWindowSchedule active = persistSchedule("s1");
        MaintenanceWindowSchedule archived = persistSchedule("s2", true);
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        persistRun(taskA, active, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, archived, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        em.clear();

        assertThat(runRepository.findEndedOccurrencesWithoutDigest(0L, 7_000L, ALL))
                .containsExactly(new EndedOccurrence(active.getId(), 1_000L, 2_000L));
    }

    @Test
    void endedOccurrencesAreBoundedByThePageAndTheRestComesNextOnceTheWatermarkMoves() {
        MaintenanceWindowSchedule first = persistSchedule("s1");
        MaintenanceWindowSchedule second = persistSchedule("s2");
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        persistRun(taskA, first, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskA, first, 5_000L, 6_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, second, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        assertThat(runRepository.findEndedOccurrencesWithoutDigest(0L, 7_000L, PageRequest.ofSize(2))).containsExactly(
                new EndedOccurrence(first.getId(), 1_000L, 2_000L),
                new EndedOccurrence(first.getId(), 5_000L, 6_000L));

        scheduleRepository.advanceLastDigestNotificationWindowStart(first.getId(), 5_000L);
        em.clear();

        assertThat(runRepository.findEndedOccurrencesWithoutDigest(0L, 7_000L, PageRequest.ofSize(2)))
                .containsExactly(new EndedOccurrence(second.getId(), 1_000L, 2_000L));
    }

    @Test
    void runsOfOneOccurrenceComeWithTheirTask() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        MaintenanceWindowSchedule other = persistSchedule("s2");
        MaintenanceWindowTask taskA = persistTask("wi-1");
        MaintenanceWindowTask taskB = persistTask("wi-2");
        MaintenanceWindowRun first = persistRun(taskA, schedule, 1_000L, 2_000L, MaintenanceRunStatus.COMPLETED);
        MaintenanceWindowRun second = persistRun(taskB, schedule, 1_000L, 2_000L, MaintenanceRunStatus.FAILED);
        persistRun(taskA, schedule, 5_000L, 6_000L, MaintenanceRunStatus.COMPLETED);
        persistRun(taskB, other, 5_000L, 6_000L, MaintenanceRunStatus.COMPLETED);
        em.flush();
        em.clear();

        List<MaintenanceWindowRun> runs = runRepository.findWithTaskByScheduleIdAndWindowStart(schedule.getId(), 1_000L);
        em.clear();

        assertThat(runs).extracting(MaintenanceWindowRun::getId).containsExactly(first.getId(), second.getId());
        // the task is fetched, so it is readable after the persistence context is gone
        assertThat(runs).extracting(run -> run.getMaintenanceWindowTask().getWorkItemId()).containsExactly("wi-1", "wi-2");
    }

    @Test
    void watermarksOnlyMoveForwardAndDoNotBumpTheVersion() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        em.clear();
        Integer version = scheduleRepository.findById(schedule.getId()).orElseThrow().getVersion();

        assertThat(scheduleRepository.advanceLastUpcomingNotificationWindowStart(schedule.getId(), 5_000L)).isEqualTo(1);
        assertThat(scheduleRepository.advanceLastUpcomingNotificationWindowStart(schedule.getId(), 1_000L)).isZero();
        assertThat(scheduleRepository.advanceLastUpcomingNotificationWindowStart(schedule.getId(), 5_000L)).isZero();
        assertThat(scheduleRepository.advanceLastDigestNotificationWindowStart(schedule.getId(), 3_000L)).isEqualTo(1);
        em.clear();

        MaintenanceWindowSchedule reloaded = scheduleRepository.findById(schedule.getId()).orElseThrow();
        assertThat(reloaded.getLastUpcomingNotificationWindowStart()).isEqualTo(5_000L);
        assertThat(reloaded.getLastDigestNotificationWindowStart()).isEqualTo(3_000L);
        assertThat(reloaded.getVersion()).isEqualTo(version);
    }

    @Test
    void savingAScheduleDoesNotMoveTheWatermarksBack() {
        MaintenanceWindowSchedule schedule = persistSchedule("s1");
        scheduleRepository.advanceLastDigestNotificationWindowStart(schedule.getId(), 3_000L);
        em.clear();
        MaintenanceWindowSchedule loaded = scheduleRepository.findById(schedule.getId()).orElseThrow();
        ReflectionTestUtils.setField(loaded, "lastDigestNotificationWindowStart", null);
        loaded.setDescription("edited");
        scheduleRepository.saveAndFlush(loaded);
        em.clear();

        assertThat(scheduleRepository.findById(schedule.getId()).orElseThrow().getLastDigestNotificationWindowStart()).isEqualTo(3_000L);
    }

    private MaintenanceWindowSchedule persistSchedule(String name) {
        return persistSchedule(name, false);
    }

    private MaintenanceWindowSchedule persistSchedule(String name, boolean archived) {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setArchived(archived);
        schedule.setAccountId(ACCOUNT_ID);
        schedule.setName(name);
        schedule.setScopeType(MaintenanceScopeType.ENVIRONMENT);
        schedule.setScopeId(ENV_CRN + name);
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("02:00");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);
        schedule.setCreatedAt(1L);
        schedule.setUpdatedAt(1L);
        schedule.setCreatedBy("crn:cdp:iam:us-west-1:acc-1:user:1");
        return em.persistAndFlush(schedule);
    }

    private MaintenanceWindowTask persistTask(String workItemId) {
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setAccountId(ACCOUNT_ID);
        task.setResourceCrn(DATAHUB_CRN);
        task.setEnvironmentCrn(ENV_CRN);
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

    private MaintenanceWindowRun persistRun(MaintenanceWindowTask task, MaintenanceWindowSchedule schedule, long windowStart, long windowEnd,
            MaintenanceRunStatus status) {
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setAccountId(ACCOUNT_ID);
        run.setMaintenanceWindowTask(task);
        run.setMaintenanceWindowSchedule(schedule);
        run.setResourceCrn(DATAHUB_CRN);
        run.setWindowStart(windowStart);
        run.setWindowEnd(windowEnd);
        run.setStatus(status);
        run.setPolicyRevision("rev-1");
        run.setCreatedAt(windowStart);
        run.setUpdatedAt(windowStart);
        run.setAttemptCount(1);
        return em.persistAndFlush(run);
    }
}
