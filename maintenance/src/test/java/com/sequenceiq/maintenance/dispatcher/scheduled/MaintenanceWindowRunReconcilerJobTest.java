package com.sequenceiq.maintenance.dispatcher.scheduled;

import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;

import com.sequenceiq.maintenance.dispatcher.MaintenanceWindowRunReconcileService;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunReconcilerJobTest {

    @Mock
    private MaintenanceWindowRunReconcileService reconcileService;

    @Mock
    private JobExecutionContext jobExecutionContext;

    @InjectMocks
    private MaintenanceWindowRunReconcilerJob underTest;

    @Test
    void executeTracedJobInvokesReconcile() throws JobExecutionException {
        underTest.executeTracedJob(jobExecutionContext);

        verify(reconcileService).reconcile();
    }
}
