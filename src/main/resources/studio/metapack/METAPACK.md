# Ikasan Studio Meta-Packs

Use the [Copilot guide for pack authors](../../../../../docs/MetaPackCopilotGuide.md)
to review an existing pack or test the first component in a new one.

## What is a meta-pack?

A meta-pack is the version-specific compatibility layer between Ikasan Studio's version-neutral design model
and a particular Ikasan release.

The Studio model records the developer's intent: modules, flows, components, routes, properties and exception
handling. A meta-pack supplies the Ikasan-specific knowledge needed to present those choices in the designer
and turn the model into a working Maven project.

Each meta-pack therefore represents one tested development platform. It is more than a component catalogue or
a collection of templates: its metadata, dependency-management contract and templates must work together for
the exact Ikasan version declared in its manifest.

## What does a meta-pack provide?

A meta-pack provides:

- A catalogue of modules, flows, consumers, producers, converters, translators, routers and other components.
- Component property definitions, defaults, validation, help text and display information.
- Input and output type information used to guide flow construction and report likely type mismatches.
- Conversion recipes and implementation templates for common integration patterns.
- Component artwork used by the palette and designer canvas.
- FreeMarker templates that generate Java, Maven and configuration artefacts.
- An exact Ikasan version, Java version and Maven BOM contract.

This allows the Studio user interface and persisted model to remain largely independent of an Ikasan release,
while generated code continues to use the APIs and conventions appropriate to that release.

## Lifecycle in Studio

When a developer selects a meta-pack, Studio:

1. Loads and validates its `metapack.json` manifest.
2. Loads the component categories and individual component metadata.
3. Builds the palette and property editors from that metadata.
4. Uses the metadata to validate and explain the designed flows.
5. Uses the pack's templates to generate the project artefacts.
6. Imports the declared BOM and applies the pack's Java version to the generated Maven project.

Changing a module to another meta-pack is a migration between compatibility platforms. Studio recreates the
version-specific component metadata and generated output while retaining compatible values from the
version-neutral model.

## Directory structure

Each resource-only pack JAR contains one pack under `studio/metapack/<id>/`. For example,
the V4 library and templates live together in the following tree.

```text
studio/metapack/
└── V4.1.6/
    ├── metapack.json
    ├── library/
    │   ├── Consumer/
    │   │   ├── component-type-meta_en_GB.json
    │   │   └── components/
    │   ├── Producer/
    │   └── ...
    ├── templates/
    └── distribution/bin/    optional Shell environment files
```

The main elements are:

