package com.sequenceiq.maintenance.dispatcher.scheduled;

import jakarta.inject.Inject;

import org.quartz.Job;
import org.springframework.stereotype.Service;

@Service
public class MaintenanceWindowDispatcherJobService extends AbstractMaintenanceIntervalJobService {

    private static final String JOB_NAME = "maintenance-window-dispatcher-job";

    private static final String JOB_GROUP = "maintenance-window-dispatcher-job-group";

    private static final String TRIGGER_GROUP = "maintenance-window-dispatcher-triggers";

    @Inject
    private MaintenanceWindowDispatcherConfig dispatcherConfig;

    @Override
    protected boolean isEnabled() {
        return dispatcherConfig.isEnabled();
    }

    @Override
    protected int getIntervalInMinutes() {
        return dispatcherConfig.getIntervalInMinutes();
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
        return MaintenanceWindowDispatcherJob.class;
    }

    @Override
    protected String getJobDescription() {
        return "maintenance window dispatcher tick";
    }

    @Override
    public String getJobGroup() {
        return JOB_GROUP;
    }
}
