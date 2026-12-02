package com.sequenceiq.maintenance.api.v1.schedule.model.response;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Whether an effective maintenance window schedule applies to a resource (resolved resource → environment → tenant).
 * A lightweight existence answer for the per-tick internal lookup: always HTTP 200, so the common "no schedule" case
 * is not signalled by an exception and no occurrence preview is computed.
 */
@Schema
public class MaintenanceWindowScheduleExistenceResponse {

    @Schema(description = "True when a schedule applies at the resource, its environment, or the tenant scope")
    private boolean configured;

    public MaintenanceWindowScheduleExistenceResponse() {
    }

    public MaintenanceWindowScheduleExistenceResponse(boolean configured) {
        this.configured = configured;
    }

    public boolean isConfigured() {
        return configured;
    }

    public void setConfigured(boolean configured) {
        this.configured = configured;
    }

    @Override
    public String toString() {
        return "MaintenanceWindowScheduleExistenceResponse{configured=" + configured + '}';
    }
}
