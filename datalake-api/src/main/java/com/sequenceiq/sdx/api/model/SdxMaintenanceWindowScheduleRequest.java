package com.sequenceiq.sdx.api.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleOnCreateRequest;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Optional Data Lake–scoped maintenance window override on create. Persisted by the maintenance service, not Datalake DB.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(name = "SdxMaintenanceWindowScheduleRequest")
public class SdxMaintenanceWindowScheduleRequest extends MaintenanceWindowScheduleOnCreateRequest {
}
