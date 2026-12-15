package com.sequenceiq.maintenance.api.doc;

public final class ModelDescriptions {

    public static final String EPOCH_MS = "Unix epoch timestamp in milliseconds (UTC)";

    private ModelDescriptions() {
    }

    public static final class ScheduleFields {

        public static final String REQUEST = "Mutable maintenance window schedule fields shared by create and update requests";

        public static final String NAME = "Display name; defaulted from scope when omitted on create";

        public static final String RECURRENCE_KIND = "Recurrence pattern kind";

        public static final String TIMEZONE = "IANA timezone for local schedule fields; defaults to UTC on create when omitted";

        public static final String DESCRIPTION = "Optional human-readable description";

        public static final String DURATION_MINUTES = "Maintenance window duration in minutes (minimum 60)";

        public static final String START_LOCAL_TIME = "Local start time in HH:mm (24-hour)";

        public static final String DAY_OF_WEEK = "Day of week for WEEKLY and MONTHLY_NTH_WEEKDAY schedules";

        public static final String WEEK_ORDINAL = "Nth weekday of month (1-5) for MONTHLY_NTH_WEEKDAY";

        public static final String DAY_OF_MONTH = "Day of month (1-31) for MONTHLY_DAY_OF_MONTH";

        public static final String CRON_EXPRESSION = "Quartz cron expression for CRON schedules";

        private ScheduleFields() {
        }
    }

    public static final class ScheduleRequest {

        public static final String REQUEST = "Request to create a maintenance window schedule for a scope";

        public static final String SCOPE_TYPE = "Scope type";

        public static final String SCOPE_ID = "Scope identifier (account id for TENANT, resource CRN for other scopes)";

        private ScheduleRequest() {
        }
    }

    public static final class ScheduleUpdateRequest {

        public static final String REQUEST = "Partial update of mutable schedule fields; only non-null fields are applied."
                + " When recurrenceKind is present, all fields required for that pattern must be included in the same request"
                + " and fields for other patterns must be omitted.";

        public static final String TIMEZONE = "IANA timezone for local schedule fields";

        public static final String VERSION = "Expected current schedule version for optimistic concurrency. When supplied,"
                + " a stale value (another edit landed first) is rejected with 409 Conflict; omit it to keep last-write-wins.";

        private ScheduleUpdateRequest() {
        }
    }

    public static final class ScheduleRestoreRequest {

        public static final String REQUEST = "Internal full-state restore of a maintenance window schedule by id. "
                + "Reactivates the existing row (preserving its id and attached skips) and replaces every mutable field "
                + "with the supplied values, including nulls. Used to compensate a failed cross-service edit.";

        public static final String ID = "Id of the schedule row to restore (reactivate and overwrite)";

        private ScheduleRestoreRequest() {
        }
    }

    public static final class ScheduleListParams {

        public static final String PARAMS = "Optional scope filter query parameters for listing schedules";

        public static final String SCOPE_TYPE = "Filter by scope type; must be provided together with scopeId";

        public static final String SCOPE_ID = "Filter by scope id; must be provided together with scopeType";

        private ScheduleListParams() {
        }
    }

    public static final class ScheduleResponse {

        public static final String RESPONSE = "Maintenance window schedule with computed upcoming occurrences";

        public static final String ID = "Internal schedule id";

        public static final String ACCOUNT_ID = "Account id derived from authentication";

        public static final String NAME = "Schedule display name";

        public static final String SCOPE_TYPE = "Scope type";

        public static final String SCOPE_ID = "Scope identifier";

        public static final String RECURRENCE_KIND = "Recurrence pattern kind";

        public static final String TIMEZONE = "IANA timezone";

        public static final String DESCRIPTION = "Optional description";

        public static final String DURATION_MINUTES = "Window duration in minutes";

        public static final String START_LOCAL_TIME = "Local start time in HH:mm";

        public static final String DAY_OF_WEEK = "Day of week";

        public static final String WEEK_ORDINAL = "Nth weekday of month (1-5)";

        public static final String DAY_OF_MONTH = "Day of month (1-31)";

        public static final String CRON_EXPRESSION = "Quartz cron expression when recurrenceKind is CRON";

