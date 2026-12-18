# Project files, backups and recovery

Paths for new projects start at the workspace root. Older nested projects use `jar/` as the application reactor and `user/src/` for developer files. See [Application project layout](ProjectLayout.md) for packaging and ownership.

New model saves contain three separate documents in the same atomic file: Ikasan `module` metadata, Ikasan `configuration` records and `studio` generation settings. Existing flat models convert on their next save; rotating model backups retain the prior representation. See [model documents and compatibility](IkasanRuntimeJson.md#studios-persisted-model).

| Location | Ownership and handling |
| --- | --- |
| `ikasan-studio.properties` | Commit the commented [Studio project settings](ProjectLayout.md#studio-project-settings) beside the parent POM. If missing, restore from Git or review Studio's recovery preview. |
| `ikasan-studio-flow-owners.json` | Commit this with the settings and model when adopting an existing module. Restore all three from the same revision. |
| `generated/src/main/model/model.json` | Source-of-truth visual model. Commit it; its location under `generated/` does not make it disposable. |
| Other Studio-generated Java/configuration in `generated/` | Output from the selected pack. Regeneration can replace it. Make persistent changes through model properties or supported user implementations. |
| `jar/src/` | Developer-owned implementations and resources. Studio creates stubs; existing implementations are protected unless you explicitly approve regeneration. |
| Root and module Maven POMs | Build configuration. Studio updates relevant generated dependencies/settings; review diffs, especially during migration. |
| `.ikasan-studio/setup/` | Local backups of files changed during setup or adoption. Keep these private. Older workspaces may also have tracked [project settings](ProjectLayout.md#studio-project-settings) under `.ikasan-studio/`. |
| `.ikasan-studio/migrations/` | Local migration recovery snapshots, including file contents. Preserve when recovering a migration. |
| `.ikasan-studio/module-imports/` | Exact-byte [portable module import](PortableModuleBundles.md) recovery snapshots. Retain until the imported application has been verified; these may contain sensitive source and configuration. |

Use **Jump to Code** to locate the actual implementation before editing. Property changes affecting an existing user class can request regeneration confirmation and offer backup controls. A Java backup is written beside the original as `Foo.java.backup<timestamp>`; a required backup failure aborts the overwrite. Creating a stub does not implement application-specific logic for you.

Commit the model and your implementations together. Do not delete the whole `generated/` directory as a build-cleaning shortcut. Maven `target/` directories are separate build output.

## From design to application

The model is saved under `generated/`, but it is an input to generation and must be retained. Generated framework code and developer implementations come together when the application is built.

```mermaid
flowchart TB
    S["Studio visual editor"] -->|"Save design"| M["model.json<br/>Commit to version control"]
    M --> G["Code generation"]
    P["Selected meta-pack<br/>Templates and metadata"] --> G
    G -->|"Refresh owned output"| O["Generated Java and configuration"]
    G -->|"Create missing stubs"| U["jar/src/<br/>Developer-owned implementations"]
    D["Developer"] -->|"Implement and test business logic"| U
    O --> B["Maven build"]
    U --> B
    B --> A["Ikasan application"]
```

Existing user implementations are protected; replacing them requires explicit approval. Model backups and migration snapshots serve different recovery needs, described below.

## Component settings per environment

For both bundled Ikasan versions, configured scalar and string-map settings for email, JMS,
FTP/SFTP, local-file and scheduled consumers, logging producers and the XML converter
are generated into `generated/src/main/resources/application.properties`. Email settings
include recipients (single addresses and lists), sender, subject, body/format and server
connection settings. The component factory reads those values through Spring. Existing
property keys are retained for compatibility; new keys include the flow and component names
so different components can use different settings. For example:

```properties
routerflow.output2.email.producer.toRecipient=bar@bar.com
routerflow.output2.email.producer.mailSmtpHost=smtp.example.com
routerflow.output2.email.producer.mailSmtpPort=25
```

Use Studio properties for the generated defaults. Use an external Spring configuration file
or a profile-specific configuration for deployment overrides; direct edits to generated
defaults can be replaced on regeneration. Unset optional settings are not generated.
To adopt this in an existing project, load the updated plugin and regenerate the application
code and properties. Refresh flow-test support/properties if the tests need the new override
keys; changing only the test scaffolding does not regenerate the application factory.

Custom configuration beans, connection factories, message providers, adapters and other
Java implementations remain bean/class references. Their behaviour and custom fields cannot
be replaced by a scalar properties entry. Configuration resource identifiers also remain
part of the model's identity. Studio does not overwrite these developer-owned classes.

JMS JNDI maps use the structured string-map editor and JSON object values in the properties
file, with one string value per key. Generated factories parse these maps before calling
the builder; Java variable names or expressions are not map configuration values.

## Import local configuration

Choose **Tools → Ikasan Studio → Import & Export → Import Configuration…**, then choose a properties file
or paste properties to be added. Files use ISO-8859-1 with Unicode escapes; pasted Unicode
is escaped for Spring Boot. Source import can also supply discovered properties files.

The editor heading identifies where the source text came from and indicates when
you edit a loaded file. The destination is `config/<name>.properties` for new projects. Older reactors keep `user/src/main/resources/studio-local.properties`.

- **Compare to Generated Properties…** matches source keys with generated
  `application.properties`. New keys are selected by default. Review duplicates,
  edit import values if needed, and apply the selection back to the source editor.
  Unchanged selections retain their original order and formatting.
- **Copy All** stages the current source text for import. **Revert** discards that pending selection.
- **Selective Copy** opens the current source text on the left and an editable
  destination preview on the right. Copy selected differences or edit the preview, then choose
  **Save preview**. **Cancel** leaves the pending import unchanged.
- **Review Placeholders…** checks the staged destination together with generated
  `application.properties` and any selected local overrides. Each missing key appears once. Select a row to see the properties,
  files and line numbers that use it. **Show defined properties and defaults** also lists
  references covered by a declaration or a fallback.
- **Import Configuration** writes the explicitly selected contents. Editing or loading new input
  clears the previous selection. If any placeholders still need a decision, Studio opens the
  review before writing. Cancelling that review takes you back to the import. Cancelling the
  import writes nothing.

For example, if `orders.producer.debug=${debug.flag}` needs a local value, enter the
intended value for `debug.flag` under **Value to add**. Alternatively, choose **Load Values
from File…** and tick **Use file** for each matching value you want. **Apply to Preview**
adds the chosen declarations to the local override copy if you selected a new configuration set,
or to the staged shared settings otherwise. The original expressions are preserved.
Studio checks the added values for further references. The lookup file stays separate and
unselected values are omitted. Use **Selective Copy** to inspect the result or correct
circular references and complex expressions in the preview.

For values supplied externally, select **Leave remaining placeholders for a configuration set
or the runtime environment**. Studio checks exact keys in the selected files. It does
not read the IDE environment, consult other configuration sets or validate Spring type
conversions. Select the appropriate configuration set before running if you rely on one.

Existing destination contents are replaced only after **Copy All** or **Save preview** explicitly
selects them. There is no implicit merge: properties omitted from the selected destination text
are removed from that file. A destination or generated application configuration changed since
comparison blocks import; use **Revert** and compare again.

The developer-owned shared settings survive regeneration. In new projects the generated
`application.properties` imports `optional:file:./config/<name>.properties`. File-based distributions
include this shared file, so keep credentials outside it. The configuration-service profile gets
its deployment settings from the service. Older projects continue to use the optional
`classpath:studio-local.properties` import.

### Local overrides from an original checkout

After source review, choose **Copy All** or **Selective Copy → Save preview**. When Studio
finds a companion file it offers to create a local configuration set for Run and Debug.
Studio adds a number if a set with that name is already saved.
Existing sets are preserved. This works with every meta-pack.

| Selected module properties | Possible local override |
| --- | --- |
| `config/orders.properties` in the original checkout | `jar/src/test/resources/orders-override.properties` when the application module is `jar` |
| `src/main/resources/application.properties` in a Maven module | `src/test/resources/application.properties` or a matching `orders-override.properties` in that module |

Studio preselects a set when exactly one file supplies missing keys and the set preserves
the declared `module.name`. Otherwise choose a file and tick the box to use it.
**Review Override Keys…** lists all keys, their source lines and replaced
declarations without showing values. Review the whole file before accepting it. A test file
can also change endpoints, ports and other defaults. Clear the checkbox to use project
defaults alone. Invalid files and files containing Spring launch controls are unavailable
as local overrides here.

In the selected set, later declarations win in this order.

1. Generated `application.properties`
2. The staged shared settings in `config/<name>.properties` or the older `studio-local.properties`
3. A private copy of the selected test file under `config/local/imported-overrides/`
4. The project's `config/local/local-execution-overrides.properties`, if it exists

**Show defined properties and defaults** in the placeholder review shows which file and line
supplies each referenced key. If a source override or the project's execution overrides
change during review, use **Revert** and stage the module again. **Import Configuration**
saves the module settings and the Git-ignored copy together. The copy is outside the packaged
resources and is independent of the original checkout. Later edits in the checkout do not
change it. Use **Manage Configuration Sets…** to open or replace it. Studio selects the new
set for the next launch and preserves the selected harness combination.

### Run and Debug configurations

New projects suggest a `local` set with the matching `jar/src/test/resources/<name>-override.properties`
and then `config/local/local-execution-overrides.properties`. A saved `local` set takes priority.
Choose **Project defaults** to run with generated and shared settings alone. Studio preserves
saved configurations and the selected harness combination. External files and environment variables retain normal
Spring Boot precedence. Settings take effect on the next launch and do not reset
persisted Ikasan configuration.

To use separate deployment-style property files at startup, open **Tools → Ikasan Studio →
Manage Configuration Sets…**, or use the plus button beside **Project defaults** in the
Module toolbar. Name a set such as Dev or Integration, add files and arrange
them in load order. After source import, **Add Discovered File** adds an original
module properties file as Base and a recognised test file as an Override before the
project's execution overrides. When source review identifies a matching reactor
configuration, it is preselected in the discovered-file chooser. These
suggestions are available for the current IDE project session. Keep direct references or copy
the files into a Git-ignored directory under `config/local/`.

Studio creates local IntelliJ Run and Debug configurations for the set and selects it
in the canvas Module toolbar. Use the configuration set dropdown there to switch sets
or return to Project defaults, then click Run or Debug.

- **Base** files supply shared values. Studio's generated configuration and imported
  shared application settings take precedence over them.
- **Override** files supply intentional changes to Studio properties, such as local
  paths or an environment-specific database URL.

The manager shows **Studio files** between the Base and Override lists. Open a
file from either list with a double-click or **Open File**, or use the links in
the Studio section to open the generated or developer-owned properties.
Project setup creates the Git-ignored `config/local/local-execution-overrides.properties`
under the application reactor. It starts empty for standard packs. One external
pack receives local logging and embedded web-server SSL overrides for compatibility.
New sets preselect it as their final Override, so edits to the file
are shared by sets that reference it.
New files start as Base. Select a file and use **Make Override** or **Make Base**
to change its role. Within a role, later files win for duplicate keys. Existing
saved sets keep their previous precedence as Override files. Placeholders can
refer to values across files. Set names do not activate Spring profiles. Debug
still activates Studio's debug profile.

Only the selected destination text must pass properties validation. Duplicate keys, malformed
escapes, multi-document input and `spring.profiles.*` / `spring.config.*` launch controls are
rejected before writing. The original comparison may contain such controls: leave them out of
the destination preview. Comments, placeholders and the destination's line-ending style are
retained. Spring resolves the expressions at runtime.

Harness connection overrides are separate from this import. Use the **Harness overrides** cog
to enable them per component for a launch while retaining imported and configured values.
See [mixing harness and configured connections](Harnesses.md#mix-harness-and-configured-connections).

Properties do not reconstruct bespoke Java implementations, dependencies or Spring wiring,
and choosing an environment does not clear Ikasan's persisted configuration-service
settings. Console navigation still uses the module settings: align its configured port
and context path when overriding those values externally.

## Renaming a flow

Change the flow name in Properties and choose **Update Code**. If its Java package changes, **Rename and refactor** shows the old/new package and affected files. Studio uses IntelliJ package refactoring to retain implementations, helper classes and subpackages, update Java references, and update its default Spring bean names and matching `@Resource`/`@Qualifier` references. Custom bean names are preserved. The model is saved before generated code and navigation are refreshed. Class names are retained; renaming a flow does not require renaming each implementation class.

Wait for Maven import, indexing and any active generation to finish. An existing destination package blocks the rename rather than merging or deleting files. Packages shared outside the project's `jar/src/` and `generated/` source trees, or containing explicitly supplied external implementations, require manual refactoring. Review references in external configuration or arbitrary string literals yourself; these are not globally replaced.

Cancel leaves the name and files unchanged. A refactoring failure attempts to restore the affected sources and references. If generation fails after a successful rename, the new model name and moved implementations are retained: fix the reported problem and run **Update Code** again. Do not delete the moved implementations or regenerate them as empty stubs. Commit the model and source changes together.

To reverse the operation, rename the flow back through Properties. Whole-operation IntelliJ Undo is not supported: the protected model save and asynchronous generation are not a single undo transaction, so Studio blocks partial Undo of the refactor.

## Automatic model backups

Before replacing an existing valid model, Studio retains its previous contents beside it as `model.json.bak.1`, rotating up to `.bak.3`. `.bak.1` is the most recent saved predecessor. These are a short history of saves, not three days of history or a backup of the whole project.

Studio validates the candidate and existing model, writes a temporary sibling and uses atomic replacement. An invalid model or unavailable atomic replacement produces a save failure rather than deliberately overwriting the original with a partial file. Preserve the error and investigate permissions, disk space and filesystem capabilities.

## Recover an unreadable model

1. Copy the project, including the original model and backups, before manual repairs. Stop the module and avoid concurrent Studio sessions writing the same project.
2. Open Studio. If the model cannot load safely, the recovery view preserves the original and offers only backups that validate.
3. Select the desired validated backup. Studio restores it and preserves the rejected model as `model.json.rejected.<timestamp>.<id>`.
4. For a missing or mismatched pack, use **Review model repair…** in the recovery view (also under **Tools → Ikasan Studio → Model Tools**). Review the proposed pack, revision, runtime and JDK before applying. If no validated repair is available, restore the model from version control or repair a copy, then use **Reload from Disk**. The normal toolbar reload control is available through advanced controls in **Settings → Tools → Ikasan Studio**.
5. Inspect the restored flows, component settings and selected pack before generation. Review generated file diffs and run application tests. Restoring a model does not automatically restore matching developer Java, external databases or delivered messages.

For a failed version migration, follow [migration snapshot restoration](IkasanVersionMigration.md#restore-versus-migrate-back). Do not replace only the model while leaving the project POM and generated Java on another Ikasan version.

Models, adjacent backups and migration snapshots can contain entered credentials and endpoint details. Apply the same access controls and sharing review to backups as to the project. Use your team's secret-management conventions and do not commit actual credentials.


## Meta-pack revision mismatch

New saves of configured document-format models include `studio.metaPackRevision`. If the installed pack has another revision, Studio preserves the file and blocks loading/saving rather than silently changing its metadata and generation templates. Older documents without a lock are still accepted and gain one on save.

Restore the required external revision through **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs…** and restart, or review **Adopt Installed Meta-Pack Revision…** to explicitly update the model lock. Adoption validates the model with the installed revision, keeps the original as `model.json.bak.1`, and requires a fresh review if the file changes. Regenerate, inspect and test application output afterwards. A model backup locked to an unavailable revision also needs that revision restored. See [meta-pack lifecycle and locks](CustomMetaPackHandover.md#project-revision-locks-and-deliberate-adoption).

## Reviewed model repair

**Review Model Repair…** handles an installed pack revision mismatch and the retired
V5.0.1-SNAPSHOT → V5.1.0 transition. The preview validates the entire proposed model
and renders application templates in memory before offering an Apply confirmation.
It changes only the model’s pack ID, revision and runtime identity as needed; flows,
component configuration, provenance and developer code are preserved.

Stop the module and save open project files before applying. The original model is
retained exactly as `model.json.bak.1`; a stale review or failed validation prevents
replacement. Studio reloads the repaired model before allowing normal saves. Then
regenerate code, reload Maven and build/test against the selected runtime and JDK.
The preview checks model/template compatibility, not runtime delivery or Java compilation.

Repair does not infer arbitrary version migrations, replace missing custom packs,
or guess fixes for malformed JSON or invalid component settings. Restore a validated
backup or install the required external pack for those cases. Existing explicit
revision adoption remains available under Tools.
