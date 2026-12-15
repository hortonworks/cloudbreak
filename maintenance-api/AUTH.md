# Maintenance Window API authorization

Public schedule APIs and the public operator **read** APIs for tasks (`/v1/maintenance/tasks`) and run history (`/v1/maintenance/runs`) enforce authorization. Internal task **registration/dispatch** APIs under `/internal/maintenance-tasks` remain **`@InternalOnly`** (service identity / internal actor CRN only; end users receive 403).
REST paths, curl examples, and stable `operationId` values for the public schedule API are in [REST.md](REST.md). Environment create/edit/describe embed the same schedule for `ENVIRONMENT` scope (see Environment OpenAPI / `EnvironmentModelDescription`). Interactive callers use `/v1/maintenance/schedules`; internal APIs are `@InternalOnly` at runtime — schedule lookup under `/internal/maintenance-schedules` and task registration under `/internal/maintenance-tasks` (see below).

## Feature entitlement

All public schedule operations (list, get, create, PATCH, delete, skip-next, cancel-skip, and when present preview/effective) and the public operator read APIs (list tasks, list run history) require the account entitlement **`CDP_MAINTENANCE_WINDOW`**. When the entitlement is missing, the API returns **403 Forbidden** with a message naming the entitlement. IAM checks below apply only after the entitlement passes.

## Schedule and skip (`/v1/maintenance/schedules`)

IAM uses existing CDP resource rights; there are no dedicated maintenance-window UMS rights. Mapping:

| Operation | TENANT scope | ENVIRONMENT scope | DATAHUB / DATALAKE / FREEIPA scope |
|-----------|--------------|-------------------|-----------------------------------|
| Read (list/get/effective/preview) | Power user **or** environment creator (account) | `describeEnvironment` on `scopeId` | See resource row below |
| Write (create/update/delete/skip) | Power user (tenant admin) | `editEnvironment` on `scopeId` | See resource row below |

**Preview** (`POST …/preview`): when the body omits `scopeType`/`scopeId`, TENANT read on the account applies; when scope
fields are set, the same read rule applies at that scope (persisted skip-next uses the scoped schedule).

**Effective** (`GET …/effective?resourceCrn=…`): read access on the **resource** CRN (derived scope type) is always
required first. After the effective schedule is resolved, any further check depends on the **winning source**:

- **ENVIRONMENT-sourced** result: **describeEnvironment** on the parent environment CRN is additionally required.
- **TENANT-sourced** result: **no** additional right — resource read alone is sufficient. A caller with read only on a
  Data Hub still sees the inherited tenant-scoped schedule and is **not** required to hold tenant read.