        public static final String CREATED_AT = EPOCH_MS;

        public static final String UPDATED_AT = EPOCH_MS;

        public static final String CREATED_BY = "Creator user CRN";

        public static final String UPDATED_BY = "Last updater user CRN";

        public static final String VERSION = "Optimistic lock version";

        public static final String RECURRENCE_SUMMARY = "Server-generated display hint in English (Locale.ROOT). "
                + "Structured fields such as recurrenceKind, dayOfWeek, and cronExpression are authoritative; "
                + "for CRON schedules use cronExpression rather than this summary.";

        public static final String NEXT_OCCURRENCE_START = "Start of the next upcoming occurrence (" + EPOCH_MS + ")";

        public static final String NEXT_OCCURRENCE_END = "End of the next upcoming occurrence (" + EPOCH_MS + ")";

        public static final String UPCOMING_OCCURRENCES = "Next few upcoming window occurrences";

        private ScheduleResponse() {
        }
    }

    public static final class ScheduleListResponse {

        public static final String RESPONSE = "List of maintenance window schedules";

        public static final String SCHEDULES = "Matching schedules for the authenticated account";

        private ScheduleListResponse() {
        }
    }

    public static final class SchedulePreviewRequest {

        public static final String REQUEST = "Full schedule field set used to preview upcoming maintenance window occurrences"
                + " (same required fields as create; clients must merge persisted values before preview when simulating an update)";

        public static final String SCOPE_TYPE = "Optional scope type; when set with scopeId, scope validation and persisted"
                + " skip-next markings apply at that scope";

        public static final String SCOPE_ID = "Optional scope identifier; must be provided together with scopeType";

        public static final String LIMIT = "Maximum number of upcoming occurrences to return (default 5, max 20)";

        public static final String INCLUDE_PERSISTED_SKIPS = "When true and scopeType/scopeId refer to a persisted schedule,"
                + " mark occurrences skipped by skip-next (default true)";

        private SchedulePreviewRequest() {
        }
    }

    public static final class SchedulePreviewResponse {

        public static final String RESPONSE = "Computed upcoming maintenance window occurrences for an unsaved schedule payload";

        public static final String OCCURRENCES = "Upcoming occurrences in chronological order";

        private SchedulePreviewResponse() {
        }
    }

    public static final class EffectiveScheduleParams {

        public static final String PARAMS = "Query parameters for resolving the effective maintenance schedule for a resource";

        public static final String RESOURCE_CRN = "Resource CRN (for example Data Hub, Data Lake, or FreeIPA)";

        public static final String ENVIRONMENT_CRN = "Optional parent environment CRN; when provided it must match the"
                + " environment resolved from resourceCrn via the owning service (omit when the resource is unknown there)";

        private EffectiveScheduleParams() {
        }
    }

    public static final class EffectiveScheduleResponse {

        public static final String RESPONSE = "Effective maintenance schedule after inheritance resolution";

        public static final String SCHEDULE = "Resolved schedule fields and upcoming occurrences";

        public static final String SOURCE_SCOPE_TYPE = "Scope type where the winning schedule is defined (most specific match)";

        public static final String SOURCE_SCOPE_ID = "Scope identifier where the winning schedule is defined";

        private EffectiveScheduleResponse() {
        }
    }

    public static final class OccurrencePreview {

        public static final String RESPONSE = "Preview of a single maintenance window occurrence";

        public static final String SKIPPED = "True when a persisted skip-next rule excludes this occurrence at the requested scope";

        private OccurrencePreview() {
        }
    }

    public static final class SkipRequest {

        public static final String REQUEST = "Optional metadata for skipping the next maintenance window occurrence";

        public static final String REASON = "Optional reason recorded with the skip";

        private SkipRequest() {
        }
    }

    public static final class SkipResponse {

        public static final String RESPONSE = "Recorded skip for a specific maintenance window occurrence";

        public static final String ID = "Skip record id";

        public static final String MAINTENANCE_WINDOW_SCHEDULE_ID = "Parent schedule id";

        public static final String WINDOW_START = "Skipped window start (" + EPOCH_MS + ")";

