package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.DayOfWeek;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.cloudbreak.common.exception.NotFoundException;
import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.maintenance.MaintenanceJpaTest;
import com.sequenceiq.maintenance.api.model.MaintenanceRecurrenceKind;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowEffectiveScheduleParams;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.MaintenanceWindowScheduleRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.request.UpdateMaintenanceWindowScheduleRequest;
import com.sequenceiq.maintenance.api.v1.schedule.model.response.MaintenanceWindowScheduleResponse;
import com.sequenceiq.maintenance.domain.MaintenanceWindowSchedule;
import com.sequenceiq.maintenance.exception.ConflictException;
import com.sequenceiq.maintenance.repository.MaintenanceWindowScheduleRepository;

@MaintenanceJpaTest
@Import({
        MaintenanceWindowScheduleService.class,
        MaintenanceWindowScheduleValidator.class,
        MaintenanceWindowScheduleScopeValidator.class,
        MaintenanceWindowScheduleConverter.class,
        MaintenanceWindowScheduleEligibilityService.class,
        MaintenanceOccurrenceCalculator.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MaintenanceWindowScheduleServiceIntegrationTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String USER_CRN = "crn:altus:iam:us-west-1:acc-1:user:1";

    private static final String ENV_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final long NOW = 1_735_689_600_000L;

    @Autowired
    private MaintenanceWindowScheduleRepository scheduleRepository;

    @Autowired
    private MaintenanceWindowScheduleService scheduleService;

    @MockitoBean
    private Clock clock;

    // ENVIRONMENT-scope schedules don't resolve a parent environment CRN, and the resolver only talks to remote
    // Data Hub / Data Lake / FreeIPA endpoints that aren't part of this @DataJpaTest slice, so it is mocked.
    @MockitoBean
    private MaintenanceResourceEnvironmentCrnResolver resourceEnvironmentCrnResolver;

    @BeforeEach
    void setUp() {
        scheduleRepository.deleteAll();
        org.mockito.Mockito.when(clock.getCurrentTimeMillis()).thenReturn(NOW);
    }

    @Test
    void createAndGetEnvironmentSchedule() {
        MaintenanceWindowScheduleRequest request = environmentWeeklyRequest();

        MaintenanceWindowScheduleResponse created = scheduleService.create(request, ACCOUNT_ID, USER_CRN);
        MaintenanceWindowScheduleResponse fetched = scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN);

        assertThat(fetched.getScopeType()).isEqualTo(MaintenanceScopeType.ENVIRONMENT.name());
        assertThat(fetched.getScopeId()).isEqualTo(ENV_CRN);
        assertThat(fetched.getName()).isEqualTo(created.getName());
        assertThat(fetched.getDurationMinutes()).isEqualTo(120);
    }

    @Test
    void getMissingScheduleThrowsNotFound() {
        assertThrows(NotFoundException.class,
                () -> scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN));
    }

    @Test
    void createAfterDeleteArchivesPriorAndAllowsNewActiveScheduleAtScope() {
        scheduleService.create(environmentWeeklyRequest(), ACCOUNT_ID, USER_CRN);

        scheduleService.delete(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN, USER_CRN);

        MaintenanceWindowScheduleRequest second = environmentWeeklyRequest();
        second.setName("env-weekly-v2");
        MaintenanceWindowScheduleResponse recreated = scheduleService.create(second, ACCOUNT_ID, USER_CRN);

        assertThat(recreated.getName()).isEqualTo("env-weekly-v2");
        assertThat(scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN).getName())
                .isEqualTo("env-weekly-v2");
        assertThat(scheduleRepository.findAll()).hasSize(2);
        assertThat(scheduleRepository.findAll().stream().filter(MaintenanceWindowSchedule::isArchived).count()).isEqualTo(1);
        assertThat(scheduleRepository.findByAccountIdAndScopeTypeAndScopeIdAndArchivedFalse(
                ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN)).isPresent();
    }

    @Test
    void hasEffectiveScheduleResolvesTenantScheduleForResourceWithNoCloserScope() {
        scheduleService.create(tenantWeeklyRequest(), ACCOUNT_ID, USER_CRN);

        assertThat(scheduleService.hasEffectiveSchedule(ACCOUNT_ID, params(DATAHUB_CRN, null)).isConfigured()).isTrue();
    }

    @Test
    void hasEffectiveScheduleReturnsNotConfiguredWhenNoScheduleAtAnyScope() {
        assertThat(scheduleService.hasEffectiveSchedule(ACCOUNT_ID, params(DATAHUB_CRN, null)).isConfigured()).isFalse();
    }

    @Test
    void hasEffectiveScheduleRejectsForeignAccountResourceCrn() {
        // A tenant schedule exists for the caller's account; without CRN validation the foreign resource CRN would
        // resolve against it and wrongly report configured=true. It must be rejected with 400 instead.
        scheduleService.create(tenantWeeklyRequest(), ACCOUNT_ID, USER_CRN);
        String foreignAccountResourceCrn = "crn:cdp:datahub:us-west-1:acc-2:cluster:dh-1";

        assertThrows(BadRequestException.class,
                () -> scheduleService.hasEffectiveSchedule(ACCOUNT_ID, params(foreignAccountResourceCrn, null)));
    }

    @Test
    void hasEffectiveScheduleRejectsMalformedResourceCrn() {
        assertThrows(BadRequestException.class,
                () -> scheduleService.hasEffectiveSchedule(ACCOUNT_ID, params("not-a-crn", null)));
    }

    @Test
    void hasEffectiveScheduleRejectsEnvironmentCrnFromForeignAccount() {
        String foreignAccountEnvironmentCrn = "crn:cdp:environments:us-west-1:acc-2:environment:env-1";

        assertThrows(BadRequestException.class,
                () -> scheduleService.hasEffectiveSchedule(ACCOUNT_ID, params(DATAHUB_CRN, foreignAccountEnvironmentCrn)));
    }

    @Test
    void hasEffectiveScheduleRejectsEnvironmentCrnThatIsNotAnEnvironment() {
        // A non-environment CRN (here a Data Hub) passed as environmentCrn must be rejected, not resolved against.
        assertThrows(BadRequestException.class,
                () -> scheduleService.hasEffectiveSchedule(ACCOUNT_ID, params(DATAHUB_CRN, DATAHUB_CRN)));
    }

    @Test
    void invalidEnvironmentScopeIdThrowsBadRequest() {
        MaintenanceWindowScheduleRequest request = environmentWeeklyRequest();
        request.setScopeId("not-a-crn");

        assertThrows(BadRequestException.class, () -> scheduleService.create(request, ACCOUNT_ID, USER_CRN));
    }

    private MaintenanceWindowEffectiveScheduleParams params(String resourceCrn, String environmentCrn) {
        MaintenanceWindowEffectiveScheduleParams params = new MaintenanceWindowEffectiveScheduleParams();
        params.setResourceCrn(resourceCrn);
        params.setEnvironmentCrn(environmentCrn);
        return params;
    }

    @Test
    void updateWithCurrentVersionSucceedsAndBumpsThenStaleVersionConflicts() {
        scheduleService.create(environmentWeeklyRequest(), ACCOUNT_ID, USER_CRN);
        int version = scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN).getVersion();

        scheduleService.update(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN, renameRequest("env-renamed", version), USER_CRN);

        MaintenanceWindowScheduleResponse afterUpdate = scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN);
        assertThat(afterUpdate.getName()).isEqualTo("env-renamed");
        assertThat(afterUpdate.getVersion()).isEqualTo(version + 1);

        // Re-using the now-stale version must be rejected rather than silently overwriting the bumped row.
        assertThrows(ConflictException.class, () -> scheduleService.update(
                ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN, renameRequest("env-again", version), USER_CRN));
    }

    @Test
    void updateWithoutVersionIsLastWriteWins() {
        scheduleService.create(environmentWeeklyRequest(), ACCOUNT_ID, USER_CRN);

        // No version supplied: back-compatible, succeeds regardless of the current version.
        scheduleService.update(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN, renameRequest("env-renamed", null), USER_CRN);

        assertThat(scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN).getName()).isEqualTo("env-renamed");
    }

    @Test
    void concurrentUpdatesWithTheSameVersionLetExactlyOneWinAndConflictTheOther() throws Exception {
        scheduleService.create(environmentWeeklyRequest(), ACCOUNT_ID, USER_CRN);
        int version = scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN).getVersion();

        CountDownLatch start = new CountDownLatch(1);
        Callable<Boolean> update = () -> {
            start.await(30, TimeUnit.SECONDS);
            try {
                scheduleService.update(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN, renameRequest("renamed", version), USER_CRN);
                return true;
            } catch (ConflictException e) {
                return false;
            }
        };

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = executor.submit(update);
            Future<Boolean> second = executor.submit(update);
            start.countDown();
            List<Boolean> committed = List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

            // Exactly one update commits (version bumps once); the loser is rejected with 409 — via the optimistic-lock
            // catch when both read the pre-bump version, or the explicit check when the slower thread reads the bumped one.
            assertThat(committed.stream().filter(Boolean::booleanValue).count()).isEqualTo(1);
            assertThat(committed.stream().filter(outcome -> !outcome).count()).isEqualTo(1);
            assertThat(scheduleService.get(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENV_CRN).getVersion()).isEqualTo(version + 1);
        } finally {
            executor.shutdownNow();
        }
    }

    private UpdateMaintenanceWindowScheduleRequest renameRequest(String name, Integer version) {
        UpdateMaintenanceWindowScheduleRequest request = new UpdateMaintenanceWindowScheduleRequest();
        request.setName(name);
        request.setVersion(version);
        return request;
    }

    private MaintenanceWindowScheduleRequest environmentWeeklyRequest() {
        return weeklyRequest("env-weekly", MaintenanceScopeType.ENVIRONMENT, ENV_CRN);
    }

    private MaintenanceWindowScheduleRequest tenantWeeklyRequest() {
        return weeklyRequest("tenant-weekly", MaintenanceScopeType.TENANT, ACCOUNT_ID);
    }

    private MaintenanceWindowScheduleRequest weeklyRequest(String name, MaintenanceScopeType scopeType, String scopeId) {
        MaintenanceWindowScheduleRequest request = new MaintenanceWindowScheduleRequest();
        request.setName(name);
        request.setScopeType(scopeType.name());
        request.setScopeId(scopeId);
        request.setRecurrenceKind(MaintenanceRecurrenceKind.WEEKLY.name());
        request.setTimezone("America/Los_Angeles");
        request.setDurationMinutes(120);
        request.setStartLocalTime("02:00");
        request.setDayOfWeek(DayOfWeek.SUNDAY.name());
        return request;
    }
}
