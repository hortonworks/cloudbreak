package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunV1ListResponse.RESPONSE)
public class MaintenanceWindowRunV1ListResponse extends MaintenanceWindowPagedResponse<MaintenanceWindowRunV1Response> {
}