        public static final String WINDOW_END = "Skipped window end (" + EPOCH_MS + ")";

        public static final String TIMEZONE = "Schedule timezone at time of skip";

        public static final String CREATED_AT = EPOCH_MS;

        public static final String CREATED_BY = "Creator user CRN";

        public static final String REASON = "Optional skip reason";

        private SkipResponse() {
        }
    }

    public static final class Occurrence {

        public static final String RESPONSE = "Single computed maintenance window occurrence";

        public static final String WINDOW_START = "Window start (" + EPOCH_MS + ")";

        public static final String WINDOW_END = "Window end (" + EPOCH_MS + ")";

        private Occurrence() {
        }
    }

    public static final class TaskRequest {

        public static final String REQUEST = "Request to register a maintenance window task for gated dispatch";

        public static final String RESOURCE_CRN = "Target resource CRN (Data Hub, Data Lake, or FreeIPA)";

        public static final String ENVIRONMENT_CRN = "Environment CRN for schedule scope resolution";

        public static final String TASK_TYPE = "Submitter-defined task type (for example secret-rotation)";

        public static final String WORK_ITEM_ID = "Submitter-defined work item id (for example secret id or runtime version)";

        public static final String TASK_KIND = "EVERY_WINDOW runs on each matching window; ONE_SHOT completes after first dispatch";

        public static final String SUBMITTER_SERVICE = "Calling service name";

        public static final String TASK_PAYLOAD = "Optional opaque payload passed to the executor";

        public static final String EXECUTION_REF = "Executor reference (HTTP callback, Quartz job descriptor, etc.)";

        public static final String PRIORITY = "Dispatcher priority (higher runs first; default 100)";

        public static final String DEPENDS_ON = "Optional ACTIVE task that must complete for the same window occurrence before dispatch";

        public static final String RETRY_WITHIN_OCCURRENCE = "Whether failed runs may retry within the same window";

        public static final String MAX_ATTEMPTS_PER_OCCURRENCE = "Maximum attempts per window occurrence (platform-capped)";

        public static final String RETRY_COOLDOWN_MINUTES = "Minimum minutes between retries within the same occurrence";

        private TaskRequest() {
        }
    }

    public static final class TaskUpdateRequest {

        public static final String REQUEST = "Partial update of a maintenance window task";

        public static final String STATUS = "Task status; set DISABLED to remove from the dispatcher set without deleting";

        public static final String PRIORITY = TaskRequest.PRIORITY;

        public static final String DEPENDS_ON = TaskRequest.DEPENDS_ON;

        public static final String RETRY_WITHIN_OCCURRENCE = TaskRequest.RETRY_WITHIN_OCCURRENCE;

        public static final String MAX_ATTEMPTS_PER_OCCURRENCE = TaskRequest.MAX_ATTEMPTS_PER_OCCURRENCE;

        public static final String RETRY_COOLDOWN_MINUTES = TaskRequest.RETRY_COOLDOWN_MINUTES;

        public static final String TASK_PAYLOAD = TaskRequest.TASK_PAYLOAD;

        public static final String EXECUTION_REF = TaskRequest.EXECUTION_REF;

        private TaskUpdateRequest() {
        }
    }

    public static final class TaskListParams {

        public static final String PARAMS = "Optional filters for listing maintenance window tasks";

        public static final String RESOURCE_CRN = "Filter by resource CRN";

        public static final String ENVIRONMENT_CRN = "Filter by environment CRN";

        public static final String TASK_TYPE = "Filter by task type; requires resourceCrn when set";

        public static final String WORK_ITEM_ID = "Filter by work item id; requires resourceCrn and taskType when set";

        public static final String TASK_KIND = "Filter by task kind (EVERY_WINDOW or ONE_SHOT)";

        public static final String STATUS = "Filter by task status";

        private TaskListParams() {
        }
    }

    public static final class TaskResponse {

        public static final String RESPONSE = "Registered maintenance window task";

        public static final String ID = "Task id";

        public static final String ACCOUNT_ID = "Account id";

        public static final String RESOURCE_CRN = TaskRequest.RESOURCE_CRN;

