package com.sequenceiq.maintenance.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.sequenceiq.maintenance.api.v1.task.model.request.MaintenanceWindowTaskListParams;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskListResponse;
import com.sequenceiq.maintenance.api.v1.task.model.response.MaintenanceWindowTaskResponse;
import com.sequenceiq.maintenance.service.MaintenanceWindowRunReportService;
import com.sequenceiq.maintenance.service.MaintenanceWindowTaskService;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowTaskInternalControllerTest {

    private static final String ACCOUNT_ID = "acc-1";

    @Mock
    private MaintenanceWindowTaskService taskService;

    @Mock
    private MaintenanceWindowRunReportService runReportService;

    @InjectMocks
    private MaintenanceWindowTaskInternalController underTest;

    @Test
    void listReportsHasNextWhenMoreTasksExistBeyondThePage() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        // Page size 1 of 2 total → there is a next page.
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(new MaintenanceWindowTaskResponse()), PageRequest.of(0, 1), 2);
        when(taskService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);

        MaintenanceWindowTaskListResponse result = underTest.list(ACCOUNT_ID, params, 0, 1);

        assertThat(result.getTasks()).hasSize(1);
        assertThat(result.isHasNext()).isTrue();
    }

    @Test
    void listReportsNoHasNextOnTheLastPage() {
        MaintenanceWindowTaskListParams params = new MaintenanceWindowTaskListParams();
        Page<MaintenanceWindowTaskResponse> backing = new PageImpl<>(List.of(new MaintenanceWindowTaskResponse()), PageRequest.of(0, 50), 1);
        when(taskService.list(eq(ACCOUNT_ID), eq(params), any(Pageable.class))).thenReturn(backing);

        MaintenanceWindowTaskListResponse result = underTest.list(ACCOUNT_ID, params, 0, 50);

        assertThat(result.isHasNext()).isFalse();
    }
}
