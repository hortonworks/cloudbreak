package com.sequenceiq.maintenance.api.v1.task.model.response;

import com.sequenceiq.maintenance.api.doc.ModelDescriptions;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = ModelDescriptions.RunOccurrenceV1ListResponse.RESPONSE)
public class MaintenanceWindowRunOccurrenceV1ListResponse extends MaintenanceWindowPagedResponse<MaintenanceWindowRunOccurrenceV1Response> {

    @Schema(description = ModelDescriptions.RunOccurrenceV1ListResponse.TOTALS)
    private MaintenanceWindowRunStatusTotalsV1Response totals = new MaintenanceWindowRunStatusTotalsV1Response();

    public MaintenanceWindowRunStatusTotalsV1Response getTotals() {
        return totals;
    }

    public void setTotals(MaintenanceWindowRunStatusTotalsV1Response totals) {
        this.totals = totals;
    }

    @Override
    public String toString() {
        return super.toString() + "{totals=" + totals + '}';
    }
}
