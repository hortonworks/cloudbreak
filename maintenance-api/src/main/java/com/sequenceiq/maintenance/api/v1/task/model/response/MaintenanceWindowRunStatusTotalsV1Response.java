package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunStatusTotalsV1Response.RESPONSE)
public class MaintenanceWindowRunStatusTotalsV1Response {

    @Schema(description = ModelDescriptions.RunStatusTotalsV1Response.TASK_RUN_COUNT)
    private long taskRunCount;

    @Schema(description = ModelDescriptions.RunStatusTotalsV1Response.COMPLETED_COUNT)
    private long completedCount;

    @Schema(description = ModelDescriptions.RunStatusTotalsV1Response.FAILED_COUNT)
    private long failedCount;

    @Schema(description = ModelDescriptions.RunStatusTotalsV1Response.SKIPPED_COUNT)
    private long skippedCount;

    @Schema(description = ModelDescriptions.RunStatusTotalsV1Response.RUNNING_COUNT)
    private long runningCount;

    @Schema(description = ModelDescriptions.RunStatusTotalsV1Response.CANCELLED_COUNT)
    private long cancelledCount;

    public long getTaskRunCount() {
        return taskRunCount;
    }

    public void setTaskRunCount(long taskRunCount) {
        this.taskRunCount = taskRunCount;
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

    @Override
    public String toString() {
        return "MaintenanceWindowRunStatusTotalsV1Response{" +
                "taskRunCount=" + taskRunCount +
                ", completedCount=" + completedCount +
                ", failedCount=" + failedCount +
                ", skippedCount=" + skippedCount +
                ", runningCount=" + runningCount +
                ", cancelledCount=" + cancelledCount +
                '}';
    }
}
