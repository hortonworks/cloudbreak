package com.sequenceiq.freeipa.api.v1.freeipa.stack.model.create;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleOnCreateRequest;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * Optional FreeIPA–scoped maintenance window override on create. Persisted by the maintenance service, not FreeIPA DB.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@Schema(name = "FreeIpaMaintenanceWindowScheduleV1Request")
public class FreeIpaMaintenanceWindowScheduleRequest extends MaintenanceWindowScheduleOnCreateRequest {
}
