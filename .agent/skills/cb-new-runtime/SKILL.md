---
name: cb-new-runtime
description: Introduce a new Cloudera Runtime (CR) version in Cloudbreak and later make it the default — Data Lake + Data Hub blueprints, cluster templates, the shared service-common-config.yml runtime-version policy, upgrade matrix, and the tests that must be bumped. Use when Release Engineering asks to add a new CR (e.g. 7.3.6) or to promote it to default.
---

# Introduce a new Cloudera Runtime version in Cloudbreak

Cloudbreak uses a **base + overlay** model for runtime templates. One runtime — **7.3.3**
(`cb.runtimes.base` in `service-common-config.yml`) — is frozen as full files on disk. Every runtime **newer
than the base ships as a sparse overlay**: the full blueprint / cluster-template / duty set is
reconstructed at startup from the base + any deltas + automatic version-string injection. Nothing is
copied per CR and nothing is generated to disk.

So adding a CR is usually **two config lines in one file, not a directory copy**: append the version to
`cb.runtimes.supported` and bump `cb.runtimes.latest` in the single shared
`service-common/src/main/resources/service-common-config.yml`, which both core and datalake read. In the common
case where the new CR is identical to the base except for the version strings, you author **zero**
template files.

**Runtimes are buffered ahead of their images.** `cb.runtimes.supported` already lists the next few patch
versions and `cb.runtimes.latest` is the top of that buffer. The daily `runtime-buffer-check` workflow
(`.github/workflows/runtime-buffer-check.yaml`, scripts in `.github/scripts/runtime-buffer-check/`) keeps
`latest` at least 3 patch versions ahead of the newest runtime in the **test** image catalog; when the buffer runs
low, or the catalog has a runtime of a newer minor line, it opens a `CB-00000` PR (branch `chore/runtime-buffer`)
that adds the next 5 versions and announces it on Slack. So when RE raises a new-CR ticket, the version is
normally **already supported** and Phase 1 shrinks to:

- check whether the new CR needs its own template delta (section 1.2 onwards); if it does, the delta **must be
  merged before RE publishes the CR's prod images** — stage/prod offer a runtime as soon as the prod image
  catalog has it, and nothing on the CB side stops the inherited templates going live;
- whoever picks up the auto-PR replaces `CB-00000` with a real ticket and does the same check for the runtimes it
  adds.

Only if the version is not in `supported` yet (the buffer ran out, or the workflow did not run) do section 1.1 by
hand.

- **Phase 1 — Introduce the runtime** (land as soon as RE raises the Jira). Section 1.
- **Phase 2 — Make it the default** (only after a prewarmed prod image exists and the CR is stable,
  else e2e goes red). Section 2.

Out of scope: image-burning / catalog promotion (not a CB-repo concern); the CDP CLI/API runtime
enum (external `thunderhead` repo); versions **≤ 7.3.3**, which stay frozen full dirs — never touch
or convert them. Promoting a *newer* version to be the frozen base is a rare, separate operation, not
this skill.

> Underlying mechanics: the base+overlay engine (resolver, five flavors, version injection) is
> documented in `service-common/.../common/runtime/overlay/README.md`; the RFC 6902 patch rules and
> the `name=value` selector in `common/.../common/json/patch/README.md`. Each module's adapter has its
> own README next to the loader (`core/.../init/{blueprint,clustertemplate}/overlay/`,
> `datalake/.../configuration/overlay/`).

## Placeholders

`<NEW_CR>` = the version being added (must be **> 7.3.3**). `<BASE>` = `7.3.3`. Confirm the base and
current top before editing (do not hard-code — they move):

```bash
grep -n -A8 'runtimes:' service-common/src/main/resources/service-common-config.yml   # the one canonical cb.runtimes policy (base + supported)
```

---

## Phase 1 — Introduce the new runtime

### 1.1 Register `<NEW_CR>` as an overlay version (always required)

The whole overlay model sits behind a kill-switch, `cb.runtimes.overlay.enabled`, which is **already on**
(`true` in `service-common/src/main/resources/service-common-config.yml`) — nothing to flip. If it is off, the
loaders never run and `<NEW_CR>` will not materialize regardless of the list below. (The switch exists so
the model can be disabled in production without a code rollback; turn it off only when reverting.)

**There is one canonical list, in one file, read by both core and datalake**:
`service-common/src/main/resources/service-common-config.yml` under `cb.runtimes:`.

