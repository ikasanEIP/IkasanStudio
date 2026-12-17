# Test a generated application without IntelliJ

Run `verify_application.py` from a prepared authoring kit. It uses Studio's project setup,
renderer and assembly with one pack JAR. Each run creates a **new** workspace and a separate
`report.json`. Keep output outside the pack and application checkouts. Use a short, private
path on Windows. Existing output directories are refused, including after an interrupted run.

## Start with the public file flow

Keep JDK 17 on PATH for the generator. Use Python 3.10+ and Maven 3.8.6 or newer Maven 3.x.
Application builds need JDK 17 for Ikasan 4.1.6 or JDK 25 for 5.1.0. In PowerShell, from
the extracted kit root, first generate the workspace without Maven or application dependencies.

```powershell
python verify_application.py --generate-only --output C:\checks\preview
```

Review `workspace/generated/src/main/model/model.json`, the Java sources, `jar/pom.xml`,
`config/` and `distribution/`. Then exercise a packaged application with file-based settings.
Substitute your actual application JDK location.

```powershell
python verify_application.py --app-java-home C:\jdk25 --profile IKASAN_SHELL --runtime --output C:\checks\delivery
```

The command defaults to the prebuilt public sample recorded in `build-receipt.json`.
It runs a real polling Local File Consumer with a small Java receipt producer. The test
waits for the module-local REST endpoint to report the flow running, submits a unique file
and checks its receipt, the bound `acceptance.marker` and the producer's instance ID.
It polls readiness for five seconds without input and submits a different file to the same
running application. The disposable example uses an in-memory H2 database and excludes file
backups. Supplied models get neither the example code nor its settings.

Maven runs `clean verify` offline in the new workspace using your application cache.
The public authoring cache has a different purpose. Use `--repository DIR` and
`--settings FILE` to select an approved repository and settings. Add `--resolve` only
when resolution through the configured repositories is authorised. Normal Maven settings,
mirrors and repository permissions apply. `--maven` can name a specific `mvn.cmd` or `mvn`.
The application JDK defaults to `JDK_25_HOME` or `JDK_17_HOME` as appropriate, then
`JAVA_HOME` or PATH. Check `build.log` if a required BOM, plugin or runtime JAR is missing.

## Verify your own component

Build your pack on JDK 17 first. Select a representative saved Studio model with your pack
ID, revision and an actual use of the component. Use trusted inputs only. Building and running
a generated application executes code. The following illustrative names must be replaced
with your own reviewed files and deployment coordinates.

```powershell
python verify_application.py --output C:\checks\orders1 `
  --pack-jar C:\packs\orders-pack-1.2.jar --pack OrdersPack `
  --model C:\fixtures\orders\model.json --sources C:\fixtures\orders\jar\src\main `
  --properties C:\fixtures\orders\config\orders.properties `
  --group-id org.example --artifact-id orders --version 2.0.0 --deployment orders `
  --profile IKASAN_SHELL_CONFIG_SERVICE --require-library orders-components-3.2.jar `
  --app-java-home C:\jdk25
```

- `--pack` asserts the ID. Always supply `--pack-jar` to test newly built bytes. Without
  `--model`, even a private pack only exercises the public fixture. A mismatched revision
  needs a reviewed model update in Studio. Preserve the original revision lock.
- `--sources` copies only `java/` and `resources/` from a developer `src/main` directory.
  `--properties` supplies the shared application file. Both are optional. Use synthetic
  values or placeholders. Exclude secrets and local or test overrides. Keep required
  dependencies in the pack's component descriptors. This creates a fresh reactor and does
  not import an existing POM, CI scripts, local override files or an adopted project.
- Omit `--profile` to test the pack default. Repeat with a fresh directory for each
  advertised profile. Use `--no-independent-h2` or `--no-migration-tools` when those files
  are intentionally excluded. Use `--require-library` once per required runtime filename.
  Check the SHA-256 against your approved binary, especially for snapshots.
- Review `report.json` for the Maven artifact ID, version, classifier, ZIP filename, hash,
  archive root, application path, launchers and library evidence. A Shell build with a
  custom deployment name can have different Maven and ZIP names. Use the actual CI
  selector and run the platform launcher separately. Validate both Shell and application
  lookups when using Configuration Service. Check environment templates and scan release
  artifacts for credentials. The automated exclusions check known local/test filenames.

## Add a delivery check

Repeat the private command with a new output, `--runtime --probe C:\fixtures\orders\probe.py`
and your approved test environment. Configuration Service requires `CONFIG_SERVICE_URL` and
real application settings for the deployment name. That profile obtains settings from the
service, so a local shared file alone cannot configure it. For the public example the
service must supply its generated settings and `acceptance.marker=bound`.

Studio starts one foreground JVM from the inspected ZIP, using the executable application
JAR for Shell or the standalone classpath. It binds the application HTTP port to loopback
and stops that JVM on completion, failure or interruption. Use `--port` for a specific
free port. `--timeout` defaults to 120 seconds per startup or delivery. Set `--idle-seconds`
long enough to cover normal polling, timeouts and recovery for your flow.

Keep the trusted probe alongside the application fixture. The runner calls
`python -B probe.py PHASE` in the unpacked distribution, with `STUDIO_PORT` in the environment.
Each invocation must exit zero and print one JSON object on stdout. Use your normal
transport clients and store any fixture state between invocations in the run directory.
Keep credentials in the approved environment. Never reset, start or restart the flow in a probe.

| Phase | Required observation |
| --- | --- |
| `ready` | Return `{"ready":false}` during startup. Once all required flows are running and configuration is verified, return `{"ready":true,"configurationVerified":true,"instance":"observed-id"}`. Use a stable identity observed from the running system that changes on restart. The runner checks it after each delivery and during idle. |
| `first` and `later` | Send a fresh test message carrying `STUDIO_TOKEN`. Receive the correlated output, assert the expected business result, then return `{"delivered":true,"correlation":"observed-token"}`. Read the correlation from the actual output. Echoing the environment variable cannot prove delivery. |

Return a nonzero exit on assertion or transport failure. Probe output stays out of the
report. Keep any detailed diagnostics inside the approved test environment.

## Interpret the result

Exit 0 means the requested scope passed. `--generate-only` stops after workspace creation.
The default scope ends after ZIP inspection. Only `--runtime` checks delivery. A failure
returns 1, an incomplete setup or invalid invocation returns 2 and interruption returns 130.
A failed or interrupted stage leaves later checks `NOT_RUN`. A hard termination can leave
`RUNNING`. Preserve the evidence and use a new directory on retry.

Keep `request.json`, the workspace, logs, ZIP, extracted files and report private. Record
pack authoring, application build, binding, delivery and deployment as separate outcomes in
[the acceptance record](ACCEPTANCE.md). The runner leaves `shellLaunch` and
`deploymentPipeline` as `NOT_RUN`. Test the actual launch scripts, published artifact
selection, environment, rollback and deployment on the target platform.
