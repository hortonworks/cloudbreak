package com.sequenceiq.maintenance.service;

import java.text.ParseException;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import org.quartz.CronExpression;
import org.springframework.stereotype.Component;

import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.service.model.WindowOccurrence;

/**
 * Expands a {@link MaintenanceWindowSchedule} into concrete {@link WindowOccurrence} intervals according to its
 * recurrence kind. All occurrences use half-open intervals {@code [windowStart, windowEnd)} in epoch milliseconds;
 * local start times are interpreted in the schedule's timezone.
 */
@Component
public class MaintenanceOccurrenceCalculator {

    /**
     * All occurrences whose start falls in {@code [rangeStartInclusiveMs, rangeEndExclusiveMs)}.
     */
    public List<WindowOccurrence> expandOccurrences(MaintenanceWindowSchedule schedule, long rangeStartInclusiveMs, long rangeEndExclusiveMs) {
        return expandOccurrences(schedule, rangeStartInclusiveMs, rangeEndExclusiveMs, 0);
    }

    /**
     * Same as {@link #expandOccurrences(MaintenanceWindowSchedule, long, long)} but stops once {@code maxOccurrences}
     * matching starts have been collected. Use {@code maxOccurrences <= 0} for no limit (full horizon walk).
     */
    public List<WindowOccurrence> expandOccurrences(
            MaintenanceWindowSchedule schedule, long rangeStartInclusiveMs, long rangeEndExclusiveMs, int maxOccurrences) {
        ZoneId zone = ZoneId.of(schedule.getTimezone());
        long durationMs = TimeUnit.MINUTES.toMillis(schedule.getDurationMinutes());
        return switch (schedule.getRecurrenceKind()) {
            case WEEKLY -> expandWeekly(schedule, zone, durationMs, rangeStartInclusiveMs, rangeEndExclusiveMs, maxOccurrences);
            case MONTHLY_NTH_WEEKDAY ->
                    expandMonthlyNthWeekday(schedule, zone, durationMs, rangeStartInclusiveMs, rangeEndExclusiveMs, maxOccurrences);
            case MONTHLY_DAY_OF_MONTH ->
                    expandMonthlyDayOfMonth(schedule, zone, durationMs, rangeStartInclusiveMs, rangeEndExclusiveMs, maxOccurrences);
            case CRON -> expandCron(schedule, zone, durationMs, rangeStartInclusiveMs, rangeEndExclusiveMs, maxOccurrences);
        };
    }

    /**
     * Earliest upcoming occurrence from {@link #listUpcomingOccurrences}, or empty if none within the occurrence horizon.
     */
    public Optional<WindowOccurrence> findNextUpcomingOccurrence(MaintenanceWindowSchedule schedule, long nowMs) {
        return listUpcomingOccurrences(schedule, nowMs).stream().findFirst();
    }

    /**
     * Earliest occurrence that has not started yet ({@code windowStart > nowMs}); unlike {@link #findNextUpcomingOccurrence}, a window
     * in progress is not returned.
     */
    public Optional<WindowOccurrence> findNextOccurrenceStartingAfter(MaintenanceWindowSchedule schedule, long nowMs) {
        return listUpcomingOccurrences(schedule, nowMs).stream()
                .filter(occurrence -> occurrence.windowStart() > nowMs)
                .findFirst();
    }

    /**
     * Occurrences whose window has not yet ended ({@code windowEnd > nowMs}), including any window currently in progress.
     */
    public List<WindowOccurrence> listUpcomingOccurrences(MaintenanceWindowSchedule schedule, long nowMs) {
        long durationMs = TimeUnit.MINUTES.toMillis(schedule.getDurationMinutes());
        long horizonEnd = nowMs + MaintenanceWindowScheduleValidator.OCCURRENCE_HORIZON_MS;
        return expandOccurrences(schedule, nowMs - durationMs, horizonEnd).stream()
                .filter(occurrence -> occurrence.windowEnd() > nowMs)
                .toList();
    }