- **Append `<NEW_CR>` to `supported`.** This one list drives the **duty** overlays
  (`CDPConfigService`), the **blueprint** and **cluster-template** overlays via
  `RuntimeVersions.patched()` (= supported versions above the base), and the datalake versions offered
  in the UI, which fall back to `supported` when `cb.runtimes.advertised` is left blank.
- **Set `latest` to the highest version in `supported`** (`<NEW_CR>`, or the top of the buffer if you add
  more versions after it). Mandatory, and deliberately **not** derived from `supported` — see the
  UI-invisibility gotcha. Same for `default`, which stays put: promoting it is Phase 2.
- **`advertised` is a pin, not a list to maintain** — leave it blank. Set it only
  for a staged rollout (materialize `<NEW_CR>` but keep the UI on the previous version).
- **`base` is already set in the canonical config** (7.3.3) — leave it alone; promoting the base is a
  rare, separate operation (see below).

`RuntimeVersions` (`service-common/.../common/runtime/RuntimeVersions.java`) owns those derivations,
and `ServiceCommonConfig` (`service-common/.../conf/ServiceCommonConfig.java`) loads the file — both from the classpath and,
overridably, from `${cb.etc.config.dir}/service-common-config.yml`, which is how an operator or a k8s ConfigMap
narrows the policy per environment without a code change.

The frozen base version is `cb.runtimes.base` (7.3.3, in `service-common-config.yml`; all overlay loaders
read it). Only re-point it at a version whose **full** on-disk
template dirs already ship (`defaults/blueprints/<base>/`, `defaults/clustertemplates/<base>/`,
`duties/<base>/`) — a base with no on-disk dir fails every cache at startup. Promoting the base is a rare,
deliberate step, separate from adding `<NEW_CR>`.

If `<NEW_CR>` is identical to the base modulo version strings (the common case), **you are done with
templates** — skip 1.2. The three loaders reconstruct the full set from the base + version injection.

### 1.2 Author overlay deltas (only if `<NEW_CR>` genuinely differs from base)

Drop delta files under `runtime-overlays/<NEW_CR>/<subtree>/` in the owning module's
`src/main/resources`:

| subtree           | module      | path within subtree                | example                                   |
|-------------------|-------------|------------------------------------|-------------------------------------------|
| `blueprints`      | **core**    | flat `<stem>`                      | `blueprints/cdp-data-engineering-spark3.*`|
| `clustertemplates`| **core**    | `<provider>/<template>` (aws/azure/gcp/yarn) | `clustertemplates/aws/dataengineering-spark3.*` |
| `duties`          | **datalake**| `<platform>/<shape>`               | `duties/aws/medium_duty_ha.*`             |

There are **five** delta kinds (see the README for the resolver rules):

- **Patch** `<path>.patch.json` — an RFC 6902 array modifying a base file. **Every `replace`/`remove`
  must be immediately preceded by a `test` op on the same path** (enforced — base drift fails loud).
  Address array elements by `name=<value>`, not index:
  ```json
  [
    { "op": "test",    "path": "/instanceGroups/name=core/template/instanceType", "value": "m5.2xlarge" },
    { "op": "replace", "path": "/instanceGroups/name=core/template/instanceType", "value": "m5.8xlarge" }
  ]
  ```
- **Tombstone** `<path>.tombstone` — an empty file; drops that base file for this version.
- **Addition** — a whole new template the base never had: drop the plain `<path>.json` (cluster
  template / duty) or `<path>.bp` (blueprint). In its version-carrying fields write the placeholder
  `__RUNTIME_VERSION__` instead of a concrete version, e.g. `"__RUNTIME_VERSION__ - Brand New: Foo"`;
  the loader swaps it for the actual runtime version. **For a new blueprint also add a `<stem>.name`
  sidecar** containing the display name with the same placeholder, e.g.
  `__RUNTIME_VERSION__ - Brand New: Foo`.
- **Replacement** `<path>.replace.json` (cluster template / duty) or `<path>.replace.bp` (blueprint) —
  supersedes a base file **whole**, for a template the version restructures so thoroughly that a patch
  would be an unreviewable wall of guarded `test`+`replace` pairs. Weigh both: is the patch still readable
  against intent, and how many files would the replacement multiply into — a per-provider shape (duty,
  cluster template) turns one replacement into one wholesale base copy *per provider*, a blueprint into
  one. Version-carrying fields use `__RUNTIME_VERSION__`, exactly as in an addition. **A patch is still the default**: a replacement loses base-drift detection (no `test`
  ops) and stops inheriting later base changes for that file, so reach for it only when the patch is no
  longer a delta. It must have a base counterpart (otherwise it is an addition — the resolver fails
  loud), and needs no `<stem>.name` sidecar for a blueprint (the base block already names the stem).
