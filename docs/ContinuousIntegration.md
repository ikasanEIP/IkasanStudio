# Continuous integration with GitHub Actions

Open [Build runs](https://github.com/ikasanEIP/IkasanStudio/actions/workflows/build.yml) and select the run for your commit or pull request. **Quality gate** is the single check to require for merges into `main`. On a push to `main`, also check that **Release draft** succeeded before using the draft.

## What runs

[Build](../.github/workflows/build.yml) runs on pushes to `main` and pull requests targeting `main`. A newer push supersedes the in-progress run for the same branch or pull request. The gate uses the job results from that run. It needs no API token, polling or second CI service.

| Job | What it checks | Where to look |
| --- | --- | --- |
| Build | Gradle wrapper, plugin packaging and `verifyReleaseArchive` | Plugin artifact and `release-archive-audit` |
| Test | CI runner tests, standalone headless build, Maven meta-pack example and archetype, upgrade verifier, V4 and V5 kit preparation, reproducible pack builds, application generation and root `check` | Failed step and `tests-result` when Gradle test reports exist |
| Inspect code | Qodana inspections | Qodana results in the run |
| Verify plugin | IntelliJ Plugin Verifier against the configured IDE versions | `pluginVerifier-result` |
| CodeQL | Actions and Java/Kotlin analysis | Each analysis job and the repository's code scanning results |

Build and CodeQL start in parallel. Test, Inspect code and Verify plugin depend on Build. **Quality gate** runs even if a dependency fails. All five jobs must succeed. A failure, cancellation, skipped job or missing result prevents a passing gate. The gate lists each result in its log. An entire run cancelled by a newer push may end before the gate runs.

[CodeQL Advanced](../.github/workflows/codeql-analysis.yml) is a [reusable workflow](https://docs.github.com/en/actions/how-tos/reuse-automations/reuse-workflows) called from the same revision as Build. The Java/Kotlin analysis compiles under JDK 17 so CodeQL sees Lombok-generated methods. CodeQL also runs independently on Sundays at 17:39 UTC. A scheduled scan cannot satisfy a commit check. A successful scan confirms that analysis completed. Review any alerts separately.

## Releases and manual checks

Only a push to `main` that passes the gate can prepare a draft. Pull requests cannot create drafts. The draft job runs after the gate and can still fail the overall Build workflow. Publishing a release or prerelease starts [Marketplace publication](../.github/workflows/release.yml). Keep signing and publishing credentials in the release workflow. Never publish to test CI.

[Run UI Tests](../.github/workflows/run-ui-tests.yml) remains manually triggered. Follow [release-candidate verification](ReleaseCandidateVerification.md) for manual checks and release evidence.

## Reproduce a failure

Use JDK 17 to launch Gradle and run the relevant commands from the repository root. The Gradle toolchains and the IntelliJ test runtime are configured by the project.

```bash
python3 -B -m unittest discover -b -s scripts/tests -v
./gradlew -p headless test
./gradlew check
```

Root `check` includes the plugin tests, headless checks, meta-pack BOM resolution and help URL validation. The latter checks require network access. Run a failing plugin test in isolation with `./gradlew test --tests 'fully.qualified.TestClass.testMethod'`. Local reports are in `build/reports/tests/test/` and `headless/*/build/reports/tests/test/`. See [engine and meta-pack testing](TestingEngineAndMetaPacks.md) for focused suites. The Test job in [build.yml](../.github/workflows/build.yml) contains the additional Maven, Python and kit commands.

- **A job failed.** Open the first failed step. Fix the cause and push the change. For a confirmed temporary service failure, use **Re-run failed jobs** in GitHub Actions and check the new result for the same revision.
- **Gradle configuration was rate limited.** The Test job uses [ci-gradle.py](../scripts/ci-gradle.py) for standalone headless tests and root `check`. It retries only a Maven Central HTTP 429 during root project configuration before tasks start, after 60 and 120 seconds. A successful Gradle exit is still required. Compilation and test failures stop immediately.
- **A runner ran out of space.** Inspect the Test job's disk and inode summaries. IDE distributions and Gradle transforms can use several gigabytes. Inspect code and Verify plugin already free runner space before checkout.
- **Quality gate is missing.** Check the event, target branch, commit and any pending approval for a fork. A superseded run can be cancelled. Only the current run counts.

## One-time repository migration

1. Run this workflow on a pull request targeting `main`. Check both CodeQL languages, the five required job results and **Quality gate**. Confirm that **Release draft** was skipped. After the merge, check the `main` push and its draft.
2. For merge enforcement, a repository administrator can require **Quality gate** from GitHub Actions in the [rules for `main`](https://github.com/ikasanEIP/IkasanStudio/settings/rules). Select the check shown by the successful run. Remove any previous Travis requirement, such as `Travis CI - Branch`, in the same change. Keep other rules intact. See [required status checks](https://docs.github.com/en/repositories/configuring-branches-and-merges-in-your-repository/managing-protected-branches/about-protected-branches).
3. In [Studio's Travis settings](https://app.travis-ci.com/github/ikasanEIP/IkasanStudio/settings), disable [branch and pull request builds](https://docs.travis-ci.com/user/pull-requests) and any scheduled builds for this repository. Removing the YAML file alone leaves the integration connected.
4. Remove **ikasanEIP/IkasanStudio** from the [Travis CI GitHub App's repository access](https://docs.github.com/en/apps/using-github-apps/reviewing-and-modifying-installed-github-apps) where possible. If the app covers the whole organisation, keep the other repositories connected and use the per-repository controls. Retire Studio-specific credentials once their owners confirm they are unused. The GitHub gate needs no Travis, Maven publishing or GPG credentials.
5. Confirm that a subsequent change runs only GitHub Actions and that no retired check remains pending.
