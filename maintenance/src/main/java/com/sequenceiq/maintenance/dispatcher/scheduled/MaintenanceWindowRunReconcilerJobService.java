package com.sequenceiq.maintenance.dispatcher.scheduled;

import jakarta.inject.Inject;

import org.quartz.Job;
import org.springframework.stereotype.Service;

@Service
public class MaintenanceWindowRunReconcilerJobService extends AbstractMaintenanceIntervalJobService {

    private static final String JOB_NAME = "maintenance-window-run-reconciler-job";

    private static final String JOB_GROUP = "maintenance-window-run-reconciler-job-group";

    private static final String TRIGGER_GROUP = "maintenance-window-run-reconciler-triggers";

    @Inject
    private MaintenanceWindowDispatcherConfig dispatcherConfig;

    @Inject
    private MaintenanceWindowRunReconcilerConfig reconcilerConfig;

    /**
     * Only meaningful while the dispatcher runs: with the dispatcher off nothing new reaches RUNNING.
     */
    @Override
    protected boolean isEnabled() {
        return dispatcherConfig.isEnabled() && reconcilerConfig.isEnabled();
    }

    @Override
    protected int getIntervalInMinutes() {
        return reconcilerConfig.getIntervalInMinutes();
    }

    @Override
    protected String getJobName() {
        return JOB_NAME;
    }

    @Override
    protected String getTriggerGroup() {
        return TRIGGER_GROUP;
    }

    @Override
    protected Class<? extends Job> getJobClass() {
        return MaintenanceWindowRunReconcilerJob.class;
    }

    @Override
    protected String getJobDescription() {
        return "maintenance window run reconciler";
    }

    @Override
    public String getJobGroup() {
        return JOB_GROUP;
    }
}
