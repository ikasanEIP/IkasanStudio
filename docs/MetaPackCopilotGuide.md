# Using Copilot to create or update an Ikasan Studio meta-pack

For a **new pack**, choose a starter in the [developer handover](CustomMetaPackHandover.md).
Build it unchanged, give the new pack a unique ID and prove one representative component
before expanding the catalogue. In the offline kit, start with `python verify.py` at the kit root.

For an **existing pack**, [join the existing team](CustomMetaPackHandover.md#join-an-existing-pack).
Start with the pack's `HANDOVER.md` and use the team's tested baseline to reproduce one
component. Compare with the latest guidance for the same Ikasan release before proposing
an upgrade. Keep private source, credentials and build logs within their authorised boundaries.

## Existing pack repositories

[Prepare the team handover](CustomMetaPackHandover.md#hand-over-an-existing-pack) once.
Put this standing instruction in the pack's `AGENTS.md` and `.github/copilot-instructions.md`
alongside existing rules. Link `HANDOVER.md` from the README so people can find it even
when their assistant cannot load repository instructions automatically.

> Read HANDOVER.md at the pack root first. Use its tested toolchain, private dependency
> sources and fixture. Never assume access to earlier chats or another developer's cache.
> Check the working tree and preserve existing changes. Keep private data on approved
> systems and leave public Studio sources unchanged.
>
> Before starting pack development or a review, read `docs/MetaPackCopilotGuide.md` and
> `docs/CustomMetaPackHandover.md` in the current local IkasanStudio checkout. Record
> the Studio commit in the work summary. With only an offline kit, use the same manuals
> under `reference/` and the `studioCommit` in `build-receipt.json`. Flag missing evidence
> and differences from the installed toolchain before editing. Preserve the pack ID,
> private components, customisations and developer changes.

## A prompt for reviewing an existing pack

> Review this pack against the matching Studio baseline. Leave files unchanged for this review.
> Identify the runtime, application JDK, pack ID and revision, generator API and actual versions
> of the generator, test kit and plugin. Compare the manifest, templates, descriptors, tests
> and a generated application with the guidance below. Trace one component from the palette
> through Java construction, Spring registration and configuration to the deployed application.
> For each difference, show the file and evidence, explain the effect, identify who owns the
> fix and propose the smallest change and test. Separate intentional customisations from
> defects and obsolete workarounds. List anything you cannot verify and the specific input
> needed. Preserve the pack identity and existing developer work.

## Decide where each change belongs

| Owner | What to check |
| --- | --- |
| Meta-pack | Runtime and Java versions, dependency pins, component metadata, templates, documentation, supported deployment profiles and defaults for **new** projects. |
| Studio | Workspace paths, Maven assembly, regeneration, import, file protection and model migration. Report missing capabilities with a minimal example before adding a pack-specific workaround. |
| Application developer | Business code, per-instance names, factory arguments, shared properties, tests and reviewed changes to existing modules. |
| Deployment team | Artifact selection, deployment name, service settings, secrets, launch commands and the actual CI environment. |

## Check compatibility before editing

- Record the upstream revision and intentional differences. Keep an existing pack's ID
  and component identities. Advance the pack revision and corresponding artifact version
  when publishing changed content. Test revision adoption on a copy of a saved project.
- Use matching `studio-generator`, `studio-test-kit` and Studio plugin builds. A reused
  `0.1.0-SNAPSHOT` version alone cannot identify the build. Check the kit's
  `build-receipt.json` and refresh stale local artifacts from the matching build.
  If the API 8 artifacts are missing or stale, [prepare the offline kit](CustomMetaPackHandover.md#restricted-network--vdi-authoring-kit)
  from the Studio checkout with `python downloads/prepare_kit.py v4 <new-folder>` or
  `v5` for Ikasan 5. Use the kit location in the pack's `.mvn/maven.config`.
  Run `mvn clean package` for an IDE JAR and `mvn clean verify` for full pack checks
  from the configured pack root on JDK 17. For an older project or a kit upgrade,
  [preview the Maven changes](../tools/metapack-authoring-kit/content/docs/MAVEN_SETUP.md).
  Keep approved checksums until the team has reviewed the new tooling. Avoid
  installing mutable snapshots into the global Maven cache. Report missing private coordinates separately.
  Changing the API number alone cannot upgrade an older pack.
- Keep the pack JAR resource-only. Use Java for generated code and tests. Check the
  [authoring guide](../src/main/resources/studio/metapack/METAPACK.md), schemas and
  [compliance requirements](../src/main/resources/studio/metapack/METAPACK_COMPLIANCE.md).
  In the kit, also use `docs/GENERATION_RULES.md` and `docs/ACCEPTANCE.md`.

## Rebuild or change the pack revision

Use [the kit's Maven guide](../tools/metapack-authoring-kit/content/docs/MAVEN_SETUP.md#repeatable-builds-and-coordinated-versions)
from the pack checkout. Run `pack.py check` and `pack.py reproduce --offline` using the
prepared kit. Resolve missing dependencies through approved settings. Record the JAR
SHA-256. Keep the revision for unchanged bytes. Re-selecting an identical external
JAR in the matching Studio plugin leaves the installation and any restart requirement
unchanged. Investigate a nonrepeatable build before changing any version.

For changed bytes that will be installed or shared, preview `pack.py set-version <target>`
using the team's chosen revision. Review the affected POM, manifest and fixture locks
before repeating with `--apply`. Reapplying the same target makes no changes. Check for
custom filenames or additional fixtures, run `mvn clean verify` and re-run acceptance.
Leave application project locks to Studio's adoption workflow. Include the commands
and approved tooling pins in the private handover.

## Prove one component in a scratch application

Use the [generated application check](../tools/metapack-authoring-kit/content/docs/APPLICATION_ACCEPTANCE.md) in a prepared authoring kit.
Run `python verify_application.py --generate-only --output preview` to create a fresh Studio
project without IntelliJ. Use `--pack-jar` and `--model` for your own component. Omit
`--generate-only` to build and inspect its deployment ZIP. Select the application cache
with `--repository`. When authorised, use `--resolve --check-offline` once to provision
dependencies and prove the build repeats offline. Add `--runtime` with `--file-probe` for
JSON receipts or `--probe` for a reviewed custom test. Use `--shell-launch` to test a
packaged Shell script. Keep build, delivery, launcher and real CI evidence separate.
If `verify_application.py` or a flag is missing, check `--help` against the latest guide.
Prepare a fresh kit or use `downloads/prepare_kit.py` with `--upgrade` on the existing
kit. The previous kit and its local work stay in a backup. Keep the pack checkout intact.
An older API 8 kit can predate this command. Do not use a public fixture result as
evidence that private dependencies were packaged. Use `--require-library NAME.jar`
and compare the recorded hash with the approved artifact.

1. **Construction and wiring.** Check public signatures and Spring registration in the
   resolved runtime library. Declare compile dependencies through the component's
   `jarDependencies`. Verify the concrete type, bean name or alias and any qualifier.
   Reuse an auto-configured factory. For an imported call, preserve the owning flow's
   argument values and order, including suffixes and prefixes. Test two instances with
   different settings. Record the missing evidence if a call cannot be resolved.
2. **Regeneration.** Check the [workspace layout](ProjectLayout.md). In new projects
   `jar/pom.xml` compiles sibling `generated/src/main/java` and `jar/src/main/java`.
   Regenerate and confirm an edit in the developer tree survives. Preserve the saved
   model and `ikasan-studio.properties`. [Adopted modules](ExistingModuleAdoption.md) also retain
   `ikasan-studio-flow-owners.json`, their original launch path and their own assembly.
   Verify those separately. Keep older Studio projects in their existing layout.
3. **Configuration.** Trace a safe test property from generated `application.properties`
   through `config/<name>.properties`. Compare **Project defaults** with **local**,
   which can add `jar/src/test/resources/<name>-override.properties` followed by
   Git-ignored `config/local/local-execution-overrides.properties`. Check the value
   received by the component. Keep placeholders intact and report unresolved values.
   New local test overrides use `persistence.dir=./jar/persistence` from the workspace root.
4. **Packaging.** Check the [API 8 distribution settings](../src/main/resources/studio/metapack/METAPACK.md#distribution-profiles-generator-api-8).
   Both current offline starters default to `IKASAN_SHELL_CONFIG_SERVICE` for service-based
   deployment. Bundled V4 and V5 default to file-based `IKASAN_SHELL`. Choose the profile
   the deployment actually uses. Supply optional environment files via the pack's
   `distribution/bin/` and leave the stock assembly to Studio. For Shell, inspect
   `distribution/target/<deployment>-distribution-<version>.zip` and its
   `<deployment>-<version>/lib/<deployment>-<version>.jar`. Check the launchers, required
   libraries, settings source and exclusion of test and private overrides against CI.
5. **Execution.** Run `mvn clean verify` in the pack repository on JDK 17. Only edits
   inside the kit's `starter/` use `python verify.py --build-only` from the kit root.
   Install the reviewed pack and run
   `mvn clean verify` from the scratch application root with JDK 17 for Ikasan 4.1.6 or
   JDK 25 for 5.1.0 or 5.2.1. Start the built distribution, confirm each expected flow runs once,
   verify delivery, wait for idle readiness and verify a second delivery without restarting.

Report pack validation, application build, runtime delivery and CI results separately.
Mark unavailable services or private dependencies as unverified. The offline migration
comparison covers bundled V3.3.9 ↔ V4.1.6 and V5.1.0 → V5.2.1. It cannot certify a custom pack or a deployment.
