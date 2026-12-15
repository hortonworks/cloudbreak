package com.sequenceiq.maintenance.api.doc;

public final class MaintenanceWindowTaskV1OpDescription {

    public static final String TAG = "maintenance window tasks and runs";

    public static final String TAG_DESCRIPTION = "Operator-facing read APIs for registered maintenance window tasks and their run history";

    public static final String AUTH_NOTES = "Requires the CDP_MAINTENANCE_WINDOW entitlement. Read access is aligned with resource describe "
            + "rules: when resourceCrn is supplied the caller must be able to describe that resource (Data Hub / Data Lake / FreeIPA / "
            + "environment); an unscoped (account-wide) list returns only the resources the caller can describe, so no tenant-wide role "
            + "is required.";

    public static final String LIST_TASKS = "List registered maintenance window tasks";

    public static final String LIST_TASKS_NOTES = "Paginated, filterable list of maintenance window tasks for the caller's account. " + AUTH_NOTES;

    public static final String LIST_RUNS = "List maintenance window run history";

    public static final String LIST_RUNS_NOTES = "Paginated, filterable run history for the caller's account, newest window first. " + AUTH_NOTES;

    public static final String LIST_RUN_OCCURRENCES = "List maintenance window run history by occurrence";

    public static final String LIST_RUN_OCCURRENCES_NOTES = "Paginated run history aggregated to one row per executed schedule occurrence "
            + "(schedule and window start), newest window first. Paging and totalElements count occurrences, not task runs. Only runs of "
            + "resources the caller can describe are counted; when environmentCrn is supplied the caller must also be able to describe "
            + "that environment. Requires the CDP_MAINTENANCE_WINDOW entitlement.";

    public static final String PAGE = "Zero-based page index";

    public static final String SIZE = "Page size (max 200)";

    private MaintenanceWindowTaskV1OpDescription() {
    }
}
