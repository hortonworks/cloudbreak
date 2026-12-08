package com.sequenceiq.maintenance.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.DayOfWeek;
import java.time.Instant;
import java.util.function.Supplier;

import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.UriBuilder;
import jakarta.ws.rs.core.UriInfo;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.sequenceiq.authorization.resource.AuthorizationResourceAction;
import com.sequenceiq.authorization.service.UmsRightProvider;
import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.auth.altus.EntitlementService;
import com.sequenceiq.cloudbreak.auth.altus.GrpcUmsClient;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowEffectiveScheduleParams;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleListParams;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowSchedulePreviewRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowSkipRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.UpdateMaintenanceWindowScheduleRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowScheduleListResponse;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowSkipResponse;
import com.sequenceiq.maintenance.authorization.FreeIpaEnvironmentCrnLookup;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAuthorizationService;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleEntitlementService;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.exception.ConflictException;
import com.sequenceiq.maintenance.repository.MaintenanceWindowScheduleRepository;
import com.sequenceiq.maintenance.repository.MaintenanceWindowSkipRepository;
import com.sequenceiq.maintenance.service.MaintenanceOccurrenceCalculator;
import com.sequenceiq.maintenance.service.MaintenanceResourceEnvironmentCrnResolver;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleConverter;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleEligibilityService;
import com.sequenceiq.maintenance.service.MaintenanceWindowSchedulePreviewService;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleScopeValidator;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleService;
import com.sequenceiq.maintenance.service.MaintenanceWindowScheduleValidator;
import com.sequenceiq.maintenance.service.MaintenanceWindowSkipService;

/**
 * End-to-end authorization + entitlement wiring for the public maintenance-window schedule API: the real
 * {@link MaintenanceWindowScheduleController} invokes the real {@link MaintenanceWindowScheduleEntitlementService}
 * ({@code CDP_MAINTENANCE_WINDOW}) and {@link MaintenanceWindowScheduleAuthorizationService} (UMS) before the service
 * touches the database. Only the external gRPC/entitlement sources are mocked ({@link EntitlementService},
 * {@link GrpcUmsClient}, {@link UmsRightProvider}); the controller, both gate services, the scope validator and the
 * schedule service are real. Asserts that the gates run in order and short-circuit before any persistence.
 */
