package com.sequenceiq.maintenance.client.task;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Response;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.sequenceiq.cloudbreak.auth.ThreadBasedUserCrnProvider;
import com.sequenceiq.maintenance.api.model.MaintenanceRunStatus;
import com.sequenceiq.maintenance.api.v1.task.endpoint.MaintenanceWindowTaskEndpoint;
import com.sequenceiq.maintenance.api.v1.task.model.request.ReportMaintenanceWindowRunOutcomeRequest;

/**
 * Reports the terminal outcome of an asynchronously executed maintenance window run back to the maintenance service.
 * <p>
 * Reporting is best effort and never throws: the submitter's own operation has already finished, and a run whose
 * outcome is never reported is closed later as CANCELLED by the maintenance service's stale run reconciler.
 * <ul>
 *   <li><b>404 / 409</b> — logged as a warning. The run is gone, or it is already terminal (for example the reconciler
 *       cancelled it first), so there is nothing left to report.</li>
 *   <li><b>Other HTTP and transport failures</b> — logged as an error.</li>
 * </ul>
 */
public class MaintenanceWindowRunOutcomeReporter {

    static final int MAX_ERROR_DETAIL_LENGTH = 1024;

    private static final Logger LOGGER = LoggerFactory.getLogger(MaintenanceWindowRunOutcomeReporter.class);

    private final MaintenanceWindowTaskEndpoint maintenanceWindowTaskEndpoint;

    public MaintenanceWindowRunOutcomeReporter(MaintenanceWindowTaskEndpoint maintenanceWindowTaskEndpoint) {
        this.maintenanceWindowTaskEndpoint = maintenanceWindowTaskEndpoint;
    }

    /**
     * @param attempt the run's attempt from the dispatch request; the service rejects the report with 409 if the run has moved on
     *     to another attempt. {@code null} applies the outcome to the current attempt.
     */
    public void reportCompleted(String accountId, Long taskId, Long runId, Integer attempt) {
        report(accountId, taskId, runId, attempt, MaintenanceRunStatus.COMPLETED, null);
    }

    public void reportFailed(String accountId, Long taskId, Long runId, Integer attempt, String errorDetail) {
        report(accountId, taskId, runId, attempt, MaintenanceRunStatus.FAILED, StringUtils.truncate(errorDetail, MAX_ERROR_DETAIL_LENGTH));
    }

    private void report(String accountId, Long taskId, Long runId, Integer attempt, MaintenanceRunStatus status, String errorDetail) {
        ReportMaintenanceWindowRunOutcomeRequest request = new ReportMaintenanceWindowRunOutcomeRequest();
        request.setStatus(status.name());
        request.setErrorDetail(errorDetail);
        request.setAttempt(attempt);
        try {
            ThreadBasedUserCrnProvider.doAsInternalActor(
                    () -> maintenanceWindowTaskEndpoint.reportRunOutcome(accountId, taskId, runId, request), accountId);
            LOGGER.info("Reported maintenance window run outcome {} for taskId={} runId={} attempt={}", status, taskId, runId, attempt);
        } catch (WebApplicationException e) {
            int httpStatus = e.getResponse().getStatus();
            if (httpStatus == Response.Status.NOT_FOUND.getStatusCode() || httpStatus == Response.Status.CONFLICT.getStatusCode()) {
                LOGGER.warn("Maintenance window run outcome {} for taskId={} runId={} attempt={} was not recorded: HTTP {}. "
                        + "The run no longer exists, is already terminal, or is on another attempt.", status, taskId, runId, attempt, httpStatus, e);
            } else {
                LOGGER.error("Failed to report maintenance window run outcome {} for taskId={} runId={} attempt={}: HTTP {}",
                        status, taskId, runId, attempt, httpStatus, e);
            }
        } catch (RuntimeException e) {
            LOGGER.error("Failed to report maintenance window run outcome {} for taskId={} runId={} attempt={}", status, taskId, runId, attempt, e);
        }
    }
}
