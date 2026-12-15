package com.sequenceiq.cloudbreak.rotation.maintenance;

import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Forwards the terminal outcome of a maintenance window triggered secret rotation to the submitter's
 * {@link MaintenanceWindowRotationOutcomeListener}, if the service has one.
 * <p>
 * Reporting must never change the outcome of the rotation flow, so every failure here is logged and swallowed.
 */
@Component
public class MaintenanceWindowRotationOutcomeNotifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowRotationOutcomeNotifier.class);

    private final Optional<MaintenanceWindowRotationOutcomeListener> listener;

    public MaintenanceWindowRotationOutcomeNotifier(Optional<MaintenanceWindowRotationOutcomeListener> listener) {
        this.listener = listener;
    }

    /**
     * @param resourceCrn the rotated resource; the run's account is taken from it
     */
    public void rotationCompleted(String resourceCrn, Map<String, String> additionalProperties) {
        notifyListener(resourceCrn, additionalProperties, "COMPLETED", run -> listener.get().onRotationCompleted(run));
    }

    /**
     * @param resourceCrn the rotated resource; the run's account is taken from it
     */
    public void rotationFailed(String resourceCrn, Map<String, String> additionalProperties, String reason) {
        notifyListener(resourceCrn, additionalProperties, "FAILED", run -> listener.get().onRotationFailed(run, reason));
    }

    private void notifyListener(String resourceCrn, Map<String, String> additionalProperties, String outcome,
            Consumer<MaintenanceWindowRunReference> action) {
        if (listener.isEmpty()) {
            return;
        }
        try {
            MaintenanceWindowSecretRotationSupport.maintenanceWindowRun(resourceCrn, additionalProperties).ifPresent(run -> {
                LOGGER.info("Secret rotation for maintenance window run finished with {}: taskId={} runId={} attempt={}",
                        outcome, run.taskId(), run.runId(), run.attempt());
                action.accept(run);
            });
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to report {} secret rotation outcome to the maintenance service; "
                    + "the run will be expired by the maintenance reconciler", outcome, e);
        }
    }
}
