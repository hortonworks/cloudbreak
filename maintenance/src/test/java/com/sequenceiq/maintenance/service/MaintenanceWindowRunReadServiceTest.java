package com.sequenceiq.maintenance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowRunListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowRunResponse;
import com.sequenceiq.maintenance.domain.MaintenanceRunStatus;
import com.sequenceiq.maintenance.domain.MaintenanceWindowRun;
import com.sequenceiq.maintenance.domain.MaintenanceWindowTask;
import com.sequenceiq.maintenance.repository.MaintenanceWindowRunRepository;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunReadServiceTest {

    private static final String ACCOUNT_ID = "acc-1";

    private static final String RESOURCE_CRN = "crn:cdp:datahub:us-west-1:acc-1:cluster:dh-1";

    @Mock
    private MaintenanceWindowRunRepository runRepository;

    private MaintenanceWindowRunReadService underTest;

    @BeforeEach
    void setUp() {
        underTest = new MaintenanceWindowRunReadService(runRepository, new MaintenanceWindowRunConverter());
    }

    @Test
    void listMapsRunsAndPassesFiltersThrough() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setTaskId(42L);
        params.setScheduleId(7L);
        params.setResourceCrn(RESOURCE_CRN);
        params.setStatus("completed");
        params.setWindowStartFrom(100L);
        params.setWindowStartTo(200L);

        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setId(42L);
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setId(5L);
        run.setMaintenanceWindowTask(task);
        run.setResourceCrn(RESOURCE_CRN);
        run.setStatus(MaintenanceRunStatus.COMPLETED);
        run.setWindowStart(150L);
        when(runRepository.findByAccountIdAndFilters(
                ACCOUNT_ID, 42L, 7L, RESOURCE_CRN, MaintenanceRunStatus.COMPLETED, 100L, 200L, PageRequest.of(0, 50)))
                .thenReturn(new PageImpl<>(List.of(run)));

        Page<MaintenanceWindowRunResponse> result = underTest.list(ACCOUNT_ID, params, PageRequest.of(0, 50));

        assertThat(result.getContent()).hasSize(1);
        MaintenanceWindowRunResponse response = result.getContent().get(0);
        assertThat(response.getId()).isEqualTo(5L);
        assertThat(response.getTaskId()).isEqualTo(42L);
        assertThat(response.getResourceCrn()).isEqualTo(RESOURCE_CRN);
        assertThat(response.getStatus()).isEqualTo("COMPLETED");
        verify(runRepository).findByAccountIdAndFilters(
                ACCOUNT_ID, 42L, 7L, RESOURCE_CRN, MaintenanceRunStatus.COMPLETED, 100L, 200L, PageRequest.of(0, 50));
    }

    @Test
    void listAcceptsAndSerializesCancelledStatus() {
        // CANCELLED (written by the reconciler) must bridge api->domain for the filter and serialize back out for the UI.
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setStatus("CANCELLED");

        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setId(42L);
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setId(9L);
        run.setMaintenanceWindowTask(task);
        run.setStatus(MaintenanceRunStatus.CANCELLED);
        when(runRepository.findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, MaintenanceRunStatus.CANCELLED, null, null, PageRequest.of(0, 50)))
                .thenReturn(new PageImpl<>(List.of(run)));

        Page<MaintenanceWindowRunResponse> result = underTest.list(ACCOUNT_ID, params, PageRequest.of(0, 50));

        assertThat(result.getContent()).singleElement()
                .extracting(MaintenanceWindowRunResponse::getStatus).isEqualTo("CANCELLED");
        verify(runRepository).findByAccountIdAndFilters(
                ACCOUNT_ID, null, null, null, MaintenanceRunStatus.CANCELLED, null, null, PageRequest.of(0, 50));
    }

    @Test
    void listBlankResourceCrnAndNullStatusBecomeNullFilters() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setResourceCrn("   ");
        when(runRepository.findByAccountIdAndFilters(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(Page.empty());

        underTest.list(ACCOUNT_ID, params, PageRequest.of(0, 50));

        verify(runRepository).findByAccountIdAndFilters(ACCOUNT_ID, null, null, null, null, null, null, PageRequest.of(0, 50));
    }

    @Test
    void readableResourceCrnListConstrainsQueryToGivenCrns() {
        MaintenanceWindowRunListParams params = new MaintenanceWindowRunListParams();
        params.setScheduleId(7L);
        MaintenanceWindowTask task = new MaintenanceWindowTask();
        task.setId(42L);
        MaintenanceWindowRun run = new MaintenanceWindowRun();
        run.setId(5L);
        run.setMaintenanceWindowTask(task);
        run.setResourceCrn(RESOURCE_CRN);
        run.setStatus(MaintenanceRunStatus.COMPLETED);
        when(runRepository.findByAccountIdAndResourceCrnInAndFilters(
                ACCOUNT_ID, Set.of(RESOURCE_CRN), null, 7L, null, null, null, PageRequest.of(0, 50)))
                .thenReturn(new PageImpl<>(List.of(run)));

        Page<MaintenanceWindowRunResponse> result = underTest.list(ACCOUNT_ID, params, Set.of(RESOURCE_CRN), PageRequest.of(0, 50));

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).getResourceCrn()).isEqualTo(RESOURCE_CRN);
        verify(runRepository).findByAccountIdAndResourceCrnInAndFilters(
                ACCOUNT_ID, Set.of(RESOURCE_CRN), null, 7L, null, null, null, PageRequest.of(0, 50));
    }

    @Test
    void readableResourceCrnListReturnsEmptyPageWithoutQueryingWhenNoReadableResources() {
        Page<MaintenanceWindowRunResponse> result = underTest.list(
                ACCOUNT_ID, new MaintenanceWindowRunListParams(), Set.of(), PageRequest.of(0, 50));

        assertThat(result.getContent()).isEmpty();
        assertThat(result.getTotalElements()).isZero();
        // No IN () query is issued for an empty readable set.
        verify(runRepository, never()).findByAccountIdAndResourceCrnInAndFilters(any(), any(), any(), any(), any(), any(), any(), any());
        verifyNoInteractions(runRepository);
    }
}
