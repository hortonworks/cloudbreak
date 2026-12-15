package com.sequenceiq.maintenance.controller;

import static com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAccessMode.READ;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import jakarta.ws.rs.ForbiddenException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.cloudbreak.common.exception.BadRequestException;
import com.sequenceiq.maintenance.api.model.MaintenanceScopeType;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunListParams;
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunOccurrenceListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunOccurrenceV1ListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunV1ListResponse;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAuthorizationService;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleEntitlementService;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunOccurrenceSummary;
import com.sequenceiq.maintenance.repository.model.MaintenanceRunStatusTotals;
import com.sequenceiq.maintenance.service.MaintenanceWindowListV1Converter;
import com.sequenceiq.maintenance.service.MaintenanceWindowRunReadService;
import com.sequenceiq.maintenance.service.model.MaintenanceRunOccurrenceListing;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunControllerTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String UNREADABLE_DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-2";

    private static final String ENVIRONMENT_CRN = "crn:cdp:environments:us-west-1:acc-1:environment:env-1";

    @Mock
    private MaintenanceWindowRunReadService runReadService;

    @Mock
    private MaintenanceWindowScheduleAuthorizationService scheduleAuthorization;

    @Mock
    private MaintenanceWindowScheduleEntitlementService scheduleEntitlementService;

    private MaintenanceWindowRunController underTest() {
        return new MaintenanceWindowRunController(
                runReadService, scheduleAuthorization, scheduleEntitlementService, new MaintenanceWindowListV1Converter());
    }

    @Test
    void listWithResourceCrnAuthorizesResourceScopeAndPagesNewestFirstWithIdTiebreaker() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setResourceCrn(DATAHUB_CRN);
        MaintenanceWindowRunResponse run = new MaintenanceWindowRunResponse();
        run.setId(5L);
        run.setStatus("COMPLETED");
        run.setVersion(9);
        Page<MaintenanceWindowRunResponse> backing = new PageImpl<>(List.of(run), Pageable.ofSize(50), 1);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(runReadService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);

            MaintenanceWindowRunV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems()).hasSize(1);
            assertThat(result.getItems().get(0).getId()).isEqualTo(5L);
            assertThat(result.getItems().get(0).getStatus()).isEqualTo("COMPLETED");
            assertThat(result.getTotalElements()).isEqualTo(1);
            assertThat(result.getSize()).isEqualTo(50);
            verify(scheduleEntitlementService).verifyEntitled(ACCOUNT_ID);
            verify(scheduleAuthorization).authorizeResourceCrnOrTenant(ACCOUNT_ID, DATAHUB_CRN, READ);
            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(runReadService).list(eq(ACCOUNT_ID), eq(params), captor.capture());
            assertThat(captor.getValue().getPageSize()).isEqualTo(50);
            assertThat(captor.getValue().getSort().getOrderFor("windowStart").getDirection()).isEqualTo(Sort.Direction.DESC);
            assertThat(captor.getValue().getSort().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.DESC);
        }
    }

    /**
     * A run-history request narrowed only by {@code taskId} (no {@code resourceCrn}) is still account-wide, so it must
     * be constrained to the resources the caller may read rather than falling back to tenant READ.
     */
    @Test
    void listByTaskIdWithoutResourceCrnReturnsOnlyReadableResources() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setTaskId(42L);
        MaintenanceWindowRunResponse run = new MaintenanceWindowRunResponse();
        run.setId(5L);
        run.setResourceCrn(DATAHUB_CRN);
        run.setStatus("COMPLETED");
        Page<MaintenanceWindowRunResponse> backing = new PageImpl<>(List.of(run), Pageable.ofSize(50), 1);
        Set<String> readable = Set.of(DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(runReadService.distinctResourceCrns(ACCOUNT_ID)).thenReturn(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN)))
                    .thenReturn(readable);
            when(runReadService.list(eq(ACCOUNT_ID), eq(params), eq(readable), any(Pageable.class))).thenReturn(backing);

            MaintenanceWindowRunV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems()).hasSize(1);
            assertThat(result.getItems().get(0).getResourceCrn()).isEqualTo(DATAHUB_CRN);
            verify(scheduleAuthorization, never()).authorizeResourceCrnOrTenant(any(), any(), any());
        }
    }

    /**
     * Regression (reviewer): a caller denied {@code list(resourceCrn=B)} must not see B's run history via an unscoped
     * list (including one narrowed only by taskId/scheduleId). Unscoped half — the query excludes B.
     */
    @Test
    void unscopedListExcludesResourceThatScopedListWouldDeny() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setScheduleId(99L);
        Set<String> readableWithoutUnreadable = Set.of(DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(runReadService.distinctResourceCrns(ACCOUNT_ID)).thenReturn(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN)))
                    .thenReturn(readableWithoutUnreadable);
            when(runReadService.list(eq(ACCOUNT_ID), eq(params), eq(readableWithoutUnreadable), any(Pageable.class)))
                    .thenReturn(Page.empty());

            underTest().list(params, 0, 50);

            ArgumentCaptor<Collection> captor = ArgumentCaptor.forClass(Collection.class);
            verify(runReadService).list(eq(ACCOUNT_ID), eq(params), captor.capture(), any(Pageable.class));
            assertThat(captor.getValue()).containsExactly(DATAHUB_CRN);
            assertThat(captor.getValue()).doesNotContain(UNREADABLE_DATAHUB_CRN);
        }
    }

    /**
     * Regression (reviewer): the scoped half — {@code list(resourceCrn=B)} is forbidden when the caller lacks READ on B,
     * and must not reach the query.
     */
    @Test
    void scopedListDeniedForUnreadableResource() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setResourceCrn(UNREADABLE_DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new ForbiddenException("no read")).when(scheduleAuthorization)
                    .authorizeResourceCrnOrTenant(ACCOUNT_ID, UNREADABLE_DATAHUB_CRN, READ);

            assertThrows(ForbiddenException.class, () -> underTest().list(params, 0, 50));

            verify(runReadService, never()).list(any(), any(), any(Pageable.class));
            verify(runReadService, never()).distinctResourceCrns(any());
        }
    }

    @Test
    void listDeniedWhenEntitlementMissing() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setResourceCrn(DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new ForbiddenException("not entitled")).when(scheduleEntitlementService).verifyEntitled(ACCOUNT_ID);

            assertThrows(ForbiddenException.class, () -> underTest().list(params, 0, 50));

            verify(scheduleAuthorization, never()).authorizeResourceCrnOrTenant(any(), any(), any());
            verify(scheduleAuthorization, never()).filterReadableResourceCrns(any());
            verify(runReadService, never()).list(any(), any(), any(Pageable.class));
            verify(runReadService, never()).distinctResourceCrns(any());
        }
    }

    @Test
    void listPropagatesAuthorizationFailureBeforeQuerying() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setResourceCrn("crn:cdp:datahub:us-west-1:other-acc:cluster:dh-1");
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new BadRequestException("scopeId must belong to the same account as the caller."))
                    .when(scheduleAuthorization).authorizeResourceCrnOrTenant(eq(ACCOUNT_ID), any(), eq(READ));

            BadRequestException error = assertThrows(BadRequestException.class, () -> underTest().list(params, 0, 50));

            assertThat(error.getMessage()).contains("scopeId must belong to the same account");
            verify(runReadService, never()).list(any(), any(), any());
        }
    }

    @Test
    void listOccurrencesWithoutEnvironmentFiltersAccountResourcesToReadableAndPagesUnsorted() {
        MaintenanceWindowRunOccurrenceListParams params = new MaintenanceWindowRunOccurrenceListParams();
        MaintenanceRunOccurrenceSummary summary = new MaintenanceRunOccurrenceSummary(7L, 1_000L, 2_000L, 1_100L, 1_400L,
                1L, 1L, 0L, 0L, 0L, 0L);
        MaintenanceRunOccurrenceListing listing = new MaintenanceRunOccurrenceListing(
                new PageImpl<>(List.of(summary), Pageable.ofSize(20), 1), new MaintenanceRunStatusTotals(1L, 1L, 0L, 0L, 0L, 0L));
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(runReadService.distinctResourceCrns(ACCOUNT_ID)).thenReturn(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN)))
                    .thenReturn(Set.of(DATAHUB_CRN));
            when(runReadService.listOccurrences(eq(ACCOUNT_ID), eq(params), eq(Set.of(DATAHUB_CRN)), any(Pageable.class)))
                    .thenReturn(listing);

            MaintenanceWindowRunOccurrenceV1ListResponse result = underTest().listOccurrences(params, 2, 20);

            assertThat(result.getItems()).singleElement().satisfies(occurrence -> {
                assertThat(occurrence.getScheduleId()).isEqualTo(7L);
                assertThat(occurrence.getOverallStatus()).isEqualTo("COMPLETED");
            });
            assertThat(result.getTotals().getTaskRunCount()).isEqualTo(1L);
            verify(scheduleEntitlementService).verifyEntitled(ACCOUNT_ID);
            verify(scheduleAuthorization, never()).authorizeScopeOrTenant(any(), any(), any(), any());
            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(runReadService).listOccurrences(eq(ACCOUNT_ID), eq(params), eq(Set.of(DATAHUB_CRN)), captor.capture());
            assertThat(captor.getValue().getPageNumber()).isEqualTo(2);
            assertThat(captor.getValue().getPageSize()).isEqualTo(20);
            assertThat(captor.getValue().getSort().isUnsorted()).isTrue();
        }
    }

    @Test
    void listOccurrencesWithEnvironmentAuthorizesEnvironmentAndNarrowsCandidatesToIt() {
        MaintenanceWindowRunOccurrenceListParams params = new MaintenanceWindowRunOccurrenceListParams();
        params.setEnvironmentCrn(ENVIRONMENT_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(runReadService.distinctResourceCrns(ACCOUNT_ID, ENVIRONMENT_CRN)).thenReturn(List.of(DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN))).thenReturn(Set.of(DATAHUB_CRN));
            when(runReadService.listOccurrences(eq(ACCOUNT_ID), eq(params), eq(Set.of(DATAHUB_CRN)), any(Pageable.class)))
                    .thenReturn(MaintenanceRunOccurrenceListing.empty(Pageable.ofSize(50)));

            underTest().listOccurrences(params, 0, 50);

            verify(scheduleAuthorization).authorizeScopeOrTenant(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENVIRONMENT_CRN, READ);
            verify(runReadService, never()).distinctResourceCrns(ACCOUNT_ID);
        }
    }

    @Test
    void listOccurrencesPropagatesEnvironmentAuthorizationFailureBeforeQuerying() {
        MaintenanceWindowRunOccurrenceListParams params = new MaintenanceWindowRunOccurrenceListParams();
        params.setEnvironmentCrn(ENVIRONMENT_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new ForbiddenException("no read on environment")).when(scheduleAuthorization)
                    .authorizeScopeOrTenant(ACCOUNT_ID, MaintenanceScopeType.ENVIRONMENT, ENVIRONMENT_CRN, READ);

            assertThrows(ForbiddenException.class, () -> underTest().listOccurrences(params, 0, 50));

            verify(runReadService, never()).distinctResourceCrns(any(), any());
            verify(scheduleAuthorization, never()).filterReadableResourceCrns(any());
            verify(runReadService, never()).listOccurrences(any(), any(), any(), any());
        }
    }

    @Test
    void listOccurrencesRejectsUnentitledAccountBeforeAuthorizingOrQuerying() {
        MaintenanceWindowRunOccurrenceListParams params = new MaintenanceWindowRunOccurrenceListParams();
        params.setEnvironmentCrn(ENVIRONMENT_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new ForbiddenException("not entitled")).when(scheduleEntitlementService).verifyEntitled(ACCOUNT_ID);

            assertThrows(ForbiddenException.class, () -> underTest().listOccurrences(params, 0, 50));

            verify(scheduleAuthorization, never()).authorizeScopeOrTenant(any(), any(), any(), any());
            verify(runReadService, never()).listOccurrences(any(), any(), any(), any());
        }
    }
}
