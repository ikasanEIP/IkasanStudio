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

## Prepare an application cache

The verifier runs `mvn clean verify` offline by default, using your normal Maven cache
unless you supply `--repository DIR`. The kit's `verify.py` creates two writable caches.

- Use `work/maven-repository` for authoring the pack on JDK 17.
- Use `work/application-maven-repository` for the generated application. It starts with
  `build-helper-maven-plugin:1.6` and its dependencies for the two Java source roots.
  The BOM, other build plugins, runtime libraries and private dependencies still need
  provisioning. Keep the kit's `application-seed/` and `dependency-repository/` unchanged.

With approval to resolve dependencies, run the following with your Maven settings.
Repeat with your actual model and pack, since they may require different artifacts.

```powershell
python verify_application.py --app-java-home C:\jdk25 --profile IKASAN_SHELL `
  --repository .\work\application-maven-repository --settings C:\approved\settings.xml `
  --resolve --check-offline --output C:\checks\provision
```

`--check-offline` repeats the build with `-o` using the same settings and repository.
Check `build.offlineRepeat` in `report.json` and `offline-build.log`. ZIP inspection
uses the second build. For subsequent offline runs, keep `--repository` and `--settings`
and omit both `--resolve` and `--check-offline`. Use a new output path each time.
Normal Maven mirrors and permissions apply. `--maven` can name a specific `mvn.cmd` or `mvn`.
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
  The verifier checks for collisions with both source roots before copying any developer
  files. If it lists conflicts, compare the files and supply a separate fixture directory
  containing only the developer additions. Never remove originals to satisfy this check.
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
  selector and test the platform launcher with `--shell-launch`. Validate both Shell and application
  lookups when using Configuration Service. Check environment templates and scan release
  artifacts for credentials. The automated exclusions check known local/test filenames.

## Add a delivery check

For a supplied model use `--runtime` with either `--file-probe` or `--probe` in your
approved test environment. Configuration Service requires `CONFIG_SERVICE_URL` and
real application settings for the deployment name. That profile obtains settings from the
service, so a local shared file alone cannot configure it. For the public example the
service must supply its generated settings and `acceptance.marker=bound`.

### Choose how to start the application

By default the runner launches the packaged application directly, using its executable JAR
or standalone classpath. Check `application.log`. To exercise the actual Shell launcher
on the current platform, choose a Shell profile and add `--shell-launch`.

```powershell
python verify_application.py --app-java-home C:\jdk25 --profile IKASAN_SHELL `
  --runtime --shell-launch --output C:\checks\shell