    /**
     * Returns the occurrence whose half-open interval {@code [windowStart, windowEnd)} contains {@code nowMs}, if any.
     * Any occurrence containing {@code nowMs} must have started within {@code durationMs} of it; the extra day of
     * lookback is defensive slack for DST/timezone folds at monthly boundaries.
     */
    public Optional<WindowOccurrence> findOccurrenceContaining(MaintenanceWindowSchedule schedule, long nowMs) {
        long durationMs = TimeUnit.MINUTES.toMillis(schedule.getDurationMinutes());
        long lookbackMs = durationMs + TimeUnit.DAYS.toMillis(1);
        return expandOccurrences(schedule, nowMs - lookbackMs, nowMs + 1).stream()
                .filter(occurrence -> occurrence.windowStart() <= nowMs && nowMs < occurrence.windowEnd())
                .findFirst();
    }

    private List<WindowOccurrence> expandWeekly(
            MaintenanceWindowSchedule schedule,
            ZoneId zone,
            long durationMs,
            long rangeStartInclusiveMs,
            long rangeEndExclusiveMs,
            int maxOccurrences) {
        List<WindowOccurrence> occurrences = new ArrayList<>();
        LocalTime startTime = LocalTime.parse(schedule.getStartLocalTime());
        DayOfWeek targetDay = DayOfWeek.valueOf(schedule.getDayOfWeek().name());
        LocalDate firstOccurrenceDate = Instant.ofEpochMilli(rangeStartInclusiveMs).atZone(zone).toLocalDate()
                .with(TemporalAdjusters.nextOrSame(targetDay));
        ZonedDateTime next = occurrenceStart(firstOccurrenceDate, startTime, zone);
        if (next.toInstant().toEpochMilli() < rangeStartInclusiveMs) {
            next = occurrenceStart(firstOccurrenceDate.plusWeeks(1), startTime, zone);
        }
        while (next.toInstant().toEpochMilli() < rangeEndExclusiveMs) {
            addOccurrence(occurrences, next, durationMs);
            if (reachedOccurrenceLimit(occurrences, maxOccurrences)) {
                break;
            }
            next = occurrenceStart(next.toLocalDate().plusWeeks(1), startTime, zone);
        }
        return occurrences;
    }

    private List<WindowOccurrence> expandMonthlyNthWeekday(
            MaintenanceWindowSchedule schedule,
            ZoneId zone,
            long durationMs,
            long rangeStartInclusiveMs,
            long rangeEndExclusiveMs,
            int maxOccurrences) {
        List<WindowOccurrence> occurrences = new ArrayList<>();
        LocalTime startTime = LocalTime.parse(schedule.getStartLocalTime());
        DayOfWeek targetDay = DayOfWeek.valueOf(schedule.getDayOfWeek().name());
        ZonedDateTime monthCursor = Instant.ofEpochMilli(rangeStartInclusiveMs).atZone(zone).toLocalDate()
                .withDayOfMonth(1).atStartOfDay(zone);
        ZonedDateTime rangeEnd = Instant.ofEpochMilli(rangeEndExclusiveMs).atZone(zone);
        while (!monthCursor.isAfter(rangeEnd)) {
            LocalDate candidateDate = monthCursor.toLocalDate()
                    .with(TemporalAdjusters.dayOfWeekInMonth(schedule.getWeekOrdinal(), targetDay));
            ZonedDateTime candidate = occurrenceStart(candidateDate, startTime, zone);
            if (candidateDate.getMonth() == monthCursor.getMonth()) {
                long startMs = candidate.toInstant().toEpochMilli();
                if (startMs >= rangeStartInclusiveMs && startMs < rangeEndExclusiveMs) {
                    addOccurrence(occurrences, candidate, durationMs);
                    if (reachedOccurrenceLimit(occurrences, maxOccurrences)) {
                        return occurrences;
                    }
                }
            }
            monthCursor = monthCursor.plusMonths(1);
        }
        return occurrences;
    }

