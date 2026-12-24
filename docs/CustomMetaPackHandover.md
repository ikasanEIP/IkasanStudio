# Custom meta-pack developer handover

## Start here

| Your task | Start here |
| --- | --- |
| Join a team that already has a pack | [Open the existing pack](#join-an-existing-pack) |
| Prepare an existing pack for colleagues | [Set up the team handover once](#hand-over-an-existing-pack) |
| Create an independent pack | [Choose a starter](#create-a-new-pack) |

**Keep the two repositories separate.** Studio publishes generic tooling, instructions and
public examples. Keep private source, libraries, descriptors, templates, models, settings,
probes, reports and team instructions inside the approved environment. Use only an approved
assistant for private work. Reproduce public Studio issues with public classes and synthetic
data. Keep private screenshots and logs inside the organisation.

## Join an existing pack

Start in the team's pack checkout. Keep its identity, history, components and build.
The kit's `starter/` and `samples/` are public examples. Leave the pack checkout intact.

1. Read the pack's `HANDOVER.md`, `README.md`, `AGENTS.md` and
   `.github/copilot-instructions.md`. If the team uses another entry file, follow its
   README. Use the team's tested Studio revision and dependency sources. Review any
   newer guidance separately before changing the approved baseline.
2. [Prepare the matching kit](#restricted-network--vdi-authoring-kit) or use the verified
   team kit. Check the receipt and archive hashes. Build the **pack's own POM** on JDK 17
   with `mvn clean package` from its configured root. Use `mvn clean verify` for
   installer checks. See [Maven setup](../tools/metapack-authoring-kit/content/docs/MAVEN_SETUP.md)
   for older projects. `verify.py --build-only` builds only the kit's `starter/`.
3. Run the **team's fixture** with the newly built JAR, saved model and approved library.
   Use the team's script or follow [application acceptance](../tools/metapack-authoring-kit/content/docs/APPLICATION_ACCEPTANCE.md).
   Check `report.json` for the intended pack ID, revision, JAR hash and `supplied-model`.
   The default public flow cannot verify a private component.
4. Trace one working component from its descriptor through generated Java, Spring wiring
   and tests. Use the [component checklist](MetaPackCopilotGuide.md#prove-one-component-in-a-scratch-application).
   Re-run the relevant checks after changes. Record gaps in the pack repository.

A new assistant session can start with this request once the team handover is in place.

> Read HANDOVER.md in this repository and follow its first-run instructions using the
> approved local tools. Check the working tree first. Reproduce the existing component
> test before proposing changes. Report each result, missing prerequisite and responsible
> team. Preserve existing work. Do not edit tracked files, publish or push during setup.

## Hand over an existing pack

The maintainer preparing the first team branch can give this request to an approved
assistant in the **private pack checkout**. Complete the [team handover template](MetaPackTeamHandoverTemplate.md)
only in that repository.

> Read the team's existing instructions and acceptance notes. Inspect the working tree,
> POM, manifest, tests, scripts and recorded results. Use the team handover template
> linked here to create or update HANDOVER.md at the pack root. Preserve existing rules.
> Replace examples with tested, repository-relative commands and team-owned access
> instructions. Flag unknowns with the responsible role. Point README.md, AGENTS.md and
> .github/copilot-instructions.md at HANDOVER.md. Check for dependencies on a developer's
> machine, prior conversations or local Maven installs. Show the proposed file list and
> outstanding checks. Leave the pack logic, revision and remotes unchanged. Do not commit
> or push.

**Before sharing a development branch**, confirm the Git root, internal destination and
branch. Use `git status --short --branch --untracked-files=all`, `git diff` and
`git diff --cached`. Review the commits being shared as well. Check that Git includes
hidden instructions and all required fixture files. Exclude credentials, machine paths,
generated workspaces, caches and binaries. Keep private runtime implementations in
their own library repository. Follow the team's review process and record open checks
alongside the results already obtained.

**Test the handover** with another developer, a clean clone of that branch, a fresh
assistant session and a separate application cache. Give them just `HANDOVER.md`.
Have them reproduce a positive run and a controlled failure without the first developer's
machine or chat. Fix missing steps in that file. A development branch can be shared for
this exercise while deployment checks are pending. Record actual Shell launch, service
integration and CI deployment separately before claiming compatibility with those environments.

## Create a new pack

The [meta-pack Copilot guide](MetaPackCopilotGuide.md) includes a review prompt
and a checklist for testing one component through deployment.

Choose the Ikasan release your components run against. Both Maven starters use **JDK 17** for pack development. The generated application uses the JDK in the table.

| Target | Starting point for a new pack | Application JDK |
| --- | --- | --- |
| Ikasan 4.1.6 | [ExampleIkasan4](../ikasan-studio-ancillary/example-metapack/README.md) includes a runtime library, three components and a scheduled sample flow. The [Maven archetype](../ikasan-studio-ancillary/README.md#build-the-meta-pack-starter) creates the same project. | 17 |
| Ikasan 5.1.0 | Use the [V5 kit](../downloads/metapack-authoring-kit-v5/README.md). Its `VdiExampleIkasan5` starter uses the bundled V5 baseline. The separate [ExampleIkasan5](../ikasan-studio-ancillary/ikasan5-metapack/README.md) demonstrates installation using an older API 3 baseline. | 25 |

### Start your pack repository

- **Ikasan 4.1.6** — Copy the whole `ikasan-studio-ancillary/example-metapack/` directory
  into a new repository, excluding Maven `target/` directories, or use the meta-pack
  archetype above. Keep both `example-runtime/` and `example-pack/` for the first build.
- **Ikasan 5.1.0 or offline development on either release** — [Prepare the kit from your Studio checkout](#restricted-network--vdi-authoring-kit).
  Copy its verified `starter/` including `.mvn/` and excluding `target/` directories.
  [Configure the copy](../tools/metapack-authoring-kit/content/docs/MAVEN_SETUP.md) from its new root.
  Keep the extracted kit available for offline builds.
  Both starters use API 8 for [distribution profiles](ProjectLayout.md#distribution-profiles).

Keep `AGENTS.md` and the hidden `.github/copilot-instructions.md` in the pack repository.
Point Copilot at your local IkasanStudio checkout if you have one. After pulling updates,
Copilot can consult the current manuals there. A pull leaves instructions in a separate
pack repository unchanged. For an existing pack, merge the [standing guidance](MetaPackCopilotGuide.md#existing-pack-repositories)
into your own instructions once and keep your private rules.

### First milestone

1. Build the unmodified example. Follow the [V4 Maven build](../ikasan-studio-ancillary/example-metapack/README.md#build) or prepare the offline kit. The preparation command runs `verify.py` for you. Read the extracted README and open `starter/` in IntelliJ.
2. [Install the pack JAR](#install-into-studio), restart IntelliJ and select the example in a scratch project. Try the sample model. Choose **Studio Standalone** for a local demo without a configuration server.
3. Give a new pack its own ID and Maven coordinates. Keep the resource directory, manifest and tests aligned. Reuse the original ID when updating an existing pack.
4. Add one representative component and verify its generated Java, Spring wiring and configuration against the actual runtime library. The kit includes `docs/WORKFLOW.md`, `docs/GENERATION_RULES.md` and numbered Copilot prompts under `.github/prompts/`. Run `mvn clean verify` in your repository. Use `python verify.py --build-only` only for edits inside the kit's `starter/`.
5. Build and run the [generated application](#check-the-generated-application). Check first delivery, idle readiness and a second delivery in the same process before expanding the catalogue.

### Check the generated application

Use the [generated application check](../tools/metapack-authoring-kit/content/docs/APPLICATION_ACCEPTANCE.md) in a prepared authoring kit.
Run `python verify_application.py --generate-only --output preview` to create a fresh Studio
project without IntelliJ. Use `--pack-jar` and `--model` for your own component. Omit
`--generate-only` to build and inspect its deployment ZIP. Select the application cache
with `--repository`. When authorised, use `--resolve --check-offline` once to provision
dependencies and prove the build repeats offline. Add `--runtime` with `--file-probe` for
JSON receipts or `--probe` for a reviewed custom test. Use `--shell-launch` to test a
packaged Shell script. Keep build, delivery, launcher and real CI evidence separate.

The authoring project produces a pack JAR for IntelliJ. Use a separate scratch application to
verify what a developer and CI will receive. Run `mvn clean verify` from that application's
root with the application JDK.

- Studio creates sibling `generated/` and `jar/` directories. Check that `jar/pom.xml`
  compiles both Java trees and resolves the component library. Regenerate after editing a
  stub in `jar/src/main/java/` and check that the edit survives.
- Follow the [settings order](ProjectLayout.md#application-settings-and-local-overrides).
  Give a placeholder a safe default in `config/<name>.properties` and a different value
  in `jar/src/test/resources/<name>-override.properties`. Launch with **Project defaults**
  and then with **local**. Verify which value actually reaches the component on each run.
- Both API 8 VDI starters default to **Ikasan Shell with Configuration Service**. The bundled
  V4 and V5 packs default to file-based **Ikasan Shell**. Check the [ZIP layout](ProjectLayout.md#distribution-profiles)
  for the chosen profile, including the deployment name expected by CI. A local demo
  with **Studio Standalone** leaves the service deployment untested.
- [Enabling Studio on an existing module](ExistingModuleAdoption.md) keeps its original
  assembly and recorded flow owners. Test that build separately. Selecting a pack alone
  does not change its deployment.

## Current position

A teammate can develop and test a complete meta-pack in a separate Java/Gradle repository today, without building or running IntelliJ. The generator and reusable test kit are separate artifacts. The three released official packs are independently versioned, resource-only JARs, although their sources and CI remain in the Studio repository.

| Capability | Current implementation |
| --- | --- |
| Separate generator and test kit | `studio-generator` and `studio-test-kit`; plain Java 17 |
| Independent pack artifacts | `studio-pack-v3`, `studio-pack-v4`, `studio-pack-v5-release` and `studio-pack-v5-2`; revision read from each manifest |
| Separate project consumption | Gradle composite build or locally published Maven artifacts |
| Remote artifact publication | Not configured; requires repository and release setup |
| Custom component overlays / base-pack inheritance | Not implemented; supply a complete pack |
| Installing an external JAR through Studio | Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs… → Install from JAR…; activation after IDE restart |
| Project revision guard | Saved documents record the revision; mismatches block loading until restoration or explicit adoption |
| Managed lifecycle | Updates, removal, cancellation and restoring retained revisions through Manage Meta-Packs |
| Concurrent revisions of the same ID | Not implemented; one active revision per ID in each IDE session |
| Offline project tools | Export includes the saved project’s exact custom pack, with a checked revision/checksum inventory and CLI validate/render commands |
| Runtime certification | Must be performed separately; validation/rendering tests do not establish delivery |

The bundled packs are V3.3.9, V4.1.6, V5.1.0 and V5.2.1 (JDK 25 for V5). The [standalone Ikasan 5.1.0 example](../ikasan-studio-ancillary/ikasan5-metapack/README.md) demonstrates independent installation with its own `ExampleIkasan5` ID. An experimental directory alone does not establish support: it must be wired into packaging, contracts and plugin distribution.

## Recommended scope for the extended tool set

Start by agreeing the exact Ikasan runtime release, Java baseline and custom component Maven coordinates with the Studio maintainer. Use the corresponding official pack as a complete starting point, retaining required shared templates and standard components. Give the custom pack a unique, stable ID such as `AcmeIkasan4`; do not reuse `V4.1.6` or place competing copies of that resource path on the classpath.

There is currently no manifest declaration that means “extend V4.1.6”. Copying a complete pack also creates responsibility for reviewing and carrying forward upstream fixes. Record the source Studio commit and original pack revision in the custom repository, alongside a list of intentional differences. Adding descriptors to a pack is supported; inventing new engine behaviour or unsupported descriptor fields may require coordinated Studio changes.

Use additive component identities. Verify builders, setters, payload types and dependencies against the actual extended tool set. Keep business implementation in runtime libraries or developer-owned stubs; pack JARs should contain metadata, templates and artwork. Generated applications need the runtime libraries in their own Maven dependencies: a dependency of the pack's test project does not add it to generated POMs.

## Restricted-network / VDI authoring kit

After pulling IkasanStudio on the VDI, run **one** command from the checkout root. Choose a new,
short destination outside both repositories. Use Python 3.10+, Maven 3.8.6 or newer Maven 3.x
and JDK 17 for both authoring builds. No Gradle build or Maven Central access is needed.

| Target | Windows command | Generated application |
| --- | --- | --- |
| [Ikasan 4.1.6](../downloads/metapack-authoring-kit/README.md) | `python downloads/prepare_kit.py v4 C:\ik4` | JDK 17 |
| [Ikasan 5.1.0](../downloads/metapack-authoring-kit-v5/README.md) | `python downloads/prepare_kit.py v5 C:\ik5` | JDK 25 |

The command checks the ZIP checksums, API 8 receipt and file inventory, then builds the public
starter offline. Each kit includes the matching development plugin in `plugin/`, generator,
test kit, official baseline, public dependencies, sources, schemas and Copilot guidance.
For a standalone transfer see the download pages or the [kit builder](../tools/metapack-authoring-kit/README.md).

**Everyday build** — From `starter/` or a configured pack root run **`mvn clean package`**
on JDK 17. Run `mvn clean verify` for the full pack checks. For a team checkout prepare
the kit in the relative location recorded in `.mvn/maven.config`, typically a sibling
called `Meta-Data-Authoring-Kit`. The short paths above are examples for standalone use.

**Existing pack** — Keep your repository, ID, configuration and tests. A maintainer can
[preview and apply the Maven defaults](../tools/metapack-authoring-kit/content/docs/MAVEN_SETUP.md)
once with `configure_maven.py`. Commit the reviewed POM and `.mvn/maven.config` together.
Use approved Maven settings to provision extra dependencies in `work/maven-repository`.
Keep `dependency-repository/` pristine. Older snapshots with the same version can contain a
different generator API. For updates, prepare a new directory or close programs using
the kit and run `python downloads/prepare_kit.py v5 C:\ik5 --upgrade` from Studio
(adjust target and path). This verifies the candidate before switching and preserves
the whole old kit in a sibling backup. Re-provision private artifacts in the new caches.
Use this option only on the extracted kit directory. Keep the pack repository separate.
Record the kit's `build-receipt.json` Studio base and ZIP checksums alongside the checkout
revision. A Git pull alone leaves previously extracted kits unchanged.

**Deployment** — Build a representative generated application separately using its application
JDK. For Configuration Service, verify the service-profile ZIP name, contents and the artifact
selector used by your pipeline against [the distribution contract](ProjectLayout.md#distribution-profiles).

The kit contains no private shared components and does not provision future private dependencies or
certify runtime delivery. Private adaptations and packs stay inside work; use Copilot on private code
only under the organisation's approved processing policy. A local IDE is not a local-inference guarantee.

## Maven example and archetype

For a working starter, read [the ancillary build and archetype instructions](../ikasan-studio-ancillary/README.md)
and [the example README](../ikasan-studio-ancillary/example-metapack/README.md).
The maintained Maven example builds a separate runtime library and a complete
`ExampleIkasan4` resource pack. It includes a scheduled greeting flow, contract tests,
compilation of its generated component factory against Ikasan 4.1.6 and installer
validation of the packaged JAR. The archetype generates the same example and builds it
in an integration test. Root coordinates are configurable; rename the documented
example child coordinates and pack ID before publishing your own pack.

This uses build-time assembly from the pinned official pack artifact, rather than
runtime inheritance. Review and release baseline changes deliberately. Application
startup and continued delivery still require separate runtime verification.

## Alternative Gradle pack project

The Maven starter and VDI kits are ready to build. If your team uses Gradle for authoring,
use a Gradle wrapper and JDK 17 in a separate pack repository. This tree describes the
pack source. Studio creates the [application workspace](ProjectLayout.md) separately.

```text
custom-ikasan-pack/
  settings.gradle.kts
  build.gradle.kts
  src/main/resources/studio/metapack/AcmeIkasan4/
    metapack.json
    library/                 # complete category/component descriptors and icons
    templates/               # complete version-specific template set
    distribution/bin/        # optional Shell environment files
  src/test/java/com/acme/AcmePackTest.java
  src/test/resources/samples/model.json
```

For initial development, use a local Studio checkout. Pin and record its commit because the current development artifacts use snapshot versions. In `settings.gradle.kts`:

```kotlin
rootProject.name = "acme-ikasan-pack"
includeBuild("/path/to/IkasanStudio_main/headless")
```

In `build.gradle.kts`:

```kotlin
import groovy.json.JsonSlurper

plugins {
    `java-library`
    `maven-publish`
}
group = "com.acme.ikasan"
val manifest = JsonSlurper().parse(file(
    "src/main/resources/studio/metapack/AcmeIkasan4/metapack.json"
)) as Map<*, *>
version = manifest["packVersion"] as String
repositories { mavenCentral() }
java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(17))
    withSourcesJar()
}
dependencies {
    testImplementation("org.ikasan.studio:studio-test-kit:0.1.0-SNAPSHOT")
    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}
tasks.test {
    useJUnitPlatform()
    systemProperty("java.awt.headless", "true")
}
publishing {
    publications.create<MavenPublication>("library") { from(components["java"]) }
}
```

The composite supplies the test kit and generator; do not add the official pack bundle unless a test explicitly needs it. The custom pack's own main resources are already on its test classpath. No production generator dependency is needed for a resource-only pack. Install JDK 17 locally for this example; unlike the Studio build, this minimal settings file does not configure automatic toolchain downloads.

Alternatively, run `./gradlew -p headless publishToMavenLocal` in Studio, remove `includeBuild`, and add `mavenLocal()` to the custom project's repositories. This explicitly writes to the local Maven repository. Remote consumption needs separately configured publication; these snapshot coordinates are not a promise of a public artifact service.

## Manifest, metadata and tests

Use schema 2 and keep the generator API required by the full baseline. The current starters use API 8 for distribution profiles. Set a `packVersion` such as `0.1.0-SNAPSHOT` and an `id` matching the resource directory. Preserve the exact runtime `ikasanVersion`, Java baseline and BOM contract from the chosen platform. The custom ID does not change the runtime version. Declare justified explicit third-party dependency versions in `compatibilityOverrides` as required by the validator.

Follow [meta-pack authoring](../src/main/resources/studio/metapack/METAPACK.md), the [schemas](../src/main/resources/studio/metapack/schema/) and [compliance requirements](../src/main/resources/studio/metapack/METAPACK_COMPLIANCE.md). Review copied compatibility overrides rather than dropping them or assuming they suit a different runtime.

Create a representative Studio model fixture targeting `AcmeIkasan4`. The model's `version` identifies the pack, not the artifact revision or runtime release. Use a real configured model and include flows exercising custom components; an empty module is weak evidence. Extend `MetaPackContract` using the [working example in the headless guide](../headless/README.md#authoring-a-pack-contract). Do not depend on Studio's internal `TestFixtures`; those are not exported by the kit.

The inherited contract validates metadata and checks model round-trip plus deterministic rendering of application/module configuration, properties and flow/component factories. It does not compile code, render every template, test custom stubs, or start flows. Add reviewed expected-output tests for the custom components and exercise further templates through public generator APIs. Keep expected files independent of the code under test.

From the custom project, run:

```sh
./gradlew test jar generatePomFileForLibraryPublication
jar tf build/libs/acme-ikasan-pack-0.1.0-SNAPSHOT.jar
```

Check that the JAR contains `studio/metapack/AcmeIkasan4/metapack.json`, the full library and templates, with no copied engine classes or unrelated pack resources. Inspect `build/publications/library/pom-default.xml` for unintended production dependencies. Reports are in `build/reports/tests/test/index.html`.

## Acceptance and delivery to Studio

Before handover, generate minimal and representative full applications, resolve the exact BOM, compile/test on the declared Java version and inspect dependency convergence. Test custom components' payload handling, property bindings, user-code preservation and failures. Verify first delivery, idle readiness and later delivery in the same running application without restart. Flows are long-lived services; exhausting demonstration input must not stop them. External prerequisites left unconfigured must be recorded as incomplete paths.

`validateMetaPacks` is a Studio repository task for the packs on that build's test classpath; it is not installed into the standalone project by the example above. For the custom project, use the contract plus explicit BOM-resolution, generated-application and help-link checks. For inclusion in Studio, the maintainer must also run the repository checks with the custom pack actually included; passing the unchanged official suites says nothing about a separate JAR.

### Install into Studio

Use a Studio build containing this installer implementation. The first implementation accepts complete resource-only pack JARs, one pack per JAR, with schema-2 manifests. It rejects classes, service registrations, conflicting IDs, invalid metadata, missing baseline templates and template syntax errors. Standard JAR directory entries are optional.

1. Build and test the custom pack, including generated-application checks above.
2. In IntelliJ with a project open, choose **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs… → Install from JAR…**. The existing **Install Meta-Pack…** action remains available through Find Action or an existing keyboard shortcut, but is no longer a separate Tools menu item.
3. Select the binary pack JAR, not its sources JAR. Only install packs from trusted authors: templates produce application code.
4. Wait for validation, then choose **Restart IDE Now** in the installation confirmation (or **Later** to restart manually). Until restart, **Manage Meta-Packs…** marks the pack as activation pending restart; it cannot yet appear in the version chooser.
5. Configure a new Studio module and select the custom pack ID. Existing models retain their original pack ID. Merely installing a pack does not migrate projects. For an existing project targeting the same runtime and Java baseline, use **Change Meta-Pack…** to preview and apply a compatible switch; see [changing meta-packs](IkasanVersionMigration.md#change-meta-pack-without-upgrading-the-runtime).
6. Exercise discovery, palette/icons, properties, generation and closing/reopening the project in the sandbox before distributing the pack to colleagues.

Studio keeps the validated JAR at `<IDE configuration directory>/ikasan-studio/meta-packs/<id>.jar`.
The active pack stays fixed for the session. Selecting the **same bytes** again, even
from a different filename or before the first restart, succeeds without replacing the
JAR, adding history or prompting for another restart. An existing restart requirement
still applies. A matching, intact pending update is left in place. Resolve a conflicting
pending operation first. Bundled IDs remain reserved. Two manually supplied JARs with
the same external ID make the ID unavailable.

For a changed binary, choose an unused pack revision. The kit's
[version and reproducibility commands](../tools/metapack-authoring-kit/content/docs/MAVEN_SETUP.md#repeatable-builds-and-coordinated-versions)
check two clean builds and coordinate the Maven version, manifest and matching
acceptance fixture locks. Keep application model adoption separate.

### Update, remove or restore an external pack

Open **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs…** with a project open. This lists external installations and their pending operations; bundled packs remain managed by plugin releases.

- **Update from JAR…** validates the candidate. An identical JAR needs no confirmation. For changed bytes, review the proposed revision before scheduling the update. Keep the same pack ID and Ikasan runtime. Use a new pack ID and explicit migration for another runtime. Each changed binary needs a distinct `packVersion`, including SNAPSHOT builds. This protection also applies to retained revisions.
- **Remove after Restart…** schedules removal and explains the impact on projects using the pack.
- **Cancel Pending Change** cancels a scheduled update or removal before restart.
- **Restore Previous Revision…** selects a retained JAR and schedules rollback using the same review and validation path. Removed packs with retained backups also appear in this dialog; restoring one installs its retained JAR for activation after restart.

- **Revision History…** shows the active revision, pending changes and retained copies. Choose **Remove Retained Revision…** to delete a selected backup immediately. Projects and bundles locked to that revision may need the original JAR. The active revision and packs with pending changes are protected, and Studio keeps the deleted revision’s checksum to prevent reuse with different bytes.

Choose **Restart IDE Now** in Manage Meta-Packs after scheduling a change, or close the dialog and restart IntelliJ IDEA later. The current session keeps using its current JAR. Before activation, Studio checks the recorded SHA-256 values of the current and candidate files, saves the previous JAR under `.history/<id>/`, then applies the operation. A stale or altered pending artifact leaves the current pack in place and produces a diagnostic. `.pending/` contains operations awaiting activation; `.management.lock` coordinates filesystem changes across IDE instances. Use the UI rather than editing those files or replacing active JARs manually.

Pending changes are processed when pack resources are first initialized in the next session. An IDE configuration shared by several running IDE processes must be restarted consistently; separate configurations remain independent. Filesystem checks catch changes made after review; this is not a mechanism for live pack replacement.

### Project revision locks and deliberate adoption

On the next normal save, a document-format model records `studio.metaPackRevision` alongside `studio.metaPack`. Older documents and legacy models without a lock remain readable and gain a lock when saved. Schema-1 packs without revision metadata remain unpinned. These new lock fields require a Studio build that supports them; older strict document readers may reject them.

If the available pack revision differs from a saved lock, Studio rejects the model before reconstructing its components and keeps normal persistence blocked. It does not substitute the installed revision. This guard also applies to headless document loading. Existing models are not rewritten merely because Studio starts or a pack is installed.

Two recovery routes are available:

1. Restore the required pack revision in **Manage Meta-Packs…**, restart and reload the project. Reinstall an exact supplied artifact if there is no retained copy.
2. After reviewing the pack change, choose **Tools → Ikasan Studio → Versions & Meta-Packs → Adopt Installed Meta-Pack Revision…**. Save open project files and apply/discard pending property edits first. Studio validates the existing model against the installed revision and shows the old/new lock for confirmation. Applying the review changes only the revision field semantically, retains the exact previous file as `model.json.bak.1` and reloads through normal background initialization. A changed source file or invalid model cancels adoption.

Adoption does not regenerate application files. Regenerate and inspect the output, resolve dependencies, build and test against the real runtime before running it. Structural validation cannot establish business/API compatibility. Backups with an unavailable revision remain protected by the same loading guard; restore that pack revision before using such a model backup.

There is still one active revision of a given pack ID per IDE session. Locks prevent an unintended upgrade; they do not let two projects use different revisions of that ID concurrently. Managed updates/removal and revision mismatch protection are implemented; simultaneous revision resolution, project-specific artifact provisioning, component overlays and automatic updates remain future work.

The installation directory is local to an IntelliJ configuration; it is not a public marketplace or an automatic update service. Remote development/Split Mode installation remains unimplemented and unverified. Offline tools export now includes the saved project’s required custom pack; keep its `meta-packs/` folder and `meta-packs.json` together with the launchers and libraries. See [portable pack validation/rendering](CommandLineMigration.md#portable-custom-packs-validation-and-rendering). Runtime and offline CLI migration support remains limited to the two documented official pack IDs; the IDE also supports validated same-runtime meta-pack changes.

For an official bundled pack, the existing pack modules and `studio-bundled-packs` remain the packaging pattern. A plugin rebuild is needed when changing the bundled selection, but is no longer needed for each custom pack installation.

The teammate's handover should include the repository and pinned Studio commit, build commands, pack ID/revision/runtime/BOM/Java versions, component inventory, upstream differences, generated-application evidence, external prerequisites and a list of anything requiring engine or UI changes. Independent releases and future installation work are described in [Independent pack artifacts](IndependentMetaPackArtifacts.md).
