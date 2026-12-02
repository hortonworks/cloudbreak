package com.sequenceiq.maintenance.api.internal.schedule.endpoint;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import com.sequenceiq.cloudbreak.util.OneOfEnum;
import com.sequenceiq.maintenance.api.doc.MaintenanceWindowScheduleInternalOpDescription;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowEffectiveScheduleParams;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleRestoreRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowScheduleExistenceResponse;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowScheduleResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;

@Path("/internal/maintenance-schedules")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
@Tag(name = MaintenanceWindowScheduleInternalOpDescription.TAG, description = MaintenanceWindowScheduleInternalOpDescription.TAG_DESCRIPTION)
public interface MaintenanceWindowScheduleInternalEndpoint {

    @GET
    @Path("scope/{scopeType}/scopeId/{scopeId}")
    @Operation(summary = MaintenanceWindowScheduleInternalOpDescription.GET,
            description = MaintenanceWindowScheduleInternalOpDescription.GET_NOTES,
            operationId = "getMaintenanceWindowScheduleInternal")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Schedule returned", useReturnTypeSchema = true),
            @ApiResponse(responseCode = "404", description = "Schedule not found")
    })
    MaintenanceWindowScheduleResponse get(
            @QueryParam("accountId") @NotEmpty String accountId,
            @OneOfEnum(enumClass = MaintenanceScopeType.class, message = "Value must be one of the followings %s", fieldName = "scopeType")
            @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.SCOPE_TYPE, required = true)
            @PathParam("scopeType") String scopeType,
            @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.SCOPE_ID, required = true)
            @PathParam("scopeId") String scopeId);

    @GET
    @Path("effective/exists")
    @Operation(summary = MaintenanceWindowScheduleInternalOpDescription.HAS_EFFECTIVE,
            description = MaintenanceWindowScheduleInternalOpDescription.HAS_EFFECTIVE_NOTES,
            operationId = "hasEffectiveMaintenanceWindowScheduleInternal")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Whether an effective schedule applies", useReturnTypeSchema = true)
    })
    MaintenanceWindowScheduleExistenceResponse hasEffectiveSchedule(
            @QueryParam("accountId") @NotEmpty String accountId,
            @Valid @BeanParam MaintenanceWindowEffectiveScheduleParams params);

    @PUT
    @Path("scope/{scopeType}/scopeId/{scopeId}/restore")
    @Operation(summary = MaintenanceWindowScheduleInternalOpDescription.RESTORE,
        description = MaintenanceWindowScheduleInternalOpDescription.RESTORE_NOTES,
        operationId = "restoreMaintenanceWindowScheduleInternal")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Schedule restored", useReturnTypeSchema = true),
        @ApiResponse(responseCode = "400", description = "Invalid request")
    })
    MaintenanceWindowScheduleResponse restore(
        @QueryParam("accountId") @NotEmpty String accountId,
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.INITIATOR_USER_CRN, required = true)
        @QueryParam("initiatorUserCrn") @NotEmpty String initiatorUserCrn,
        @OneOfEnum(enumClass = MaintenanceScopeType.class, message = "Value must be one of the followings %s", fieldName = "scopeType")
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.SCOPE_TYPE, required = true)
        @PathParam("scopeType") String scopeType,
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.SCOPE_ID, required = true)
        @PathParam("scopeId") String scopeId,
        @Valid MaintenanceWindowScheduleRestoreRequest request);

    @POST
    @Operation(summary = MaintenanceWindowScheduleInternalOpDescription.CREATE,
        description = MaintenanceWindowScheduleInternalOpDescription.CREATE_NOTES,
        operationId = "createMaintenanceWindowScheduleInternal")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "Schedule created", useReturnTypeSchema = true),
        @ApiResponse(responseCode = "400", description = "Invalid request"),
        @ApiResponse(responseCode = "409", description = "Schedule already exists for the scope")
    })
    MaintenanceWindowScheduleResponse create(
        @QueryParam("accountId") @NotEmpty String accountId,
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.INITIATOR_USER_CRN, required = true)
        @QueryParam("initiatorUserCrn") @NotEmpty String initiatorUserCrn,
        @Valid MaintenanceWindowScheduleRequest request);

    @DELETE
    @Path("scope/{scopeType}/scopeId/{scopeId}")
    @Operation(summary = MaintenanceWindowScheduleInternalOpDescription.DELETE,
        description = MaintenanceWindowScheduleInternalOpDescription.DELETE_NOTES,
        operationId = "deleteMaintenanceWindowScheduleInternal")
    @ApiResponses({
        @ApiResponse(responseCode = "204", description = "Schedule deleted"),
        @ApiResponse(responseCode = "404", description = "Schedule not found")
    })
    void delete(
        @QueryParam("accountId") @NotEmpty String accountId,
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.INITIATOR_USER_CRN, required = true)
        @QueryParam("initiatorUserCrn") @NotEmpty String initiatorUserCrn,
        @OneOfEnum(enumClass = MaintenanceScopeType.class, message = "Value must be one of the followings %s", fieldName = "scopeType")
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.SCOPE_TYPE, required = true)
        @PathParam("scopeType") String scopeType,
        @Parameter(description = MaintenanceWindowScheduleInternalOpDescription.SCOPE_ID, required = true)
        @PathParam("scopeId") String scopeId);
}
