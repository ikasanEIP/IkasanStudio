# Ikasan Studio Meta-Pack Compliance

This document defines the compatibility contract every Ikasan Studio meta-pack must satisfy. A meta-pack is
one tested Ikasan dependency platform; it is not a collection of independently selected library versions.

## Required manifest

Each pack directory under `studio/metapack/` must contain `metapack.json` alongside its `library/` and
`templates/` directories. This example shows the minimum structure. For a new pack, keep the full
manifest from the matching starter, including its compatibility overrides and deployment settings.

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
  "compatibilityOverrides": []
}
```

- New packs use schema 2. `packVersion` is the independent artifact revision;
  `generatorApiVersion` must be supported by the target generator (currently 1–8).
  Optional [distribution profiles](METAPACK.md#distribution-profiles-generator-api-8) require API 8. Verify the built archive against the target Shell and configuration service before rollout.
  Templates using per-component harness adapters require API 4; optional `mavenPlugins` defaults require API 5. Optional component `paletteGroup` labels require API 6. Optional component `documentation` requires API 7 and must resolve to a non-empty UTF-8 Markdown resource within its component directory (see [documentation contract](../../../../../docs/ComponentDocumentation.md)).
  Schema 1 remains a legacy loading format.
- `id` must exactly match the meta-pack directory name.
- `ikasanVersion` is the exact tested release, never a range or an `x` version.
- `javaVersion` is the Java release used by generated modules.
- `dependencyManagement` must contain the published BOM used by that Ikasan release.
- An Ikasan BOM version must equal `ikasanVersion`.
- Snapshot coordinates are allowed only in a deliberately snapshot-labelled development pack and must not be
  shipped in a Marketplace release. Snapshot development help links may use a full 40-character source
  commit; released packs must use their exact Ikasan release tag.

Studio imports each declared BOM into generated Maven projects and writes `version.ikasan` from the manifest.
Direct `org.ikasan` dependencies are emitted without versions so Maven obtains one coherent set from the BOM.

## Component dependencies

Component and component-type metadata declare only dependencies needed when that component is used.

- All `org.ikasan` dependency versions in source metadata, when present for readability, must equal the
  manifest's `ikasanVersion`. Studio removes those versions from generated POMs.
- Do not choose a newer transitive dependency merely because it is newer. The BOM is authoritative.
- Prefer omitting versions that the BOM manages.
- A direct third-party version is permitted only when the component genuinely requires an override. Add the
  same coordinate to `compatibilityOverrides`, with the exact version and a concrete reason.
- Never add transitive repair pins merely to hide a missing or unpublished BOM. Publish/fix the matching Ikasan
  BOM, or keep the meta-pack out of release.

## Compatibility overrides

Overrides are temporary, reviewable exceptions:

```json
{
  "groupId": "example.group",
  "artifactId": "example-artifact",
  "version": "1.2.3",
  "reason": "Required because ...; remove when ..."
}
```

An override must not use a range, `LATEST`, or `RELEASE`. Remove it as soon as the corresponding BOM manages
the required version.

## Required verification

The machine-readable JSON Schemas are in [`schema/`](schema/). Studio additionally performs semantic validation
which JSON Schema cannot express, including cross-file references, unique component identities, property
conditions, display ordering, templates, icons, conversion recipes, Java names, version namespaces and help
links. JSON duplicate-key detection is enabled while reading every metadata source.

For a Studio checkout, run the Gradle checks below with the pack on the test classpath.
An independent Maven project uses its pack contract and archive tests, plus the BOM,
help-link and application checks below. The VDI kit's `verify.py` covers the starter
build. Run the application checks separately with the target JDK and runtime dependencies.

1. Run `./gradlew validateMetaPacks`. This runs the complete Studio test suite, generated-output tests and the
   independent BOM resolution check and live HTTPS help-link verification.
2. Generate a maximal fixture module exercising every component in the pack.
3. Run Maven dependency resolution and compile/test the generated project on `javaVersion`.
4. Run Maven Enforcer dependency convergence (or inspect an equivalent dependency tree).
5. Confirm every Ikasan platform dependency resolves to `ikasanVersion`. Independently versioned
   artifacts published under `org.ikasan` (such as a third-party library fork) require a documented
   exact coordinate/version and evidence from the corresponding platform dependency declarations.
   Audit those exact versions too; do not exempt a whole group or add Maven pins to conceal mismatches.
6. Test a minimal module as well as the maximal fixture so optional components do not hide missing basics.
7. For inclusion in Studio, run the Ikasan Studio Gradle test suite. Manifest and metadata validation failures are release blockers.
8. For supported third-party factory wiring, verify the [component wiring contract](METAPACK.md#component-wiring-contracts)
   using the published binary dependency, including runtime import and regeneration where supported.
9. Check the [generated application layout](METAPACK.md#templates-and-ownership). Run
   `mvn clean verify` from the application workspace root. Ensure `jar/pom.xml` compiles
   both source trees. Regenerate after editing a developer stub and shared settings.
   Check that the edits survive and that local overrides bind in the documented order.
10. Build each advertised [distribution profile](METAPACK.md#distribution-profiles-generator-api-8).
    Inspect the ZIP and its application JAR for local settings or test data. Check the
    archive name, launchers, required libraries and configuration source with the target CI.
    For an adopted checkout, verify the existing assembly and recorded flow ownership.

The manifest is loaded and validated before Studio exposes a packaged component library. Missing manifests,
mixed Ikasan versions, conflicting explicit versions, blank override reasons, and mismatched BOM versions make
the pack unavailable rather than allowing it to generate an unpredictable project.

Loading is atomic. If any category or component file is unreadable or invalid, Studio rejects the entire pack
and reports the source paths and validation failures; it never silently offers a partially loaded library.

