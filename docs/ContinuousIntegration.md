# Continuous integration and the Travis quality gate

Ikasan Studio uses GitHub Actions and Travis CI together. **Travis is the final automated quality gate** for the Ikasan team: a passing Travis build requires its own plugin tests and successful completion of the required GitHub Actions workflows for the corresponding commit. The two CI services have different responsibilities so that expensive verification is not unnecessarily duplicated on the shared Travis worker pool.

A green automated gate is not permission to publish a Marketplace release or evidence that the manual installation and runtime checks have been completed. See [Release-candidate verification](ReleaseCandidateVerification.md) for those requirements.

## Responsibilities

| CI service | Responsibility | Configuration |
| --- | --- | --- |
| Travis CI | Quality-gate script tests, root plugin tests, confirmation of the required GitHub workflow conclusions, disk diagnostics | [`.travis.yml`](../.travis.yml) |
| GitHub Actions — Build | Plugin packaging, release archive audit, headless and root checks, Maven meta-pack example and archetype tests, upgrade-verifier tests, Qodana, compatibility verification, and non-PR release draft preparation | [`build.yml`](../.github/workflows/build.yml) |
| GitHub Actions — CodeQL Advanced | Java/Kotlin and Actions analysis; the Java/Kotlin matrix compiles the code with its normal annotation processing | [`codeql-analysis.yml`](../.github/workflows/codeql-analysis.yml) |
| GitHub Actions — Run UI Tests | Manually initiated cross-platform UI tests | [`run-ui-tests.yml`](../.github/workflows/run-ui-tests.yml) |
| GitHub Actions — Release | Publication to the Marketplace on released/prereleased GitHub releases | [`release.yml`](../.github/workflows/release.yml) |

The first three entries are the automated commit gate. Manual UI tests, scheduled CodeQL analysis and release publication are not prerequisites expected to run for every commit. CodeQL workflow success means that the analysis completed successfully; it does not mean that there are no outstanding security findings.

```mermaid
flowchart TD
    C["Main push or PR targeting main"] --> T["Travis: script tests and plugin tests"]
    C --> B["GitHub Actions: Build"]
    C --> Q["GitHub Actions: CodeQL Advanced"]
    T --> G{"Travis: all required results confirmed?"}
    B --> G
    Q --> G
    G -->|All pass| P["Travis passes"]
    G -->|Any fails or cannot be confirmed| F["Travis fails"]
```

## How the gate works

