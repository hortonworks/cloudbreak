package com.sequenceiq.cloudbreak.maintenancewindow;

import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRotationOutcomeListener;
import com.sequenceiq.cloudbreak.rotation.maintenance.MaintenanceWindowRunReference;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowTaskEndpoint;
import com.sequenceiq.maintenance.client.task.MaintenanceWindowRunOutcomeReporter;

@Component
@ConditionalOnExpression(MaintenanceServiceConditions.URL_CONFIGURED)
public class MaintenanceWindowSecretRotationOutcomeReporter implements MaintenanceWindowRotationOutcomeListener {

    private final MaintenanceWindowRunOutcomeReporter reporter;

    public MaintenanceWindowSecretRotationOutcomeReporter(MaintenanceWindowTaskEndpoint maintenanceWindowTaskEndpoint) {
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
