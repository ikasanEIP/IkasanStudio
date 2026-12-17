# Work entirely inside the VDI

## 1. Establish the baseline

**Existing pack** — Start with its `HANDOVER.md` and the
[existing team instructions](../reference/CustomMetaPackHandover.md#join-an-existing-pack).
Use a verified kit outside the repository. Build the team's own POM and run its reference
fixture before changing any component. Preserve the pack ID and approved baseline.

**New pack** — Start from the verified `starter/` only. Keep `AGENTS.md` and the
hidden `.github/` instructions. [Prepare a team handover](../reference/CustomMetaPackHandover.md#hand-over-an-existing-pack)
with repeatable commands and evidence.

For either route, verify the public kit before using it. Record `build-receipt.json`, the ZIP hash and the installed Studio
build. The public example targets Ikasan 5.1.0/JDK 25 (authoring JDK 17, generator API 8). Confirm the shared library actually targets
that release. Choose new coordinates only when creating a new pack.
Keep upstream baseline revision and intentional changes in an internal BASELINE.md.

Keep the full kit, caches, machine settings, credentials and build output outside the
pack repository. Store private descriptors, tests and approved fixtures only in the
team repository. The public example is a teaching aid.

## 2. Inventory one representative shared component

Use prompt 01. Supply the component's local source and existing usage/configuration examples only
as allowed by work policy. If only binaries are available, inspect approved JARs locally with javap
and use available internal documentation. Do not guess default values from bytecode method names
or an interface. Include inherited members and the actual configuration class exposed by REST.

Use COMPONENTS.csv and PROPERTIES.csv as worksheets. Classify how the component is created:
public constructor, factory, builder or Spring bean. Separately classify configuration-bean setters
and constructor dependencies. Record actual input/output types and life-cycle/transaction semantics.
Mark unknown construction/default/type evidence as unresolved and stop that component's generation.

## 3. Implement and test one component

Use prompts 02 and 03. The maintained starter shows a complete current baseline, API 6 palette grouping, deterministic
rendering, resource-only packaging and installer/restart validation. Shared
classes that need more complicated wiring may need a dedicated pack template or a small internal
runtime adapter. Never change the base builder name and assume that creates the subclass.

Add the actual private library dependency to the generated application's descriptor and the authoring
project's test classpath. Configure its version/BOM handling explicitly. Choose private coordinates if starting a new pack; keep an existing private pack ID stable. Tag actual
shared descriptors with `"paletteGroup": "Shared"`; the manifest must declare API 8 or higher.

For a separate pack repository, run its own `mvn clean verify` on JDK 17 with the
kit's writable `work/maven-repository`. Only use `verify.py --build-only` when testing
edits inside the extracted kit's `starter/`. Provision missing libraries and Maven plugins
through the approved route. Preserve test expectations. Review upstream changes regularly.

## 4. Prove import and generated application behaviour

Use [the acceptance runner](APPLICATION_ACCEPTANCE.md) with a representative model,
the new pack JAR and the approved application JDK. Save each run in a fresh directory.

Use prompt 04. Create synthetic module/configuration REST fixtures using the real class names but
no production values. Check exact class matching, field mappings, null/omitted values and unknown
fields. Keep Studio property aliases distinct from genuine REST name differences.

Generate a separate scratch application and follow the [application layout checks](GENERATION_RULES.md#application-layout).
Use the application JDK to run `mvn clean verify` from its root. Check the selected
[distribution profile](../reference/ProjectLayout.md#distribution-profiles) against the CI artifact.
Use local test transports or approved work endpoints to verify first delivery, idle readiness,
second delivery, failure/rollback behaviour where relevant, stop and cleanup. Contract validation is
not runtime certification. A MANUAL flow awaiting an endpoint is incomplete, not a passing demo.

## 5. Release internally

Use prompt 05. Review the JAR to confirm there are no implementation classes or unrelated packs.
Verify the actual archive using the inherited archive test, install it through Tools → Ikasan Studio
→ Versions & Meta-Packs → Manage Meta-Packs… → Install from JAR…, restart the IDE and select the custom pack in a scratch project. Test managed
updates/revision locks before adopting a new revision. Increment packVersion for every release;
retain previous JARs and record hashes. Runtime library and pack are separate internal deliverables.

Keep inventory evidence, fixtures, adapted descriptors, generated outputs, actual runtime reports and
the private pack inside work. External Studio maintenance needs only a synthetic reproduction using
public classes and synthetic values if an engine limitation is found—not screenshots of private code.
