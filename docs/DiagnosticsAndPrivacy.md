# Logging, diagnostics and privacy

## Network behaviour and local data

Designing a flow, matching converter recipes and rendering templates use local model data and bundled metadata and do not require an AI service. Optional AI integration allows a connected client to read the live model and catalogue and submit supported proposals. That client may send data to its configured service; review its settings and data-handling policies before connecting. The generated AI catalogue is a local project artifact. See [Studio AI bridge](StudioAiBridge.md).

| Operation | Connection or data involved |
| --- | --- |
| Project creation, Maven import/build | Maven contacts repositories configured for the project/settings to resolve archetypes, plugins and dependencies. Cached dependencies can avoid downloads. |
| Plugin installation/updates | IntelliJ manages downloads through its configured plugin repositories. A local ZIP installation does not itself publish the project. |
| Start Test Mail Server | On first use, Studio downloads the platform MailHog v1.0.1 executable from `https://github.com/mailhog/MailHog/releases/download/v1.0.1/`, following download redirects. It caches it under IntelliJ's system directory at `ikasan-studio/mailhog`. The current downloader has no independent checksum/signature verification step. |
| Mail/FTP harnesses | Local listening sockets accept test traffic. MailHog's web inbox/API bind to `127.0.0.1:8025`; SMTP uses the supported local configured address. FTP uses the configured local address and configured test directory (by default `temporary-files/test-data/ftp` under the project). See [Harnesses](Harnesses.md). |
| Running-module controls and tests | Studio uses local HTTP requests to the module's configured port/context path for flow controls, status and test injection. Injected messages can include your chosen text or file content. Runtime/status polling and optional mail-harness polling can generate background local traffic. |
| Console and component web help | These actions open the browser at the local Blue Console or the component's configured documentation URL. External websites receive normal browser requests. |
| SFTP file browser | Connects directly from the IDE to the selected remote server; downloads and confirmed deletions affect those files. |
| Generated flow-test fixtures | Selected local FTP/SFTP/SMTP fixtures open test sockets and use temporary storage. Tests can still contact external systems through other configured components. See [Flow testing](IkasanFlowTesting.md). |
| Optional AI bridge | Exposes supported project/model information to the connected client. Client configuration determines any onward service connections. |
| Generated application | Runs separately and connects to the JMS, SMTP, FTP/SFTP, database or other services you configure. Test injection can trigger real downstream writes or sends. |
| Diagnostics and error reporting | Diagnostics are saved locally. The IDE error dialog offers explicit report submission through JetBrains; details follow below. |

Models, generated properties, developer code, model backups and migration snapshots may contain entered credentials or business configuration. Harness inboxes/files and application logs may contain payloads. These are not automatically encrypted or removed by the diagnostics redactor. Stopping a harness is not a secure-erasure operation. Review artifacts before sharing and use test data/endpoints for development.

Offline use requires previously available plugin assets, dependencies and any mail harness binary. Proxy/firewall policies may affect Maven, browser help, plugin updates and the MailHog download independently. Not all networking is governed by Maven settings, and generated applications are not confined to local connections.

## Reporting unexpected plugin failures through JetBrains

Ikasan Studio registers JetBrains' built-in `JetBrainsMarketplaceErrorReportSubmitter`. When IntelliJ attributes an unexpected error to Studio, developers can use the IDE error dialog to review and explicitly submit a report through JetBrains Marketplace. No custom upload server, automatic background reporting sink or telemetry has been added.

Review the IDE's report details, selected attachments and privacy notice before sending. Reports can contain exception messages and stack traces, IDE/plugin/environment information, the user's description and attachments selected in the IDE. Studio does not attach model files, generated source, project configuration or the diagnostics ZIP. An unexpected exception message can itself contain input data; **the ZIP's strict redaction does not apply to the built-in reporter**. Do not describe Marketplace reports as guaranteed credential-free.

Expected configuration, connectivity and generation failures remain recoverable notifications/warnings; they are not promoted to fatal errors just to obtain a report. The remaining explicit fatal log sites were reviewed: they contain invariant descriptions, dimensions and Java class names. The view-handler mismatch message no longer includes the component object.

