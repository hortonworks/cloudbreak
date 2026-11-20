package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.TaskV1ListResponse.RESPONSE)
public class MaintenanceWindowTaskV1ListResponse extends MaintenanceWindowPagedResponse<MaintenanceWindowTaskV1Response> {
}