        public static final String ENVIRONMENT_CRN = TaskRequest.ENVIRONMENT_CRN;

        public static final String TASK_TYPE = TaskRequest.TASK_TYPE;

        public static final String WORK_ITEM_ID = TaskRequest.WORK_ITEM_ID;

        public static final String TASK_KIND = TaskRequest.TASK_KIND;

        public static final String STATUS = "Task status";

        public static final String RUN_STATUS = "Derived execution status of the task for its current/next maintenance "
                + "occurrence (NOT_STARTED, IN_PROGRESS, SKIPPED, COMPLETED, FAILED, CANCELLED); computed on read, not stored";

        public static final String SUBMITTER_SERVICE = TaskRequest.SUBMITTER_SERVICE;

        public static final String TASK_PAYLOAD = TaskRequest.TASK_PAYLOAD;

        public static final String EXECUTION_REF = TaskRequest.EXECUTION_REF;

        public static final String PRIORITY = TaskRequest.PRIORITY;

        public static final String DEPENDS_ON = TaskRequest.DEPENDS_ON;

        public static final String RETRY_WITHIN_OCCURRENCE = TaskRequest.RETRY_WITHIN_OCCURRENCE;

        public static final String MAX_ATTEMPTS_PER_OCCURRENCE = TaskRequest.MAX_ATTEMPTS_PER_OCCURRENCE;

        public static final String RETRY_COOLDOWN_MINUTES = TaskRequest.RETRY_COOLDOWN_MINUTES;

        public static final String CREATED_AT = EPOCH_MS;

        public static final String UPDATED_AT = EPOCH_MS;

        public static final String CREATED_BY = "Creator identity";

        public static final String UPDATED_BY = "Last updater identity";

        public static final String DISABLED_AT = "When the task was disabled (" + EPOCH_MS + ")";

        public static final String COMPLETED_AT = "When the task completed (" + EPOCH_MS + ")";

        public static final String VERSION = "Optimistic lock version";

        private TaskResponse() {
        }
    }

    public static final class TaskListResponse {

        public static final String RESPONSE = "List of maintenance window tasks";

        public static final String TASKS = "Matching tasks for the authenticated account";

        public static final String HAS_NEXT = "True when more tasks exist beyond this page (the result was cut off at size)";

        private TaskListResponse() {
        }
    }

    public static final class PagedResponse {

        public static final String ITEMS = "Items on the current page";

        public static final String PAGE = "Zero-based index of the returned page";

        public static final String SIZE = "Requested page size";

        public static final String TOTAL_ELEMENTS = "Total number of matching items across all pages";

        public static final String TOTAL_PAGES = "Total number of pages available for the requested page size";

        private PagedResponse() {
        }
    }

    public static final class TaskV1Response {

        public static final String RESPONSE = "Operator-facing maintenance window task";

        public static final String ID = TaskResponse.ID;

        public static final String RESOURCE_CRN = TaskResponse.RESOURCE_CRN;

        public static final String ENVIRONMENT_CRN = TaskResponse.ENVIRONMENT_CRN;

        public static final String TASK_TYPE = TaskResponse.TASK_TYPE;

        public static final String WORK_ITEM_ID = TaskResponse.WORK_ITEM_ID;

        public static final String TASK_KIND = TaskResponse.TASK_KIND;

        public static final String STATUS = TaskResponse.STATUS;

        public static final String RUN_STATUS = TaskResponse.RUN_STATUS;

        public static final String PRIORITY = TaskResponse.PRIORITY;

        public static final String DEPENDS_ON = TaskResponse.DEPENDS_ON;

        public static final String RETRY_WITHIN_OCCURRENCE = TaskResponse.RETRY_WITHIN_OCCURRENCE;

        public static final String MAX_ATTEMPTS_PER_OCCURRENCE = TaskResponse.MAX_ATTEMPTS_PER_OCCURRENCE;

        public static final String RETRY_COOLDOWN_MINUTES = TaskResponse.RETRY_COOLDOWN_MINUTES;

        public static final String CREATED_AT = TaskResponse.CREATED_AT;

        public static final String UPDATED_AT = TaskResponse.UPDATED_AT;