- **Resource-sourced** result (the resource's own scope wins): already covered by the resource read above; no extra check.

If the resource is unknown to the owning service, environment inheritance is skipped and only resource and tenant
schedules are considered. An optional `environmentCrn` query parameter is rejected when it does not match the resolved
parent environment, or when a parent environment cannot be resolved.

### Resource scope UMS rights (`scopeId` = resource CRN unless noted)

| Scope type | UMS resource CRN used | Read (any one for FREEIPA) | Write (any one for FREEIPA) |
|------------|----------------------|----------------------------|----------------------------|
| DATAHUB | `scopeId` (Data Hub cluster CRN) | `describeDatahub` | `upgradeDatahub` (`UPGRADE_DATAHUB` / `datahub/upgradeDatahub`) |
| DATALAKE | `scopeId` (Data Lake CRN) | `describeDatalake` | `modifyDatalake` |
| FREEIPA | Parent **environment** CRN resolved from FreeIPA `scopeId` via FreeIPA internal lookup | `repairFreeIPA`, `adminFreeIPA`, or `describeEnvironment` | `adminFreeIPA` or `editEnvironment` |

FREEIPA-scoped schedules store a **FreeIPA resource CRN** in `scopeId`. UMS rights for FreeIPA operations are defined against the **environment** CRN (same as `FreeIpaV1Controller`). The maintenance service resolves the parent environment with `GET /v1/internal/freeipa/environment_crn?resourceCrn=…` (`@InternalOnly`), using **internal actor** identity for that outbound call while UMS checks still use the end user's CRN. If lookup fails, access is denied (**403**).

`scopeId` validation (`MaintenanceWindowScheduleScopeValidator`): TENANT requires `scopeId == accountId`; all other scopes require a CRN belonging to the caller's account. Violations are **400**, not 403 — a non-CRN `scopeId` would otherwise trip the UMS client's CRN assertion and surface as a 500.

Unscoped **list** returns only schedules the caller may read. Resource scopes are resolved with one batched UMS `hasRights` call per distinct right rather than one call per schedule.

## Public task & run read APIs (`/v1/maintenance/tasks`, `/v1/maintenance/runs`)

Operator-facing, paginated **read-only** list endpoints for the UI. Entitlement-gated (`CDP_MAINTENANCE_WINDOW`) like the schedule APIs, then authorized with the **same READ rules** as schedules:

| Request | Authorization |
|---------|---------------|
| List with `resourceCrn` filter | READ on that resource's derived scope (DATAHUB `describeDatahub`, DATALAKE `describeDatalake`, FREEIPA `repairFreeIPA`/`adminFreeIPA`/`describeEnvironment` on the parent env) — same as the resource-scope row above |
| List without `resourceCrn` (account-wide; run history may still be narrowed by `taskId`/`scheduleId`) | Restricted to the resources the caller may READ: the page (and its count) include only rows whose `resourceCrn` passes the per-resource READ check above. Tenant READ is **not** reused to grant an account-wide read. |

For the **scoped** request (`resourceCrn` present) the CRN is validated (CRN belonging to the caller's account; **400** otherwise, via `MaintenanceWindowScheduleScopeValidator`) and authorized on its resource scope before paging, so the page is returned exactly. On the task endpoint, `taskType` requires `resourceCrn` and `workItemId` requires both (`MaintenanceWindowTaskListParams` `@AssertTrue`, **400** otherwise), so a task list narrowed by `taskType`/`workItemId` is always scoped.

For the **unscoped** request (no `resourceCrn` — for run history optionally narrowed by `taskId`/`scheduleId`) the service resolves the account's distinct task/run resource CRNs, keeps only those the caller may READ (one batched UMS `hasRights` call per distinct right, as for the unscoped schedule list), and constrains the paged query **and** its count to that set with a `resourceCrn IN (…)` predicate. Filtering is in SQL, so page counts stay exact and no unreadable resource's tasks/runs are returned — a caller denied `list(resourceCrn=B)` cannot see `B`'s rows by dropping `resourceCrn` or (for runs) narrowing only by `taskId`/`scheduleId`. A caller who can read no resources gets an empty page (not 403). These endpoints are **read-only**; task registration/dispatch stays on the internal API below.

### Occurrence run history (`GET /v1/maintenance/runs/occurrences`)

Aggregates the run history to one row per executed occurrence (schedule, window start) with per-status counts, plus status totals across all matching occurrences. Entitlement-gated like the endpoints above. The aggregate is computed **only over runs of resources the caller may READ** (the same per-resource filter as the unscoped list), so the counts never reveal activity on an unreadable resource; a caller who can read nothing gets an empty page with zero totals.

| Request | Authorization |
|---------|---------------|
| Without `environmentCrn` (optionally narrowed by `scheduleId` / window start range) | Candidates are the account's distinct run resource CRNs, filtered to the readable ones |
| With `environmentCrn` | The CRN is validated (environment CRN in the caller's account; **400** otherwise) and READ (`describeEnvironment`) on that environment is required (**403** otherwise). Candidates are then narrowed to that environment's run resource CRNs **before** the per-resource READ filter, so the UMS check stays bounded by the environment. Environment READ does not imply READ on its Data Hubs / Data Lake: they are still filtered individually. |

## Internal schedule APIs (`/internal/maintenance-schedules`)

Service-to-service schedule lookups and compensation: **`@InternalOnly`** with `@AccountId`. Not callable by interactive users.

| Operation | Purpose |
|-----------|---------|
| `get` | Describe-time schedule lookup under an internal actor (no public UMS check) |
| `hasEffectiveSchedule` (`GET .../effective/exists`) | One-call existence check resolving resource → environment → tenant precedence; returns `{configured}` only (no schedule body), always HTTP 200. Resource scope is derived from `resourceCrn`; account scope via `accountId` |
| `restore` (`PUT .../restore`) | Full-state restore by id to compensate a failed cross-service edit; reactivates the existing row (preserving its id and attached skips) and overwrites every field, including nulls |

## Internal schedule lookup (`/internal/maintenance-schedules`)

**GET** `/internal/maintenance-schedules/scope/{scopeType}/scopeId/{scopeId}` with query **`accountId`** (`getMaintenanceWindowScheduleInternal`): **`@InternalOnly`**. The caller must use a service/internal actor; interactive users receive **403**. Scope is supplied explicitly (`accountId` plus path scope); this path does **not** run the public UMS schedule matrix in `MaintenanceWindowScheduleAuthorizationService`. Used for service-to-service reads (for example when the Environment service serves **describe environment**, it loads optional `maintenanceWindowSchedule` onto `DetailedEnvironmentV1Response` through this internal path rather than the public schedule GET).

## Internal task APIs (`/internal/maintenance-tasks`)

Register, list, update, delete tasks and report run outcomes: **`@InternalOnly`** with `@AccountId` (or `@RequestObject` with `@ResourceCrn` on peer services). Not callable by interactive users. Task APIs are not gated by `CDP_MAINTENANCE_WINDOW` (platform automation continues to register work when the entitlement is off). The public read APIs above are the only user-facing view of tasks/runs.

Implementation: public UMS checks — `MaintenanceWindowScheduleEntitlementService`, `MaintenanceWindowScheduleAuthorizationService`, `MaintenanceWindowScheduleController`, `MaintenanceWindowTaskController`, `MaintenanceWindowRunController` (all `@CustomPermissionCheck`); internal schedule GET — `MaintenanceWindowScheduleInternalController` (`@InternalOnly`).
