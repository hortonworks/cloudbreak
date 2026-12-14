package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.TaskV1Response.RESPONSE)
public class MaintenanceWindowTaskV1Response {

    @Schema(description = ModelDescriptions.TaskV1Response.ID)
    private Long id;

    @Schema(description = ModelDescriptions.TaskV1Response.RESOURCE_CRN)
    private String resourceCrn;

    @Schema(description = ModelDescriptions.TaskV1Response.ENVIRONMENT_CRN)
    private String environmentCrn;

    @Schema(description = ModelDescriptions.TaskV1Response.TASK_TYPE)
    private String taskType;

    @Schema(description = ModelDescriptions.TaskV1Response.WORK_ITEM_ID)
    private String workItemId;

    @Schema(description = ModelDescriptions.TaskV1Response.TASK_KIND)
    private String taskKind;

    @Schema(description = ModelDescriptions.TaskV1Response.STATUS)
    private String status;

    @Schema(description = ModelDescriptions.TaskV1Response.RUN_STATUS)
    private String runStatus;

    @Schema(description = ModelDescriptions.TaskV1Response.PRIORITY)
    private Integer priority;

    @Schema(description = ModelDescriptions.TaskV1Response.DEPENDS_ON)
    private MaintenanceWindowTaskDependencyResponse dependsOn;

    @Schema(description = ModelDescriptions.TaskV1Response.RETRY_WITHIN_OCCURRENCE)
    private boolean retryWithinOccurrence;

    @Schema(description = ModelDescriptions.TaskV1Response.MAX_ATTEMPTS_PER_OCCURRENCE)
    private Integer maxAttemptsPerOccurrence;

    @Schema(description = ModelDescriptions.TaskV1Response.RETRY_COOLDOWN_MINUTES)
    private Integer retryCooldownMinutes;

    @Schema(description = ModelDescriptions.TaskV1Response.CREATED_AT)
    private Long createdAt;

    @Schema(description = ModelDescriptions.TaskV1Response.UPDATED_AT)
    private Long updatedAt;

    @Schema(description = ModelDescriptions.TaskV1Response.CREATED_BY)
    private String createdBy;

    @Schema(description = ModelDescriptions.TaskV1Response.UPDATED_BY)
    private String updatedBy;

    @Schema(description = ModelDescriptions.TaskV1Response.DISABLED_AT)
    private Long disabledAt;

    @Schema(description = ModelDescriptions.TaskV1Response.COMPLETED_AT)
    private Long completedAt;

    public MaintenanceWindowTaskV1Response() {
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getResourceCrn() {
        return resourceCrn;
    }

    public void setResourceCrn(String resourceCrn) {
        this.resourceCrn = resourceCrn;
    }

    public String getEnvironmentCrn() {
        return environmentCrn;
    }

    public void setEnvironmentCrn(String environmentCrn) {
        this.environmentCrn = environmentCrn;
    }

    public String getTaskType() {
        return taskType;
    }

    public void setTaskType(String taskType) {
        this.taskType = taskType;
    }

    public String getWorkItemId() {
        return workItemId;
    }

    public void setWorkItemId(String workItemId) {
        this.workItemId = workItemId;
    }

    public String getTaskKind() {
        return taskKind;
    }

    public void setTaskKind(String taskKind) {
        this.taskKind = taskKind;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRunStatus() {
        return runStatus;
    }

    public void setRunStatus(String runStatus) {
        this.runStatus = runStatus;
    }

    public Integer getPriority() {
        return priority;
    }

    public void setPriority(Integer priority) {
        this.priority = priority;
    }

    public MaintenanceWindowTaskDependencyResponse getDependsOn() {
        return dependsOn;
    }

    public void setDependsOn(MaintenanceWindowTaskDependencyResponse dependsOn) {
        this.dependsOn = dependsOn;
    }

    public boolean isRetryWithinOccurrence() {
        return retryWithinOccurrence;
    }

    public void setRetryWithinOccurrence(boolean retryWithinOccurrence) {
        this.retryWithinOccurrence = retryWithinOccurrence;
    }

    public Integer getMaxAttemptsPerOccurrence() {
        return maxAttemptsPerOccurrence;
    }

    public void setMaxAttemptsPerOccurrence(Integer maxAttemptsPerOccurrence) {
        this.maxAttemptsPerOccurrence = maxAttemptsPerOccurrence;
    }

    public Integer getRetryCooldownMinutes() {
        return retryCooldownMinutes;
    }

    public void setRetryCooldownMinutes(Integer retryCooldownMinutes) {
        this.retryCooldownMinutes = retryCooldownMinutes;
    }

    public Long getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Long createdAt) {
        this.createdAt = createdAt;
    }

    public Long getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Long updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(String createdBy) {
        this.createdBy = createdBy;
    }

    public String getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(String updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Long getDisabledAt() {
        return disabledAt;
    }

    public void setDisabledAt(Long disabledAt) {
        this.disabledAt = disabledAt;
    }

    public Long getCompletedAt() {
        return completedAt;
    }

    public void setCompletedAt(Long completedAt) {
        this.completedAt = completedAt;
    }

    @Override
    public String toString() {
        return "MaintenanceWindowTaskV1Response{" +
                "id=" + id +
                ", resourceCrn='" + resourceCrn + '\'' +
                ", environmentCrn='" + environmentCrn + '\'' +
                ", taskType='" + taskType + '\'' +
                ", workItemId='" + workItemId + '\'' +
                ", taskKind='" + taskKind + '\'' +
                ", status='" + status + '\'' +
                ", runStatus='" + runStatus + '\'' +
                ", priority=" + priority +
                ", dependsOn=" + dependsOn +
                ", retryWithinOccurrence=" + retryWithinOccurrence +
                ", maxAttemptsPerOccurrence=" + maxAttemptsPerOccurrence +
                ", retryCooldownMinutes=" + retryCooldownMinutes +
                ", createdAt=" + createdAt +
                ", updatedAt=" + updatedAt +
                ", createdBy='" + createdBy + '\'' +
                ", updatedBy='" + updatedBy + '\'' +
                ", disabledAt=" + disabledAt +
                ", completedAt=" + completedAt +
                '}';
    }
}
