package com.sequenceiq.maintenance.service;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeTypes;
import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowSkipRepository;
import com.sequenceiq.maintenance.service.model.MaintenanceWindowResourceIdentity;
import com.sequenceiq.maintenance.service.model.WindowOccurrence;

/**
 * Derives a task's display run status in its own transaction so a failed run/skip/schedule query rolls back only this
 * read and does not mark the caller's (get/list/update) persistence context rollback-only, which would otherwise fail
 * the whole response at commit with {@code UnexpectedRollbackException} despite the best-effort catch in
 * {@link MaintenanceWindowTaskRunStatusResolver}.
 * <p>
 * Precedence (see {@link #deriveStatus}):
 * <ul>
 *   <li>While a window is in progress: that occurrence's run wins; if it has not run yet, an active skip shows SKIPPED,
 *       else NOT_STARTED.</li>
 *   <li>Between windows: a skip on the next occurrence shows SKIPPED (a just-skipped task does not keep reading as its
 *       last run); otherwise the most recent terminal outcome (Completed/Failed) stays visible until the next window
 *       runs; a stale RUNNING run from a past window, or no run at all, shows NOT_STARTED.</li>
 * </ul>
 * {@link #deriveAll} is the batch form for list pages: it dedups schedule resolution per {@code (resource, environment)}
 * and loads runs and skips in one query each, instead of ~5 queries per task.
 */
