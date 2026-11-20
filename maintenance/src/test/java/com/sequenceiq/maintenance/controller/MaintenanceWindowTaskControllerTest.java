package com.sequenceiq.maintenance.controller;

import static com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAccessMode.READ;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskDependencyResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskV1ListResponse;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleAuthorizationService;
import com.sequenceiq.maintenance.authorization.MaintenanceWindowScheduleEntitlementService;
import com.sequenceiq.maintenance.service.MaintenanceWindowListV1Converter;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskService;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowTaskControllerTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    private static final String UNREADABLE_DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-2";

    private static final String OTHER_READABLE_DATAHUB_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-3";

    @Mock
    private MaintenanceWindowTaskService taskService;

    @Mock
    private MaintenanceWindowScheduleAuthorizationService scheduleAuthorization;

    @Mock
    private MaintenanceWindowScheduleEntitlementService scheduleEntitlementService;

    private MaintenanceWindowTaskController underTest() {
        return new MaintenanceWindowTaskController(
                taskService, scheduleAuthorization, scheduleEntitlementService, new MaintenanceWindowListV1Converter());
    }

    @Test
    void listWithResourceCrnAuthorizesResourceScopeAndPagesWithIdTiebreaker() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn(DATAHUB_CRN);
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(7L);
        task.setStatus("ACTIVE");
        task.setAccountId("acc-1");
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);

            MaintenanceWindowTaskV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems()).hasSize(1);
            assertThat(result.getItems().get(0).getId()).isEqualTo(7L);
            assertThat(result.getItems().get(0).getStatus()).isEqualTo("ACTIVE");
            assertThat(result.getTotalElements()).isEqualTo(1);
            assertThat(result.getPage()).isZero();
            assertThat(result.getSize()).isEqualTo(50);
            verify(scheduleEntitlementService).verifyEntitled(ACCOUNT_ID);
            verify(scheduleAuthorization).authorizeResourceCrnOrTenant(ACCOUNT_ID, DATAHUB_CRN, READ);
            ArgumentCaptor<Pageable> captor = ArgumentCaptor.forClass(Pageable.class);
            verify(taskService).list(eq(ACCOUNT_ID), eq(params), captor.capture());
            assertThat(captor.getValue().getPageNumber()).isEqualTo(0);
            assertThat(captor.getValue().getPageSize()).isEqualTo(50);
            assertThat(captor.getValue().getSort().getOrderFor("createdAt").getDirection()).isEqualTo(Sort.Direction.DESC);
            assertThat(captor.getValue().getSort().getOrderFor("id").getDirection()).isEqualTo(Sort.Direction.DESC);
        }
    }

    @Test
    void listWithoutResourceCrnReturnsOnlyReadableResources() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(7L);
        task.setResourceCrn(DATAHUB_CRN);
        task.setStatus("ACTIVE");
        task.setAccountId(ACCOUNT_ID);
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
        Set<String> readable = Set.of(DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.distinctResourceCrns(ACCOUNT_ID)).thenReturn(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN)))
                    .thenReturn(readable);
            when(taskService.list(eq(ACCOUNT_ID), eq(params), eq(readable), any(Pageable.class))).thenReturn(backing);

            MaintenanceWindowTaskV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems()).hasSize(1);
            assertThat(result.getItems().get(0).getResourceCrn()).isEqualTo(DATAHUB_CRN);
            // Unscoped list must not fall back to tenant READ.
            verify(scheduleAuthorization, never()).authorizeResourceCrnOrTenant(any(), any(), any());
        }
    }

    /**
     * Regression (reviewer): a caller denied {@code list(resourceCrn=B)} must not see B's tasks via an unscoped list.
     * This is the unscoped half — the query is constrained to the readable set, which excludes B.
     */
    @Test
    void unscopedListExcludesResourceThatScopedListWouldDeny() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        Set<String> readableWithoutUnreadable = Set.of(DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.distinctResourceCrns(ACCOUNT_ID)).thenReturn(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN)))
                    .thenReturn(readableWithoutUnreadable);
            when(taskService.list(eq(ACCOUNT_ID), eq(params), eq(readableWithoutUnreadable), any(Pageable.class)))
                    .thenReturn(Page.empty());

            underTest().list(params, 0, 50);

            ArgumentCaptor<Collection> captor = ArgumentCaptor.forClass(Collection.class);
            verify(taskService).list(eq(ACCOUNT_ID), eq(params), captor.capture(), any(Pageable.class));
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
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn(UNREADABLE_DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new ForbiddenException("no read")).when(scheduleAuthorization)
                    .authorizeResourceCrnOrTenant(ACCOUNT_ID, UNREADABLE_DATAHUB_CRN, READ);

            assertThrows(ForbiddenException.class, () -> underTest().list(params, 0, 50));

            verify(taskService, never()).list(any(), any(), any(Pageable.class));
            verify(taskService, never()).distinctResourceCrns(any());
        }
    }

    /**
     * Regression (reviewer): caller can read A (scoped list on A) but is denied B; a task on A depends on a task on B.
     * B's dependency reference must be dropped — authorizing A does not authorize the nested resource B.
     */
    @Test
    void unreadableDependencyResourceIsNotLeaked() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn(DATAHUB_CRN);
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(7L);
        task.setResourceCrn(DATAHUB_CRN);
        task.setStatus("ACTIVE");
        task.setDependsOn(new MaintenanceWindowTaskDependencyResponse(UNREADABLE_DATAHUB_CRN, "CM_UPGRADE", "wi-b"));
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);
            when(scheduleAuthorization.filterReadableResourceCrns(Set.of(UNREADABLE_DATAHUB_CRN))).thenReturn(Set.of());

            MaintenanceWindowTaskV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems()).hasSize(1);
            assertThat(result.getItems().get(0).getResourceCrn()).isEqualTo(DATAHUB_CRN);
            assertThat(result.getItems().get(0).getDependsOn()).isNull();
            verify(scheduleAuthorization).filterReadableResourceCrns(Set.of(UNREADABLE_DATAHUB_CRN));
        }
    }

    @Test
    void sameResourceDependencyIsIncludedWithoutASecondAuthCall() {
        // The dependency is on the same resource the scoped list already authorized, so no extra UMS check is needed.
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn(DATAHUB_CRN);
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(7L);
        task.setResourceCrn(DATAHUB_CRN);
        task.setStatus("ACTIVE");
        task.setDependsOn(new MaintenanceWindowTaskDependencyResponse(DATAHUB_CRN, "CM_UPGRADE", "wi-a"));
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);

            MaintenanceWindowTaskV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems().get(0).getDependsOn()).isNotNull();
            assertThat(result.getItems().get(0).getDependsOn().getWorkItemId()).isEqualTo("wi-a");
            // Reuses the authorized scoped resource rather than re-checking it against UMS.
            verify(scheduleAuthorization, never()).filterReadableResourceCrns(any());
        }
    }

    /**
     * Unscoped optimization: the account resource universe was already readability-decided, so a dependency on a
     * resource known unreadable (B) is dropped without a second UMS round-trip — only the universe call happens.
     */
    @Test
    void unscopedDependencyOnUnreadableResourceIsDroppedWithoutASecondAuthCall() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(7L);
        task.setResourceCrn(DATAHUB_CRN);
        task.setStatus("ACTIVE");
        task.setDependsOn(new MaintenanceWindowTaskDependencyResponse(UNREADABLE_DATAHUB_CRN, "CM_UPGRADE", "wi-b"));
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.distinctResourceCrns(ACCOUNT_ID)).thenReturn(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN));
            when(scheduleAuthorization.filterReadableResourceCrns(List.of(DATAHUB_CRN, UNREADABLE_DATAHUB_CRN)))
                    .thenReturn(Set.of(DATAHUB_CRN));
            when(taskService.list(eq(ACCOUNT_ID), eq(params), eq(Set.of(DATAHUB_CRN)), any(Pageable.class))).thenReturn(backing);

            MaintenanceWindowTaskV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems().get(0).getDependsOn()).isNull();
            // Exactly one readability call (the account universe); the already-decided-unreadable dependency is not re-checked.
            verify(scheduleAuthorization, times(1)).filterReadableResourceCrns(any());
        }
    }

    @Test
    void readableCrossResourceDependencyIsResolvedAndIncluded() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn(DATAHUB_CRN);
        MaintenanceWindowTaskResponse task = new MaintenanceWindowTaskResponse();
        task.setId(7L);
        task.setResourceCrn(DATAHUB_CRN);
        task.setStatus("ACTIVE");
        task.setDependsOn(new MaintenanceWindowTaskDependencyResponse(OTHER_READABLE_DATAHUB_CRN, "CM_UPGRADE", "wi-c"));
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(task), Pageable.ofSize(50), 1);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            when(taskService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);
            // The cross-resource dependency is not the authorized scoped resource, so it is batch-checked.
            when(scheduleAuthorization.filterReadableResourceCrns(Set.of(OTHER_READABLE_DATAHUB_CRN)))
                    .thenReturn(Set.of(OTHER_READABLE_DATAHUB_CRN));

            MaintenanceWindowTaskV1ListResponse result = underTest().list(params, 0, 50);

            assertThat(result.getItems().get(0).getDependsOn()).isNotNull();
            assertThat(result.getItems().get(0).getDependsOn().getResourceCrn()).isEqualTo(OTHER_READABLE_DATAHUB_CRN);
            assertThat(result.getItems().get(0).getDependsOn().getWorkItemId()).isEqualTo("wi-c");
        }
    }

    @Test
    void listDeniedWhenEntitlementMissing() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn(DATAHUB_CRN);
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new ForbiddenException("not entitled")).when(scheduleEntitlementService).verifyEntitled(ACCOUNT_ID);

            assertThrows(ForbiddenException.class, () -> underTest().list(params, 0, 50));

            verify(scheduleAuthorization, never()).authorizeResourceCrnOrTenant(any(), any(), any());
            verify(scheduleAuthorization, never()).filterReadableResourceCrns(any());
            verify(taskService, never()).list(any(), any(), any(Pageable.class));
            verify(taskService, never()).distinctResourceCrns(any());
        }
    }

    @Test
    void listPropagatesAuthorizationFailureBeforeQuerying() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        params.setResourceCrn("crn:cdp:datahub:us-west-1:other-acc:cluster:dh-1");
        try (var userCrn = mockStatic(ThreadBasedUserCrnProvider.class)) {
            userCrn.when(ThreadBasedUserCrnProvider::getAccountId).thenReturn(ACCOUNT_ID);
            doThrow(new BadRequestException("scopeId must belong to the same account as the caller."))
                    .when(scheduleAuthorization).authorizeResourceCrnOrTenant(eq(ACCOUNT_ID), any(), eq(READ));

            BadRequestException error = assertThrows(BadRequestException.class, () -> underTest().list(params, 0, 50));

            assertThat(error.getMessage()).contains("scopeId must belong to the same account");
            verify(taskService, never()).list(any(), any(), any());
        }
    }
}
