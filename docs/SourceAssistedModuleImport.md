# Import a module from runtime metadata and a source checkout

**Tools → Ikasan Studio → Import & Export → Import Module…** guides the transfer into an existing Studio
Maven project. It combines runtime acquisition, local source review and local
configuration. This workflow needs no AI service, Copilot connection or internet-based
source analysis. Use a fresh destination project when evaluating an existing application.

To keep the original checkout, Java, tests and CI assembly in place, use [Enable Studio on Existing Module](ExistingModuleAdoption.md). In new destination projects the application POM is `jar/pom.xml`, developer sources live in `jar/src` and shared settings live in `config/<name>.properties`. Older projects use `user/src` relative to the application reactor. See [Project layout](ProjectLayout.md).

Choose the checkout once. Studio keeps the same window open from source comparison
through Maven reload and the final Spring review. You decide what to save at two points.

| Action | What Studio writes |
| --- | --- |
| **Save and Continue** | Selected files and edits, approved POM additions, any accepted local registration, factory and builder changes, and a transfer report |
| **Save Wiring and Finish** or **Finish and Save Report** | A new user-owned Spring configuration if selected, and a final report linking to the transfer report |

The optional properties step follows the final review. It has its own preview and save action.

## 1. Fetch and review the runtime model

Select **Import an Ikasan module**, then choose **Fetch from running module…**, supply its URL and registered module name, then
select the matching meta-pack and application package. Review the topology/configuration
import as usual. See [runtime JSON import](IkasanRuntimeJson.md) for endpoints, credentials
and version matching. The wizard enables **Review source code from the original project**. This optional step also applies when importing a Studio model. **Import local configuration** is a separate optional follow-up for either import type; when both are selected, properties follow source review. Source review opens only after model validation and generation succeed.

Runtime import commits the model and generates Studio-owned files. Cancelling a later
source or configuration stage does not undo that model import. No stage starts or stops
the running source module.

## 2. Review the original source checkout

Choose the original Maven project or reactor directory containing `src/main/java`.
Browse starts comparison automatically. For a typed/pasted path, press Enter or leave
the field; press Enter again to refresh after edits. Directory errors appear inline.
The checkout stays unchanged. Analysis reads local files and does not execute
application classes, Maven plugins, builds or scripts.

Before defaults are selected, Studio compares the imported model's exact, case-sensitive
module name with `module.name` declarations in source properties and the saved model
of a Studio checkout. Generated source properties/models supply identity evidence;
generated Spring factories remain excluded from transfer. One narrow exception recovers
Studio's JMS trusted-package context helper when runtime configuration refers to it.
The source review offers the extracted helper as a developer-owned Java file, preserving
the original trusted packages and runtime binary name (including `$`) without copying
its enclosing Spring configuration. Review and copy that row with the other required
classes. Existing files remain protected and source/configuration changes require a
fresh review. Missing or ambiguous helper sources produce a review warning; Studio
does not infer trust packages or enable trust for all packages. Folder names and Maven
artifact IDs are hints, never proof of identity. Referenced implementation matches are
shown as additional evidence.

A unique matching application in a reactor is selected automatically. Otherwise choose
the source module before comparison. Sibling module code/properties/dependencies are
excluded; verified local-parent POM declarations are retained. Mismatched names, missing
names, external placeholders and conflicting profile names require **Use this checkout
anyway** before selection/import is enabled. Approving restores the normal default
selections. The completion report records identity evidence and any explicit override.
Changes to the imported model or checkout identity metadata require a fresh comparison.

Runtime components that wrap a developer-supplied delegate use the meta-pack's declared
implementation contract during import. The outer runtime class is not used as its own
delegate. Source comparison can identify one public, concrete implementation of an
injected contract from its declared interfaces or locally available base classes and
offer its Spring registration. Multiple compatible implementations remain a manual
wiring decision; Studio does not choose one arbitrarily. Copy the required source and
review Spring registration before running the imported module.

When the original factory contains a literal class argument for a missing, meta-pack-declared
builder setting, **Review builder settings…** offers the recovered value and source location.
For example, `setObjectClass(Payload.class)` can restore an XML converter's missing JAXB
class. This works from explicit class imports or fully qualified class literals; computed
expressions, wildcard imports, duplicate setters and ambiguous factories are not guessed.
Existing model values are never replaced. **Apply with import** stages the settings;
**Revert builder settings** discards them. **Save and Continue** saves an exact model backup
under `jar/import-reviews/` and writes the recovered model and affected generated
factories in the same protected transaction as the selected source copies. Later
regeneration retains the recovered settings. Cancelling before this save discards the pending source changes.

