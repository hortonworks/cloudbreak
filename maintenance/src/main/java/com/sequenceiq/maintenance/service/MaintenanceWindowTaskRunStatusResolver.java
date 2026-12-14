package com.sequenceiq.maintenance.service;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import jakarta.inject.Inject;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.sequenceiq.maintenance.domain.MaintenanceTaskStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;

/**
 * Derives a task's display run status ({@link MaintenanceTaskRunStatus}) so the UI can show Not started / In progress /
 * Skipped / Completed / Failed / Cancelled without loading runs itself.
 * <p>
 * Only ACTIVE and COMPLETED tasks get a run status; a DISABLED/DELETED task does not run on its windows, so deriving one
 * would read as "will run". Those return {@code null} (and are excluded from the batch so they cost no queries).
 * <p>
 * Best-effort: a failure deriving run status must not fail the whole get/list, so it degrades to NOT_STARTED. The
 * derivation runs in its own transaction ({@link MaintenanceWindowTaskRunStatusTxResolver}) so a failing query rolls back
 * only that nested read; catching here (outside that boundary) then leaves the caller's transaction committable.
 */
@Component
public class MaintenanceWindowTaskRunStatusResolver {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowTaskRunStatusResolver.class);

    private final MaintenanceWindowTaskRunStatusTxResolver txResolver;

    @Inject
    public MaintenanceWindowTaskRunStatusResolver(MaintenanceWindowTaskRunStatusTxResolver txResolver) {
        this.txResolver = txResolver;
    }

    public String resolve(MaintenanceWindowTask task) {
        if (!derivable(task)) {
            return null;
        }
        try {
            return txResolver.derive(task).name();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to derive run status for task {}; defaulting to NOT_STARTED", task.getId(), e);
            return MaintenanceTaskRunStatus.NOT_STARTED.name();
        }
    }

    /**
     * Batch variant for a list page: one call derives every derivable task's status with bounded queries. Tasks that are
     * not derivable are omitted (the caller reads them as {@code null}); on a batch failure the derivable tasks degrade
     * to NOT_STARTED rather than failing the response.
     */
    public Map<Long, String> resolveAll(List<MaintenanceWindowTask> tasks) {
        List<MaintenanceWindowTask> derivable = tasks.stream().filter(this::derivable).toList();
        if (derivable.isEmpty()) {
            return Map.of();
        }
        try {
            return txResolver.deriveAll(derivable).entrySet().stream()
                    .collect(Collectors.toMap(Map.Entry::getKey, entry -> entry.getValue().name()));
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to derive run status for a page of {} tasks; defaulting all to NOT_STARTED", derivable.size(), e);
            return derivable.stream().collect(Collectors.toMap(
                    MaintenanceWindowTask::getId, task -> MaintenanceTaskRunStatus.NOT_STARTED.name(), (first, second) -> first));
        }
    }

    private boolean derivable(MaintenanceWindowTask task) {
        MaintenanceTaskStatus status = task.getStatus();
        return status == MaintenanceTaskStatus.ACTIVE || status == MaintenanceTaskStatus.COMPLETED;
    }
}