- **Nothing** — zero-patch; handled entirely by 1.1.

**Never hand-author a concrete version** in `name`, `description`, `cdhVersion` or `blueprintName`:
for base files the engine swaps the base-version prefix; for additions write the `__RUNTIME_VERSION__`
placeholder and the engine substitutes the target version. A file must never carry a hard-coded
`7.3.x` in these fields. A patch anchored at `<NEW_CR>` forward-propagates into every higher version
(highest anchor ≤ V wins); a one-off fix for a single later version is a counter-patch anchored there.

### 1.3 Upgrade matrix (independent of the overlay model)

1. Add the `<NEW_CR>` entry to `core/src/main/resources/definitions/upgrade-matrix-definition.json`.
   The allowed *source* versions are a **product decision — ask RE / the upgrade owners**, don't guess.
2. Bump the expected size in `RuntimeUpgradeMatrixDefinitionProviderTest` (currently
   `assertEquals(10, ...)`) — `core/src/test/java/com/sequenceiq/cloudbreak/service/upgrade/matrix/RuntimeUpgradeMatrixDefinitionProviderTest.java`.

---

## Phase 2 — Make the new CR the default (later, separate PR)

**Precondition:** a prewarmed image with `<NEW_CR>` exists in the **prod** image catalog and the CR
is stable. Earlier makes e2e extremely flaky.

1. Set `cb.runtimes.default: "<NEW_CR>"` in `service-common/src/main/resources/service-common-config.yml`.
2. In `integration-test/src/main/resources/application.yml` set the **target/default** ones to `<NEW_CR>`:
   - `integrationtest.runtimeVersion`
   - `integrationtest.upgrade.targetRuntimeVersion`
   - `integrationtest.upgrade.distroXUpgradeTargetVersion`
   (`integrationtest.upgrade.currentRuntimeVersion` / source-side values stay on the older CR.)

The image-burn-trigger removal that pairs with promotion is not a CB-repo change — ignore it here.

---

## Verify

```bash
# Overlay engine + adapters (unit)
./gradlew :common:test --tests '*JsonPatch*'
./gradlew :service-common:test --tests '*RuntimeOverlay*' --tests '*RuntimeVersionsTest'
./gradlew :core:test   --tests '*RuntimeBlueprintOverlayLoaderTest' --tests '*RuntimeClusterTemplateOverlayLoaderTest' \
                       --tests '*RuntimeUpgradeMatrixDefinitionProviderTest'
./gradlew :datalake:test --tests '*RuntimeDutyOverlayLoaderTest' --tests '*CDPConfigServiceTest'
```

Then load **cb-testing** (coverage gates + authorization-compliance) and **cb-jira** to link the ticket.

## Gotchas

- **UI-invisibility (the big one):** a patched runtime materializes, caches and persists correctly but
  the DataHub blueprint **list API returns 0** for it unless `cb.runtimes.latest` is bumped to the newest
  advertised version — `SupportedRuntimes.isSupported` filters out anything newer than `latest`. Bumping
  it is **not optional**, and it is not derived from `supported` on purpose: blank means "use the default
  image catalog", which `stage` and `prod` rely on. If the runtime materializes but the UI shows nothing,
  check `latest` first — including a `CB_RUNTIMES_LATEST` pin in the k8s config.
- **A pin overrides the whole environment, not just the jar.** `latest` and the datalake lists arrive as
  `CB_RUNTIMES_*` in deployed environments (gov narrows `supported`
  deliberately). An env that pins those will not see a new version until that config is updated too —
  the jar edit alone is not enough there.
- **Kill-switch:** `cb.runtimes.overlay.enabled` is `true` in `service-common-config.yml`, but the code
  falls back to `false` when the key is missing, and a `CB_RUNTIMES_OVERLAY_ENABLED=false` pin turns it off.
  With the switch off a listed version materializes nothing — no error, just an empty overlay.
- **Base drift fails loud:** editing a base 7.3.3 file that an overlay patches makes that patch's
  guarding `test` op throw at startup. That's the safety net working — re-anchor the patch.
- **Don't author version strings** in overlay files — injection owns `name` / `description` /
  `cdhVersion` / `blueprintName`. A typo'd `blueprintName` in a hand-copied file silently yields zero
  templates.
- **Count assertions fail by design** until bumped (upgrade-matrix size). Let
  the failing test tell you the number.
- **Versions ≤ 7.3.3 are frozen full dirs** — leave them; the overlay model is forward-only.