The **Classes and Dependencies** table shows original-source evidence on the left and proposed
destination paths on the right. **Copy all new** stages every missing file and preserves
existing files, dependency choices and staged edits. Choose **Revert** to discard a pending
change. **Show identical files** reveals exact matches. Dependency rows, unresolved wiring
issues and pending edits remain visible. Studio compares the files in the background.

- Exact implementation types referenced by generated `@Resource` fields and matching
  original `@Bean` methods seed the recommendations. Explicit imports, AST type references,
  same-package helpers, used wildcard imports and static imports extend the source set.
  This is conservative static analysis, not complete Java symbol or dependency resolution.
- Java files retain their package, original bytes, comments and line endings beneath
  `jar/src/main/java`. Files start without pending copies. Use **Copy all** in the
  middle column to stage a complete original file, or copy individual changes in its diff.
  Review original Spring wiring and flow debug subclasses carefully before copying.
- Original Spring configuration and classes containing `@Bean` methods are unselected by
  default. The original Spring Boot application is excluded because Studio supplies startup.
  Copying an old configuration wholesale can duplicate Studio's native components and beans.
- Literal `@PropertySource("classpath:…properties")` resources on recommended source classes
  are offered at the same path beneath `jar/src/main/resources`. Canonical application
  properties are reviewed separately for local configuration.
- Ordinary additional direct Maven dependencies are selected by default. Original
  explicit versions, exclusions, scopes and optional flags are retained. An omitted
  version remains omitted and uses destination dependency management, so JAXB API/runtime
  declarations do not require a separate decision just because their version is inherited.
  Existing declarations are not duplicated. Conflicting source-module versions, unresolved
  expressions, non-portable system dependencies and platform-baseline declarations remain
  manual review items. Double-click their description to inspect the declarations.
  Use **Review POM Changes…** to compare the full current and proposed destination POM.
  Original parents, BOMs, repositories, profiles and plugins are not automatically copied.

Double-click a row or press Enter to open IntelliJ's native diff. The original is on
the left. For approved Java source files, the destination on the right is an editable
preview: use the normal diff arrows to copy individual changes, or edit it directly.
Click **Save preview** to keep the diff edits in memory and stage that row for import.
**Cancel** or closing the comparison discards edits from that comparison session,
preserving any previously staged copy. Saving a preview does not write project files.
Reopening the file starts from the current staged preview. The middle button changes to **Revert** after a whole-file copy or
partial edit. Revert restores the starting destination preview and removes that file
from the pending import; manually restoring the starting text also clears the edit. Cancelling or changing checkout discards staged edits. Copy all or Save preview authorises replacement of that file. No source/destination files are written until
**Save and Continue**. Whole-file imports without staged edits retain original bytes.

Properties resources and dependency comparisons remain read-only.
Dependency rows compare the original declaration with its current or staged destination counterpart,
including unresolved/manual-review declarations. Opening a comparison alone does not
change import selection. The middle column contains the copy/revert actions.

