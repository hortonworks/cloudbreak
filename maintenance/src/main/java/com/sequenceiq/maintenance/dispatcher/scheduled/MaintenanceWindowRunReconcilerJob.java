package com.sequenceiq.maintenance.dispatcher.scheduled;

import java.util.Optional;

import jakarta.inject.Inject;

import org.quartz.DisallowConcurrentExecution;
import org.quartz.JobExecutionContext;
import org.quartz.JobExecutionException;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.logger.MdcContextInfoProvider;
import com.sequenceiq.cloudbreak.quartz.MdcQuartzJob;
import com.sequenceiq.maintenance.dispatcher.MaintenanceWindowRunReconcileService;

@DisallowConcurrentExecution
@Component
public class MaintenanceWindowRunReconcilerJob extends MdcQuartzJob {

    @Inject
    private MaintenanceWindowRunReconcileService reconcileService;

    @Override
    protected Optional<MdcContextInfoProvider> getMdcContextConfigProvider() {
        return Optional.empty();
    }

    @Override
    protected void executeTracedJob(JobExecutionContext context) throws JobExecutionException {
        reconcileService.reconcile();
    }
}
