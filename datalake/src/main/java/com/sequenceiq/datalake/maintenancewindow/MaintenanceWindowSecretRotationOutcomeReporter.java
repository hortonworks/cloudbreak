package com.sequenceiq.datalake.maintenancewindow;

import jakarta.annotation.PostConstruct;
import jakarta.inject.Inject;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeListener;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRunReference;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowTaskEndpoint;
import com.sequenceiq.maintenance.client.task.MaintenanceWindowRunOutcomeReporter;

@Component
@ConditionalOnExpression(MaintenanceServiceConditions.URL_CONFIGURED)
public class MaintenanceWindowSecretRotationOutcomeReporter implements MaintenanceWindowRotationOutcomeListener {

    @Inject
    private MaintenanceWindowTaskEndpoint maintenanceWindowTaskEndpoint;

    private MaintenanceWindowRunOutcomeReporter reporter;

    @PostConstruct
    void initReporter() {
        reporter = new MaintenanceWindowRunOutcomeReporter(maintenanceWindowTaskEndpoint);
    }

    @Override
    public void onRotationCompleted(MaintenanceWindowRunReference run) {
        reporter.reportCompleted(run.accountId(), run.taskId(), run.runId(), run.attempt());
    }

    @Override
    public void onRotationFailed(MaintenanceWindowRunReference run, String reason) {
        reporter.reportFailed(run.accountId(), run.taskId(), run.runId(), run.attempt(), reason);
    }
}