@Service
public class MaintenanceWindowTaskRunStatusTxResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowTaskRunStatusTxResolver.class);

    private final MaintenanceWindowScheduleEligibilityService eligibilityService;

    private final MaintenanceOccurrenceCalculator occurrenceCalculator;

    private final MaintenanceWindowRunRepository runRepository;

    private final MaintenanceWindowSkipRepository skipRepository;

    private final Clock clock;

    @Inject
    public MaintenanceWindowTaskRunStatusTxResolver(
            MaintenanceWindowScheduleEligibilityService eligibilityService,
            MaintenanceOccurrenceCalculator occurrenceCalculator,
            MaintenanceWindowRunRepository runRepository,
            MaintenanceWindowSkipRepository skipRepository,
            Clock clock) {
        this.eligibilityService = eligibilityService;
        this.occurrenceCalculator = occurrenceCalculator;
        this.runRepository = runRepository;
        this.skipRepository = skipRepository;
        this.clock = clock;
    }

    @Transactional(TxType.REQUIRES_NEW)
    public MaintenanceTaskRunStatus derive(MaintenanceWindowTask task) {
        Optional<MaintenanceWindowRun> latestRun = runRepository.findTopByMaintenanceWindowTaskIdOrderByWindowStartDesc(task.getId());
        if (task.getStatus() == MaintenanceTaskStatus.COMPLETED) {
            // A completed task will not run on future windows; show its final outcome, not window-derived state.
            return lastOutcomeOrNotStarted(latestRun);
        }
        Optional<MaintenanceWindowSchedule> schedule = resolveSchedule(task);
        if (schedule.isEmpty()) {
            return MaintenanceTaskRunStatus.NOT_STARTED;
        }
        long now = clock.getCurrentTimeMillis();
        return deriveStatus(schedule.get(), now, latestRun, preloadSkips(List.of(schedule.get()), now));
    }

    /**
     * Batch derivation for a list page, in three phases: resolve each distinct {@code (resource, environment)} schedule
     * once, load the latest run per task and the relevant skip rows in one query each, then derive every task's status in
     * memory.
     * A fault degrades that task to NOT_STARTED (or, on a DB fault that rolls back this batch transaction, the whole
     * page via the caller's catch). Returns a status for every task id.
     */
    @Transactional(TxType.REQUIRES_NEW)
    public Map<Long, MaintenanceTaskRunStatus> deriveAll(List<MaintenanceWindowTask> tasks) {
        if (tasks.isEmpty()) {
            return Map.of();
        }
        long now = clock.getCurrentTimeMillis();
        Map<Long, MaintenanceWindowSchedule> scheduleByTask = resolveSchedules(tasks);
        Map<Long, MaintenanceWindowRun> latestRunByTask = runRepository.findLatestPerTask(
                        tasks.stream().map(MaintenanceWindowTask::getId).toList()).stream()
                .collect(Collectors.toMap(run -> run.getMaintenanceWindowTask().getId(), Function.identity()));
        Set<SkipKey> skips = preloadSkips(scheduleByTask.values(), now);

        Map<Long, MaintenanceTaskRunStatus> result = new HashMap<>();
        for (MaintenanceWindowTask task : tasks) {
            result.put(task.getId(), safeDecide(task, scheduleByTask.get(task.getId()), latestRunByTask.get(task.getId()), now, skips));
        }
        return result;
    }

    /**
     * Resolves each distinct {@code (resource, environment)} schedule once (accountId is constant across the page). A
     * task whose resolution fails is simply omitted — the derive phase treats a missing schedule as NOT_STARTED.
     */
    private Map<Long, MaintenanceWindowSchedule> resolveSchedules(List<MaintenanceWindowTask> tasks) {
        Map<ScheduleKey, Optional<MaintenanceWindowSchedule>> cache = new HashMap<>();
        Map<Long, MaintenanceWindowSchedule> scheduleByTask = new HashMap<>();
        for (MaintenanceWindowTask task : tasks) {
            try {
                cache.computeIfAbsent(new ScheduleKey(task.getResourceCrn(), task.getEnvironmentCrn()), key -> resolveSchedule(task))
                        .ifPresent(schedule -> scheduleByTask.put(task.getId(), schedule));
            } catch (RuntimeException e) {
                LOGGER.warn("Failed to resolve schedule for task {}; defaulting to NOT_STARTED", task.getId(), e);
            }
        }
        return scheduleByTask;
    }

    private MaintenanceTaskRunStatus safeDecide(
            MaintenanceWindowTask task, MaintenanceWindowSchedule schedule, MaintenanceWindowRun latestRun, long now, Set<SkipKey> skips) {
        if (task.getStatus() == MaintenanceTaskStatus.COMPLETED) {
            // A completed task will not run on future windows; show its final outcome, not window-derived state.
            return lastOutcomeOrNotStarted(Optional.ofNullable(latestRun));
        }
        if (schedule == null) {
            return MaintenanceTaskRunStatus.NOT_STARTED;
        }
        try {
            return deriveStatus(schedule, now, Optional.ofNullable(latestRun), skips);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to derive run status for task {}; defaulting to NOT_STARTED", task.getId(), e);
            return MaintenanceTaskRunStatus.NOT_STARTED;
        }
    }

    private MaintenanceTaskRunStatus deriveStatus(
            MaintenanceWindowSchedule schedule, long now, Optional<MaintenanceWindowRun> latestRun, Set<SkipKey> skips) {
        long scheduleId = schedule.getId();
        Optional<WindowOccurrence> current = occurrenceCalculator.findOccurrenceContaining(schedule, now);
        if (current.isPresent()) {
            // A window is in progress: the latest run is this occurrence's run iff its windowStart matches (no run can
            // exist for a later window). Otherwise show the occurrence's skip, else not-started-for-this-window.
            long windowStart = current.get().windowStart();
            if (latestRun.isPresent() && latestRun.get().getWindowStart() == windowStart) {
                return fromRunStatus(latestRun.get());
            }
            return skips.contains(new SkipKey(scheduleId, windowStart)) ? MaintenanceTaskRunStatus.SKIPPED : MaintenanceTaskRunStatus.NOT_STARTED;
        }

        // Between windows: an explicit skip on the next occurrence is forward-looking intent and wins over a stale past
        // run, so a task the user just skipped reads as SKIPPED rather than the previous window's COMPLETED/FAILED.
        boolean nextSkipped = occurrenceCalculator.findNextUpcomingOccurrence(schedule, now)
                .map(next -> skips.contains(new SkipKey(scheduleId, next.windowStart())))
                .orElse(false);
        if (nextSkipped) {
            return MaintenanceTaskRunStatus.SKIPPED;
        }
        // Keep the last outcome visible until the next window runs.
        return lastOutcomeOrNotStarted(latestRun);
    }

    /**
     * The task's last run outcome, used when no window is active (between windows, or a completed task). A RUNNING run
     * from a past window is stale now that no window is active (IN_PROGRESS would stick indefinitely until the reconciler
     * closes it), so it shows NOT_STARTED rather than claiming the task is still running; no run shows NOT_STARTED.
     */
    private static MaintenanceTaskRunStatus lastOutcomeOrNotStarted(Optional<MaintenanceWindowRun> latestRun) {
        if (latestRun.isEmpty()) {
            return MaintenanceTaskRunStatus.NOT_STARTED;
        }
        MaintenanceTaskRunStatus lastOutcome = fromRunStatus(latestRun.get());
        return lastOutcome == MaintenanceTaskRunStatus.IN_PROGRESS ? MaintenanceTaskRunStatus.NOT_STARTED : lastOutcome;
    }

    /**
     * Loads, in a single query, the skip rows for the current and next occurrence of every distinct schedule, so
     * {@link #deriveStatus} can test skip membership in memory. Returned as a set of {@code (scheduleId, windowStart)} keys so
     * the single-task and batch paths share the exact same decision.
     */
    private Set<SkipKey> preloadSkips(Iterable<MaintenanceWindowSchedule> schedules, long now) {
        Map<Long, MaintenanceWindowSchedule> distinctById = new HashMap<>();
        schedules.forEach(schedule -> distinctById.putIfAbsent(schedule.getId(), schedule));
        Set<Long> scheduleIds = new HashSet<>();
        Set<Long> windowStarts = new HashSet<>();
        for (MaintenanceWindowSchedule schedule : distinctById.values()) {
            try {
                occurrenceCalculator.findOccurrenceContaining(schedule, now)
                        .ifPresent(occurrence -> collectSkipLookup(scheduleIds, windowStarts, schedule.getId(), occurrence));
                occurrenceCalculator.findNextUpcomingOccurrence(schedule, now)
                        .ifPresent(occurrence -> collectSkipLookup(scheduleIds, windowStarts, schedule.getId(), occurrence));
            } catch (RuntimeException e) {
                // One schedule that fails to expand (e.g. an invalid persisted cron/timezone) must not blank the whole
                // page; its skips go unloaded and its own tasks degrade individually via safeDecide.
                LOGGER.warn("Failed to expand occurrences for schedule {}; skipping its skip preload", schedule.getId(), e);
            }
        }
        if (scheduleIds.isEmpty()) {
            return Set.of();
        }
        return skipRepository.findByMaintenanceWindowScheduleIdInAndWindowStartIn(scheduleIds, windowStarts).stream()
                .map(skip -> new SkipKey(skip.getMaintenanceWindowSchedule().getId(), skip.getWindowStart()))
                .collect(Collectors.toSet());
    }

    private static void collectSkipLookup(Set<Long> scheduleIds, Set<Long> windowStarts, long scheduleId, WindowOccurrence occurrence) {
        scheduleIds.add(scheduleId);
        windowStarts.add(occurrence.windowStart());
    }

    private Optional<MaintenanceWindowSchedule> resolveSchedule(MaintenanceWindowTask task) {
        MaintenanceScopeType scopeType = MaintenanceScopeTypes.fromResourceCrn(task.getResourceCrn());
        MaintenanceWindowResourceIdentity identity = new MaintenanceWindowResourceIdentity(
                task.getAccountId(), task.getEnvironmentCrn(), task.getResourceCrn(), scopeType);
        return eligibilityService.resolveEffectiveSchedule(identity);
    }

    private static MaintenanceTaskRunStatus fromRunStatus(MaintenanceWindowRun run) {
        return switch (run.getStatus()) {
            case RUNNING -> MaintenanceTaskRunStatus.IN_PROGRESS;
            case SKIPPED -> MaintenanceTaskRunStatus.SKIPPED;
            case COMPLETED -> MaintenanceTaskRunStatus.COMPLETED;
            case FAILED -> MaintenanceTaskRunStatus.FAILED;
            // Surfaced as its own display state (not FAILED): a reconciler-cancelled run was interrupted, so whether the
            // work happened is unknown — distinct from an observed failure, and consistent with the run-history view.
            case CANCELLED -> MaintenanceTaskRunStatus.CANCELLED;
            // PLANNED is not persisted today; treat an unstarted occurrence as NOT_STARTED. Exhaustive on purpose so a
            // new run status forces an explicit display mapping here.
            case PLANNED -> MaintenanceTaskRunStatus.NOT_STARTED;
        };
    }

    private record ScheduleKey(String resourceCrn, String environmentCrn) {
    }

    private record SkipKey(long scheduleId, long windowStart) {
    }
}
