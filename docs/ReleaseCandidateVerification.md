# Release-candidate verification

For release ownership, Marketplace submission and the route from public beta to 1.0, see the
[Marketplace release plan](MarketplaceReleasePlan.md).

Do not equate a successful build or Plugin Verifier result with an installation or project-workflow test. Keep the candidate ZIP, its SHA-256, reports, IDE builds, runtimes and manual results together.

After Marketplace approval, also verify installation of the published version through its intended channel or hidden listing link, following [Installation](Installation.md). Confirm that the downloaded version matches the approved candidate. ZIP installation alone does not verify listing visibility or channel setup.

## Evidence for a release decision

Automated and manual checks provide complementary evidence for the same candidate. Keep the archive hash with the results so a later rebuild is not mistaken for the tested artifact.

```mermaid
flowchart TB
    C["Candidate commit and plugin ZIP<br/>Record SHA-256"] --> A["Automated checks<br/>Tests, archive audit, binary verification"]
    C --> M["Manual checks<br/>Install, upgrade, workflows and uninstall"]
    A --> R["Review evidence and outstanding issues"]
    M --> R
    R --> D{"Ready for maintainer sign-off?"}
    D -->|"No"| F["Fix issues and verify a new candidate"]
    F --> C
    D -->|"Yes"| P["Explicit publication decision"]
```

This is the verification process, not an automatic publication pipeline. A successful verifier result alone is insufficient for sign-off.

## Repeatable automated gates

```bash
./gradlew -p headless cleanTest test
./gradlew cleanTest test buildPlugin verifyReleaseArchive verifyPlugin
```

The standalone build tests the engine and packaged component libraries with the Java 17 toolchain. The plugin test task uses IntelliJ's configured test runtime. The supported IDEs require their bundled JetBrains Runtime; Java 17 is the compilation/headless-engine requirement, not a replacement IDE runtime.

`verifyReleaseArchive` inspects the actual ZIP and nested JARs. It compares every runtime resource with the source tree, including each supported pack's templates and icons, checks the plugin metadata and dependency declarations, checks Studio class-file compatibility with Java 17, rejects bundled test frameworks, and verifies inclusion of `LICENSE.txt`. Root-level meta-pack authoring documents are not runtime resources. The report inventories embedded third-party licence/notice entries; review dependencies without embedded notices before publication, including the separately supplied Ikasan libraries.

Reports:

- `build/reports/tests/test/` and `headless/*/build/reports/tests/test/`
- `build/reports/release/archive.json`, including candidate SHA-256 and library inventory
- `build/reports/pluginVerifier/`, with a separate verdict for every IDE

### Travis as the automated CI gate

Travis is the team's final automated quality gate. It runs the plugin tests and requires the matching GitHub Build and CodeQL Advanced workflows to succeed. See [Continuous integration](ContinuousIntegration.md) for CI responsibilities, commit matching, resource savings, timeout and recovery behaviour, and verification evidence.

CI runs the archive audit during the Build job. The verifier checks these explicit boundaries, configured in `gradle.properties`:

| Role | IDE |
| --- | --- |
| Oldest declared release (build 242) | IDEA Community 2024.2 |
| Compilation target | IDEA Community 2024.3.7 |
| Newest pinned stable release | Unified IDEA 2026.3.1 (IU distribution) |

Before each candidate, check JetBrains' stable releases and update `verificationNewestIde`. For a local exact matching IDE distribution, use `-PverificationOldestIdePath=/path/to/ideaIC` and/or `-PverificationNewestIdePath=/path/to/ideaIU` to avoid downloading it again; the verifier validates the pinned version and product. An absent `until-build` is not evidence of future compatibility. Keep the oldest target aligned with `pluginSinceBuild`. Do not suppress verifier failures just to pass the gate. Ordinary deprecations must be recorded and scheduled for maintenance; internal API and binary compatibility failures block the automated gate.

References: [Plugin Verifier configuration](https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html#verify-plugin), [IDEA 2026.3.1 release notes](https://youtrack.jetbrains.com/articles/IDEA-A-2100662783).

## Isolated startup smoke test

Use a new directory for every clean-profile run; never point this at the developer's normal IDE profile.

```bash
./gradlew buildSearchableOptions --rerun -PstudioSandboxDirectory=/tmp/ikasan-studio-rc-new-profile
```

This starts the target IDE headlessly, loads the plugin and traverses its settings UI. Verify the log records `Loaded custom plugins: IkasanStudio`, the expected runtime, and no Studio-attributed errors. The log is below `<sandbox>/ikasanstudio/IC-2024.3.7/log/idea.log`. This is a startup/settings check only.

For interactive project checks with a separate sandbox:

```bash
./gradlew runIdeInternal -PstudioSandboxDirectory=/tmp/ikasan-studio-rc-interactive
```

## Manual installation and workflow evidence still required

For both release boundaries, use an isolated user profile and record OS, IDE build, JBR, candidate hash, previous version/hash for upgrade, tester and result. Exercise the real Plugins UI; copying files into a sandbox is not evidence that Install from Disk, Upgrade or Uninstall works.

1. **Clean installation:** start without Studio, install the candidate ZIP from disk, restart if requested, check Settings and Tools actions, then create an ordinary Maven Java project using Studio setup (no Ikasan archetype or prior Studio project), reach a usable canvas and add a flow.
2. **Upgrade:** install the previous candidate/released ZIP first, configure projects and settings, then install the new candidate. Verify models, user source, settings and deliberate editor-tab closure survive. Use distinct recorded versions; reinstalling the same ZIP does not test upgrade.
3. **Every pack:** open the item 2 golden projects for each manifest present in the archive report (currently V3.3.9, V4.1.6 and V5.1.0). Allow Maven import/indexing to finish. Exercise property confirmation, generation, Run/Debug, Blue Console, routers and the relevant harnesses. Record generated-project JDK requirements from each pack rather than assuming every generated application uses Java 17.
4. **Uninstall:** stop owned executions/harnesses, uninstall through Plugins and restart if requested. Confirm actions/settings are gone, user projects and implementation files remain, and no Studio-owned processes remain. Reinstall and reopen the saved projects.
5. **Clean machine/profile:** repeat without existing Studio settings or plugin state. Record whether Maven caches and external tools were also clean; a fresh IDE profile does not imply an empty Maven cache.

Run the threading, multi-project and harness checks in [MarketplaceReleaseManualChecklist.md](MarketplaceReleaseManualChecklist.md) as well. Attach the item 2 suite's results from its actual branch/checkout; do not infer those results from unit or packaging tests.
