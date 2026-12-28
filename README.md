# AEM Toolkit

One deployable package that adds an **AEM Toolkit** group to **Tools** with four tools:

| Tool | What it does |
|---|---|
| **Error Scout** | Upload an AEM log; errors are grouped, ranked (severity + frequency) and given deterministic recommendations. Optional OpenAI enrichment for the top errors. |
| **Error Scout AI** | Separate admin-only page that generates AI recommendations for every detected unique error through an asynchronous job. AI failures fail the job; no rule-based recommendations are returned. |
| **Unused Asset Manager** | Scan a DAM folder for assets nothing under `/content` references, archive them (reversible move), restore, and schedule it. |
| **Asset Reports** | Build custom asset reports with metadata filters, preview/export CSV, and schedule; also rerun or schedule saved native AEM Assets reports by their report IDs. |

Target: **AEM as a Cloud Service** (`aem-sdk-api`, Java 11). Uses only APIs common to 6.5 where possible, but 6.5 is untested.

## Build & deploy
```
mvn clean install                                  # builds everything; unit tests run here
mvn clean install -PautoInstallSinglePackage       # installs all/ on localhost:4502
```
The auto-install profiles require `AEM_SDK_USER` and `AEM_SDK_PASSWORD` to be set in the environment. The project does not define default AEM credentials.
Set `aem.sdk.api` in the root `pom.xml` to the SDK API version of your program (it is `LATEST` as shipped).
Deploy `all/target/aemtoolkit.all-*.zip` through Cloud Manager like any other code package.

Open **Tools → AEM Toolkit**. Direct URLs: `/apps/aemtoolkit/content/{errorscout|errorscout-ai|unused-assets|asset-reports}.html`.

### Which command installs what
| Command | Installs |
|---|---|
| `mvn clean install -PautoInstallSinglePackage` | everything (recommended; run at the project root) |
| `mvn clean install -PautoInstallPackage` | `ui.apps` (pages and menu) and `ui.config` |
| `mvn clean install -PautoInstallBundle -f core/pom.xml` | only the Java bundle |

The core bundle is embedded in the `all` package, rather than the `ui.apps` application package, so FileVault validation accepts both packages.

**Pin the SDK version.** Set `<aem.sdk.api>` in the root pom to the version matching your instance. A bundle built against a newer API than the
running instance can stay in state *Installed* with unresolved imports.

## Troubleshooting
Symptom: the pages open but actions fail with **HTTP 400 / 403 / 404** and a message about the service not answering.
That means Sling handled the request itself, i.e. no Toolkit servlet is bound.
1. `/system/console/bundles` -> **AEM Toolkit - Core** must be *Active*. If *Installed*, expand it and read the unresolved import (usually an SDK version mismatch: pin `aem.sdk.api`).
2. `/system/console/components` -> search `aemtoolkit`: every component must be *active*. An *unsatisfied* one lists the missing reference.
3. `/system/console/status-slingservlets` -> test the URL `/apps/aemtoolkit/content/errorscout/jcr:content/content/items/tool.config.json`; it should resolve to `ErrorScoutServlet`.
4. Open that same URL as admin: expect `{"maxFileSizeMB":50,...}`.
5. `error.log`: search for `aemtoolkit`.

Error Scout AI HTTP 429: the job distinguishes an exhausted provider quota/billing limit from a transient rate limit. Transient limits are retried twice with bounded backoff; quota exhaustion requires resolving the provider account's usage or billing limit before resubmitting.

## Configuration
`ui.config/.../config.author/com.aemtoolkit.core.ToolkitSettings.cfg.json` (all keys optional):
admin groups, archive path, scan batch size, scheduled-run safety limits, log/report limits, OpenAI settings.

**OpenAI (off by default).** Add `"openai.enabled": true` and `"openai.api.key": "$[secret:OPENAI_API_KEY]"`,
and define `OPENAI_API_KEY` as a secret environment variable in Cloud Manager. Log excerpts are redacted
best-effort (emails, IPs, tokens, passwords) and sent only when the setting is on **and** the user ticks the AI box.
Cloud Service egress to api.openai.com:443 must be allowed. The optional Error Scout enhancement sends excerpts only when its AI checkbox is selected; Error Scout AI sends redacted excerpts only after its separate consent checkbox is selected.

