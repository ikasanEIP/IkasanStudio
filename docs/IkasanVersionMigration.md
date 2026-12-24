# Migrating Ikasan versions

Migration accepts both legacy flat Studio models and the [Ikasan document container](IkasanRuntimeJson.md#studios-persisted-model). Both IDE and CLI migrations write the container format. `studio.metaPack` selects the generator and `module.ikasanVersion` records the framework version; `module.version` remains the application version. Recovery snapshots retain the exact previous model representation.

Studio can migrate a saved project between **V3.3.9 and V4.1.6 in either direction** or upgrade **V5.1.0 to V5.2.1**. Use **Tools → Ikasan Studio → Versions & Meta-Packs → Migrate Ikasan Version…** (also available through Find Action). You can also right-click the module in the designer and choose **Migrate Ikasan Version…**. Configured modules show their version as read-only in Properties.

## Upgrade from Ikasan 5.1.0 to 5.2.1

Install a Studio build containing both release packs. Opening, importing or regenerating a V5.1.0
project keeps it on 5.1.0. There is no separate pack download or snapshot setting.

1. Save your work, stop the module and commit or back up the project. Run your existing tests on JDK 25.
   If Studio reports an older revision lock for V5.1.0, review **Adopt Installed Meta-Pack Revision…**
   first and verify the 5.1.0 project before proceeding.
2. Choose **Migrate Ikasan Version… (V5.2.1 available)** in the Versions & Meta-Packs menu or the
   module context menu. Select V5.2.1 and preview the changes. Both releases use JDK 25.
3. Review the model, revision lock, generated files and Maven changes, including the 5.2.1 BOM.
   This update leaves developer code, Java imports and existing tests in place. Apply saves a
   recovery snapshot. Let Maven reimport the project and repeat the same build and tests.
4. Check first delivery, readiness while idle and a later delivery in the same running module.
   To undo the migration, preview **Restore Previous Ikasan Migration…** and check any intervening
   edits before restoring. Studio offers no general 5.2.1 to 5.1.0 downgrade.

This route applies to the bundled V5.1.0 pack ID. A custom pack targeting runtime 5.1.0 needs its
own reviewed upgrade path. Studio never substitutes a bundled pack for custom components.
See [command-line migration](CommandLineMigration.md#perform-the-upgrade-from-the-command-line)
for the same upgrade outside IntelliJ.

### What to check after the update

- **Blue Console** opens the flow list at `/flows` after login. Old `/modules` links redirect there
  and retain the query string. Runtime import accepts either address. For a running 5.2.0 module,
  review the suggested 5.2.1 target during import. Studio does not bundle a separate 5.2.0 pack.
- **Exception Resolver** keeps existing rules. To handle a specific underlying failure, add a rule
  for the outer exception, enter the optional **Cause class** and choose an action. For example,
  retry an `EndpointException` caused by `java.sql.SQLRecoverableException` and stop on other
  endpoint errors. Select **Match only the immediate cause** to limit the search to one level.
  Put narrower cause rules first. The first matching cause rule takes precedence over class-only
  rules. A resolver on a flow replaces that flow’s module-wide exception settings.
- **Logging** uses [native log triggers](https://github.com/ikasanEIP/ikasan/blob/ikasaneip-5.2.1/ikasaneip/module/README.md#log-triggers).
  Review existing logging markers before the first debug launch. Right-click a component, choose
  **Add Logging Before** or **Add Logging After**, then debug the module. The module logs event
  payloads at INFO, so use non-sensitive test data. A normal launch skips trigger setup, but the
  module database retains previously applied triggers. To remove one, choose **Delete Logging Before**
  or **Delete Logging After** and debug again against the same database before renaming or deleting
  the flow or component. Studio records the specific removal in the model and repeats it on debug
  launches until you add that marker back. Other trigger positions are left alone.

## Change meta-pack without upgrading the runtime

Use **Tools → Ikasan Studio → Versions & Meta-Packs → Change Meta-Pack…** (also available in Find Action and the module's
canvas context menu) to switch between installed packs targeting the **exact same Ikasan runtime and
Java version**. For example, a V5.1.0/JDK 25 project can switch to a compatible `SharedIkasan5` pack.
This is distinct from upgrading Ikasan and from adopting a new revision of the same pack ID.

1. Install the alternate pack through Manage Meta-Packs and restart IntelliJ. Save the source
   project, finish pending property edits, stop the running module and commit or back up your files.
2. Choose **Change Meta-Pack…** and select the target. Only available alternatives with the same
   runtime/Java baseline are shown, respecting the snapshot runtime setting.
3. Choose **Preview change**. Studio checks existing component identities, runtime bindings,
   property contracts, defaults, exception actions and lossless model round-tripping. Missing or
   incompatible used components block the operation; a similar display name is not enough.
4. Review the proposed model (including its new pack revision lock), generated files and Maven POM
   differences. Studio does not rewrite developer imports or implementations. The current matching
   project JDK is preferred; choosing a different JDK also updates the relevant IDE settings.
5. Choose **Apply change**. Studio creates the normal transactional recovery snapshot, updates the
   model and palette, regenerates managed files and requests Maven import/build. Review, compile and
   test the application; matching metadata is not proof of equivalent template/runtime behaviour.

Use **Restore Previous Ikasan Migration…** to restore the original files from the recovery snapshot.
Switching back by selecting the former pack is only possible if the current model uses components
and configuration supported by it. Neither this workflow nor the existing runtime migration can
move a V3/V4 project directly to V5 or an Ikasan 5 custom pack. That requires a separately supported
runtime migration. The offline CLI supports the same runtime paths as the IDE.

## Workflow

1. Commit or back up the project and stop the running module. Save open project files and apply or discard pending Studio property edits. Wait for source generation and indexing to finish. The canvas must agree with the saved model.
2. Select the target version. For V3/V4 migrations, **Apply recommended migration search and replace (review changes before applying)** is selected by default. It includes narrowly scoped Java import changes in the preview; clear it to preserve all developer imports. Studio analyses an isolated copy of `model.json` and renders the proposed generated files and root Maven POM without writing them.
3. Review the migration report and the **File changes** tab. Unsupported components, missing required properties, incompatible choices, and structures that would lose data block Apply. Correct those issues in the source model and preview again. Select the target JDK in the review dialog: **Java 11 for V3.3.9**, **Java 17 for V4.1.6** or **Java 25 for V5.2.1**. If none is listed, cancel, install/register the JDK in **File → Project Structure → SDKs**, then reopen migration. Preparing the JDK does not require changing the project SDK first. Apply is unavailable without a matching JDK.
4. Apply. Studio saves a recovery snapshot under `.ikasan-studio/migrations/`, checks that the reviewed files have not changed, and writes the reviewed contents. A write failure triggers restoration of previously written files. After the file commit, Studio switches the project SDK, Maven module SDKs, Maven importer/runner and existing Studio Application Run/Debug configurations to the selected JDK.
5. By default Studio requests Maven import and an IntelliJ build, reporting build success, errors or cancellation through a notification. Review developer-owned code for API changes. Run application tests and check runtime behaviour before deploying.

The conversion itself is offline. Maven import or compilation can need downloads when required dependencies are not already cached. Compilation failure does not undo the migration: use the errors to update your implementation, or restore the recovery snapshot.

### Migration at a glance

Preview does not write project files. Apply requires a valid review, a matching JDK and unchanged source files.

```mermaid
flowchart TB
    S["Saved project and target version"] --> P["Preview model, generated files and POM"]
    P --> R{"Review passes<br/>and target JDK selected?"}
    R -->|"No"| F["Fix issues and preview again"]
    F --> P
    R -->|"Yes: Apply"| C["Save recovery snapshot<br/>Recheck reviewed files"]
    C --> W["Write reviewed changes"]
    W -->|"Write failure"| X["Attempt restoration<br/>Report any incomplete recovery"]
    W -->|"Commit succeeds"| J["Switch IDE JDK settings"]
    J --> V["Maven import and build<br/>Review custom code and test runtime"]
```

A compilation failure after the commit leaves the migration applied. Correct the application or restore its snapshot.

## What changes

- The model's selected version and supported component identities are mapped through explicit directional rules supplied with the target meta-pack.
- JMS, JAXB and resource exception type references move between `javax` and `jakarta` in recognised type fields. Resolver keys and caught exception types change together. Arbitrary descriptions and opaque extension values are not subjected to text replacement.
- Shared properties retain their values. Changed defaults are made explicit where a source value can be preserved; unsupported type/property changes require a separate rule or source-model correction.
- Studio regenerates the application, module configuration, Studio-owned flows and factories, generated property classes, properties, independent H2 launcher and offline AI contract. Check the target Ikasan BOM, dependencies and Java settings in the application POM (`jar/pom.xml` in [new workspaces](ProjectLayout.md)). Review any parent and deployment changes in the diff. Studio removes unchanged, unversioned dependencies supplied by retired components. It preserves explicit versions, customised declarations and unrelated dependencies.
- Studio preserves the root `AGENTS.md`, developer implementations and tests. Selecting **Apply recommended migration search and replace** allows reviewed Java import edits in `jar/src/main/java` (`user/src/main/java` relative to an older application reactor). Review custom classes, injected beans, JMS/JAXB/resource imports and Debug support for target API compatibility.
- Opaque module, flow and component JSON fields survive loading and subsequent saving. If another model structure cannot survive Studio's round trip, migration is blocked.

A model conversion does not prove equivalent runtime behaviour. Unsupported version pairs and unrecognised component identities are blocked rather than guessed.

## Restore versus migrate back

**Tools → Ikasan Studio → Versions & Meta-Packs → Restore Previous Ikasan Migration…** previews restoration of the latest completed snapshot. It restores exact original file contents, removes files introduced by the migration, and leaves unrelated files alone. Team instructions added to `AGENTS.md` after migration are retained. Review carefully: subsequent edits to the affected generated files and root POM are replaced. A new snapshot preserves the state before restoration, so the restoration itself can be reversed. All snapshots remain in the history directory. IDE SDK settings are not stored in these file snapshots; the restore review asks for a JDK matching the restored version and applies it using the same process.

Only V3.3.9 ↔ V4.1.6 supports reverse migration. To keep subsequent edits while returning to the previous version, choose **Migrate…** again. Studio applies reverse conversion rules to the current design. To undo a 5.2.1 upgrade, use the recovery snapshot or your version-control backup.

Snapshots use versioned JSON containing the report and Base64-encoded original/proposed file bytes. A `committed: false` snapshot records an interrupted or failed operation and is not selected automatically as a completed migration. If automatic recovery is reported incomplete, inspect that snapshot and the IDE log before reloading or saving the model.

### Choosing a way back

These are different operations: restoration recovers saved file contents, while reverse migration converts the current design.

```mermaid
flowchart TB
    Q{"What do you want to recover?"}
    Q -->|"Original files before migration"| S["Restore Previous Ikasan Migration"]
    S --> P["Preview snapshot contents<br/>Choose matching JDK"]
    P --> R["Restore affected files<br/>Later edits to those files are replaced"]
    Q -->|"V3/V4 only, previous version with current model edits"| M["Migrate again to the previous version"]
    M --> C["Preview reverse conversion<br/>Review compatibility"]
    C --> A["Apply a new migration"]
```

Neither route restores external databases or delivered messages.

## Maintenance and verification

The framework-independent engine is in `core/migration`. `MigrationController` owns IntelliJ progress, review, reload and build integration. Project-scoped guards exclude concurrent Studio generation; filesystem preconditions reject external edits after preview. File IO and template rendering run outside the EDT. The preview uses IntelliJ's native diff viewer.

Directional rules live at:

- `studio/metapack/V4.1.6/migrations/from-V3.3.9.json`
- `studio/metapack/V3.3.9/migrations/from-V4.1.6.json`
- `studio/metapack/V5.2.1/migrations/from-V5.1.0.json`

Adding another supported path requires reviewed component mappings, any necessary property/type conversion logic, target API validation and tests in both directions. Do not infer downgrade support simply by reversing an upgrade rule that discards information.

Run `./gradlew test validateMetaPacks --no-configuration-cache`. Migration tests cover both versions, routed flows, exception identities, opaque JSON, ownership, stale previews, rollback and snapshot restoration. They also emit representative projects for real compiler checks:

```sh
mvn -B -f build/migration-compile/V4.1.6/pom.xml -DskipTests compile
mvn -B -f build/migration-compile/V3.3.9/pom.xml -DskipTests compile
```

Before release, exercise the dialog in light and dark themes: cancel a preview, apply each direction, inspect build results, restore a snapshot, and repeat with custom code and unsaved edits. Check that deliberate editor closure and other open projects remain unaffected.

## Reusable runtime migration fixture

The [migration regression module](../regression-tests/migration/README.md) supplies
an importable model, complete developer-owned implementations, 12 compact flows and
isolated FTP/SFTP/SMTP services. Its acceptance suite exercises every bundled executable
component type, both routers and persisted exception exclusion, then checks idle readiness
and later delivery. It produces Markdown/JSON reports and compares user-source hashes
and model structure before and after migration.

Use the same generated workspace for the interactive upgrade; retain the before report
and run the unchanged tests after generation. The headless fixture builder also supports
an engine-driven target build, but it does not replace migration-dialog and recovery UX
checks. See the fixture's coverage notes for visual-only entries and shutdown limits.

## Verify your own project or migrate without IntelliJ

Follow the [verification steps for your layout](CommandLineMigration.md#choose-the-verification-steps-for-your-layout).
Run the Python verifier from the workspace root before and after migration. It runs Maven
and compares evidence for both sibling `generated/` and `jar/` projects and older `user/`
or `jar/user/` reactors. The standalone Java 17 CLI provides saved migration previews and explicit apply
with recovery snapshots using the same engine as Studio. Close the project in IntelliJ before applying CLI changes.

### Reusable flow tests

**Tools → Ikasan Studio → Testing → Generate Flow Test…** creates developer-owned tests in a separate
`user-flow-tests` module. Complete the scenarios before migration and run them again afterwards.
Their Ikasan framework dependency inherits `version.ikasan`; migration preserves the source
and module entry. See [flow testing](IkasanFlowTesting.md) for setup and limitations.

### Generated verification baseline

For automatic structural checks, use **Generate/Refresh Verification Tests…** from Tools →
Ikasan Studio or the module context menu before migration. This creates tests under `generated/src/test`;
it complements the business scenarios in `user-flow-tests`.

1. Generate and commit the baseline with the original application. Run
   `mvn -pl jar -am test` from the workspace root, plus your business tests.
2. Save `jar/target/surefire-reports` outside `target/` as before evidence.
   Older reactors use `mvn -pl generated -am test` and `generated/target/surefire-reports`
   relative to their application root.
3. Migrate the application using the workflow above. Leave both sets of test sources unchanged.
4. Run the same tests with the target JDK, save the after reports separately, and compare
   passed, failed and skipped checks. Investigate any compilation or contract failures.
5. After reviewing the comparison, optionally refresh the generated verification tests to
   establish the next baseline. Studio archives the previous directory before replacing it.

`BASELINE_MODEL_SHA256` in `GeneratedVerificationSupport` identifies the saved model at test
generation, not the Java sources. A model-hash warning is expected following migration; it
does not change the assertions or mean they failed. These tests currently check signatures
and interfaces only. Runtime and business scenarios belong in `user-flow-tests`; their coverage
depends on the scenarios implemented. Passing structural checks does not prove
delivery or business equivalence.

If an interface change prevents the original tests compiling or running, preserve that failure
evidence before adapting or refreshing them. Record the changed expectations: results from
changed tests do not constitute an unchanged before/after comparison. See
[generated verification](GeneratedVerification.md) for coverage and ownership details.

For V3/V4, the recommended search and replace updates Java import declarations only. These changes use the target meta-pack's `userImportPrefixes`, in both directions.
They appear in **File changes** and are included in recovery snapshots. Restore recovers the
original source bytes. Comments and literals are preserved; fully qualified code references,
configuration strings, dependencies and files containing Unicode escapes need manual review.
The offline tool supports the same option; see [CLI import updates](CommandLineMigration.md#developer-import-updates).

### Keeping the migration review

The report states what migration will change, followed by a shared heading for post-upgrade
review. Studio applies the target Java baseline, which stays at JDK 25 for the 5.2.1 upgrade.
Use a compatible JDK when building and running the module. Migration recommended replacements apply only when selected.

Review reminders identify the flow, component and configured user implementation class where
available. They are general compatibility reminders, not detected incompatibilities. The
implementation is preserved except for selected recommended replacements. A `fromType` or
`toType` replacement describes a model change; consult **File changes** for Java source edits.

The IDE preview shows the exact recovery snapshot filename beneath the report heading.
It is written only when you apply; cancelling does not create a report file.

After applying a migration, the review text is retained in the `report` field of the recovery
snapshot at `.ikasan-studio/migrations/<snapshot-id>.json`. CLI preview also saves it in the
plan JSON's `report` field. An IDE preview that is cancelled is not persisted; copy its text
before closing if you need to retain an unapplied review.

Business flow-test wiring (`generated/src/main/resources/studio-flow-test-wiring.json`) is
regenerated with application code in both IDE and external migrations. This updates mechanical
endpoint mappings only; frozen verification tests and developer assertions are not regenerated.
Keep the original tests for before/after comparison. A support schema or meta-pack change may
require an explicit shared-support refresh after preserving comparison evidence.
