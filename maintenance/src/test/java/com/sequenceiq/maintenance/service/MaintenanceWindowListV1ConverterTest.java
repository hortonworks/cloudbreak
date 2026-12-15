package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.sequenceiq.cloudbreak.common.json.JsonUtil;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunOccurrenceV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunOccurrenceV1Response;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskDependencyResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskV1ListResponse;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunOccurrenceSummary;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunStatusTotals;
import com.sequenceiq.maintenance.service.model.MaintenanceRunOccurrenceListing;

class MaintenanceWindowListV1ConverterTest {

    private static final String A_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-a";

    private static final String B_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-b";

    private final MaintenanceWindowListV1Converter underTest = new MaintenanceWindowListV1Converter();

    /**
     * Regression (reviewer): the stored {@code errorDetail} is uncontrolled text (submitter response bodies, exception
     * messages, arbitrary callback diagnostics) and may carry internal URLs/markers. The public DTO must never echo it —
     * a failed run gets the fixed, bounded message instead.
     */
    @Test
    void failedRunDoesNotLeakInternalErrorDetailAndReturnsBoundedMessage() {
        String sensitive = "ProcessingException: java.net.ConnectException to "
                + "http://datalake.cloudbreak.svc.cluster.local:8080/dl/internal/rotate "
                + "ca-bundle=/etc/secrets/ca.pem traceId=abc-123 stack=com.sequenceiq.internal.Foo.bar";
        MaintenanceWindowRunResponse run = new MaintenanceWindowRunResponse();
        run.setId(7L);
        run.setStatus(MaintenanceRunStatus.FAILED.name());
        run.setErrorDetail(sensitive);

        MaintenanceWindowRunV1ListResponse result = underTest.toRunListResponse(page(run));

        String projected = result.getItems().get(0).getErrorDetail();
        assertThat(projected).isEqualTo(MaintenanceWindowListV1Converter.FAILED_RUN_MESSAGE);
        assertThat(projected)
                .doesNotContain("cluster.local")
                .doesNotContain("http://")
                .doesNotContain("/etc/secrets")
                .doesNotContain("traceId")
                .doesNotContain("com.sequenceiq");
    }

    @Test
    void cancelledRunReturnsBoundedInterruptedMessage() {
        MaintenanceWindowRunResponse run = new MaintenanceWindowRunResponse();
        run.setId(9L);
        run.setStatus(MaintenanceRunStatus.CANCELLED.name());
        run.setErrorDetail("The submitter did not report an outcome within 1440 minutes of accepting the dispatch.");

        MaintenanceWindowRunV1ListResponse result = underTest.toRunListResponse(page(run));

        assertThat(result.getItems().get(0).getErrorDetail()).isEqualTo(MaintenanceWindowListV1Converter.CANCELLED_RUN_MESSAGE);
    }

    @Test
    void nonFailedRunHasNoErrorDetail() {
        MaintenanceWindowRunResponse run = new MaintenanceWindowRunResponse();
        run.setId(8L);
        run.setStatus(MaintenanceRunStatus.COMPLETED.name());
        // Defensive: even if an errorDetail somehow lingers on a non-failed row, it must not surface.
        run.setErrorDetail("internal marker http://svc.cluster.local/x");

        MaintenanceWindowRunV1ListResponse result = underTest.toRunListResponse(page(run));

        assertThat(result.getItems().get(0).getErrorDetail()).isNull();
    }

    /**
     * Regression (reviewer): a task on readable resource A may depend on a task on resource B. When B is not in the
     * readable set, its dependency reference (resourceCrn / task type / work-item id) must not leak.
     */
    @Test
    void dependencyOnUnreadableResourceIsDropped() {
        MaintenanceWindowTaskResponse task = taskDependingOn(new MaintenanceWindowTaskDependencyResponse(B_CRN, "CM_UPGRADE", "wi-b"));

        MaintenanceWindowTaskV1ListResponse result = underTest.toTaskListResponse(taskPage(task), Set.of(A_CRN));

        assertThat(result.getItems().get(0).getDependsOn()).isNull();
    }

    @Test
    void dependencyOnReadableResourceIsPreserved() {
        MaintenanceWindowTaskResponse task = taskDependingOn(new MaintenanceWindowTaskDependencyResponse(B_CRN, "CM_UPGRADE", "wi-b"));

        MaintenanceWindowTaskV1ListResponse result = underTest.toTaskListResponse(taskPage(task), Set.of(A_CRN, B_CRN));

        MaintenanceWindowTaskDependencyResponse projected = result.getItems().get(0).getDependsOn();
        assertThat(projected).isNotNull();
        assertThat(projected.getResourceCrn()).isEqualTo(B_CRN);
        assertThat(projected.getTaskType()).isEqualTo("CM_UPGRADE");
        assertThat(projected.getWorkItemId()).isEqualTo("wi-b");
    }

