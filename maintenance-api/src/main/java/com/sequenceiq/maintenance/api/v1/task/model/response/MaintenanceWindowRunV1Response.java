package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunV1Response.RESPONSE)
public class MaintenanceWindowRunV1Response {

    @Schema(description = ModelDescriptions.RunV1Response.ID)
    private Long id;

    @Schema(description = ModelDescriptions.RunV1Response.TASK_ID)
    private Long taskId;

    @Schema(description = ModelDescriptions.RunV1Response.RESOURCE_CRN)
    private String resourceCrn;

    @Schema(description = ModelDescriptions.RunV1Response.STATUS)
    private String status;

    @Schema(description = ModelDescriptions.RunV1Response.ERROR_DETAIL)
    private String errorDetail;

    @Schema(description = ModelDescriptions.RunV1Response.WINDOW_START)
    private Long windowStart;

    @Schema(description = ModelDescriptions.RunV1Response.WINDOW_END)
    private Long windowEnd;

    @Schema(description = ModelDescriptions.RunV1Response.WINDOW_EXECUTION_START)
    private Long windowExecutionStart;

    @Schema(description = ModelDescriptions.RunV1Response.WINDOW_EXECUTION_END)
    private Long windowExecutionEnd;

    @Schema(description = ModelDescriptions.RunV1Response.CREATED_AT)
    private Long createdAt;

    @Schema(description = ModelDescriptions.RunV1Response.ATTEMPT_COUNT)
    private int attemptCount;

    public MaintenanceWindowRunV1Response() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public String getResourceCrn() {
        return resourceCrn;
    }

    public void setResourceCrn(String resourceCrn) {
        this.resourceCrn = resourceCrn;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getErrorDetail() {
        return errorDetail;
    }

    public void setErrorDetail(String errorDetail) {
        this.errorDetail = errorDetail;
    }

    public Long getWindowStart() {
        return windowStart;
    }

    public void setWindowStart(Long windowStart) {
        this.windowStart = windowStart;
    }

    public Long getWindowEnd() {
        return windowEnd;
    }

    public void setWindowEnd(Long windowEnd) {
        this.windowEnd = windowEnd;
    }

    public Long getWindowExecutionStart() {
        return windowExecutionStart;
    }

    public void setWindowExecutionStart(Long windowExecutionStart) {
        this.windowExecutionStart = windowExecutionStart;
    }

    public Long getWindowExecutionEnd() {
        return windowExecutionEnd;
    }

    public void setWindowExecutionEnd(Long windowExecutionEnd) {
        this.windowExecutionEnd = windowExecutionEnd;
    }

    public Long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public int getAttemptCount() {
        return attemptCount;
    }

    public void setAttemptCount(int attemptCount) {
        this.attemptCount = attemptCount;
    }

    @Override
    public String toString() {
        return "MaintenanceWindowRunV1Response{" +
                "id=" + id +
                ", taskId=" + taskId +
                ", resourceCrn='" + resourceCrn + '\'' +
                ", status='" + status + '\'' +
                ", errorDetail='" + errorDetail + '\'' +
                ", windowStart=" + windowStart +
                ", windowEnd=" + windowEnd +
                ", windowExecutionStart=" + windowExecutionStart +
                ", windowExecutionEnd=" + windowExecutionEnd +
                ", createdAt=" + createdAt +
                ", attemptCount=" + attemptCount +
                '}';
    }
}