        public static final String CREATED_BY = TaskResponse.CREATED_BY;

        public static final String UPDATED_BY = TaskResponse.UPDATED_BY;

        public static final String DISABLED_AT = TaskResponse.DISABLED_AT;

        public static final String COMPLETED_AT = TaskResponse.COMPLETED_AT;

        private TaskV1Response() {
        }
    }

    public static final class RunOutcomeRequest {

        public static final String REQUEST = "Async submitter callback reporting terminal run outcome after HTTP 202 dispatch";

        public static final String STATUS = "Terminal run status: COMPLETED or FAILED";

        public static final String ERROR_DETAIL = "Failure detail when status is FAILED (max 1024 characters)";

        public static final String ATTEMPT = "Attempt from the dispatch request this outcome belongs to. When set and the run has "
                + "moved on to another attempt, the report is rejected with 409 Conflict. When omitted, the outcome is applied to the "
                + "run's current attempt";

        private RunOutcomeRequest() {
        }
    }

    public static final class RunResponse {

        public static final String RESPONSE = "Maintenance window run execution row for one schedule occurrence";

        public static final String ID = "Run id";

        public static final String TASK_ID = "Owning maintenance window task id";

        public static final String STATUS = "Run status";

        public static final String ERROR_DETAIL = "Failure detail when status is FAILED";

        public static final String WINDOW_START = "Occurrence window start (" + EPOCH_MS + ")";

        public static final String WINDOW_END = "Occurrence window end (" + EPOCH_MS + ")";

        public static final String WINDOW_EXECUTION_END = "When execution finished (" + EPOCH_MS + ")";

        public static final String WINDOW_EXECUTION_START = "When execution started (" + EPOCH_MS + ")";

        public static final String RESOURCE_CRN = "Target resource CRN (Data Hub, Data Lake, or FreeIPA)";

        public static final String CREATED_AT = EPOCH_MS;

        public static final String ATTEMPT_COUNT = "Number of execution attempts that have started for this occurrence";

        public static final String VERSION = "Optimistic-locking version of the run row; use for If-Match / conflict detection";

        private RunResponse() {
        }
    }

    public static final class RunV1Response {

        public static final String RESPONSE = "Operator-facing maintenance window run history row for one schedule occurrence";

        public static final String ID = RunResponse.ID;

        public static final String TASK_ID = RunResponse.TASK_ID;

        public static final String RESOURCE_CRN = RunResponse.RESOURCE_CRN;

        public static final String STATUS = RunResponse.STATUS;

        public static final String ERROR_DETAIL = RunResponse.ERROR_DETAIL;

        public static final String WINDOW_START = RunResponse.WINDOW_START;

        public static final String WINDOW_END = RunResponse.WINDOW_END;

        public static final String WINDOW_EXECUTION_START = RunResponse.WINDOW_EXECUTION_START;

        public static final String WINDOW_EXECUTION_END = RunResponse.WINDOW_EXECUTION_END;

        public static final String CREATED_AT = RunResponse.CREATED_AT;

        public static final String ATTEMPT_COUNT = RunResponse.ATTEMPT_COUNT;

        private RunV1Response() {
        }
    }

    public static final class RunListParams {

        public static final String PARAMS = "Filters for listing maintenance window run history";

        public static final String TASK_ID = "Filter by owning maintenance window task id";

        public static final String SCHEDULE_ID = "Filter by the maintenance window schedule id the run belongs to";

        public static final String RESOURCE_CRN = "Filter by target resource CRN (Data Hub, Data Lake, or FreeIPA)";

        public static final String STATUS = "Filter by run status";

        public static final String WINDOW_START_FROM = "Only runs whose window start is at or after this timestamp (" + EPOCH_MS + ")";

        public static final String WINDOW_START_TO = "Only runs whose window start is at or before this timestamp (" + EPOCH_MS + ")";

        private RunListParams() {
        }
    }

    public static final class RunOccurrenceListParams {

        public static final String PARAMS = "Filters for listing maintenance window run history by occurrence";

        public static final String SCHEDULE_ID = "Filter by the maintenance window schedule id the occurrence belongs to";