    /**
     * Serialized wire contract: a failed run's JSON carries only the bounded message, never the stored internal
     * {@code errorDetail} text or the internal-only {@code version}. Uses the production REST mapper (NON_NULL).
     */
    @Test
    void serializedFailedRunJsonExcludesInternalDiagnostics() throws Exception {
        String sensitive = "ProcessingException to http://datalake.svc.cluster.local:8080/internal/rotate "
                + "traceId=abc-123 stack=com.sequenceiq.internal.Foo.bar";
        MaintenanceWindowRunResponse run = new MaintenanceWindowRunResponse();
        run.setId(9L);
        run.setStatus(MaintenanceRunStatus.FAILED.name());
        run.setErrorDetail(sensitive);
        run.setVersion(7);

        MaintenanceWindowRunV1ListResponse response = underTest.toRunListResponse(page(run));
        String json = JsonUtil.writeValueAsString(response.getItems().get(0));

        assertThat(json).contains(MaintenanceWindowListV1Converter.FAILED_RUN_MESSAGE);
        assertThat(json).doesNotContain("cluster.local", "traceId", "com.sequenceiq.internal", "http://");
        assertThat(json).doesNotContain("\"version\"");
    }

    /**
     * Serialized wire contract: the task JSON omits internal-only fields (account id, submitter service, opaque
     * payload/execution ref, version) and drops {@code dependsOn} entirely when the prerequisite resource is unreadable.
     */
    @Test
    void serializedTaskJsonExcludesInternalFieldsAndUnreadableDependency() throws Exception {
        MaintenanceWindowTaskResponse task = taskDependingOn(new MaintenanceWindowTaskDependencyResponse(B_CRN, "CM_UPGRADE", "wi-b"));
        task.setAccountId("acc-1");
        task.setSubmitterService("datalake");
        task.setExecutionRef(Map.of("url", "http://internal/execute"));
        task.setTaskPayload(Map.of("secretId", "s-1"));
        task.setVersion(3);

        // Dependency resource B is not in the readable set → dropped.
        MaintenanceWindowTaskV1ListResponse response = underTest.toTaskListResponse(taskPage(task), Set.of(A_CRN));
        String json = JsonUtil.writeValueAsString(response.getItems().get(0));

        assertThat(json).doesNotContain("dependsOn");
        assertThat(json).doesNotContain("accountId", "submitterService", "executionRef", "taskPayload", "\"version\"");
        assertThat(json).contains("\"resourceCrn\"");
    }

    private static MaintenanceWindowTaskResponse taskDependingOn(MaintenanceWindowTaskDependencyResponse dependsOn) {
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(1L);
        task.setResourceCrn(A_CRN);
        task.setStatus("ACTIVE");
        task.setDependsOn(dependsOn);
        return task;
    }

    private static Page<MaintenanceWindowTaskResponse> taskPage(MaintenanceWindowTaskResponse task) {
        return new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
    }

    private static Page<MaintenanceWindowRunResponse> page(MaintenanceWindowRunResponse run) {
        return new PageImpl<>(List.of(run), Pageable.ofSize(50), 1);
    }

    @ParameterizedTest(name = "completed={0} failed={1} skipped={2} running={3} cancelled={4} -> {5}")
    @CsvSource({
            "1, 1, 1, 1, 1, RUNNING",
            "1, 1, 1, 0, 1, FAILED",
            "1, 0, 1, 0, 1, CANCELLED",
            "1, 0, 1, 0, 0, COMPLETED",
            "0, 0, 1, 0, 0, SKIPPED",
            "0, 0, 0, 0, 0, PLANNED"
    })
    void occurrenceOverallStatusFollowsPrecedence(long completed, long failed, long skipped, long running, long cancelled,
            String expected) {
        MaintenanceRunOccurrenceSummary summary = new MaintenanceRunOccurrenceSummary(7L, 1_000L, 2_000L, 1_100L, 1_400L,
                completed + failed + skipped + running + cancelled, completed, failed, skipped, running, cancelled);

        assertThat(convertOccurrence(summary).getOverallStatus()).isEqualTo(expected);
    }