```

Use a short path without spaces for the Shell scripts. The runner invokes `start-module`
via the packaged `ikasan-simple` or `ikasan-config-service` script. It checks that the
reported JVM belongs to this run before testing delivery. It uses a separate process group
on Unix with Bash, or a Windows job for the batch file. A policy blocking job assignment
can prevent launch. Check `shell.log` and the module logs under `unpacked/<root>/logs/`.
A result applies only to the OS and profile exercised.

Both modes request a loopback HTTP listener and clean up the processes they launched on
exit. Use `--port` for a specific free port. `--timeout` defaults to 120 seconds per startup
or delivery. Set `--idle-seconds` to cover normal polling and recovery for your flow.

### Check the running flow

Set `--module-name` and `--flow-name` to the actual names in the status response.
The public example uses `acceptance` and `Delivery`. These options select what to check.
They do not rename the model. The default status path is `/<module>/rest/moduleControl/<module>`.
Set `--context-path /orders-app` for a different servlet context, or `--status-path`
for the entire URL-encoded path. The built-in client only connects to local loopback.

The default `--probe-auth basic` reads `STUDIO_PROBE_USERNAME` and `STUDIO_PROBE_PASSWORD`
together. With neither set it uses the public example's `admin` / `admin` login.
Use `--probe-auth bearer` with `STUDIO_PROBE_BEARER` or `--probe-auth none` for an
unauthenticated local fixture. Supply credentials through the approved environment.
The runner removes `STUDIO_PROBE_*` variables from the generator, Maven and application.

### Use JSON receipts without writing a Python probe

Add `--runtime --file-probe C:\fixtures\orders\expected.json --module-name orders --flow-name "Process orders"`
to the supplied-model command. The expected file is a nonempty JSON object of selected,
non-secret settings, for example `{"debug":false,"field":"reference"}`.

1. The runner atomically places `inbox/first.txt` and later `inbox/later.txt` in the
   unpacked application, each with a distinct UTF-8 token. Configure the fixture to
   consume each file once and move it out of the watched directory after processing.
2. Have the producer atomically publish `receipts/first.json` and `receipts/later.json`.
   Read the token from the delivered payload and settings from the actual running
   component. Use a stable producer ID created once per instance. For example, one
   observed receipt could look like this.

   ```json
   {"instance":"producer-7","correlation":"token-from-output","configuration":{"debug":false,"field":"reference"}}
   ```

3. The verifier compares the token, producer identity and selected settings on each
   delivery. JSON scalar types must match. Extra observed settings are allowed.
   It polls the named flow during idle. Inspect `file-evidence/` for copies of sent
   inputs and received receipts, including failed assertions. This directory sits
   outside the inbox so the consumer cannot pick up evidence again.

Use a custom probe for other transports, additional business assertions or more complex
configuration. A properties file by itself cannot prove what the component actually bound.

### Use a custom probe

Add `--runtime --probe C:\fixtures\orders\probe.py` to the supplied-model command.
Keep the trusted probe alongside the application fixture. The runner calls
`python -B probe.py PHASE` in the unpacked distribution, with `STUDIO_PORT` in the environment.
Each invocation must exit zero and print one JSON object on stdout. Use your normal
transport clients and store any fixture state between invocations in the run directory.
Keep credentials in the approved environment. Never reset, start or restart the flow in a probe.

| Phase | Required observation |
| --- | --- |
| `ready` | Return `{"ready":false}` during startup. Once all required flows are running and configuration is verified, return `{"ready":true,"configurationVerified":true,"instance":"observed-id"}`. Use a stable identity observed from the running system that changes on restart. The runner checks it after each delivery and during idle. |
| `first` and `later` | Send a fresh test message carrying `STUDIO_TOKEN`. Receive the correlated output, assert the expected business result, then return `{"delivered":true,"correlation":"observed-token"}`. Read the correlation from the actual output. Echoing the environment variable cannot prove delivery. |

To reuse the kit helpers, add the following imports in your probe.

```python
import os
import sys

sys.path.insert(0, os.environ["STUDIO_PROBE_HOME"])
from acceptance.probe import module_running, readiness, read_receipt, delivery
```

- `module_running()` uses `STUDIO_MODULE_NAME`, `STUDIO_FLOW_NAME`, `STUDIO_STATUS_PATH`,
  `STUDIO_PROBE_AUTH` and the selected port. Return `{"ready":false}` while starting.
  Once running, serialize `readiness(instance_id, observed_settings, expected_settings)`
  with `json.dumps`. It checks the effective settings using the same rules as JSON receipts.
- `read_receipt(path)` waits for an atomically published file and returns its bytes.
  The runner provides `STUDIO_TIMEOUT` in seconds per call. After checking the business
  result, serialize `delivery(observed_token)`. This verifies the actual correlation.
- Keep private diagnostic copies in `STUDIO_EVIDENCE`, the run's `probe-evidence/`
  directory. A custom probe controls its own transport files and cleanup.
- Exit nonzero on failure. The verifier reports the phase and exit code. If needed,
  opt in with `--probe-log` to write raw stderr to `probe-stderr.log` under the private
  output directory. Treat this file as sensitive. The report excludes probe output.

## Interpret the result

Exit 0 means the requested scope passed. `--generate-only` stops after workspace creation.
The default scope ends after ZIP inspection. Only `--runtime` checks delivery. A failure
returns 1, an incomplete setup or invalid invocation returns 2 and interruption returns 130.
A failed or interrupted stage leaves later checks `NOT_RUN`. A hard termination can leave
`RUNNING`. Preserve the evidence and use a new directory on retry.

Keep `request.json`, the workspace, logs, ZIP, extracted files and report private. Record
pack authoring, application build, binding, delivery and deployment as separate outcomes in
[the acceptance record](ACCEPTANCE.md). Only a successful startup through `--shell-launch`
earns `shellLaunch: PASS`. A direct JVM run leaves it at `NOT_RUN`. The runner always
leaves `deploymentPipeline` at `NOT_RUN`. Verify published artifact selection, environment,
rollback and deployment separately on the target platform.
