package com.sequenceiq.maintenance.api.doc;

public final class MaintenanceWindowTaskOpDescription {

    public static final String TAG = "/internal/maintenance-tasks";

    public static final String TAG_DESCRIPTION = "Internal maintenance window task registration for submitter services";

    public static final String NOTES = "Internal-only: callable with service identity (internal actor CRN), not by end users. "
            + "Account scope is derived from the authenticated caller. "
            + "At most one ACTIVE task may exist per (resourceCrn, taskType, workItemId); "
            + "re-registration returns the existing ACTIVE row when the request payload matches, otherwise 409 Conflict. "
            + "On re-registration, omitted optional fields (priority, retry settings) are not compared against the stored task.";

    public static final String TASK_ID = "Maintenance window task id";

    public static final String LIST = "List maintenance window tasks";

    public static final String LIST_NOTES = NOTES + " Bounded by page/size (default 50, max 200); "
            + "callers should filter by resourceCrn, environmentCrn, or status=ACTIVE.";

    public static final String PAGE = "Zero-based page index";

    public static final String SIZE = "Page size (max 200)";

    public static final String GET = "Get a maintenance window task";

    public static final String CREATE = "Register a maintenance window task";

    public static final String UPDATE = "Update a maintenance window task";

    public static final String UPDATE_NOTES = NOTES + " Partial update: only non-null fields in the request body are applied.";

    public static final String DELETE = "Delete a maintenance window task";

    public static final String DELETE_NOTES = NOTES + " Soft-deletes the task (status DELETED), removing it from the dispatcher set.";

    public static final String REPORT_RUN_OUTCOME = "Report async maintenance run outcome";

    public static final String REPORT_RUN_OUTCOME_NOTES = NOTES
            + " Called by submitter services after HTTP 202 dispatch when long-running work finishes."
            + " Only RUNNING runs accept COMPLETED or FAILED; FAILED requires errorDetail."
            + " Re-reporting the outcome the run already has is a no-op."
            + " Send attempt from the dispatch request: a report for an attempt that is no longer current returns 409 Conflict."
            + " A run whose outcome is not reported within the reconciler timeout is failed by the maintenance service and may"
            + " be dispatched again as a new attempt; without attempt, a late report is applied to whatever attempt is current.";

    public static final String RUN_ID = "Maintenance window run id returned by the dispatch response";

    public static final String LOCATION = "URI of the created task: /internal/maintenance-tasks/{taskId}";

    private MaintenanceWindowTaskOpDescription() {
    }
}
