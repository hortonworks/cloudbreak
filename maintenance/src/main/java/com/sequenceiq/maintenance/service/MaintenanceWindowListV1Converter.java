package com.sequenceiq.maintenance.service;

import java.util.List;
import java.util.Set;

import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowPagedResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunV1Response;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskDependencyResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskV1Response;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;

/**
 * Projects the internal task/run responses onto the operator-facing V1 DTOs and wraps a Spring {@link Page} in the
 * explicit paged response the public endpoints return. The internal responses carry fields that are not part of the
 * public contract (account id, submitter service, opaque payload/execution ref, optimistic-lock version); this
 * converter is the single place that drops them, keeping {@code org.springframework.data.domain.Page} out of the API.
 * <p>
 * Run {@code errorDetail} is <em>not</em> copied verbatim: the stored value is uncontrolled text (submitter HTTP
 * response bodies, {@code RuntimeException}/{@code ProcessingException} messages, arbitrary callback diagnostics) and
 * may contain internal URLs or operational markers. A failed run is projected to a fixed, bounded user-facing message;
 * the raw diagnostics stay on the internal API and in the logs, keyed by run id.
 */
@Component
public class MaintenanceWindowListV1Converter {

    static final String FAILED_RUN_MESSAGE =
            "The maintenance task run failed. Check the maintenance run history or contact support with the run id for details.";

    static final String CANCELLED_RUN_MESSAGE =
            "The maintenance task run was interrupted before its outcome was known. It is retried if the task's retry policy allows it.";

    /**
     * @param readableDependencyResourceCrns resource CRNs the caller may READ, used to decide whether a task's
     *     {@code dependsOn} reference (which may point at a <em>different</em> resource in the same account) is surfaced.
     *     A dependency on a resource not in this set is dropped — authorizing the listed resource does not authorize a
     *     nested one, so its CRN / task type / work-item id must not leak.
     */
    public MaintenanceWindowTaskV1ListResponse toTaskListResponse(
            Page<MaintenanceWindowTaskResponse> page, Set<String> readableDependencyResourceCrns) {
        MaintenanceWindowTaskV1ListResponse response = new MaintenanceWindowTaskV1ListResponse();
        copyPageMetadata(page, response, page.getContent().stream()
                .map(task -> toTaskV1Response(task, readableDependencyResourceCrns))
                .toList());
        return response;
    }

    public MaintenanceWindowRunV1ListResponse toRunListResponse(Page<MaintenanceWindowRunResponse> page) {
        MaintenanceWindowRunV1ListResponse response = new MaintenanceWindowRunV1ListResponse();
        copyPageMetadata(page, response, page.getContent().stream().map(this::toRunV1Response).toList());
        return response;
    }

    private MaintenanceWindowTaskV1Response toTaskV1Response(
            MaintenanceWindowTaskResponse task, Set<String> readableDependencyResourceCrns) {
        MaintenanceWindowTaskV1Response response = new MaintenanceWindowTaskV1Response();
        response.setId(task.getId());
        response.setResourceCrn(task.getResourceCrn());
        response.setEnvironmentCrn(task.getEnvironmentCrn());
        response.setTaskType(task.getTaskType());
        response.setWorkItemId(task.getWorkItemId());
        response.setTaskKind(task.getTaskKind());
        response.setStatus(task.getStatus());
        response.setRunStatus(task.getRunStatus());
        response.setPriority(task.getPriority());
        response.setDependsOn(projectDependency(task.getDependsOn(), readableDependencyResourceCrns));
        response.setRetryWithinOccurrence(task.isRetryWithinOccurrence());
        response.setMaxAttemptsPerOccurrence(task.getMaxAttemptsPerOccurrence());
        response.setRetryCooldownMinutes(task.getRetryCooldownMinutes());
        response.setCreatedAt(task.getCreatedAt());
        response.setUpdatedAt(task.getUpdatedAt());
        response.setCreatedBy(task.getCreatedBy());
        response.setUpdatedBy(task.getUpdatedBy());
        response.setDisabledAt(task.getDisabledAt());
        response.setCompletedAt(task.getCompletedAt());
        return response;
    }

    private MaintenanceWindowRunV1Response toRunV1Response(MaintenanceWindowRunResponse run) {
        MaintenanceWindowRunV1Response response = new MaintenanceWindowRunV1Response();
        response.setId(run.getId());
        response.setTaskId(run.getTaskId());
        response.setResourceCrn(run.getResourceCrn());
        response.setStatus(run.getStatus());
        response.setErrorDetail(failureMessage(run.getStatus()));
        response.setWindowStart(run.getWindowStart());
        response.setWindowEnd(run.getWindowEnd());
        response.setWindowExecutionStart(run.getWindowExecutionStart());
        response.setWindowExecutionEnd(run.getWindowExecutionEnd());
        response.setCreatedAt(run.getCreatedAt());
        response.setAttemptCount(run.getAttemptCount());
        return response;
    }

    /**
     * Returns a fixed, bounded message for a failed or cancelled run (so no uncontrolled internal {@code errorDetail} reaches
     * the public API), and {@code null} for any other status.
     */
    private static String failureMessage(String status) {
        if (MaintenanceRunStatus.FAILED.name().equals(status)) {
            return FAILED_RUN_MESSAGE;
        }
        return MaintenanceRunStatus.CANCELLED.name().equals(status) ? CANCELLED_RUN_MESSAGE : null;
    }

    /**
     * Surfaces the {@code dependsOn} reference only when the caller may READ the prerequisite's resource; otherwise drops
     * it (returns {@code null}) so a dependency on an unreadable resource cannot leak that resource's CRN, task type or
     * work-item id. A dependency on the listed resource itself is already authorized and so is included.
     */
    private static MaintenanceWindowTaskDependencyResponse projectDependency(
            MaintenanceWindowTaskDependencyResponse dependsOn, Set<String> readableDependencyResourceCrns) {
        if (dependsOn == null || !readableDependencyResourceCrns.contains(dependsOn.getResourceCrn())) {
            return null;
        }
        return dependsOn;
    }

    private static <S, T> void copyPageMetadata(Page<S> page, MaintenanceWindowPagedResponse<T> target, List<T> items) {
        target.setItems(items);
        target.setPage(page.getNumber());
        target.setSize(page.getSize());
        target.setTotalElements(page.getTotalElements());
        target.setTotalPages(page.getTotalPages());
    }
}