`DebugTransitionComponent` and `DeepCopyUtil` in their exact Studio packages appear in
**Studio support files**, immediately after **Classes and Dependencies**. They are
supplied for the destination meta-pack and start without pending copies. Exactly identical
files are hidden by default; select **Show identical files** to reveal them. The equality
check is cached during background analysis and compares original bytes, including comments,
formatting and line endings. Matching source/destination files are hidden even when they differ
from the raw generated template (for example after IntelliJ shortens imports). Missing or
unverified destination files and actual source/destination differences stay visible,
as do files with pending edits. The tab offers
the same **Copy all**, **Revert** and editable diff with **Save preview**/**Cancel**.
Use a partial merge for useful custom debug code, taking care to retain target-version
API compatibility. Customer classes with the same simple names remain normal source choices.
Destination files are compared with templates rendered from the saved model. Formatting
and comments are ignored for classification; the diff retains the exact snapshots.

Copy all or Save preview explicitly authorises replacement of that support file.
Applying a changed support file records its destination in
`jar/import-reviews/support-customisations.txt`; normal regeneration then preserves it
as developer code. Keep this file with the project. Untouched support files continue to
be supplied by Studio. To restore template generation for a customised support file,
remove its line from this record and regenerate; that explicitly replaces the local file.
When upgrading Ikasan, review customised support classes against the target APIs.
The saved model, customisation record and source/destination snapshots are rechecked
before applying, and the original checkout remains unchanged.

Only explicitly staged developer-owned files are replaced; changed source, destination, POM or generated bean contracts
invalidate the corresponding review. Reanalyse after edits. Multiple selected source files
cannot target the same destination. File writes are rolled back on a transfer failure.

The source transfer scan excludes test sources, generated/build output, previous local
override copies and symbolic links. The scan is bounded
to 10,000 visited entries, 64 MiB of relevant input, and 2 MiB per read file. The separate
configuration step can suggest matching test properties for local launches. Select a narrower
module directory if the reactor is too large. Reflective/dynamic references, custom composed
Spring annotations, inherited build configuration and non-properties resources require review.

## 3. Review local Spring wiring and save the transfer

Source review has two tabs: **Classes and Dependencies** and **Studio support files**.
Selected Spring configuration and dependency decisions appear on their rows with a warning icon;
select a row to see the action and source locations beneath the table. Scan failures
without a matching file appear as non-copyable rows in
**Classes and Dependencies**, so they remain visible without another review tab.
Copy, Save preview and Revert update these details in the background. Routine identity,
transfer and property-file inventories stay in the saved import report. Confirmation-only
Spring bean/wiring reminders are also retained in that report rather than shown as
extra rows or warning markers in the source-import screen.

**Copy all** or **Save preview** explicitly chooses the content to replace that destination
file when you choose **Save and Continue**. Studio checks for intervening edits and
leaves unselected files alone.

For a dependency marked for manual review, **Copy Anyway** explains why it was
held back and previews the declaration. Confirming stages only that dependency.
**Revert** discards the staged addition. **Save and Continue** writes approved
declarations into the destination POM.

Finish the wiring under `jar/src/main/java/`, in a package scanned by the generated application's
`@ComponentScan`, or add an explicit, narrowly scoped registration there. Classes keep
their original packages; copying a class does not automatically put its package into the
application's component scan. Use the original factory call sites to determine real property
prefixes and configuration resource IDs. Match the required names or supply explicit
aliases/qualifiers. Avoid scanning unrelated original configuration or creating circular
bean dependencies. The importer does not rewrite arbitrary Spring factories or invent
constructor arguments, configuration IDs, business values or placeholder defaults.

A copied Spring provider outside the destination scan is an actionable scan issue,
not a confirmation-only wiring reminder. Register it explicitly, for example using
`@Configuration` and `@Import(TheCopiedComponent.class)` in a new user-owned class
under `org.ikasan.studio.boot.imported`, which the generated Application already scans.
For public, concrete copied Spring components, **Review Spring registration…** offers
a new user-owned configuration with only those explicit imports. Review the Java,
choose **Include in Import**, then **Save and Continue** to create it together with
the selected source files. **Revert Spring registration** removes that staged choice.
Existing user files are never overwritten; filename collisions select a fresh name.
Source review can also offer an explicit import for a public copied Spring factory.
The preview lists its bean methods and property-binding prefixes. It flags cases
where a simple factory body constructs the required class but the method declares
a different bean name or return type. For an unambiguous, selected factory copy,
review can also stage a concrete return type and a bean alias while retaining the
original name and factory body. The preview shows both changes and lets you opt
out of the signature adaptation. Ambiguous matches and edited destination copies
require manual review. A known bean-name conflict prevents offering the factory import.

If a flow constructs a component directly, for example
`.converter("Object Converter", new MessageConverter())`, look for **Beans to create
from original constructor calls**. Studio can offer a named `@Bean("objectConverter")`
that returns `new MessageConverter()` in the same user-owned configuration. This
requires a unique match to the generated field and a public, concrete local class
with an accessible no-argument constructor. Studio checks your staged edits or the
copy you are keeping. You can accept this registration on an existing import without
copying the original flow or replacing existing Java files. **View bean details and
original calls** shows where Studio found the construction.

Plain classes without a matching call, constructors with arguments, anonymous
implementations and ambiguous wiring require manual review. Explicit resource
names must match the imported component name.
The review recognises literal imports from existing scanned user configurations and
requires reanalysis if that reviewed wiring changes. This keeps copied packages intact
without scanning unrelated original application configuration.

If you choose **Save and Continue** with an outstanding local registration, Studio
opens that review for you. **Include and Save** accepts the displayed changes.
**Save Without Registration** leaves the wiring for you to complete. Cancel returns to
the comparison. On later imports, an existing factory can differ because of the alias
or concrete return type you accepted. If **Replace file** would remove a required bean
that Studio can verify, Studio refuses the replacement. Choose **Revert** for that row
or preserve the wiring in a merge.

## 4. Review factory calls and remaining issues

When you add dependencies or the original flow calls a factory inline, Studio refreshes
the destination files, reloads Maven and waits for IntelliJ indexing. The window shows
progress. **Open Transfer Report** shows which changes you already saved.
Studio checks the public factory API on the generated flow's runtime classpath.
The factory can come from a compiled library or from the copied sources. For a
copied factory that inherits `create` from a dependency, Studio checks the inherited
return type and separately checks how Spring registers the factory. Library source
is optional.

Review the proposed Java and the **Original factory calls** tab. Studio uses the owning
flow's string literals and `static final String` constants in their original order.
It can combine them with `+`, so `CONFIG_PREFIX + ".producer"` keeps the suffix.
Expressions that call application code require manual review. When the library's Spring
Boot metadata identifies a factory bean, the new configuration uses its qualifier to
avoid registering another instance. A factory call with uncertain arguments, API or
registration stays in **Items still to resolve** with the source location and expected
bean. Check the cited declaration before providing that bean yourself.

Clear the create-file checkbox to see what remains if you skip the proposal.
**Save Wiring and Finish** creates the displayed file. **Finish and Save Report**
records the remaining work without adding wiring. Both keep all earlier edits intact.

### Recover from an interruption

- If Maven fails or is cancelled, inspect its sync output, correct the POM or repository
  access and choose **Retry Dependency Check**. **Finish with Issues** records the
  incomplete check if you need to finish without those adapters.
- **Pause and Close** keeps the transfer on disk. After reopening the project, choose
  **Tools → Ikasan Studio → Import & Export → Import Source Code… → Resume Saved Import…**.
  The project workspace remembers the checkout and transfer reference. Keep the original
  checkout accessible. Studio rechecks the saved destination and resolves dependencies
  again without repeating source copies or POM edits.
- If the source, destination or library evidence changes before the final save, retry
  and review the new proposal. A different module identity requires a new comparison.

## 5. Import local properties

**Continue to configuration import** offers the discovered
`application.properties`, profile-specific files and other properties in resources or
`config/`, including deployment properties at the reactor root when Java lives in a
child module. Studio preloads a single reactor configuration with a matching literal
`module.name`. An exact filename can also suggest a file when identity is unverified.
If multiple files match, choose one explicitly. Root-level properties can verify a
single-application checkout when their module-name evidence is unambiguous.
Select a different file in the discovered-files dropdown to load it, adapt its settings for
local development, then use **Copy All** or open **Selective Copy** and choose **Save preview**.

For `config/orders.properties`, Studio checks the selected module's
`src/test/resources/orders-override.properties`. For a Maven `src/main/resources/application.properties`
it also checks that module's `src/test/resources/application.properties`. Test files do not
establish module identity or appear in the list of packaged defaults. Inspect **Review Override
Keys…** and choose whether to create and select a [local configuration set](ProjectFilesAndRecovery.md#local-overrides-from-an-original-checkout).
The original application checkout is sufficient for discovery. Library source checkouts are optional.

Use **Review Placeholders…** to supply missing values, select matches from another properties
file or leave references for the runtime environment. Refer to
[local configuration import](ProjectFilesAndRecovery.md#import-local-configuration)
for local storage, precedence and Run/Debug configurations.

The final report under `jar/import-reviews/` lists outstanding issues and links to
the earlier inventory of files, bean contracts, dependency decisions and discovered
property paths. The reports omit property-file contents. They can contain class names,
source paths and factory arguments, so keep them with the project.

**Tools → Ikasan Studio → Import & Export → Import Source Code…** reopens source review for an already
imported/generated module. **Import Configuration…** remains available independently.

## Verify the reconstructed application

Use the JDK required by the selected meta-pack
(JDK 25 for released Ikasan 5.1.0). Compile, package and launch the application with the
intended environment. Class transfer and successful compilation do not prove that its Spring
context or flows work. Check bean names, component scanning, type binding, placeholders,
external dependencies and the original runtime-import review.

Where real external infrastructure is unavailable, record that path as awaiting setup.
Before calling a flow operational, verify first delivery, idle readiness and later delivery
in the same running application without resetting beans or restarting flows. A process that
stays alive while waiting for an unavailable endpoint is not evidence of successful delivery.