    @Test
    void occurrenceCopiesBoundsAndCountsAndComputesDurationWhenFinished() {
        MaintenanceRunOccurrenceSummary summary = new MaintenanceRunOccurrenceSummary(7L, 1_000L, 2_000L, 1_100L, 1_400L,
                3L, 2L, 1L, 0L, 0L, 0L);

        MaintenanceWindowRunOccurrenceV1Response occurrence = convertOccurrence(summary);

        assertThat(occurrence.getScheduleId()).isEqualTo(7L);
        assertThat(occurrence.getWindowStart()).isEqualTo(1_000L);
        assertThat(occurrence.getWindowEnd()).isEqualTo(2_000L);
        assertThat(occurrence.getWindowExecutionStart()).isEqualTo(1_100L);
        assertThat(occurrence.getWindowExecutionEnd()).isEqualTo(1_400L);
        assertThat(occurrence.getTaskCount()).isEqualTo(3L);
        assertThat(occurrence.getCompletedCount()).isEqualTo(2L);
        assertThat(occurrence.getFailedCount()).isEqualTo(1L);
        assertThat(occurrence.getDurationMs()).isEqualTo(300L);
    }

    @Test
    void occurrenceDurationIsNullWhileRunningEvenIfAnotherRunFinished() {
        MaintenanceRunOccurrenceSummary summary = new MaintenanceRunOccurrenceSummary(7L, 1_000L, 2_000L, 1_100L, 1_400L,
                2L, 1L, 0L, 0L, 1L, 0L);

        assertThat(convertOccurrence(summary).getDurationMs()).isNull();
    }

    @Test
    void occurrenceDurationIsNullWhenNothingExecuted() {
        MaintenanceRunOccurrenceSummary summary = new MaintenanceRunOccurrenceSummary(7L, 1_000L, 2_000L, null, null,
                2L, 0L, 0L, 2L, 0L, 0L);

        MaintenanceWindowRunOccurrenceV1Response occurrence = convertOccurrence(summary);

        assertThat(occurrence.getDurationMs()).isNull();
        assertThat(occurrence.getOverallStatus()).isEqualTo("SKIPPED");
    }

    @Test
    void occurrenceListCopiesPageMetadataAndTotals() {
        MaintenanceRunOccurrenceSummary summary = new MaintenanceRunOccurrenceSummary(7L, 1_000L, 2_000L, 1_100L, 1_400L,
                1L, 1L, 0L, 0L, 0L, 0L);
        MaintenanceRunStatusTotals totals = new MaintenanceRunStatusTotals(9L, 4L, 2L, 1L, 1L, 1L);
        MaintenanceRunOccurrenceListing listing = new MaintenanceRunOccurrenceListing(
                new PageImpl<>(List.of(summary), PageRequest.of(1, 1), 3), totals);

        MaintenanceWindowRunOccurrenceV1ListResponse response = underTest.toRunOccurrenceListResponse(listing);

        assertThat(response.getItems()).hasSize(1);
        assertThat(response.getPage()).isEqualTo(1);
        assertThat(response.getSize()).isEqualTo(1);
        assertThat(response.getTotalElements()).isEqualTo(3);
        assertThat(response.getTotalPages()).isEqualTo(3);
        assertThat(response.getTotals().getTaskRunCount()).isEqualTo(9L);
        assertThat(response.getTotals().getCompletedCount()).isEqualTo(4L);
        assertThat(response.getTotals().getFailedCount()).isEqualTo(2L);
        assertThat(response.getTotals().getSkippedCount()).isEqualTo(1L);
        assertThat(response.getTotals().getRunningCount()).isEqualTo(1L);
        assertThat(response.getTotals().getCancelledCount()).isEqualTo(1L);
    }

    @Test
    void emptyOccurrenceListingHasZeroTotals() {
        MaintenanceWindowRunOccurrenceV1ListResponse response =
                underTest.toRunOccurrenceListResponse(MaintenanceRunOccurrenceListing.empty(PageRequest.of(0, 50)));

        assertThat(response.getItems()).isEmpty();
        assertThat(response.getTotalElements()).isZero();
        assertThat(response.getTotals().getTaskRunCount()).isZero();
    }

    private MaintenanceWindowRunOccurrenceV1Response convertOccurrence(MaintenanceRunOccurrenceSummary summary) {
        MaintenanceRunOccurrenceListing listing = new MaintenanceRunOccurrenceListing(
                new PageImpl<>(List.of(summary), PageRequest.of(0, 50), 1), MaintenanceRunStatusTotals.empty());
        return underTest.toRunOccurrenceListResponse(listing).getItems().get(0);
    }
}