    private List<WindowOccurrence> expandMonthlyDayOfMonth(
            MaintenanceWindowSchedule schedule,
            ZoneId zone,
            long durationMs,
            long rangeStartInclusiveMs,
            long rangeEndExclusiveMs,
            int maxOccurrences) {
        List<WindowOccurrence> occurrences = new ArrayList<>();
        LocalTime startTime = LocalTime.parse(schedule.getStartLocalTime());
        ZonedDateTime monthCursor = Instant.ofEpochMilli(rangeStartInclusiveMs).atZone(zone).toLocalDate()
                .withDayOfMonth(1).atStartOfDay(zone);
        ZonedDateTime rangeEnd = Instant.ofEpochMilli(rangeEndExclusiveMs).atZone(zone);
        while (!monthCursor.isAfter(rangeEnd)) {
            int lengthOfMonth = monthCursor.toLocalDate().lengthOfMonth();
            int dayOfMonth = Math.min(schedule.getDayOfMonth(), lengthOfMonth);
            ZonedDateTime candidate = occurrenceStart(monthCursor.toLocalDate().withDayOfMonth(dayOfMonth), startTime, zone);
            long startMs = candidate.toInstant().toEpochMilli();
            if (startMs >= rangeStartInclusiveMs && startMs < rangeEndExclusiveMs) {
                addOccurrence(occurrences, candidate, durationMs);
                if (reachedOccurrenceLimit(occurrences, maxOccurrences)) {
                    return occurrences;
                }
            }
            monthCursor = monthCursor.plusMonths(1);
        }
        return occurrences;
    }

    private List<WindowOccurrence> expandCron(
            MaintenanceWindowSchedule schedule,
            ZoneId zone,
            long durationMs,
            long rangeStartInclusiveMs,
            long rangeEndExclusiveMs,
            int maxOccurrences) {
        List<WindowOccurrence> occurrences = new ArrayList<>();
        try {
            CronExpression cronExpression = new CronExpression(schedule.getCronExpression());
            cronExpression.setTimeZone(TimeZone.getTimeZone(zone));
            Date after = new Date(rangeStartInclusiveMs - 1);
            while (true) {
                Date next = cronExpression.getNextValidTimeAfter(after);
                if (next == null || next.getTime() >= rangeEndExclusiveMs) {
                    break;
                }
                if (next.getTime() >= rangeStartInclusiveMs) {
                    occurrences.add(new WindowOccurrence(next.getTime(), next.getTime() + durationMs));
                    if (reachedOccurrenceLimit(occurrences, maxOccurrences)) {
                        break;
                    }
                }
                after = next;
            }
        } catch (ParseException e) {
            throw new IllegalArgumentException("Invalid cron expression: " + schedule.getCronExpression(), e);
        }
        return occurrences;
    }

    /**
     * Resolves a window start from its local date in the schedule's zone, never carrying a prior offset. This keeps a
     * DST fall-back day resolving to one stable instant (the earlier offset) rather than flipping between the pre- and
     * post-transition offsets depending on where the expansion range happens to start.
     */
    private static ZonedDateTime occurrenceStart(LocalDate localDate, LocalTime startTime, ZoneId zone) {
        return localDate.atTime(startTime).atZone(zone);
    }

    private static boolean reachedOccurrenceLimit(List<WindowOccurrence> occurrences, int maxOccurrences) {
        return maxOccurrences > 0 && occurrences.size() >= maxOccurrences;
    }

    private void addOccurrence(List<WindowOccurrence> occurrences, ZonedDateTime start, long durationMs) {
        long startMs = start.toInstant().toEpochMilli();
        occurrences.add(new WindowOccurrence(startMs, startMs + durationMs));
    }
}
