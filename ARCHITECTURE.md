# AEM Toolkit Architecture

## 1. Purpose and status

AEM Toolkit is an AEM Author-side package that provides four operational tools:

1. **Error Scout** — accepts an uploaded log, groups and prioritizes errors, and adds rule-based recommendations. Optional OpenAI enrichment can process a small, redacted selection when both server configuration and the user opt in.
2. **Error Scout AI** — a separate admin-only page that generates AI recommendations for every detected unique error through an asynchronous job. If any recommendation batch or the AI summary fails, the job fails and does not return partial or rule-based recommendations.
3. **Unused Asset Manager** — scans DAM assets for references from content, supports reversible archive/restore operations, and can schedule bounded archive runs.
4. **Asset Reports** — builds and exports custom asset reports and can rerun or schedule supported, saved native AEM Assets reports.

The project is implemented as a Maven multi-module AEM package targeting Java 11 and the AEM SDK API. The current Error Scout input is a **manual file upload**. Cloud Manager log discovery/download is not implemented. A future Cloud Manager connector is described in [Future evolution](#12-future-evolution).

This document describes the code currently in the repository. It is not a claim that every supported AEM release, Cloud Manager program, native report type, or production topology has been live-tested.

## 2. System context

```mermaid
flowchart LR
    User[Administrator or AEM user]
    UI[AEM Author UI<br/>Granite pages and Toolkit clientlibs]
    Sling[Sling resource resolution<br/>and Toolkit servlets]
    Core[Toolkit OSGi services]
    Repo[(AEM JCR repository)]
    QB[QueryBuilder and<br/>ReferenceSearch]
    Jobs[Sling Scheduler and<br/>Sling JobManager]
    AIJobs[Error Scout AI job worker]
    AEMReport[AEM native DAM report job]
    OpenAI[OpenAI Chat Completions<br/>optional]

    User --> UI
    UI -->|same-origin JSON / multipart / CSV| Sling
    Sling --> Core
    Core --> Repo
    Core --> QB
    Core --> Jobs
    Jobs --> Core
    Jobs --> AIJobs
    AIJobs --> Core
    Core -->|saved report job| AEMReport
    Core -. opt-in, redacted excerpts .-> OpenAI
```

**Trust boundaries**

- Interactive requests run inside the authenticated AEM session. The servlet receives the requester's `ResourceResolver`; permissions therefore depend on the caller for interactive DAM and custom-report operations.
- Background schedules use the `toolkit-service` service resolver. This identity has different repository permissions from the requesting user.
- OpenAI is an external processor. No log content is sent unless AI is configured as available and the requester explicitly enables AI for that analysis. Redaction is best-effort, not a guarantee of anonymization.
- Toolkit does not currently call Cloud Manager or retrieve logs from a Cloud Service environment.

## 3. Components and deployment topology

```mermaid
flowchart TB
    subgraph Maven["Maven reactor"]
      Core["core<br/>OSGi bundle"]
      Structure["ui.apps.structure<br/>repository roots"]
      Apps["ui.apps<br/>pages, components, clientlibs"]
      Config["ui.config<br/>OSGi config, Repoinit, service mapping"]
      All["all<br/>deployable container package"]
      Core --> All
      Structure --> Apps
      Structure --> Config
      Apps --> All
      Config --> All
    end
    All -->|Cloud Manager or local package install| Author["AEM Author"]
    Author --> Bundle["/apps/aemtoolkit/install<br/>Toolkit OSGi bundle"]
    Author --> AppsContent["/apps/aemtoolkit<br/>UI and resource types"]
    Author --> ConfigContent["/apps/aemtoolkit/osgiconfig<br/>Author configuration"]
```

| Module | Responsibility |
|---|---|
| `core` | Java 11 OSGi bundle: resource-type servlets, feature services, schedule and AI job runners, shared HTTP/CSV/redaction helpers, and unit tests. |
| `ui.apps` | Granite/AEM pages, components, client libraries, and the Toolkit entry under Tools. It is a FileVault `application` package. |
| `ui.config` | Author OSGi settings, service-user mapping, and Repoinit definitions. |
| `ui.apps.structure` | Declares repository roots used by FileVault validation and package installation. |
| `all` | Container package embedding the core bundle and the UI/config content packages for deployment. |

The core bundle is intentionally placed in the aggregate package under `/apps/aemtoolkit/install`, rather than inside the `ui.apps` `APPLICATION` package. This avoids packaging an OSGi bundle in a package type that must not contain one.

The pages are available below `/apps/aemtoolkit/content/`. The Toolkit UI is Author-only by design; no Publish-side UI or public servlet endpoint is part of the current architecture.

## 4. Runtime structure

### 4.1 Browser layer

- Each tool has its own component markup and client script: `errorscout`, `unusedassets`, and `assetreports`.
- `common.js` provides DOM-safe element creation, fetch/JSON helpers, CSRF-token retrieval, schedule form fields, notifications, dates, and the shared schedules panel.
- Tool scripts use `data-role` selectors and `textContent` for rendered user-controlled text. They send same-origin requests and include the Granite CSRF token on POSTs.
- The component endpoint is derived from the component resource path. AEM overlay paths beginning `/mnt/overlay/` are normalized to the corresponding `/apps/` path before making requests; selectors on that resource path dispatch to the Toolkit servlet.
- JSON request bodies are used for actions and report definitions; Error Scout uses a multipart upload; report exports and scheduled output downloads return CSV.

### 4.2 Servlet layer

`ToolkitServlet` is the shared servlet base. It reads the first Sling selector, delegates GET/POST handling to the feature servlet, maps invalid arguments to JSON 400 responses, unknown operations to 404, and unexpected exceptions to a logged JSON 500 response.

Servlets are registered against component resource types, not global `/bin` paths:

| Servlet / resource type | Operations |
|---|---|
| `ErrorScoutServlet` / `aemtoolkit/components/errorscout` | `GET .config.json`, `POST .analyze.json` |
| `ErrorScoutAiServlet` / `aemtoolkit/components/errorscoutai` | `GET .config.json`, `GET .status.json`, `POST .analyze.json` |
| `UnusedAssetsServlet` / `aemtoolkit/components/unusedassets` | `GET .scan.json`, `GET .archived.json`, `POST .archive.json`, `POST .restore.json`, shared schedule selectors |
| `ReportServlet` / `aemtoolkit/components/assetreports` | `GET .fields.json`, `GET .aemreports.json`, `POST .run.json`, `POST .export.csv`, `POST .rerun.json`, shared schedule selectors |

Shared schedule selectors are `schedules`, `schedule`, `unschedule`, `runnow`, `outputs`, and `download`. `ScheduleApi` centralizes their admin check and request handling.

### 4.3 OSGi services

- `ToolkitSettings` owns OSGi configuration, bounds numeric settings, normalizes the archive path, and checks whether the request user is the `admin` user or belongs to a configured administrator group.
- Error Scout uses `LogParser`, `Recommendations`, optional `AiAdvisor`, and `Redactor`.
- Error Scout AI uses the same streaming parser and `AiAdvisor`, plus a persisted Sling Job workflow for AI-only recommendation generation, progress polling, and expiry.
- Unused Asset Manager uses `QueryBuilder`, AEM `ReferenceSearch`, the Granite `AssetManager`, and an optional `Replicator`.
- Custom reporting uses `ReportDefinition`, `PredicateBuilder`, and `ReportService`.
- Native AEM report integration uses `OotbReportService` to inspect `/var/dam/reports` and enqueue supported report jobs.
- `ScheduleService` persists schedule state, submits Toolkit jobs, executes the selected schedule type, and persists run status/output.

## 5. Feature workflows

### 5.1 Error Scout

1. The admin-only config request returns the upload size limit and whether AI is available.
2. The browser uploads a `.log` or `.txt` file as multipart form data.
3. `ErrorScoutServlet` checks administrator access, file presence, filename, and configured size limit.
4. `LogParser` streams UTF-8 input line by line. It recognizes AEM Cloud-style, AEM 6.x-style, and generic log4j-style headers; captures bounded stack lines; groups duplicate messages using a normalized signature; and caps the number of unique errors.
5. Each grouped error is categorized by keyword rules, scored using severity and frequency, sorted by priority, and assigned deterministic recommendations.
6. If the requester selected AI and the OSGi configuration contains an enabled service plus a usable key, `AiAdvisor` may enrich up to ten leading errors and the overall summary. Otherwise the deterministic result is returned.
7. The result is returned as JSON and is not stored by the Toolkit.

The current parser is intentionally a streaming upload parser, not a live-tail consumer. The original Error Scout can optionally enrich the top ten errors, with deterministic recommendations remaining available if AI fails. Error Scout AI is a separate strict mode: it batches all parsed unique errors in groups of five, requires valid AI recommendations for each item and an AI summary, and fails without returning partial results if any batch fails. AI calls use the configured OpenAI chat-completions endpoint with connection/read timeouts. Errors from the external service are logged without logging the response body or API key.

### 5.2 Error Scout AI

1. The admin-only page requires explicit consent that redacted excerpts will be sent to the configured AI provider.
2. The servlet validates the upload and checks that AI is enabled with a usable server-side key.
3. The log is parsed and grouped using `LogParser`; deterministic recommendations are discarded for this workflow.
4. Parsed data is persisted under `/var/toolkit/errorscoutai/jobs/<uuid>` and a Sling Job is queued. The upload request returns HTTP 202 and the job ID.
5. `ErrorScoutAiJobConsumer` changes the job to `PROCESSING`, batches every parsed unique error in groups of five, and requests structured JSON recommendations. Progress is written back as batches complete.
6. Every returned batch must contain exactly one valid recommendation list per input error. Every list must contain 3–5 nonempty recommendations. Missing IDs, malformed output, provider errors, or a failed AI summary fail the whole job; partial results and rule-based fallbacks are not returned.
7. The completed result is available through the status selector to the submitting admin. An hourly retention task marks jobs still active after six hours as failed and expires job data after 24 hours.

The AI call count grows with the number of unique parsed errors. The configured `log.max.errors` cap bounds the number of errors analyzed; if the parser truncates the log, the result records that fact.

### 5.3 Unused Asset Manager

1. The browser requests scan batches for a folder below `/content/dam`.
2. The servlet bounds the page size and age input. `UnusedAssetService` queries `dam:Asset` resources with QueryBuilder and excludes content fragments by default.
3. For each candidate, AEM `ReferenceSearch` checks references. References within the candidate asset and configured archive path are ignored. A candidate with any other matching referrer is treated as referenced.
4. The UI displays eligible candidates for human review. Archive and restore are explicit POST actions using the caller's resolver.
5. Archive validates each path, records original path/user/time in asset metadata, deactivates published assets when the Replicator service is available, creates a collision-safe destination, and moves the asset under the configured archive path.
6. Restore reads the recorded original path, removes archive metadata, selects a collision-safe destination, and moves the asset back.
7. Scheduled archive scans are additionally bounded by configured maximum examined/archived counts and a minimum age. The run produces a CSV audit output.

The result is only as complete as AEM's `ReferenceSearch` view. It does not establish that assets are unused in external websites, `/conf`, other repositories, Dynamic Media, Assets Share, or not-yet-indexed content. Archiving is a reversible move, but users should review the scan before acting.

### 5.4 Custom Asset Reports

1. The browser submits a JSON `ReportDefinition` containing scope, keyword, MIME prefix, content-fragment option, date bounds, metadata filters, and requested columns.
2. The definition is validated for DAM scope, allowed operators/columns, date formats, property syntax, and filter/column count limits.
3. `PredicateBuilder` translates the definition to QueryBuilder predicates; `ReportService` executes the query under the caller's resolver.
4. Preview returns selected headers and a bounded number of rows. Export pages through query results up to the configured cap and streams CSV.
5. Metadata-field suggestions inspect a bounded sample of assets to find common metadata properties.
6. CSV output uses RFC 4180 quoting and neutralizes spreadsheet formula prefixes.

Custom metadata filters may need an Oak index on large repositories. The application does not install a custom index as part of this package.

### 5.5 Native AEM Assets Reports

1. An administrator creates and saves a report using AEM's native Reports UI.
2. The AEM Reports tab calls `GET .aemreports.json`; `OotbReportService` reads rerunnable report nodes below `/var/dam/reports`, filters incomplete or unsupported reports, and marks reports unavailable when they use an external generator or are already running.
3. An administrator can rerun a report or create a Toolkit schedule. A direct UUID path under `/var/dam/reports` is validated server-side.
4. `OotbReportService` copies supported saved settings into a new report node and enqueues the native AEM report job topic. Toolkit does not overlay or replace AEM's native report wizard.
5. Toolkit schedule deletion removes the Toolkit schedule/output directory only; it does not delete the native AEM report node.

This adapter depends on AEM's native report node format, wizard configuration under `/libs`, and report-job behavior. Live execution should be verified against the target AEM version and an actual saved report ID. External-generator report types are deliberately not submitted by Toolkit.

## 6. Scheduling and persistence

```mermaid
sequenceDiagram
    participant Admin
    participant API as ScheduleApi
    participant Store as /var/toolkit/schedules
    participant Ticker as ScheduleTicker
    participant Jobs as Sling JobManager
    participant Consumer as ScheduleJobConsumer
    participant Service as ScheduleService
    participant Data as DAM / report services

    Admin->>API: create schedule
    API->>API: require admin; validate type and schedule
    API->>Store: persist schedule and JSON params
    loop every minute, single cluster instance
        Ticker->>Service: triggerDue(now UTC)
        Service->>Store: persist lastTriggered first
        Service->>Jobs: enqueue scheduleId
    end
    Jobs->>Consumer: process job
    Consumer->>Service: execute(scheduleId)
    Service->>Data: run archive / custom report / native report
    Service->>Store: persist lastRun, status, message, output metadata
```

### Repository locations

| Path | Data |
|---|---|
| `/var/toolkit/schedules/<uuid>` | Schedule type, title, cadence, JSON parameters, creator, last-triggered time, last-run time/status/message, and optionally native report path. |
| `/var/toolkit/reports/<schedule-uuid>/<timestamped-file>.csv` | CSV outputs for custom report and archive schedules. Configured retention defaults to ten files per schedule. |
| `/var/toolkit/errorscoutai/jobs/<uuid>` | AI analysis status, progress counters, creator, timestamps, and temporary `input.json` / `result.json` files. Data expires 24 hours after submission; jobs with no progress for six hours become failed. |
| `/content/dam/archive/...` | Reversibly moved assets, with original path and archive audit metadata on asset metadata. |
| `/var/dam/reports/<uuid>` | Native AEM report job nodes owned and maintained through AEM's native report process. |

Schedules support daily, weekly, or monthly cadence at a UTC time. Monthly days are restricted to 1–28. A once-a-minute scheduler runs on one cluster instance. Each occurrence has a 15-minute grace window, and the `lastTriggered` marker is committed before the job is enqueued to avoid duplicate triggers. Runs missed beyond the grace period are not replayed. A queued Toolkit run is executed by a Sling JobConsumer; failures are recorded and the consumer returns a non-success result rather than creating a retry policy.

The schedule cap is 25. `run now` enqueues the existing schedule and does not change its cadence. For native reports, `SUBMITTED` means the native report job was accepted; it does not itself mean that AEM finished generating that report.

## 7. Security, privacy, and permissions

### Authorization model

- **Error Scout:** its config and analyze operations require the `admin` user or a member (including inherited membership) of one of `admin.groups`, default `administrators`.
- **Error Scout AI:** config, upload, and status operations require the same admin check. Job status results are additionally restricted to the submitting user ID.
- **Scheduling management:** list/create/delete/run-now/output/download operations are admin-only.
- **Interactive unused-asset scan, archive, restore, custom report preview/export/field discovery:** execute with the authenticated request resolver. Repository ACLs govern what the caller can see/change. The custom report endpoints are not restricted to Toolkit administrators by the servlet.
- **Native AEM report listing and rerun:** admin-only.
- **Scheduled operations:** run as the `toolkit-service` system user through the service-user mapping.

### Service-user access

Repoinit creates the `toolkit-service` user and `/var/toolkit` paths. Current ACLs grant it:

- read access to `/content`;
- read/write, node-type/version management, and replication permissions on `/content/dam`;
- read, add-child-node, modify-properties, and node-type-management permissions on `/var/dam/reports`;
- full access on `/var/toolkit`.

The service user's DAM permissions are broad enough to support archive workflows; deployments should review these grants against their own least-privilege requirements. The report integration's actual native AEM job writes are dependent on AEM's job consumer and repository permission behavior.

### Data protection

- Error Scout has a configured upload size cap (default 50 MB) and unique-error cap (default 1,000).
- Uploaded logs are processed in memory/streamed and are not persisted by Toolkit.
- Error Scout AI persists parsed log details and completed analysis results below `/var/toolkit/errorscoutai/jobs` for asynchronous processing and polling. The submitter alone can poll their job; the hourly cleanup marks jobs with no progress for six hours as failed and removes job data 24 hours after submission. At most five queued or processing jobs are accepted at once.
- Error Scout AI requires a separate explicit consent checkbox before the upload is accepted. Its API returns no deterministic fallback if AI is unavailable or any batch fails.
- OpenAI is disabled by default. When enabled and explicitly selected, excerpts are redacted best-effort for common emails, IPv4 addresses, bearer tokens, and secret-like key/value pairs. Redaction cannot guarantee removal of all sensitive information.
- API keys must be configured as protected OSGi secrets; never place them in source control or browser code.
- The AI prompt identifies the log excerpt as untrusted text. AI-generated output should still be treated as advisory and untrusted.
- JSON responses set `Cache-Control: no-store` and `X-Content-Type-Options: nosniff`. Client rendering uses text nodes/textContent. CSV formulas are neutralized.
- POST requests rely on AEM's Granite CSRF token and same-origin session.

## 8. Configuration and operational limits

The authoritative configuration is the OSGi configuration in `ui.config` and the `ToolkitSettings.Config` definition in `core`.

| Setting | Default / behavior |
|---|---|
| `admin.groups` | `administrators` |
| `archive.path` | `/content/dam/archive`; normalized to a path strictly below `/content/dam` |
| `scan.batch.size` | 25; bounded to 1–200 |
| `scheduled.min.age.days` | 7 |
| `scheduled.max.assets` | 500 |
| `scheduled.max.scanned` | 20,000 |
| `log.max.size.mb` | 50 |
| `log.max.errors` | 1,000; bounded to 1–10,000 |
| `report.max.rows` | 20,000 |
| `report.preview.rows` | 100; bounded to 1–1,000 |
| `report.retention` | 10; bounded to 1–100 |
| `openai.enabled` | false |
| `openai.api.key` | unset; use secret injection in cloud environments |
| `openai.model` | `gpt-4o-mini` |
| `openai.max.tokens` | 1,500; bounded to 50–4,000 |

The Maven root currently uses `aem.sdk.api` `LATEST`; pin it to the SDK version corresponding to the target environment for reproducible builds and compatible OSGi imports. Local install profiles read credentials from `AEM_SDK_USER` and `AEM_SDK_PASSWORD`; no AEM password is defined in the project POM.

## 9. API contract summary

The request paths are resource-based. The endpoint is the tool component resource (or its containing component resource as rendered by the page), followed by the selector and extension. Examples:

| Operation | Method | Input | Result |
|---|---|---|---|
| Error Scout config | GET | none | upload limit and AI availability |
| Error Scout analyze | POST multipart | `logfile`, `useAI` | grouped analysis JSON |
| Error Scout AI submit | POST multipart | `logfile`, `consent=true` | HTTP 202 and an analysis job ID |
| Error Scout AI status | GET | `jobId` | queued/processing/completed/failed status, progress, and completed results |
| DAM scan | GET | `path`, `offset`, `batch`, `olderThanDays` | one scan page and continuation metadata |
| Archive / restore | POST JSON | `paths` array | moved and failed path lists |
| Archived listing | GET | `offset`, `limit` | archive items and configured archive path |
| Custom report preview | POST JSON | `ReportDefinition` | headers, preview rows, total, truncation |
| Custom report export | POST JSON | `ReportDefinition` | CSV |
| Metadata fields | GET | `path` | sampled metadata field names and counts |
| Native report list | GET | none | supported/unavailable saved report metadata |
| Native report rerun | POST JSON | `reportId` | submitted native report job path |
| Schedule management | GET/POST | schedule ID or schedule definition | schedules, status, outputs, or CSV download |

`Http` caps JSON request bodies at 512 KiB, and validation is performed server-side even when the browser constrains inputs.

## 10. Failure and observability behavior

- Invalid input is returned as JSON 400; unauthorized operations return 403; unknown selectors return 404; unexpected servlet errors return JSON 500 and are logged.
- Scheduled job failures are logged and recorded on the schedule with a generic user-facing failure message. Sensitive stack details are left in the AEM error log.
- A schedule trigger/enqueue failure is logged. Because the occurrence marker is committed before enqueue, an enqueue failure can mean that occurrence is not retried automatically.
- AI transport/response errors do not replace rule-based recommendations. The user still receives the deterministic analysis, with logs avoiding API response-body output.
- An unavailable optional Replicator causes a published asset archive attempt to fail safely rather than silently moving a still-published asset.
- QueryBuilder traversals may be bounded or rejected by Oak indexes/traversal limits. Large custom metadata reports should use relevant repository indexes.

Operational checks include OSGi bundle state, DS component state, Sling servlet resolution, service-user mapping, Repoinit application, AEM error logs, and the schedule nodes/status under `/var/toolkit`.

## 11. Build, test, and deployment

```bash
mvn clean install
```

This builds the Maven reactor and runs unit tests. The local package-install profile is:

```bash
AEM_SDK_USER=... AEM_SDK_PASSWORD=... mvn clean install -PautoInstallSinglePackage
```

Do not put real credentials in shell history or source files. For Cloud Service, deploy the generated aggregate package using the normal Cloud Manager code deployment process rather than using local package-manager credentials.

Unit tests currently cover selected pure Java logic: Error Scout parsing, report predicate generation, native report ID/wizard-path/parameter helpers, schedule recurrence rules, and utility behavior. They do **not** amount to exhaustive feature coverage. Servlet authorization, repository permission behavior, QueryBuilder integration, actual native report-job execution, UI behavior, cluster scheduling, and Cloud Service deployment require additional integration/end-to-end tests.

Error Scout AI also has focused tests for validating complete and well-formed structured recommendation batches. Provider calls, asynchronous repository state transitions, progress polling, retention, privacy/access controls, and failure injection still require integration tests.

## 12. Future evolution

### Cloud Manager log ingestion (not implemented)

A future connector could allow an administrator to select an Adobe organization/program/environment, service (author/publish/dispatcher), log name, and time/region context, then fetch a bounded log artifact for the existing parser. The recommended design is:

1. Configure an Adobe Developer Console Cloud Manager OAuth Server-to-Server integration outside AEM Toolkit.
2. Keep client credentials in a managed secret store, never in the browser or repository.
3. Use a server-side adapter with narrow Cloud Manager product-profile access, explicit program/environment allowlists, and audit logging.
4. Request only the selected environment/service/log data; enforce response size/time limits and honor the provider's log-retention window.
5. Pass fetched content through the same parser and privacy controls as manual uploads; keep manual upload as a fallback for local AEM and archived logs.
6. Add mocked API tests for auth expiry, authorization denial, rate limiting, timeouts, missing logs, large responses, and malformed content, then verify against a non-production Cloud Manager environment.

This connector should be a separate adapter boundary so Cloud Manager credentials and API failures do not leak into parser or DAM/report logic.

### Broader operations console

The four current pages are separate Tools entries. A unified dashboard, shared environment context, incident history, feedback on recommendation quality, and cross-feature navigation are product enhancements, not capabilities of the present package.

## 13. Source map

| Area | Key source |
|---|---|
| Shared configuration and authorization | `core/src/main/java/com/aemtoolkit/core/ToolkitSettings.java` |
| Servlet dispatch and HTTP helpers | `ToolkitServlet.java`, `core/.../util/Http.java` |
| Error Scout | `core/.../errorscout/` |
| Error Scout AI job lifecycle | `ErrorScoutAiService.java`, `ErrorScoutAiServlet.java`, `ErrorScoutAiJobConsumer.java`, `ErrorScoutAiRetention.java` |
| DAM scan/archive/restore | `core/.../assets/UnusedAssetsServlet.java`, `UnusedAssetService.java` |
| Reports and native AEM adapter | `core/.../reports/` |
| Scheduling | `core/.../schedule/` |
| Browser shared UI | `ui.apps/.../clientlibs/tools/js/common.js` |
| Feature UI | `ui.apps/.../clientlibs/tools/js/{errorscout,unusedassets,assetreports}.js` and matching component HTML |
| Runtime configuration and permissions | `ui.config/.../osgiconfig/` |
| Package assembly | `all/pom.xml`, `all/src/main/content/META-INF/vault/filter.xml` |