@MaintenanceJpaTest
@Import({
        MaintenanceWindowScheduleController.class,
        MaintenanceWindowScheduleEntitlementService.class,
        MaintenanceWindowScheduleAuthorizationService.class,
        MaintenanceWindowScheduleScopeValidator.class,
        MaintenanceWindowScheduleService.class,
        MaintenanceWindowSkipService.class,
        MaintenanceWindowScheduleValidator.class,
        MaintenanceWindowScheduleConverter.class,
        MaintenanceWindowScheduleEligibilityService.class,
        MaintenanceOccurrenceCalculator.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MaintenanceWindowApiAuthorizationIntegrationTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String USER_CRN = "crn:cdp:iam:us-west-1:acc-1:user:1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final long NOW = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli();

    @Autowired
    private MaintenanceWindowScheduleController underTest;

    @Autowired
    private MaintenanceWindowScheduleRepository scheduleRepository;

    @Autowired
    private MaintenanceWindowSkipRepository skipRepository;

    @MockitoBean
    private Clock clock;

    @MockitoBean
    private EntitlementService entitlementService;

    @MockitoBean
    private GrpcUmsClient grpcUmsClient;

    @MockitoBean
    private UmsRightProvider umsRightProvider;

    @MockitoBean
    private FreeIpaEnvironmentCrnLookup freeIpaEnvironmentCrnLookup;

    @MockitoBean
    private MaintenanceResourceEnvironmentCrnResolver resourceEnvironmentCrnResolver;

    @MockitoBean
    private MaintenanceWindowSchedulePreviewService previewService;

    @BeforeEach
    void setUp() {
        skipRepository.deleteAll();
        scheduleRepository.deleteAll();
        lenient().when(clock.getCurrentTimeMillis()).thenReturn(NOW);
        lenient().when(clock.getCurrentInstant()).thenReturn(Instant.ofEpochMilli(NOW));
        // Each AuthorizationResourceAction maps to a distinct right string so the grant helpers below are sensitive to
        // exactly which action (and thus which access mode) the controller requests.
        lenient().when(umsRightProvider.getRight(any()))
                .thenAnswer(invocation -> ((AuthorizationResourceAction) invocation.getArgument(0)).name());
        injectUriInfo();
    }

    // The controller builds the 201 Location from the JAX-RS @Context UriInfo, which no runtime injects in this slice.
    private void injectUriInfo() {
        UriInfo uriInfo = mock(UriInfo.class);
        UriBuilder uriBuilder = mock(UriBuilder.class);
        lenient().when(uriInfo.getAbsolutePathBuilder()).thenReturn(uriBuilder);
        lenient().when(uriBuilder.path(anyString())).thenReturn(uriBuilder);
        lenient().when(uriBuilder.build()).thenReturn(URI.create("http://localhost/maintenance/created"));
        ReflectionTestUtils.setField(underTest, "uriInfo", uriInfo);
    }

    @Test
    void createRejectedWhenAccountNotEntitled() {
        entitled(false);
        // Grant the write right so UMS authorization would pass: the 403 must therefore come from the entitlement
        // gate, not from authorization. If verifyEntitled were removed/reordered, create would persist and fail here.
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);

        assertThatThrownBy(() -> asUser(() -> underTest.create(tenantWeeklyRequest())))
                .isInstanceOf(ForbiddenException.class);

        assertThat(scheduleRepository.findAll()).isEmpty();
    }

    @Test
    void tenantCreateAllowedForPowerUserPersistsSchedule() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);

        Response response = asUser(() -> underTest.create(tenantWeeklyRequest()));

        assertThat(response.getStatus()).isEqualTo(Response.Status.CREATED.getStatusCode());
        assertThat(scheduleRepository.findAll()).hasSize(1);
        MaintenanceWindowSchedule persisted = scheduleRepository.findAll().get(0);
        assertThat(persisted.getScopeType()).isEqualTo(MaintenanceScopeType.TENANT);
        assertThat(persisted.getScopeId()).isEqualTo(ACCOUNT_ID);
    }

    @Test
    void tenantCreateForbiddenWithoutPowerUserRight() {
        entitled(true);
        // A tenant READ right (CREATE_ENVIRONMENT) is granted but create requires WRITE (POWERUSER_ONLY) → still 403.
        grantAccountRight(AuthorizationResourceAction.CREATE_ENVIRONMENT);

        assertThatThrownBy(() -> asUser(() -> underTest.create(tenantWeeklyRequest())))
                .isInstanceOf(ForbiddenException.class);

        assertThat(scheduleRepository.findAll()).isEmpty();
    }

    @Test
    void datahubCreateForbiddenWithoutUpgradeDatahubRight() {
        entitled(true);
        // A DATAHUB READ right (DESCRIBE_DATAHUB) is granted but create requires WRITE (UPGRADE_DATAHUB) → still 403.
        grantResourceRight(AuthorizationResourceAction.DESCRIBE_DATAHUB, DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> underTest.create(datahubWeeklyRequest())))
                .isInstanceOf(ForbiddenException.class);

        assertThat(scheduleRepository.findAll()).isEmpty();
    }

    @Test
    void datahubCreateAllowedWithUpgradeDatahubRightPersistsSchedule() {
        entitled(true);
        grantResourceRight(AuthorizationResourceAction.UPGRADE_DATAHUB, DATAHUB_CRN);

        Response response = asUser(() -> underTest.create(datahubWeeklyRequest()));

        assertThat(response.getStatus()).isEqualTo(Response.Status.CREATED.getStatusCode());
        assertThat(scheduleRepository.findAll()).hasSize(1);
        MaintenanceWindowSchedule persisted = scheduleRepository.findAll().get(0);
        assertThat(persisted.getScopeType()).isEqualTo(MaintenanceScopeType.DATAHUB);
        assertThat(persisted.getScopeId()).isEqualTo(DATAHUB_CRN);
    }

    @Test
    void deleteForbiddenWithoutWriteRightDoesNotReachService() {
        entitled(true);
        // Only the DATAHUB READ right is granted; delete requires WRITE (UPGRADE_DATAHUB), so authorize denies before
        // the service looks the schedule up (a missing schedule still yields 403, not 404).
        grantResourceRight(AuthorizationResourceAction.DESCRIBE_DATAHUB, DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> {
            underTest.delete("DATAHUB", DATAHUB_CRN);
            return null;
        })).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void skipNextForbiddenWithoutWriteRight() {
        entitled(true);
        grantResourceRight(AuthorizationResourceAction.DESCRIBE_DATAHUB, DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> underTest.skipNextWindow("DATAHUB", DATAHUB_CRN, new MaintenanceWindowSkipRequest())))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void getEffectiveForbiddenWithoutResourceReadRight() {
        entitled(true);
        // No right granted: getEffective requires the DATAHUB READ right (DESCRIBE_DATAHUB) → 403.
        MaintenanceWindowEffectiveScheduleParams params = new MaintenanceWindowEffectiveScheduleParams();
        params.setResourceCrn(DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> underTest.getEffective(params)))
                .isInstanceOf(ForbiddenException.class);
    }

    // ----- skip-next / cancel through the real controller (entitlement + WRITE pass, then the service runs) --------

    @Test
    void skipNextWindowCreatesSkipForNextOccurrenceWhenAuthorized() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);
        seedTenantSchedule();

        MaintenanceWindowSkipResponse response = asUser(() -> underTest.skipNextWindow("TENANT", ACCOUNT_ID, new MaintenanceWindowSkipRequest()));

        assertThat(response).isNotNull();
        assertThat(skipRepository.findAll()).hasSize(1);
    }

    @Test
    void cancelSkipNextWindowRemovesThePreviouslyCreatedSkip() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);
        seedTenantSchedule();
        asUser(() -> underTest.skipNextWindow("TENANT", ACCOUNT_ID, new MaintenanceWindowSkipRequest()));
        assertThat(skipRepository.findAll()).hasSize(1);

        asUser(() -> underTest.cancelSkipNextWindow("TENANT", ACCOUNT_ID));

        assertThat(skipRepository.findAll()).isEmpty();
    }

    @Test
    void skipNextWindowRejectsSecondSkipForTheSameOccurrenceWithConflict() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);
        seedTenantSchedule();
        asUser(() -> underTest.skipNextWindow("TENANT", ACCOUNT_ID, new MaintenanceWindowSkipRequest()));

        assertThatThrownBy(() -> asUser(() -> underTest.skipNextWindow("TENANT", ACCOUNT_ID, new MaintenanceWindowSkipRequest())))
                .isInstanceOf(ConflictException.class);
        assertThat(skipRepository.findAll()).hasSize(1);
    }

    // ----- schedule validation reached only after the entitlement + authorization gates pass ----------------------

    @Test
    void createRejectsScheduleWithDurationBelowMinimum() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);
        MaintenanceWindowScheduleRequest request = tenantWeeklyRequest();
        request.setDurationMinutes(30);

        assertThatThrownBy(() -> asUser(() -> underTest.create(request)))
                .isInstanceOf(BadRequestException.class);
        assertThat(scheduleRepository.findAll()).isEmpty();
    }

    @Test
    void createRejectsScheduleWithInvalidTimezone() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);
        MaintenanceWindowScheduleRequest request = tenantWeeklyRequest();
        request.setTimezone("Not/AZone");

        assertThatThrownBy(() -> asUser(() -> underTest.create(request)))
                .isInstanceOf(BadRequestException.class);
        assertThat(scheduleRepository.findAll()).isEmpty();
    }

    @Test
    void createRejectsDuplicateScheduleAtSameScopeWithConflict() {
        entitled(true);
        grantAccountRight(AuthorizationResourceAction.POWERUSER_ONLY);
        asUser(() -> underTest.create(tenantWeeklyRequest()));

        assertThatThrownBy(() -> asUser(() -> underTest.create(tenantWeeklyRequest())))
                .isInstanceOf(ConflictException.class);
        assertThat(scheduleRepository.findAll()).hasSize(1);
    }

    @Test
    void listWithoutScopeFiltersOutSchedulesTheCallerCannotRead() {
        entitled(true);
        seedTenantSchedule();
        // No rights granted: the unscoped list must drop the tenant schedule via filterReadable, not leak it.
        MaintenanceWindowScheduleListResponse response = asUser(() -> underTest.list(new MaintenanceWindowScheduleListParams()));

        assertThat(response.getSchedules()).isEmpty();
    }

    @Test
    void getForbiddenWithoutResourceReadRight() {
        entitled(true);

        assertThatThrownBy(() -> asUser(() -> underTest.get("DATAHUB", DATAHUB_CRN)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void updateForbiddenWithoutWriteRight() {
        entitled(true);
        // Only the DATAHUB READ right is granted; update requires WRITE (UPGRADE_DATAHUB) → 403.
        grantResourceRight(AuthorizationResourceAction.DESCRIBE_DATAHUB, DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> underTest.update("DATAHUB", DATAHUB_CRN, new UpdateMaintenanceWindowScheduleRequest())))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void previewForbiddenWithoutResourceReadRight() {
        entitled(true);
        MaintenanceWindowSchedulePreviewRequest request = new MaintenanceWindowSchedulePreviewRequest();
        request.setScopeType("DATAHUB");
        request.setScopeId(DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> underTest.preview(request)))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void cancelSkipNextWindowForbiddenWithoutWriteRight() {
        entitled(true);
        grantResourceRight(AuthorizationResourceAction.DESCRIBE_DATAHUB, DATAHUB_CRN);

        assertThatThrownBy(() -> asUser(() -> underTest.cancelSkipNextWindow("DATAHUB", DATAHUB_CRN)))
                .isInstanceOf(ForbiddenException.class);
    }

    private void entitled(boolean value) {
        when(entitlementService.isMaintenanceWindowEnabled(ACCOUNT_ID)).thenReturn(value);
    }

    // Grant exactly one account/resource right so a test proves the controller checks that specific action + CRN;
    // every other right stays denied (Mockito default false), so requesting the wrong action/mode yields 403.
    private void grantAccountRight(AuthorizationResourceAction action) {
        lenient().when(grpcUmsClient.checkAccountRight(eq(USER_CRN), eq(action.name()))).thenReturn(true);
    }

    private void grantResourceRight(AuthorizationResourceAction action, String resourceCrn) {
        lenient().when(grpcUmsClient.checkResourceRight(eq(USER_CRN), eq(action.name()), eq(resourceCrn))).thenReturn(true);
    }

    private MaintenanceWindowScheduleRequest tenantWeeklyRequest() {
        return weeklyRequest("TENANT", ACCOUNT_ID);
    }

    private MaintenanceWindowScheduleRequest datahubWeeklyRequest() {
        return weeklyRequest("DATAHUB", DATAHUB_CRN);
    }

    private MaintenanceWindowScheduleRequest weeklyRequest(String scopeType, String scopeId) {
        MaintenanceWindowScheduleRequest request = new MaintenanceWindowScheduleRequest();
        request.setName("weekly");
        request.setScopeType(scopeType);
        request.setScopeId(scopeId);
        request.setRecurrenceKind("WEEKLY");
        request.setTimezone("UTC");
        request.setDurationMinutes(120);
        request.setStartLocalTime("02:00");
        request.setDayOfWeek(DayOfWeek.SUNDAY.name());
        return request;
    }

    // Seeds a TENANT WEEKLY SUNDAY 02:00 UTC schedule; at NOW (Thu 2026-01-01) the next occurrence is Sun 2026-01-04.
    private void seedTenantSchedule() {
        MaintenanceWindowSchedule schedule = new MaintenanceWindowSchedule();
        schedule.setAccountId(ACCOUNT_ID);
        schedule.setName("tenant-weekly");
        schedule.setScopeType(MaintenanceScopeType.TENANT);
        schedule.setScopeId(ACCOUNT_ID);
        schedule.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY);
        schedule.setTimezone("UTC");
        schedule.setDayOfWeek(DayOfWeek.SUNDAY);
        schedule.setStartLocalTime("02:00");
        schedule.setDurationMinutes(120);
        schedule.setArchived(false);
        schedule.setCreatedAt(NOW);
        schedule.setUpdatedAt(NOW);
        schedule.setCreatedBy(USER_CRN);
        schedule.setUpdatedBy(USER_CRN);
        scheduleRepository.save(schedule);
    }

    private <T> T asUser(Supplier<T> supplier) {
        return ThreadBasedUserCrnProvider.doAs(USER_CRN, supplier);
    }
}
