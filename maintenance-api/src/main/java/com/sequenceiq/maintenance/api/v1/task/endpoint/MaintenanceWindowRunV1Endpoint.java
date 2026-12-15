package com.sequenceiq.maintenance.api.v1.task.endpoint;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import com.sequenceiq.maintenance.api.doc.MaintenanceWindowTaskV1OpDescription;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunListParams;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunOccurrenceListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunOccurrenceV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunV1ListResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@Path("/v1/maintenance/runs")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = MaintenanceWindowTaskV1OpDescription.TAG, description = MaintenanceWindowTaskV1OpDescription.TAG_DESCRIPTION)
public interface MaintenanceWindowRunV1Endpoint {

    @GET
    @Operation(summary = MaintenanceWindowTaskV1OpDescription.LIST_RUNS, description = MaintenanceWindowTaskV1OpDescription.LIST_RUNS_NOTES,
            operationId = "listMaintenanceWindowRunsV1")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Runs returned", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid list filter"),
            @ApiResponse(responseCode = "403", description = "Not entitled or insufficient rights on the resource")
    })
    MaintenanceWindowRunV1ListResponse list(
            @Valid @BeanParam MaintenanceWindowRunListParams params,
            @Parameter(description = MaintenanceWindowTaskV1OpDescription.PAGE) @QueryParam("page") @DefaultValue("0") @Min(0) Integer page,
            @Parameter(description = MaintenanceWindowTaskV1OpDescription.SIZE) @QueryParam("size") @DefaultValue("50") @Min(1) @Max(200) Integer size);

    @GET
    @Path("occurrences")
    @Operation(summary = MaintenanceWindowTaskV1OpDescription.LIST_RUN_OCCURRENCES,
            description = MaintenanceWindowTaskV1OpDescription.LIST_RUN_OCCURRENCES_NOTES,
            operationId = "listMaintenanceWindowRunOccurrencesV1")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Occurrences returned", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "400", description = "Invalid list filter"),
            @ApiResponse(responseCode = "403", description = "Not entitled or insufficient rights on the environment")
    })
    MaintenanceWindowRunOccurrenceV1ListResponse listOccurrences(
            @Valid @BeanParam MaintenanceWindowRunOccurrenceListParams params,
            @Parameter(description = MaintenanceWindowTaskV1OpDescription.PAGE) @QueryParam("page") @DefaultValue("0") @Min(0) Integer page,
            @Parameter(description = MaintenanceWindowTaskV1OpDescription.SIZE) @QueryParam("size") @DefaultValue("50") @Min(1) @Max(200) Integer size);
}