[`scripts/wait-for-github-actions.py`](../scripts/wait-for-github-actions.py) is a small, Python-standard-library-only client of the [GitHub Actions workflow runs API](https://docs.github.com/en/rest/actions/workflow-runs). The script does not run GitHub jobs itself or change their status. It is called in the Travis `script` phase, not an `after_success` or notification hook, so a non-zero exit status fails the actual Travis build.

```bash
python3 -B -m unittest discover -b -s scripts/tests -p test_github_actions_gate.py
python3 -B -m unittest discover -b -s scripts/tests -p test_travis_gradle_retry.py
python3 -B scripts/run-travis-gradle-tests.py && python3 scripts/wait-for-github-actions.py
```

The automated CI scope is pushes to `main` and pull requests targeting `main`. The required GitHub workflows have matching push and PR triggers.

- For a push, the script uses `TRAVIS_COMMIT` and the `push` event. This is the actual commit being tested, not whichever commit most recently passed on main.
- For a PR, it uses `TRAVIS_PULL_REQUEST_SHA` (the source HEAD, rather than Travis's synthetic merge commit), the source repository and branch, and the PR number when the API supplies that association. Fork workflow runs may omit PR associations. The matching source identity and SHA still have to agree.
- For each required workflow, the latest matching run/attempt must have status `completed` and conclusion `success`. Other commits, push/PR events, branches, scheduled runs and older successful attempts cannot substitute for the required result.
- If a matching run has not yet appeared or is still running, the script prints its current status and polls every 90 seconds, for up to 20 minutes after the Travis plugin tests pass. A completed non-success conclusion fails immediately. Missing runs, network errors and rate limits are retried within the bounded wait; inability to confirm success fails the gate.

The gate matches PR head identity, not necessarily identical synthetic merge commits if the target branch moved between the two services' runs. For pre-merge protection, require the Travis check and branches to be up to date in GitHub's branch protection/ruleset. The definitive main-branch gate checks the actual merged commit. These repository settings are a maintainer configuration recommendation, not something the script changes.

## Why Travis was streamlined

On 2 December 2026, Travis build **#1476** (`bc563383`) reported `No space left on device` at the end of cache storage. Its plugin packaging and all three compatibility checks succeeded; one of 1,952 plugin tests failed (`HarnessToolbarStateTest`). The disk error and assertion failure are separate findings, not proof that the disk error caused the test failure.

The historical Travis configuration restored the entire Gradle cache, immediately removed it, ran a separate dependency-resolution task, built the plugin ZIP, ran tests and ran the compatibility verifier, before archiving the cache again. The log recorded roughly 15.6 minutes for dependency resolution, packaging and verification combined, on top of the test duration and cache transfer/storage costs. The verifier alone reported 1.40 GB of downloaded plugin dependencies.

A cold build must obtain substantial IDE distributions: the baseline compile/test SDK (2024.3.7), the optional native MCP compilation SDK (2026.2.2), and, when running the full verifier, the configured oldest and newest compatibility targets. Exact versions are defined in [`gradle.properties`](../gradle.properties), [`build.gradle.kts`](../build.gradle.kts) and [`native-mcp/build.gradle.kts`](../native-mcp/build.gradle.kts), not this historical example. Local Gradle measurements showed 7.1 GB for just two extracted IDE distributions; this indicates the scale, not measured peak use on Travis.

The new configuration:

- Caches only `$HOME/.gradle/wrapper/`, not the multi-gigabyte Gradle artifact/IDE transform cache or unused Maven caches.
- Removes the unconditional Gradle cache deletion and the redundant `dependencies` invocation. Normal Gradle dependency resolution still downloads what the test task needs.
- Runs `test`, leaving the expensive packaging/archive audit and three-version verifier to their dedicated GitHub jobs. Those checks remain mandatory through the gate.
- Runs Gradle with `--no-daemon --console=plain` and records `df -h`, `df -i` and directory sizes before/after the test workload. `after_script` diagnostics remain available even on test failure.

Build **#1495** (`41242768`, 8 December 2026) failed before any Gradle task ran because Maven Central returned HTTP 429 while resolving the Kotlin Gradle plugin classpath. This is independent of the restart-dialog code and not a plugin test failure. The [Travis Gradle retry script](../scripts/run-travis-gradle-tests.py) streams the original Gradle log and retries only that specific configuration/dependency-resolution rate limit, once after 60 seconds and again after 120 seconds if necessary. It reuses downloads from the current job, retains the wrapper-only cache, and returns the final non-zero status if the rate limit persists or a different error occurs. Compilation/test failures, missing artifacts, and disk errors are not retried. GitHub workflow confirmation still requires a successful Gradle test run.

A one-time clearing of the old IkasanStudio cache in the Travis UI is recommended when adopting the smaller cache definition. Do not delete other projects' caches or local developer IDE caches. The wrapper-only cache trades repeated dependency downloads for less archive transfer and disk pressure. Waiting for GitHub uses little CPU and disk but still occupies one Travis worker slot; the timeout bounds that cost, which matters when multiple Ikasan repositories share the worker pool.

## Configuration and recovery

No additional credential is normally needed for the public repository. If shared anonymous GitHub API rate limits become a problem, a maintainer can configure an optional masked `GITHUB_ACTIONS_READ_TOKEN` in Travis with repository Actions read access only. Never commit the token, print it, grant write scopes merely to poll workflow status, or expose it to untrusted fork builds.

| Symptom | Action |
| --- | --- |
| Maven Central HTTP 429 during Gradle configuration | The bounded retry script waits and retries; if all attempts fail, restart the build after the rate limit clears. Do not change dependency versions to work around throttling. |
| Travis plugin tests fail | Inspect the test report and fix the actual failure. The `&&` prevents a failed test task from reaching the GitHub gate. |
| A required GitHub workflow fails or is cancelled | Follow the workflow URL printed in the Travis log; resolve the failure and rerun the affected workflow, then restart the matching Travis build. |
| Gate times out while GitHub is running | Inspect both workflow runs for the exact commit and their queue status. Once they finish, restart the corresponding Travis build; do not bypass the gate. |
| GitHub status cannot be confirmed | Check API availability, rate limits, repository accessibility, event/SHA matching and workflow triggers. Missing evidence is a failure, never a pass. |
| `No space left on device` | Inspect before/after filesystem blocks and inode counts, then the reported Gradle cache, wrapper, test sandbox and build sizes. Check whether an old large cache was restored. |

If workflow filenames, CI triggers or gating requirements change, update both the gate's required-workflow list and this policy. Keep `success` as the only passing conclusion. Never mark a failed or unconfirmed required check green to save CI time.

## Verification evidence (3 December 2026)

Local validation passed:

- Travis YAML parsing and shell syntax checks.
- Gradle test task dry-run: no plugin packaging, searchable-options build or compatibility verification task is included.
- Seven [quality-gate regression tests](../scripts/tests/test_github_actions_gate.py), covering success, different non-success conclusions, missing/pending runs, API errors, timeout, latest run/attempt selection, successful polling, PR identity and invalid context.
- Alignment of both required GitHub workflow triggers with the Travis scope.

These tests use simulated workflow results. The first real Travis/GitHub run with the revised configuration must still demonstrate end-to-end success, correct failure propagation and disk-use improvement. Compare its timing and disk diagnostics with build #1476; do not treat the historical verifier success as certification of a new candidate.

### First revised Travis run

Build **#1485** (`8b63fac3`, 3 December 2026) finished in 15m 24s rather than the previous 39m 27s. No disk-exhaustion error was shown; disk usage itself was folded in the Travis job log, so exact peak usage is not established. The seven gate script tests passed, but root tests reported 1 failure out of 1,964 (`HarnessToolbarStateTest`, disabled-icon identity). The live workflow gate was correctly not reached because the Gradle test task failed. The assertion was reproduced locally without `DISPLAY`: IntelliJ's icon loader returns the original icon until activated. The regression now explicitly activates the icon loader for the assertion and restores its prior state.

The same commit's [GitHub Build run](https://github.com/ikasanEIP/IkasanStudio/actions/runs/47096934106) passed packaging/archive, Qodana and compatibility verification, but the Test job failed on `HarnessToolbarStateTest` and `SftpHarnessRunExtensionTest`. The [CodeQL run](https://github.com/ikasanEIP/IkasanStudio/actions/runs/47096933961) passed. A live, unauthenticated read-only API query using the gate code correctly matched those two results by full commit SHA and push event. The application-path helper now falls back to the project filesystem path when there is no initialized IDE application/VFS, allowing standalone launch tests to run independently of test order. The stopped-harness assertions also verify the specific launch-rejection message.

All seven focused Java tests (toolbar state, FTP launch and imported roots) passed without a display, as did the seven Python gate tests. Expected simulated-failure output from the Python tests is buffered unless a test actually fails; Gradle now prints full exception details for failing root tests. An initial full local headless run was interrupted during shutdown. A repeat using a clean isolated sandbox and no graphical display completed successfully: 1,965 tests, 0 failures, 0 errors and 0 skipped. End-to-end gate success remains to be verified on a subsequent Travis build.
