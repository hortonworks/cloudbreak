package com.sequenceiq.maintenance.dispatcher.scheduled;

import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunReconcilerJobInitializerTest {

    @Mock
    private MaintenanceWindowRunReconcilerJobService reconcilerJobService;

    @InjectMocks
    private MaintenanceWindowRunReconcilerJobInitializer underTest;

    @Test
    void initJobsSchedulesReconcilerJob() {
        underTest.initJobs();

        verify(reconcilerJobService).schedule();
    }
}