        public static final String ENVIRONMENT_CRN = "Filter by environment CRN: only runs of tasks registered for resources in this "
                + "environment are counted";

        public static final String WINDOW_START_FROM = "Only occurrences whose window start is at or after this timestamp (" + EPOCH_MS + ")";

        public static final String WINDOW_START_TO = "Only occurrences whose window start is at or before this timestamp (" + EPOCH_MS + ")";

        private RunOccurrenceListParams() {
        }
    }

    public static final class RunOccurrenceV1Response {

        public static final String RESPONSE = "One executed maintenance window occurrence, aggregated over its task runs";

        public static final String SCHEDULE_ID = "Maintenance window schedule id of the occurrence";

        public static final String WINDOW_START = "Scheduled start of the occurrence (" + EPOCH_MS + ")";

        public static final String WINDOW_END = "Scheduled end of the occurrence (" + EPOCH_MS + "); the latest end across its runs";

        public static final String WINDOW_EXECUTION_START = "Earliest execution start across the occurrence's runs that were not "
                + "skipped (" + EPOCH_MS + "); absent when none of them started";

        public static final String WINDOW_EXECUTION_END = "Latest execution end across the occurrence's runs that were not "
                + "skipped (" + EPOCH_MS + "); absent when none of them finished";

        public static final String DURATION_MS = "Execution duration in milliseconds, from the earliest execution start to the latest "
                + "execution end (skipped runs excluded); absent while a run is still RUNNING or when every run was skipped";

        public static final String TASK_COUNT = "Number of task runs in the occurrence (one per task; retries reuse the same run)";

        public static final String COMPLETED_COUNT = "Number of the occurrence's runs that COMPLETED";

        public static final String FAILED_COUNT = "Number of the occurrence's runs that FAILED";

        public static final String SKIPPED_COUNT = "Number of the occurrence's runs that were SKIPPED";

        public static final String RUNNING_COUNT = "Number of the occurrence's runs that are still RUNNING";

        public static final String CANCELLED_COUNT = "Number of the occurrence's runs that were CANCELLED (interrupted before their "
                + "outcome was known)";

        public static final String OVERALL_STATUS = "Derived occurrence status: RUNNING if any run is running, else FAILED if any failed, "
                + "else CANCELLED if any was cancelled, else COMPLETED if any completed, else SKIPPED";

        private RunOccurrenceV1Response() {
        }
    }

    public static final class RunStatusTotalsV1Response {

        public static final String RESPONSE = "Task run counts by status across every occurrence matching the filter (all pages)";

        public static final String TASK_RUN_COUNT = "Total number of task runs across the matching occurrences";

        public static final String COMPLETED_COUNT = "Number of matching task runs that COMPLETED";

        public static final String FAILED_COUNT = "Number of matching task runs that FAILED";

        public static final String SKIPPED_COUNT = "Number of matching task runs that were SKIPPED";

        public static final String RUNNING_COUNT = "Number of matching task runs that are still RUNNING";

        public static final String CANCELLED_COUNT = "Number of matching task runs that were CANCELLED";

        private RunStatusTotalsV1Response() {
        }
    }

    public static final class RunOccurrenceV1ListResponse {

        public static final String RESPONSE = "Paged list of maintenance window occurrences; paging counts occurrences, not task runs";

        public static final String TOTALS = "Task run counts by status across every matching occurrence, not just this page";

        private RunOccurrenceV1ListResponse() {
        }
    }

    public static final class TaskV1ListResponse {

        public static final String RESPONSE = "Paged list of maintenance window tasks";

        private TaskV1ListResponse() {
        }
    }

    public static final class RunV1ListResponse {

        public static final String RESPONSE = "Paged list of maintenance window run history rows";

        private RunV1ListResponse() {
        }
    }

    public static final class TaskDependency {

        public static final String REQUEST = "Reference to another registered task by its natural key";

        public static final String RESPONSE = "Registered task referenced as a dependency";

        public static final String RESOURCE_CRN = "Dependency task resource CRN";

        public static final String TASK_TYPE = "Dependency task type";

        public static final String WORK_ITEM_ID = "Dependency work item id";

        private TaskDependency() {
        }
    }
}
