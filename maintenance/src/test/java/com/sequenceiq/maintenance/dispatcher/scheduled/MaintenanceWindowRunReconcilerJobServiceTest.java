package com.sequenceiq.maintenance.dispatcher.scheduled;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobDetail;
import org.quartz.JobKey;
import org.quartz.Trigger;
import org.quartz.impl.triggers.SimpleTriggerImpl;

import com.sequenceiq.cloudbreak.common.service.Clock;
import com.sequenceiq.cloudbreak.quartz.configuration.scheduler.TransactionalScheduler;

@ExtendWith(MockitoExtension.class)
class MaintenanceWindowRunReconcilerJobServiceTest {

    private static final JobKey RECONCILER_JOB_KEY =
            JobKey.jobKey("maintenance-window-run-reconciler-job", "maintenance-window-run-reconciler-job-group");

    @Mock
    private TransactionalScheduler scheduler;

    @Mock
    private MaintenanceWindowDispatcherConfig dispatcherConfig;

    @Mock
    private MaintenanceWindowRunReconcilerConfig reconcilerConfig;

    @Mock
    private Clock clock;

    @InjectMocks
    private MaintenanceWindowRunReconcilerJobService underTest;

    @BeforeEach
    void setUp() {
        lenient().when(dispatcherConfig.isEnabled()).thenReturn(true);
        lenient().when(reconcilerConfig.isEnabled()).thenReturn(true);
        lenient().when(reconcilerConfig.getIntervalInMinutes()).thenReturn(5);
        lenient().when(clock.getCurrentInstant()).thenReturn(Instant.parse("2026-01-05T12:00:00Z"));
    }

    @Test
    void scheduleRemovesStoredJobWhenDispatcherDisabled() throws Exception {
        when(dispatcherConfig.isEnabled()).thenReturn(false);

        underTest.schedule();

        verify(scheduler).deleteJob(RECONCILER_JOB_KEY);
        verify(scheduler, never()).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void scheduleRemovesStoredJobWhenReconcilerDisabled() throws Exception {
        when(reconcilerConfig.isEnabled()).thenReturn(false);

        underTest.schedule();

        verify(scheduler).deleteJob(RECONCILER_JOB_KEY);
        verify(scheduler, never()).scheduleJob(any(JobDetail.class), any(Trigger.class));
    }

    @Test
    void scheduleRegistersReconcilerJobWithConfiguredInterval() throws Exception {
        underTest.schedule();

        ArgumentCaptor<JobDetail> jobDetail = ArgumentCaptor.forClass(JobDetail.class);
        ArgumentCaptor<Trigger> trigger = ArgumentCaptor.forClass(Trigger.class);
        verify(scheduler).scheduleJob(jobDetail.capture(), trigger.capture());
        assertThat(jobDetail.getValue().getKey().getName()).isEqualTo("maintenance-window-run-reconciler-job");
        assertThat(jobDetail.getValue().getKey().getGroup()).isEqualTo("maintenance-window-run-reconciler-job-group");
        assertThat(jobDetail.getValue().getJobClass()).isEqualTo(MaintenanceWindowRunReconcilerJob.class);
        assertThat(((SimpleTriggerImpl) trigger.getValue()).getRepeatInterval()).isEqualTo(5L * 60_000L);
    }
}
