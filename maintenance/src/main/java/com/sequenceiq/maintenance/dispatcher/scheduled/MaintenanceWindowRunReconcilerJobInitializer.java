package com.sequenceiq.maintenance.dispatcher.scheduled;

import jakarta.inject.Inject;

import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.quartz.model.JobInitializer;

@Component
public class MaintenanceWindowRunReconcilerJobInitializer implements JobInitializer {

    @Inject
    private MaintenanceWindowRunReconcilerJobService reconcilerJobService;

    @Override
    public void initJobs() {
        reconcilerJobService.schedule();
    }
}