After publishing a plugin update with this registration, the Marketplace plugin administration page provides an **Exceptions** tab for the development team. This uses the existing plugin ID `com.github.ikasaneip.ikasanstudio`. Uploading/publishing and confirming team access remain release steps; local registration tests do not prove delivery to the Marketplace backend.

The IDEA extension test checks that exactly one Marketplace reporter belongs to Studio and provides a report action and privacy notice. Re-run the tests and inspect the packaged descriptor for each candidate; local checks do not establish Marketplace delivery.

Release verification:

1. Publish an approved test/release update containing the registration and verify the Exceptions tab and team access.
2. In an isolated IDE, verify an unexpected Studio error offers the vendor reporting action and privacy notice. Review the payload and submit a deliberately chosen test report only as part of that release check.
3. Confirm receipt, grouping and resolution in Marketplace. Verify cancellation leaves the report unsent and offline submission offers recoverable feedback.
4. Confirm an invalid model or unavailable module still shows recoverable UI rather than a fatal-error reporting prompt.

See [JetBrains Exception Analyzer](https://plugins.jetbrains.com/docs/marketplace/exception-analyzer.html) for the hosted workflow. The implementation exists in the project's IDEA 2024.3.7 target and has been available since IDEA 2023.3.

## What to include in feedback

Use the [bug report form](https://github.com/IkasanEIP/IkasanStudio/issues/new?template=bug_report.yml) with your Studio version, IntelliJ IDEA version/edition and build, operating system, selected Ikasan version and reproduction steps. Describe expected and actual behaviour. If setup failed before selecting a version, say so. Attach only reviewed, sanitised diagnostics; report vulnerabilities through [SECURITY.md](../SECURITY.md).

## Screenshot-friendly import reports

For running-module import investigations, use [import diagnostic reports](RuntimeImportDiagnostics.md).
These provide numbered summary/detail pages without requiring the original JSON or the diagnostics ZIP.
The latest attempt is project-scoped and memory-only; no automatic upload or model attachment occurs.

## Collecting diagnostics

Use **Tools → Ikasan Studio → Diagnostics → Collect Ikasan Studio Diagnostics…**, or search for the same action in IntelliJ Find Action. It remains available during indexing and does not require the designer tab to be open. Choose a local `.zip` destination; collection runs in the background. Nothing is uploaded or sent to another application.

The archive contains exactly:

- `environment.txt`: plugin version, IDE version/build and the selected meta-pack, or `unavailable` when not known.
- `studio-redacted.log`: approved structured Studio events from the last 2 MiB of the current `idea.log`, plus a count of omitted legacy/unrecognized Studio records.
- `README.txt`: scope and privacy notes.

No project directory is scanned. Model contents, generated code, POM files, application properties, environment variables and harness output are not collected. There is no automatic model-attachment option. If a developer wants to supply a model for support, they must review and attach it separately and explicitly. Review the ZIP before sharing it.

Missing logs produce an archive explaining that no logs were collected. A write failure reports a recoverable notification. Output is written to a temporary file and atomically published; failures clean up the temporary file and preserve existing destination contents. Filesystems without atomic replacement report failure instead of falling back to a partial write. The destination must end in `.zip`.

### Collection and submission are separate

The local ZIP collector filters structured events. IntelliJ's error reporter is a separate, explicitly submitted route with its own review and privacy notice.

```mermaid
flowchart TB
    L["Bounded tail of idea.log"] --> F["Allowlisted Studio events<br/>Strict export filtering"]
    E["Allowed environment metadata"] --> Z["Local diagnostics ZIP"]
    F --> Z
    Z --> R["Developer reviews archive"]
    R -->|"Chooses to attach it"| S["Support report"]
    X["Unexpected plugin error"] --> I["IntelliJ error dialog<br/>Review details and attachments"]
    I -->|"Explicit submission"| J["JetBrains error-reporting service"]
```

Collecting the ZIP does not upload it. The collector's filtering does not apply to the separate IDE error report, and model files are not automatically attached by Studio. Marketplace delivery and team access still require the release verification described above.

## Structured events and levels

Privacy-sensitive generation, model/configuration, property-edit and runtime failure paths now use `StudioDiagnosticEvent`:

```text
STUDIO-DIAG v1 event=GENERATION_FAILED level=WARN module=<id> flow=<id> component=<id> error=java.io.IOException frame=org.ikasan.studio...:123
```

Use fixed event identifiers, not free-form data. `INFO` records generation/export milestones, `DEBUG` records property-change occurrence without its key/value, and `WARN` records expected configuration, IO and runtime failures. Missing/null meta-packs, malformed metadata and unsupported model properties must not invoke IntelliJ's fatal-error logger. Retain fatal logging only for actual implementation invariant violations.

Context identifiers are session-salted hashes of module, flow or component identities where the caller has that context. They correlate events without exporting the names. The salt is not exported and identifiers change after restart; they are not stable project IDs. Events without applicable context use `none`.

Exceptions retain their original cause in the operation result. Logs retain up to four cause types and eight Studio call sites per cause. Raw exception messages, template/model excerpts, property values and full configuration objects are deliberately omitted. Template failures now preserve their cause instead of replacing it with an unchained generic exception. Existing user-facing failure paths retain their actionable explanations.

Older operational log statements still use the legacy `STUDIO:` prefix. The collector does not copy these messages: historical logs may contain secrets written by earlier plugin versions. Only a complete structured event in an IntelliJ log envelope, with approved fields and a known event identifier, is exported. Oversized or malformed records are omitted. Other plugins' records and exception continuation lines are not exported. This is deliberately more restrictive than searching arbitrary text for words such as “password”.

The source `idea.log` can contain events from multiple projects in the same IDE. The collected structured events likewise cover the bounded IDE log tail; hashed context distinguishes available module/flow/component context. The metadata describes the project from which collection was invoked. No claim of project-exclusive log filtering is made.

## Leak fixes

Removed the complete properties-map print from placeholder substitution, property-value logging, module/component object dumps on audited generation/painting paths, generated file-content logging on write failure, and invalid-property value dumps. JSON/template failure logging no longer includes raw parser/template exception messages. Expected metadata/configuration failures now use warning severity.

Warning/error notification helpers record a safe event instead of copying their arbitrary message text to the log. Detailed user-facing explanations remain in the notification or existing editor failure state. This prevents a notification containing a parser excerpt from becoming a second raw model dump. Persistent actionable recovery UI remains a separate follow-up identified in [AccessibilityReview.md](AccessibilityReview.md).

These changes do not erase existing IDE logs, and the plugin cannot control logging performed by the generated application, dependencies or other installed plugins. The collector's strict export boundary protects the bundle from older free-text logs; it does not certify the entire IDE log as credential-free.

## Running-module import request tracing

For troubleshooting an explicitly requested running-module fetch, local `idea.log` records the
actual REST GET endpoint, metadata/configuration stage and HTTP result. These operational
messages expose the application host/context and encoded module/flow names, so the URL and
case-sensitive lookup can be checked. They omit URL user-info, queries/fragments, authentication
headers, passwords and response bodies. Recognized Swagger UI suffixes and their query/fragment
are removed before requests and tracing. Other credential-bearing or query/fragment URLs are rejected.

These are local operational messages, not `STUDIO-DIAG` events. The strict diagnostics collector
does not include them in its ZIP. Review the original IDE log before sharing it separately.
See [runtime JSON import](IkasanRuntimeJson.md#fetch-from-a-running-module).

## Maintenance and verification

Never log maps, model `toString()` output, entered property values, payloads, tokens, connection URLs or raw exception messages in new structured diagnostic events. The bounded operational request tracing described above is separate from the export grammar. Add a fixed enum event when a new operation needs diagnosis; include only the narrow context needed. Keep English and Japanese action/message resources synchronized. Re-run privacy tests whenever changing the export grammar or archive entries.

```sh
./gradlew test --tests '*StudioDiagnosticBundleTest' --tests '*CollectStudioDiagnosticsActionHeavyTest' --tests '*GeneratorFailureInjectionTest' --tests '*StudioBuildUtilsTest'
./gradlew test
```

Tests cover canary credentials/model data, cause preservation, context hashing, embedded/oversized/unrecognized log records, metadata allowlisting, bounded log reads, missing logs, atomic-write failure cleanup, preservation of developer files, no configuration stdout, expected warning severity and action registration/indexing availability. Interactive file-chooser and notification behaviour should also be exercised in `runIde` before release.