## Security model
* Error Scout, Error Scout AI, creating/deleting schedules, and downloading scheduled outputs: **admin group only** (`admin.groups`, default `administrators`), enforced in the servlets.
* Scanning, archiving, restoring, interactive reports: run as the **calling user**, so ACLs apply.
* Scheduled runs use the `toolkit-service` system user (repoinit): read `/content`, write `/content/dam`, replicate, full access to `/var/toolkit`, and scoped write access to `/var/dam/reports` for native AEM report jobs.
* Servlets are bound to component resource types (not `/bin` paths); POSTs send the Granite CSRF token.
* All user/log/metadata data is rendered with `textContent`; CSV exports neutralise spreadsheet formulas.

## How "unused" is decided
An asset is *referenced* if AEM's path-based reference search finds its path in `/content` outside the asset itself and the archive.
**Not seen:** references from `/conf` or other trees, external sites linking to the URL, Dynamic Media / Assets Share links, content not yet indexed.
Hence: review before archiving; archive is a move with `originalPath` recorded (restore from the Archive tab); published assets are unpublished first;
scheduled runs ignore assets younger than `scheduled.min.age.days` (7) and archive at most `scheduled.max.assets` (500) per run.

## Scheduling
Daily / weekly (day) / monthly (day 1-28) at a UTC time. A once-a-minute ticker (single instance in the cluster) enqueues a Sling Job when a schedule is due
(15 min grace, once per occurrence). Schedules live in `/var/toolkit/schedules`; custom asset reports and archive jobs store CSVs in
`/var/toolkit/reports/<id>/` (latest 10 kept). Native AEM report schedules submit a new report job under `/var/dam/reports` and link to the AEM Assets Reports
page; deleting a Toolkit schedule does not delete native AEM reports. All schedule types record their latest status on the schedule. Runs missed during a
longer outage are skipped, not replayed.

The **AEM Reports** tab lists saved, rerunnable native reports. Create a report in AEM Assets Reports first, then refresh the list; unsupported external-generator
reports and reports already in progress are shown as unavailable. Native report creation and reruns use AEM's report job pipeline; this does not overlay or replace
the native AEM report wizard.

## Custom metadata search
Filters: equals, does not equal, contains, starts with (use `%` wildcard), exists, does not exist. A bare name such as `brand` means `jcr:content/metadata/brand`.
Searching custom properties on a large DAM needs an Oak index covering them (add a `damAssetLucene-*-custom-*` definition that matches your Oak version) or queries may hit traversal limits.

## Manual test checklist (not yet run on a live instance)
1. Tools shows **AEM Toolkit** with 4 entries; each page loads without console errors.
2. Error Scout: upload a real `error.log`; stats and details render; non-admin gets the "restricted" notice.
3. Error Scout AI: with explicit consent and AI configuration, submit a test log; verify progress, AI recommendations for every returned unique error, failure behavior, and result expiry.
4. Unused: scan a small test folder; confirm a known-referenced asset is **not** listed; archive one; see it in Archive; restore it.
5. Reports: filter on a known custom property; compare preview count with CRXDE query; download CSV; open in Excel.
6. Schedules (as admin): create one a few minutes ahead; use **Run now**; check status and the output link under *Files*.
7. Asset Reports native workflow (as admin): create a report in AEM Assets Reports, refresh the **AEM Reports** tab, rerun it, then create and manually run a schedule.

Error Scout AI temporarily stores parsed log details and completed results under `/var/toolkit/errorscoutai/jobs` so its asynchronous job can report progress and return results. Job data expires 24 hours after submission; queued or processing jobs with no progress for six hours are marked failed. Redacted excerpts are sent to the configured AI provider only after the user checks the consent box. The original Error Scout upload flow remains separate.

## Layout
`core` Java bundle · `ui.apps` pages, components, clientlib, Tools menu · `ui.config` OSGi config + repoinit · `ui.apps.structure` · `all` deployable package.
