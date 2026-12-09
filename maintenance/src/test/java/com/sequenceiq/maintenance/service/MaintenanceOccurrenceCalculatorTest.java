package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.service.model.WindowOccurrence;

class MaintenanceOccurrenceCalculatorTest {

    private final MaintenanceOccurrenceCalculator calculator = new MaintenanceOccurrenceCalculator();

    @Test
    void expandWeeklyOccurrences() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);

        long rangeStart = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli();
        long rangeEnd = Instant.parse("2025-02-01T00:00:00Z").toEpochMilli();
        List<WindowOccurrence> occurrences = calculator.expandOccurrences(schedule, rangeStart, rangeEnd);

        assertThat(occurrences).hasSize(4);
        assertThat(occurrences.get(0).windowStart()).isEqualTo(Instant.parse("2025-01-06T09:00:00Z").toEpochMilli());
        assertThat(occurrences.get(0).windowEnd()).isEqualTo(Instant.parse("2025-01-06T10:00:00Z").toEpochMilli());
    }

    @Test
    void expandMonthlyNthWeekdayOccurrences() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_NTH_WEEKDAY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);
        schedule.setWeekOrdinal(2);

        long rangeStart = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli();
        long rangeEnd = Instant.parse("2025-03-01T00:00:00Z").toEpochMilli();
        List<WindowOccurrence> occurrences = calculator.expandOccurrences(schedule, rangeStart, rangeEnd);

        assertThat(occurrences).hasSize(2);
        assertThat(occurrences.get(0).windowStart()).isEqualTo(Instant.parse("2025-01-13T09:00:00Z").toEpochMilli());
        assertThat(occurrences.get(1).windowStart()).isEqualTo(Instant.parse("2025-02-10T09:00:00Z").toEpochMilli());
    }

    @Test
    void expandMonthlyNthWeekdaySkipsMonthsWithoutEnoughWeekdays() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_NTH_WEEKDAY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.FRIDAY);
        schedule.setWeekOrdinal(5);

        long rangeStart = Instant.parse("2025-04-01T00:00:00Z").toEpochMilli();
        long rangeEnd = Instant.parse("2025-06-01T00:00:00Z").toEpochMilli();
        List<WindowOccurrence> occurrences = calculator.expandOccurrences(schedule, rangeStart, rangeEnd);

        assertThat(occurrences).hasSize(1);
        assertThat(occurrences.get(0).windowStart()).isEqualTo(Instant.parse("2025-05-30T09:00:00Z").toEpochMilli());
    }

    @Test
    void expandMonthlyDayOfMonthClampsShortMonths() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_DAY_OF_MONTH);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("12:00");
        schedule.setDayOfMonth(31);

        long rangeStart = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli();
        long rangeEnd = Instant.parse("2025-04-01T00:00:00Z").toEpochMilli();
        List<WindowOccurrence> occurrences = calculator.expandOccurrences(schedule, rangeStart, rangeEnd);

        assertThat(occurrences).hasSize(3);
        assertThat(occurrences.get(1).windowStart()).isEqualTo(Instant.parse("2025-02-28T12:00:00Z").toEpochMilli());
    }

    @Test
    void findNextUpcomingOccurrenceSkipsPastWindows() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setAccountId("acc");
        schedule.setName("weekly");
        schedule.setScopeType(MaintenanceScopeType.TENANT);
        schedule.setScopeId("acc");
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);

        long now = Instant.parse("2025-01-06T10:30:00Z").toEpochMilli();
        WindowOccurrence next = calculator.findNextUpcomingOccurrence(schedule, now).orElseThrow();

        assertThat(next.windowStart()).isEqualTo(Instant.parse("2025-01-13T09:00:00Z").toEpochMilli());
    }

    @Test
    void listUpcomingOccurrencesIncludesInProgressWindowAsFirstEntry() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);

        long now = Instant.parse("2025-01-06T09:30:00Z").toEpochMilli();
        List<WindowOccurrence> upcoming = calculator.listUpcomingOccurrences(schedule, now);

        assertThat(upcoming).isNotEmpty();
        assertThat(upcoming.get(0).windowStart()).isEqualTo(Instant.parse("2025-01-06T09:00:00Z").toEpochMilli());
        assertThat(calculator.findNextUpcomingOccurrence(schedule, now)).contains(upcoming.get(0));
    }

    @Test
    void findNextOccurrenceStartingAfterSkipsTheWindowInProgress() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);

        long now = Instant.parse("2025-01-06T09:30:00Z").toEpochMilli();
        WindowOccurrence next = calculator.findNextOccurrenceStartingAfter(schedule, now).orElseThrow();

        assertThat(next.windowStart()).isEqualTo(Instant.parse("2025-01-13T09:00:00Z").toEpochMilli());
    }

    @Test
    void findOccurrenceContainingResolvesMonthlyDayOfMonthWithDurationBasedLookback() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_DAY_OF_MONTH);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfMonth(15);

        long windowStart = Instant.parse("2025-02-15T09:00:00Z").toEpochMilli();
        long now = Instant.parse("2025-02-15T09:30:00Z").toEpochMilli();

        assertThat(calculator.findOccurrenceContaining(schedule, now).orElseThrow().windowStart()).isEqualTo(windowStart);
    }

    @Test
    void findOccurrenceContainingResolvesMonthlyNthWeekdayWithDurationBasedLookback() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_NTH_WEEKDAY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("08:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);
        schedule.setWeekOrdinal(4);

        long windowStart = Instant.parse("2025-02-24T08:00:00Z").toEpochMilli();
        long now = Instant.parse("2025-02-24T08:30:00Z").toEpochMilli();

        assertThat(calculator.findOccurrenceContaining(schedule, now).orElseThrow().windowStart()).isEqualTo(windowStart);
    }

    @Test
    void expandWeeklyOccurrencesAcrossDstSpringForward() {
        // 2025-03-09 is the US spring-forward day: 02:00-02:59 does not exist (clocks jump 02:00 EST -> 03:00 EDT). A
        // 02:30 local start falls in the gap, so atZone shifts it forward an hour to 03:30 EDT (07:30Z) rather than
        // inventing a non-existent instant. The following week (2025-03-16) is normal EDT, so 02:30 = 06:30Z.
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("America/New_York");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("02:30");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);

        long rangeStart = Instant.parse("2025-03-01T00:00:00Z").toEpochMilli();
        long rangeEnd = Instant.parse("2025-03-31T00:00:00Z").toEpochMilli();
        List<WindowOccurrence> occurrences = calculator.expandOccurrences(schedule, rangeStart, rangeEnd);

        assertThat(occurrences).hasSize(5);
        // Gap day: 02:30 shifted to 03:30 EDT.
        assertThat(occurrences.get(1).windowStart()).isEqualTo(Instant.parse("2025-03-09T07:30:00Z").toEpochMilli());
        // Normal week: 02:30 EDT.
        assertThat(occurrences.get(2).windowStart()).isEqualTo(Instant.parse("2025-03-16T06:30:00Z").toEpochMilli());
    }

    @Test
    void expandWeeklyResolvesSingleCanonicalStartAcrossDstFallBack() {
        // 2025-11-02 is the US fall-back day: 01:00-01:59 occurs twice (EDT -04:00, then EST -05:00). A 01:30 window
        // must resolve to ONE canonical instant (the earlier EDT offset, 05:30Z), not two.
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("America/New_York");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("01:30");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);

        List<WindowOccurrence> weekend = calculator.expandOccurrences(
                schedule, Instant.parse("2025-11-01T00:00:00Z").toEpochMilli(), Instant.parse("2025-11-03T00:00:00Z").toEpochMilli());
        assertThat(weekend).hasSize(1);
        assertThat(weekend.get(0).windowStart()).isEqualTo(Instant.parse("2025-11-02T05:30:00Z").toEpochMilli());

        // A range beginning after the canonical start must NOT resurrect the window at the post-transition offset
        // (01:30 EST = 06:30Z). Before the fix the first occurrence carried the range-start offset and produced 06:30Z.
        List<WindowOccurrence> afterCanonicalStart = calculator.expandOccurrences(
                schedule, Instant.parse("2025-11-02T06:00:00Z").toEpochMilli(), Instant.parse("2025-11-03T00:00:00Z").toEpochMilli());
        assertThat(afterCanonicalStart).isEmpty();
    }

    @Test
    void findOccurrenceContainingIsStableAcrossDstFallBack() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("America/New_York");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("01:30");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);

        long canonicalStart = Instant.parse("2025-11-02T05:30:00Z").toEpochMilli();
        for (String now : List.of("2025-11-02T05:30:00Z", "2025-11-02T06:30:00Z", "2025-11-02T07:29:00Z")) {
            long nowMs = Instant.parse(now).toEpochMilli();
            assertThat(calculator.findOccurrenceContaining(schedule, nowMs).orElseThrow().windowStart())
                    .as("now=%s", now)
                    .isEqualTo(canonicalStart);
        }
        // windowEnd (07:30Z) is exclusive.
        assertThat(calculator.findOccurrenceContaining(schedule, Instant.parse("2025-11-02T07:30:00Z").toEpochMilli())).isEmpty();
    }

    @Test
    void expandMonthlyNthWeekdayResolvesSingleCanonicalStartAcrossDstFallBack() {
        // 2026-11-01 is both the US fall-back day and the 1st Sunday of November, and the fall-back is on the 1st of the
        // month - the case the monthly code can get wrong. A 01:30 window must resolve to the earlier (EDT) offset
        // 05:30Z regardless of where the range starts; before the fix a range starting after the transition gave 06:30Z.
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_NTH_WEEKDAY);
        schedule.setTimezone("America/New_York");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("01:30");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);
        schedule.setWeekOrdinal(1);

        List<WindowOccurrence> occurrences = calculator.expandOccurrences(
                schedule, Instant.parse("2026-11-01T04:00:00Z").toEpochMilli(), Instant.parse("2026-11-02T00:00:00Z").toEpochMilli());
        assertThat(occurrences).hasSize(1);
        assertThat(occurrences.get(0).windowStart()).isEqualTo(Instant.parse("2026-11-01T05:30:00Z").toEpochMilli());

        // A range beginning after the canonical start must not resurrect the window at the post-transition offset.
        assertThat(calculator.expandOccurrences(
                schedule, Instant.parse("2026-11-01T06:00:00Z").toEpochMilli(), Instant.parse("2026-11-02T00:00:00Z").toEpochMilli()))
                .isEmpty();
    }

    @Test
    void expandMonthlyDayOfMonthResolvesSingleCanonicalStartAcrossDstFallBack() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.MONTHLY_DAY_OF_MONTH);
        schedule.setTimezone("America/New_York");
        schedule.setDurationMinutes(120);
        schedule.setStartLocalTime("01:30");
        schedule.setDayOfMonth(1);

        List<WindowOccurrence> occurrences = calculator.expandOccurrences(
                schedule, Instant.parse("2026-11-01T04:00:00Z").toEpochMilli(), Instant.parse("2026-11-02T00:00:00Z").toEpochMilli());
        assertThat(occurrences).hasSize(1);
        assertThat(occurrences.get(0).windowStart()).isEqualTo(Instant.parse("2026-11-01T05:30:00Z").toEpochMilli());

        assertThat(calculator.expandOccurrences(
                schedule, Instant.parse("2026-11-01T06:00:00Z").toEpochMilli(), Instant.parse("2026-11-02T00:00:00Z").toEpochMilli()))
                .isEmpty();
    }

    @Test
    void findOccurrenceContainingReturnsActiveHalfOpenInterval() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setStartLocalTime("09:00");
        schedule.setDayOfWeek(DayOfWeek.MONDAY);

        long start = Instant.parse("2025-01-06T09:00:00Z").toEpochMilli();
        long end = Instant.parse("2025-01-06T10:00:00Z").toEpochMilli();
        assertThat(calculator.findOccurrenceContaining(schedule, start).orElseThrow().windowStart()).isEqualTo(start);
        assertThat(calculator.findOccurrenceContaining(schedule, end - 1).orElseThrow().windowEnd()).isEqualTo(end);
        assertThat(calculator.findOccurrenceContaining(schedule, end)).isEmpty();
    }

    @Test
    void expandCronStopsAtMaxOccurrences() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.CRON);
        schedule.setTimezone("UTC");
        schedule.setDurationMinutes(60);
        schedule.setCronExpression("* * * * * ?");

        long rangeStart = Instant.parse("2025-01-01T00:00:00Z").toEpochMilli();
        long rangeEnd = rangeStart + MaintenanceWindowScheduleValidator.OCCURRENCE_HORIZON_MS;
        List<WindowOccurrence> occurrences =
                calculator.expandOccurrences(schedule, rangeStart, rangeEnd, MaintenanceWindowScheduleValidator.MAX_OCCURRENCES_FOR_VALIDATION + 1);

        assertThat(occurrences).hasSize(MaintenanceWindowScheduleValidator.MAX_OCCURRENCES_FOR_VALIDATION + 1);
    }
}
