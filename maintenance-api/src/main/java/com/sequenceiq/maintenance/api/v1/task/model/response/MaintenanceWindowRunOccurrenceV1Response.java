package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunOccurrenceV1Response.RESPONSE)
public class MaintenanceWindowRunOccurrenceV1Response {

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.SCHEDULE_ID)
    private Long scheduleId;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.WINDOW_START)
    private Long windowStart;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.WINDOW_END)
    private Long windowEnd;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.WINDOW_EXECUTION_START)
    private Long windowExecutionStart;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.WINDOW_EXECUTION_END)
    private Long windowExecutionEnd;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.DURATION_MS)
    private Long durationMs;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.TASK_COUNT)
    private long taskCount;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.COMPLETED_COUNT)
    private long completedCount;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.FAILED_COUNT)
    private long failedCount;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.SKIPPED_COUNT)
    private long skippedCount;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.RUNNING_COUNT)
    private long runningCount;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.CANCELLED_COUNT)
    private long cancelledCount;

    @Schema(description = ModelDescriptions.RunOccurrenceV1Response.OVERALL_STATUS)
    private String overallStatus;

    public Long getScheduleId() {
        return scheduleId;
    }

    public void setScheduleId(Long scheduleId) {
        this.scheduleId = scheduleId;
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

    public Long getDurationMs() {
        return durationMs;
    }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }

    public long getTaskCount() {
        return taskCount;
    }

    public void setTaskCount(long taskCount) {
        this.taskCount = taskCount;
    }

    public long getCompletedCount() {
        return completedCount;
    }

    public void setCompletedCount(long completedCount) {
        this.completedCount = completedCount;
    }

    public long getFailedCount() {
        return failedCount;
    }

    public void setFailedCount(long failedCount) {
        this.failedCount = failedCount;
    }

    public long getSkippedCount() {
        return skippedCount;
    }

    public void setSkippedCount(long skippedCount) {
        this.skippedCount = skippedCount;
    }

    public long getRunningCount() {
        return runningCount;
    }

    public void setRunningCount(long runningCount) {
        this.runningCount = runningCount;
    }

    public long getCancelledCount() {
        return cancelledCount;
    }

    public void setCancelledCount(long cancelledCount) {
        this.cancelledCount = cancelledCount;
    }

    public String getOverallStatus() {
        return overallStatus;
    }

    public void setOverallStatus(String overallStatus) {
        this.overallStatus = overallStatus;
    }

    @Override
    public String toString() {
        return "MaintenanceWindowRunOccurrenceV1Response{" +
                "scheduleId=" + scheduleId +
                ", windowStart=" + windowStart +
                ", windowEnd=" + windowEnd +
                ", windowExecutionStart=" + windowExecutionStart +
                ", windowExecutionEnd=" + windowExecutionEnd +
                ", durationMs=" + durationMs +
                ", taskCount=" + taskCount +
                ", completedCount=" + completedCount +
                ", failedCount=" + failedCount +
                ", skippedCount=" + skippedCount +
                ", runningCount=" + runningCount +
                ", cancelledCount=" + cancelledCount +
                ", overallStatus='" + overallStatus + '\'' +
                '}';
    }
}
