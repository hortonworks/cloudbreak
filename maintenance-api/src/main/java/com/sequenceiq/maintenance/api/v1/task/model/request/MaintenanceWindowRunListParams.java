package com.sequenceiq.maintenance.api.v1.task.model.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Positive;
import jakarta.ws.rs.QueryParam;

import com.sequenceiq.cloudbreak.util.OneOfEnum;
import com.sequenceiq.maintenance.api.doc.ModelDescriptions;
import com.sequenceiq.maintenance.api.model.MaintenanceRunStatus;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunListParams.PARAMS)
public class MaintenanceWindowRunListParams {

    @QueryParam("taskId")
    @Positive(message = "taskId must be a positive id")
    @Schema(description = ModelDescriptions.RunListParams.TASK_ID)
    private Long taskId;

    @QueryParam("scheduleId")
    @Positive(message = "scheduleId must be a positive id")
    @Schema(description = ModelDescriptions.RunListParams.SCHEDULE_ID)
    private Long scheduleId;

    @QueryParam("resourceCrn")
    @Schema(description = ModelDescriptions.RunListParams.RESOURCE_CRN)
    private String resourceCrn;

    @QueryParam("status")
    @OneOfEnum(enumClass = MaintenanceRunStatus.class, message = "Value must be one of the followings %s", fieldName = "status")
    @Schema(description = ModelDescriptions.RunListParams.STATUS)
    private String status;

    @QueryParam("windowStartFrom")
    @Schema(description = ModelDescriptions.RunListParams.WINDOW_START_FROM)
    private Long windowStartFrom;

    @QueryParam("windowStartTo")
    @Schema(description = ModelDescriptions.RunListParams.WINDOW_START_TO)
    private Long windowStartTo;

    public Long getTaskId() {
        return taskId;
    }

    public void setTaskId(Long taskId) {
        this.taskId = taskId;
    }

    public Long getScheduleId() {
        return scheduleId;
    }

    public void setScheduleId(Long scheduleId) {
        this.scheduleId = scheduleId;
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

    public Long getWindowStartFrom() {
        return windowStartFrom;
    }

    public void setWindowStartFrom(Long windowStartFrom) {
        this.windowStartFrom = windowStartFrom;
    }

    public Long getWindowStartTo() {
        return windowStartTo;
    }

    public void setWindowStartTo(Long windowStartTo) {
        this.windowStartTo = windowStartTo;
    }

    @AssertTrue(message = "windowStartFrom must not be after windowStartTo")
    public boolean isWindowStartRangeValid() {
        return windowStartFrom == null || windowStartTo == null || windowStartFrom <= windowStartTo;
    }

    @Override
    public String toString() {
        return "MaintenanceWindowRunListParams{" +
                "taskId=" + taskId +
                ", scheduleId=" + scheduleId +
                ", resourceCrn='" + resourceCrn + '\'' +
                ", status='" + status + '\'' +
                ", windowStartFrom=" + windowStartFrom +
                ", windowStartTo=" + windowStartTo +
                '}';
    }
}
