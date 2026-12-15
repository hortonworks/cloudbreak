package com.sequenceiq.maintenance.api.v1.task.model.request;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Positive;
import jakarta.ws.rs.QueryParam;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunOccurrenceListParams.PARAMS)
public class MaintenanceWindowRunOccurrenceListParams {

    @QueryParam("scheduleId")
    @Positive(message = "scheduleId must be a positive id")
    @Schema(description = ModelDescriptions.RunOccurrenceListParams.SCHEDULE_ID)
    private Long scheduleId;

    @QueryParam("environmentCrn")
    @Schema(description = ModelDescriptions.RunOccurrenceListParams.ENVIRONMENT_CRN)
    private String environmentCrn;

    @QueryParam("windowStartFrom")
    @Schema(description = ModelDescriptions.RunOccurrenceListParams.WINDOW_START_FROM)
    private Long windowStartFrom;

    @QueryParam("windowStartTo")
    @Schema(description = ModelDescriptions.RunOccurrenceListParams.WINDOW_START_TO)
    private Long windowStartTo;

    public Long getScheduleId() {
        return scheduleId;
    }

    public void setScheduleId(Long scheduleId) {
        this.scheduleId = scheduleId;
    }

    public String getEnvironmentCrn() {
        return environmentCrn;
    }

    public void setEnvironmentCrn(String environmentCrn) {
        this.environmentCrn = environmentCrn;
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
        return "MaintenanceWindowRunOccurrenceListParams{" +
                "scheduleId=" + scheduleId +
                ", environmentCrn='" + environmentCrn + '\'' +
                ", windowStartFrom=" + windowStartFrom +
                ", windowStartTo=" + windowStartTo +
                '}';
    }
}