- `metapack.json` — the pack identity and build contract.
- `library/` — component categories, component definitions, help text and icons.
- `templates/` — version-specific FreeMarker templates used during generation.
- `distribution/bin/` — optional environment files for [distribution profiles](#distribution-profiles-generator-api-8).

For the Maven project Studio creates from this pack, see [templates and ownership](#templates-and-ownership).

Machine-readable schemas for these files live in [`schema/`](schema/). The schemas provide editor/tooling
support, while Studio's semantic validator checks relationships between files and resources.

The directory name is the stable identifier stored in the Studio model, such as `V3.3.9` or `V4.1.6`. The
manifest separately records the exact tested Ikasan release, such as `4.1.6`.

## Manifest and dependency management

The manifest declares the pack's exact build platform. This abbreviated example shows the Maven
plugin defaults. When creating a pack, start from the complete manifest for your runtime and
retain its reviewed overrides and distribution settings. See the [developer handover](../../../../../docs/CustomMetaPackHandover.md#start-here).

```json
{
  "schemaVersion": 2,
  "packVersion": "0.1.0-SNAPSHOT",
  "generatorApiVersion": 8,
  "id": "AcmeIkasan4",
  "ikasanVersion": "4.1.6",
  "javaVersion": "17",
  "dependencyManagement": [
    {
      "groupId": "org.ikasan",
      "artifactId": "ikasan-eip-standalone-bom",
      "version": "4.1.6"
    }
  ],
  "compatibilityOverrides": [],
  "mavenPlugins": [
    {"groupId": "org.apache.maven.plugins", "artifactId": "maven-compiler-plugin", "version": "3.8.0"},
    {"groupId": "org.apache.maven.plugins", "artifactId": "maven-surefire-plugin", "version": "3.2.5"}
  ]
}
```

Generator API 5 adds optional `mavenPlugins` coordinates. Studio supplies missing versions through
Maven `pluginManagement`. For a new project, check both the root parent and `jar/pom.xml`.
Studio preserves explicit versions, configuration and executions. Both IDE generation and
offline/migration rendering use the same build contract. Legacy packs without `mavenPlugins` retain their
existing behaviour. Plugin versions must be fixed; unresolved expressions and version ranges are rejected.
The compiler default retains Studio's existing 3.8.0 baseline, while Surefire 3.2.5 matches Studio's
existing generated flow-test build. These are Studio defaults, not a claim that all Ikasan archetypes
use those exact plugin versions.

Generator API 6 introduces the optional component descriptor field `paletteGroup`. It affects only
palette filtering, not component identity, generation or runtime configuration. For example, add
`"paletteGroup": "Shared"` to descriptors for your shared library. This requires at least API 6.
Keep API 8 when using the current starters. Components without the field are grouped under Core, so existing complete packs
remain valid and retain their existing components. Any non-blank group label of up to 80 characters
(without surrounding whitespace or control characters) is supported; the palette offers All and the
pack's distinct groups when more than one group exists. Use consistent spelling and casing. Advance the
pack revision when releasing a changed descriptor; API 5 and earlier packs need no edits.

Generator API 7 introduces optional `documentation` in component descriptors,
referencing a UTF-8 Markdown file relative to the component directory. Studio
opens the bundled documentation in a read-only editor tab. Keep compact
`helpText` and property help; reuse the approved original Markdown and local assets.
See [component documentation](../../../../../docs/ComponentDocumentation.md)
for resource layout, limits, rendering and authoring guidance. API 1–6 packs
without this field require no changes.

Component metadata normally names required Maven dependencies without versions. The imported BOM supplies one
coherent, Ikasan-tested dependency set. A direct version is an exceptional compatibility override and must be
declared and explained in the manifest.

This avoids accidental dependency selection through Maven's nearest-definition rules and prevents different
components from silently assembling an untested mixture of library versions.

## Distribution profiles (generator API 8)

Studio owns Maven assembly, repackaging and file protection. The pack declares which layouts its runtime supports and the default for a new project. Existing projects keep their choice. A pack without `distribution` supports Studio Standalone only. To offer the profiles, advance `packVersion`, set `generatorApiVersion` to 8 and add a `distribution` object in `metapack.json`.

The bundled Ikasan 4.1.6 and 5.1.0 packs default to `IKASAN_SHELL` for deployments with configuration files. The independent Ikasan 4.1.6 example below selects `IKASAN_SHELL_CONFIG_SERVICE` for a configuration service. Both Shell profiles produce `<deployment>-distribution-<version>.zip` with one `<deployment>-<version>/` root. The service profile omits the external `config/` directory. Use the versions from the matching runtime's pack when adapting this example.

```json
{
  "distribution": {
    "defaultProfile": "IKASAN_SHELL_CONFIG_SERVICE",
    "supportedProfiles": ["STUDIO_STANDALONE", "IKASAN_SHELL", "IKASAN_SHELL_CONFIG_SERVICE"],
    "springBootVersion": "3.5.15",
    "configClientVersion": "4.3.4",
    "migrationTools": true,
    "shellNeedsCrypto": true
  }
}
```

- Include the default once in the list of distinct supported profiles. Both Shell profiles require a fixed Spring Boot Maven plugin version and the matching `org.ikasan:ikasan-shell-distribution` ZIP. The service profile also needs a fixed Spring Cloud Config Client version compatible with that Boot line. Enable migration tools only where the Shell ZIP supplies them.
- `shellNeedsCrypto` is a compatibility setting for the published 4.1.6 and 5.1.0 Shell archives. Their configuration-service client requires `TextEncryptor` and the Shell JAR omits it. Enable it only for an affected release with Spring Boot's `org.springframework.boot.loader.launch.PropertiesLauncher`. The assembly copies the resolved Spring Security Crypto JAR into `lib/shell/` and supplies the two configuration-service launchers. Recheck the published archive and service lookup before upgrading.
- If an organisation requires a parent, add `"mavenParent": {"groupId":"org.example","artifactId":"build","version":"1.2.3"}` inside `distribution`. Studio seeds it only when the root has no parent. Review the resulting effective POM for inherited plugin executions. Keep private coordinates in your own pack.
- Optional `runtimeDependencies` is an array of the same fixed coordinates. It adds deployment dependencies to `distribution/pom.xml`. Use the normal component dependency contract for libraries needed during Java compilation. Studio manages the Shell ZIP, H2 and configuration client separately. Pack-supplied coordinates are seeded on setup or explicit review and stay in the project across profile changes.
- A pack can supply UTF-8 environment files up to 64 KiB each under `studio/metapack/<id>/distribution/bin/`. Use `simple-env.sh` and `simple-env.bat` for the file-based Shell or `config-service-env.sh` and `config-service-env.bat` for the service profile. Keep the service's `MODULE_NAME` in sync with `@studio.distribution.name@` and preserve externally supplied configuration. Maven filters the files at package time. Verify the resulting scripts for both target platforms. Never include credentials or local machine paths. Existing project files take precedence.

Build each offered profile with the target JDK and inspect the final ZIP, nested libraries, scripts and service lookup. Test with a deployment name different from the Maven artifact ID. Check the actual release process, including how CI identifies the ZIP, the configuration service and the external database. See [application layout](../../../../../docs/ProjectLayout.md#distribution-profiles).

## Component metadata

A component definition describes both designer behaviour and generation behaviour. Depending on the component,
it can include:

- Its name, category, implementing class and factory or builder method.
- Required Maven dependencies.
- Mandatory and optional properties.
- Defaults, choices, validation rules and contextual help.
- Declared input and output types.
- User-implemented class requirements and FreeMarker templates.
- Metadata-driven conversion recipes.
- An optional `testPayloadAdapter` for constructing interface-based synthetic payloads. The supported
  `ikasan-file-transfer-payload` adapter presents a single-file chooser and reconstructs an Ikasan `Payload`
  with the selected filename, bytes and standard `fileName` attribute inside the debug module.

Keep metadata declarative wherever possible. General Studio behaviour should interpret metadata rather than
contain special cases for individual Ikasan components.

Category help should explain the general concept once. Component help should add only information specific to
that implementation. Studio presents the category help first and the component-specific help in a subsequent
paragraph.

### Component wiring contracts

Use these rules when authoring a pack by hand or with a coding assistant.

1. **Build against the published library API.** Declare the Maven dependency and supported version through the
   pack's dependency rules. Call the library's documented constructor, builder or factory and keep the
   library responsible for creating and configuring its components.
2. **Make Spring wiring visible in generated Java.** Show how the factory enters the Spring context and how
   the flow gets the instance. When the flow injects a named bean, expose that name with a compatible declared
   return type. For a factory call such as `create(suffix, prefix)`, keep the argument order and the link to
   the component's settings visible. Give separately configured instances distinct identities.
3. **Preserve the public configuration contract.** Record the exact exported component and configuration
   classes, property names and value types using the supported metadata. Model any prefix or suffix that
   affects binding through supported metadata and templates. Preserve deployment placeholders. If export
   payloads omit wiring information, make the required choice visible for review before generating that wiring.
4. **Verify the binary-only path.** Resolve the published dependency in a clean generated project and start a
   representative flow. Where the library supports two instances of one type, give them different settings
   and verify that each binds to its own configuration. For supported runtime import, verify that an exported
   flow can be imported, regenerated and run with the same wiring and routing behaviour.

For legacy imports, source review can recover application-specific choices such as a prefix and suffix.
The pack owns the reusable mapping from those choices to the library's public API.

## Templates and ownership

Studio chooses the application layout and resolves output paths. The pack supplies component
metadata, dependencies, templates and supported deployment profiles. Keep directory creation,
Maven source roots and assembly generation in Studio. A component template should work with
both a new project and a project that retains its earlier layout.

### New application projects

Open the workspace root. `generated/` and `jar/` are siblings. The parent `pom.xml` builds the
reactor and `jar/pom.xml` compiles both source trees into one application JAR.

| Workspace path | What the pack author should verify |
| --- | --- |
| `generated/src/main/model/model.json` | Commit the saved model. Preserve it when cleaning generated output. |
| `generated/src/main/java/` and `generated/src/main/resources/` | Regenerate from the model and templates. Keep custom logic out of these files. |
| `jar/src/main/java/` and `jar/src/main/resources/` | Preserve developer code, Spring wiring and resources. Seed missing stubs only. Keep `requiresStub=false` for an existing implementation. |
| `generated/src/test/`, `jar/src/test/` and optional `user-flow-tests/` | Keep generated verification separate from application tests and developer-owned flow scenarios. |
| `bin/` and `distribution/` | Check launchers and the built ZIP against the selected [profile](#distribution-profiles-generator-api-8). |

Declare libraries used by generated Java in the component's `jarDependencies`. Verify that
`jar/pom.xml` resolves them. A pack test dependency or a deployment-only
`distribution.runtimeDependencies` entry cannot supply a missing compile dependency.

### Configuration in a generated application

Preserve property keys and placeholders when generating settings. For example, a shared
`orders.publisher.debug=${publisher.debug}` can use a test value of `publisher.debug=false`.
Check the bound boolean in the running application. Keep machine-specific values out of the pack.

For the suggested **local** Run and Debug set, these files load in order. Later values win.

1. `generated/src/main/resources/application.properties` contains generated defaults.
2. Studio imports developer-owned `config/<name>.properties` for shared settings.
3. `jar/src/test/resources/<name>-override.properties` supplies team-safe test defaults.
4. Git-ignored `config/local/local-execution-overrides.properties` supplies private values.

Use the stable module name from `ikasan-studio.properties` (formerly `.ikasan-studio/layout.properties`). **Project defaults** uses
the first two layers. Saved sets retain their file selections. New local test overrides set
`persistence.dir=./jar/persistence` relative to the workspace root. Keep test overrides and
private settings out of deployment ZIPs. See the [layout guide](../../../../../docs/ProjectLayout.md)
for reserved names and the settings supplied by each profile.

### Existing applications

Older flat and nested reactors keep their `generated/` and `user/` trees relative to the
application root, with `studio-local.properties` where present. Studio resolves logical
paths such as `user/src/main/java` to `jar/src/main/java` in new workspaces. Avoid hard-coded
path substitutions in pack templates.

When a team [enables Studio in an existing checkout](../../../../../docs/ExistingModuleAdoption.md),
respect the flow ownership recorded in `ikasan-studio-flow-owners.json` (formerly `.ikasan-studio/flow-owners.json`). The team retains
its original parent, launch scripts and deployment assembly. A pack default does not switch
that CI build to Studio's packaging.

## Creating or updating a meta-pack

The usual process is:

1. Choose one exact Ikasan release and identify its published BOM and supported Java version.
2. Copy the closest compatible pack as a starting point.
3. Give the new directory and manifest a stable pack identifier.
4. Update component metadata against the actual APIs of that Ikasan release.
5. Update templates for changed packages, builders, properties and configuration conventions.
6. Remove versions from dependencies managed by the BOM.
7. Document any unavoidable explicit dependency override in the manifest.
8. Generate minimal and maximal example modules and compile them with the declared Java version.
9. Run the meta-pack validation, BOM-resolution and complete Studio test suites.

Use the corresponding Ikasan source tree when validating APIs and generated code. Do not infer compatibility
from another major version.

For a separate custom-pack project and the install/restart workflow, see the
[custom meta-pack handover](../../../../../docs/CustomMetaPackHandover.md).

## Further requirements

The normative rules and release checklist are defined in
[`METAPACK_COMPLIANCE.md`](METAPACK_COMPLIANCE.md). A pack that fails those rules should not be made available
to users or included in a Marketplace release.

## Flow-test observation capabilities

A consumer can declare `flowTestInputMode: "self-generating"` when starting the flow supplies
continuous input without a test sender. List properties that change this contract in
`flowTestInputModeInvalidatedByProperties` (for example a custom event provider).
A discard producer can declare `flowTestObservationOnly: true`: reaching it is observable,
but it has no business output or external delivery contract. Do not set this flag for external
producers or use it to skip content, log-format or persistence assertions.

Only a direct consumer-to-producer flow with these capabilities, no invalidating property,
no branches and no exception resolver receives the compact observation scaffold. Other flows
retain explicit input, path and payload assertions. The version-specific
`flowObservationTestTemplate_en.ftl` and shared support template own the generated test code.
Consumers may also declare `flowTestExpectedInitialOutputs`, an ordered array of up to 100
text samples from their default provider. The scaffold snapshots these literals into developer-owned
test source; it never loads target-pack expectations at runtime or updates assertions on migration.
Omit the array for sources with no deterministic initial payload contract. Invalidating properties
also invalidate these expectations, causing fallback to the explicit scenario scaffold.

The observation retains only the declared initial samples, verifies their content and order,
requires first and later producer invocation while the same flow is running, and verifies stopped
state during bounded test teardown. Without samples it checks invocation/state only. It does not
claim to verify idle behaviour, subsequent payload content or external delivery.

`flowTestInputMode: "sample-submission"` supplies fixture guidance for generated sample consumers
that implement `submitNow(String)` while running and a per-class `fixture-input-enabled` property
which disables automatic polling for deterministic tests. Submission itself requires no opt-in. It does not
inspect existing developer code: generated tests call the declared submitNow API directly.
Shared properties default those consumers to fixture-input-enabled=true; explicit false settings are preserved. This mode never selects the automatic observation-only scaffold.

### File-delivery flow-test guidance

A producer may declare `flowTestFileDelivery: true` when its observable outcome is delivered
files. For a single such producer, the scenario template emits a receiver-check outline using
shared `assertFileContents` / `assertDeliveredFileContents` helpers. FTP and SFTP declare this
capability; the generator does not select it by component name or implementing class. The
`supportsTestFtpServer` and `supportsTestSftpServer` capabilities select local server directory assertions.
The developer reviews expected text and filename patterns; custom external servers also need a receiver directory;
local-file consumers alone do not imply file output. These checks read UTF-8 files visible to
the test JVM; they do not implement remote FTP/SFTP access or binary comparison.

### Automatic verification contracts

`generatedVerificationTest_en.ftl`, `generatedVerificationSupport_en.ftl` and
`generatedVerificationMaven_en.ftl` produce the explicitly refreshed, Studio-owned structural
baseline under `generated/src/test`. The Maven template contributes test dependencies and
Surefire configuration to the existing application POM. `usesBuilderInFactory` determines whether a component getter can be asserted.
`verificationImplementationContract` optionally names the user implementation's raw interface
when different from `componentType` (for example `FilterRule`). These checks never infer custom
business input or start external endpoints. Runtime coverage remains explicitly not verified.

### Developer import migration rules

Directional migration JSON may declare `userImportPrefixes`, separately from model `typePrefixes`.
Keys and values must be Java package prefixes ending in a dot. These trusted rules are used
only when the developer opts in during preview. The shared engine edits import declarations
in developer Java sources (`jar/src/main/java` in new workspaces, `user/src/main/java` relative
to older application roots), preserving tests, literals, comments and other code. Do not use this
mechanism for behavioural API changes; add only mappings verified for the version pair.

`userImportApplicability` is required when import mappings are present, for example
`{"sourceMajor": 3, "targetMajor": 4}` for 3.x → 4.x. The loader rejects a rule whose
major-version direction does not match its source/target identities. Reverse mappings
use their own 4.x → 3.x declaration. This describes rule applicability; it does not widen
the set of tested/supported migration version pairs.

A filter can declare `flowTestPassThroughFilter: true` only when its standard implementation
always forwards the input. This lets the flow-test generator include `.filter(componentName)`
in an otherwise linear expected path. Debug Transition uses this capability. The default is
false: ordinary filters, routing, splitting and exception-resolution scenarios still need
explicit expectations. Developer-owned changes to the filter must be reviewed when completing
the test scaffold; this flag does not prove custom code is pass-through.

#### SMTP flow-test fixtures

`supportsTestMailServer` opts a component into local SMTP test generation and the generation
dialog checkbox. The pack's `localSmtpTestServerTemplate_en.ftl` owns the adapter contract:
`getConfiguration()` exposes the email connection setters used by that template. The generator
passes flow/component names, not Java implementation checks. A new component with a different
configuration API needs a corresponding pack adapter before enabling this capability.
Keep the GreenMail dependency in `flowTestPomTemplate_en.ftl` aligned with the endpoint's Mail
API, independently of JMS namespace changes. Both currently bundled email endpoints use Javax
Mail. The fixture must bind loopback, allocate its port, never forward messages, and close with
the test application or after startup failure.


#### SFTP flow-test fixtures

`supportsTestSftpServer` opts consumers/producers into the local SFTP generation choice.
The pack's helper configures the actual endpoint before flow startup; Ikasan builder proxies and producers
expose the SFTP configuration through `getConfiguration()`.
The configuration contract includes remote host/port, credentials, private key/passphrase,
known-hosts filename, preferred key exchange and source/output directory setters. Consumer
configuration also exposes `setMinAge(Long)`. `filenamePattern` and its externalised property
label supply input filtering. The core generator selects these behaviours by capability,
not component class name. Each endpoint gets a separate JUnit-owned server directory.
Keep helper APIs and SSHD dependencies aligned with the pack's Java/Ikasan baseline.

Consumers forwarding a raw Quartz timer context can declare `flowTestInputMode: "scheduled-context"`.
This generates synchronous `ScheduledEventFixture` input and fixture-text extraction for assertions.
Declare `flowTestInputModeInvalidatedByProperties: ["messageProvider"]` when a custom provider
changes the payload contract. This mode verifies processing, not scheduling accuracy.

## Runtime JSON import mappings

`runtimeImplementingClass` optionally declares the exact concrete class exported by a running module when it differs from the historical `implementingClass` used in Studio models. Runtime import matches either identity, with the same component contract check; persisted models and generation keep `implementingClass` and `additionalKey`. This is an explicit class mapping, never a name, package-prefix or inheritance guess. FTP/SFTP producers use it because their historical Studio identity is a shared builder marker. Configuration-class and field-type validation still apply.

`ComponentMeta.runtimeConfigurationProperties` is an optional list of Studio properties verified to map to runtime configuration parameters. Names match exactly by default. The importer also requires the configuration JSON's `implementingClass` to match `runtimeConfigurationClass`, or the `configuration` property's `usageDataType` when no explicit class is declared. Declare only verified scalar or string-collection mappings for that pack's Ikasan API. Unknown fields and incompatible value types remain in the retained source snapshot and are reported, never guessed. The bundled mappings cover verified scalar settings for scheduled, JMS, FTP/SFTP, local-file, email and logging components.

`runtimeConfigurationMappings` declares only name discrepancies, as REST parameter → Studio property, for example `{"mailHost":"mailhost"}`. Targets must be listed in `runtimeConfigurationProperties`. Do not add identity mappings or multiple REST names for the same target; mappings cannot shadow another exact runtime parameter. Import and native model save/load use the same binding in both directions, keeping exported parameter names correct for Ikasan. Incorrect value types or configuration classes remain unapplied and require review. Unrecognised names are never matched fuzzily. Existing application-property labels and Java setter overrides remain independent of the runtime parameter name.

`runtimeConfigurationDefaults` optionally maps runtime parameter names to typed, non-null JSON defaults verified against the generated runtime construction for this pack. When the exact configuration class matches, an unmapped value equal to its declared default is preserved in provenance without an unnecessary review warning. This does not apply configuration values or add generator setters. Changed values, unknown fields and mismatched classes still require review; strings are not coerced into numbers or booleans. Verify both the runtime default and any builder overrides before declaring a default. Scheduled Consumer declares the empty `cronExpressions` list, empty `passthroughProperties` map, `persistentRecovery=true` and `recoveryTolerance=1800000` for V3, V4 and V5. FTP Consumer declares the same inherited scheduling/recovery defaults plus `provideRelativePath=false`, verified against `FtpConsumerConfiguration` and the FTP builder in all three versions.

Local File Consumer imports the typed `filenames` list in V3, V4 and both V5 packs. Its verified unmapped defaults are `cronExpressions=[]`, `dynamicFileName=false`, `followSymbolicLinks=true`, `passthroughProperties={}`, `persistentRecovery=true` and `recoveryTolerance=1800000`, checked against `FileConsumerConfiguration`, its inherited `ScheduledConsumerConfiguration` and the file consumer builder. SFTP Consumer imports `filterDuplicates`, `filterOnFilename`, `filterOnLastModifiedDate` and `moveOnSuccess`; it declares the inherited scheduling/recovery defaults plus `provideRelativePath=false`. SFTP Producer declares `dontUseFileRename=false`. Changed unmapped values still require review. The [configuration audit](../../../../../docs/RuntimeImportConfigurationAudit.md) records sources, remaining unsupported fields and the independent field/type coverage fixture.

Runtime implementation classes may identify several palette variants. The importer asks the developer to select among exact matches; configuration class names alone do not identify message-provider wiring. User implementations require the existing `requiresStub=false` contract to avoid replacement stub generation. See [runtime JSON import](../../../../../docs/IkasanRuntimeJson.md).

### String collection properties

Set `propertyDataType` to `java.util.List` or `java.util.Map`, with `usageDataType` set to `java.util.List<String>` or `java.util.Map<String, String>`. This explicitly selects structured string-collection editing, validation, JSON persistence and Java generation. Do not use it for collections of objects or class/bean references. Defaults must be arrays of strings or objects with string values. Lists preserve duplicates and order; maps require unique keys. Null means unset, while empty arrays/objects are explicit values.

Declare a property in `runtimeConfigurationProperties` only after checking the runtime configuration getter and builder setter for that pack. Verified collection mappings include Email Producer's three recipient lists and `extendedMailSessionProperties`, plus Spring JMS Producer/Consumer `connectionFactoryJndiProperties` and `destinationJndiProperties`. Complete JMS maps take precedence over the corresponding individual JNDI setters during generation, including defaults; empty maps must stay empty. Existing `usageDataType`-only list fields retain their original handling.

Collection properties with a `propertyConfigFileLabel` emit JSON in application.properties and are read by the component factory's `stringCollectionProperties_en.ftl` helper. Lists also accept older comma-separated deployment overrides. Collection setters without an external property label receive generated mutable Java collections. Test escaping, empty/unset, wrong entry types, legacy input and both runtime imports and Studio persistence before adding further mappings.

### Flow-test delivery strategies

`flowTestDeliveryStrategy` selects receiver assertions independently of the component's
Java implementation: `none`, `file`, `ftp`, `sftp`, or `smtp`. Bundled producers declare
this explicitly. Older packs without the declaration retain the legacy capability-flag
selection. The general scaffold delegates delivery interpretation to `FlowTestDelivery`.

SMTP components declare `flowTestRecipientProperties` as groups of alternative property
names, for example `[["toRecipient", "toRecipients"], ["ccRecipient", "ccRecipients"],
["bccRecipient", "bccRecipients"]]`. Each group contributes literal addresses from one
configured property (a string or list). Conflicting alternatives, duplicate addresses,
expressions, or non-simple addresses leave recipient review guidance instead of an inferred
count. Clear configurations generate one expected body per recipient. These expectations
are a generation-time snapshot, deliberately visible and editable in the developer's test;
configuration changes do not silently update developer-owned assertions.


## Environment-specific component settings

Give built-in scalar and string-list/map setter properties a `propertyConfigFileLabel`
so configured values are written to `application.properties` and injected into generated
factories. New keys should identify both the flow and the component to avoid collisions
between multiple instances. Preserve published keys when extending an existing pack.
Unset optional values must remain absent, while explicit zero and false values must survive.

Use `propertyDataType: java.util.Map` or `java.util.List` for string collections, as well as
the corresponding generic `usageDataType`; this enables structured editing and property
serialization. Do not encode Java expressions as collection values.

Keep Java implementations, custom configuration beans, class literals and configuration
resource identifiers as references/identity rather than property bindings. A custom
configuration bean remains an explicit extension point for developer-owned fields and
behaviour; exposing standard settings must not replace or overwrite it.

### Historical Studio property names

`legacyPropertyAliases` maps old Studio property names to canonical properties. Aliases are applied when reading legacy flat models and Studio document containers, and when converting legacy models for saving. Different values under both names are rejected rather than choosing one. Saves use canonical names. Alias sources cannot shadow current properties or form chains. Keep existing `propertyConfigFileLabel` strings when renaming a property so application-property overrides remain compatible. The bundled packs correct `hasAttachments` to `hasAttachment`, SFTP `knownHostFilename` to `knownHostsFilename`, and SFTP producer `cleanupChunks` to `cleanUpChunks`. See the [property naming audit](../../../../../docs/MetaPackPropertyNamingAudit-2026-10-26.md) for source checks and intentional API differences.

The historical aliases are temporary for this development cycle and are scheduled for removal in the next release. Do not use `legacyPropertyAliases` for REST naming differences. Before removal, resave development projects/examples with canonical names and complete the cleanup checklist in the naming audit.


## Property validation safety (generator API 2)

Property metadata `validation` expressions use [RE2/J](https://github.com/google/re2j),
with full-string matching and a maximum expression length of 4,096 UTF-16 characters.
RE2/J avoids catastrophic backtracking. Lookahead/lookbehind, backreferences,
possessive quantifiers and Java-only character classes/flags are unsupported.
Counted repetitions are subject to RE2/J's own limits (at most 1,000).
Unsupported expressions fail pack validation with the component/property path and
migration guidance; Studio never skips the rule or falls back to Java regex.
Use RE2/J's syntax and character-class semantics, including its treatment of Unicode
and line terminators. Test accepted and rejected values, not only compilation.

For Java package names, use `"validationKind": "JAVA_PACKAGE"` instead of a keyword
negative-lookahead expression. This validates each Java identifier and rejects Java
keywords, boolean/null literals and the single underscore using the Java 17 language
name contract (also valid for released Ikasan 5 Java 25 packages). An optional
`validation` expression is applied in addition to the semantic rule. Unknown kinds
are rejected. The same predicate runs in the editor, saved-model readiness checks
and AI proposal validation; the AI component catalogue includes `validationKind`.

`validationKind` requires generator API 2 or later. Keep the highest API required
by the whole pack, including API 8 for distribution profiles. Studio still accepts
API 1 packs whose expressions satisfy this RE2/J policy. When migrating validation
rules, publish a new immutable revision and test with the current generator.
The Java API's `getValidationPattern()` now returns `com.google.re2j.Pattern`;
source consumers must rebuild, and should use `hasValidation()` and
`matchesValidation(value)` to include semantic rules.

This policy applies to **meta-pack property validation**, not to regex values in the
application being generated. For example, FTP filename patterns remain Java regex
expressions interpreted by the Ikasan runtime. The FTP metadata check still rejects
a leading bare `*`, `+` or `?` without changing those runtime expressions.

The V5.1.0 adapter and ExampleIkasan5 introduced these rules in pack revision
1.0.2. For models locked to an earlier revision, use the explicit
**Adopt Installed Meta-Pack Revision…** workflow and its backup.


## Independent H2 (generator API 3)

The engine now supplies `IndependentH2.java`; packs no longer provide
`h2StartStopPom_en.ftl`. H2 is resolved from the project's own Maven runtime classpath,
with no separate pinned server POM. API 3 introduced this contract; current engines
still accept API 1/2 packs. See [independent H2](../../../../../docs/IndependentH2.md)
for lifecycle, revision adoption and database compatibility details.


## Per-component harness overrides (generator API 4)

The bundled factory templates call the generated `StudioHarnessOverrides.apply` adapter
after building supported FTP, SFTP, email and JMS-reader endpoints. Use
`HarnessOverrides.selectionId(module, flow, flowElement)` for the selection identity;
a JMS reader follows its owning producer. The generator supplies `harnessSupport`
for the factory's Environment injection and emits the common adapter, separate
`studio-harness.properties` and launch inventory. The `ftps` builder flag must also
honour `StudioHarnessOverrides.isEnabled` before the component is built.

These overrides require generator API 4 or later. Keep API 8 in the current starters.
Older packs remain loadable. Their unchanged factories do not
offer the new selective overrides. The application properties import the harness file's
private namespace; importing the file never enables an override. Studio enables only
the component identities saved in the selected IntelliJ Application configuration.
