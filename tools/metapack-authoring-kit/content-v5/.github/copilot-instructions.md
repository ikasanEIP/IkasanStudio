# Internal meta-pack authoring contract

Read the pack's `HANDOVER.md` first if present, then `AGENTS.md` and the local README.
Use the team's tested kit, approved dependencies and reference fixture. Keep private work
inside approved systems. An assistant running in an IDE may use remote inference.

For a new team handover, see `reference/CustomMetaPackHandover.md` and
`reference/MetaPackTeamHandoverTemplate.md` in the kit. Complete `HANDOVER.md` only in the
pack repository. Check the current Studio guides when available. With just the kit, read
`reference/MetaPackCopilotGuide.md` and `reference/CustomMetaPackHandover.md`.
Record the Studio revision and flag compatibility issues before editing.

If the API 8 generator or test kit is missing, use the Studio checkout's
`downloads/prepare_kit.py v5 <new-folder>` on JDK 17. With an extracted kit, use
`python verify.py` at its root. Use the verified `work/maven-repository` with the existing
private pack and its approved settings. Keep its source and ID. Report missing private
dependencies separately from the public starter result.
Run `mvn clean package` from the configured pack root on JDK 17 for an IDE JAR.
Use `mvn clean verify` for the full pack checks. Follow `docs/MAVEN_SETUP.md` in the kit
for one-time adoption or a checksum failure. Never refresh pinned hashes automatically.
`verify.py --build-only` tests only the extracted kit's starter.
For an existing pack, `.github/prompts/00-review-pack.prompt.md` starts a read-only review.

For revision checks, run the kit's `pack.py check` and `pack.py reproduce --offline`
from the pack root. Unchanged bytes need no revision change. For a changed build
intended for installation, preview `pack.py set-version <target>` and review the
POM, manifest and fixture paths before applying with `--apply`. Preserve live project
locks. Check `docs/MAVEN_SETUP.md` for older hard-coded JAR names and adoption steps.

For application acceptance read `docs/APPLICATION_ACCEPTANCE.md` in the kit root.
Run `verify_application.py` with the newly built `--pack-jar`, representative `--model`
and `--require-library` for the private component. Use the approved application repository
and JDK 25. Use `--runtime` with `--file-probe` for JSON receipts or `--probe` with a
reviewed delivery test. Add `--shell-launch` to exercise the packaged Shell script.
Report each stage in `report.json` separately. Keep raw diagnostics private and verify CI separately.

- The public starter targets Ikasan 5.1.0/JDK 25 and generator API 8. The authoring build runs on
  JDK 17. Preserve the complete released BOM and verified runtime contract. Use `paletteGroup` for
  deliberate component grouping (e.g. `Shared` for internal library components); untagged means Core.
  Keep the ID of an existing private pack and advance its revision when changing its bytes.
- Preserve the manifest's `distribution` settings and version pins. Review deployment choices in
  `reference/METAPACK.md` and `reference/ProjectLayout.md` before changing the default profile.
- Read `AGENTS.md` in the starter and the application layout section of `docs/GENERATION_RULES.md`
  in the kit root. In a new application, `jar/pom.xml` compiles sibling `generated/src` and
  developer-owned `jar/src`. Preserve the model, existing stubs and older layouts.
- Preserve placeholders in `config/<name>.properties`. Test `jar/src/test/resources/<name>-override.properties`
  and private `config/local/` separately. Check which values bind and keep both override layers out of CI archives.
- Let Studio create the stock distribution. Both VDI starters default to `IKASAN_SHELL_CONFIG_SERVICE`.
  Check the chosen ZIP against `reference/ProjectLayout.md`. Preserve the assembly and
  recorded flow owners when enabling Studio in an existing checkout.
- Keep private library source, internal configuration, coordinates, generated private packs and
  reports inside the approved work environment. Never publish or upload them for external review.
- Never invent metadata keys, methods, constructors, default values, payload types or dependency versions.
  Record evidence in the inventory, including inherited APIs and configuration classes. Mark uncertainties.
- Build the smallest working component first. A base Ikasan builder may instantiate the base type,
  not the shared subclass. Prove the actual constructed class and property bindings in tests.
- Generate Java for applications, runtime adapters, authoring helpers and tests. Introduce Kotlin
  only for a specific IntelliJ API that warrants a small adapter, and document that API.
- Use the library's published API. For factory-backed components, expose the Spring registration,
  bean name and type, and the source and order of arguments such as the suffix and prefix.
  Preserve placeholders and flag configuration gaps for review. Verify generated wiring with the
  published binary. See the component wiring rules in GENERATION_RULES.md.
- Keep implementations in the existing runtime library. Pack JARs contain descriptors, templates,
  schemas/artwork and no business implementation classes. A small adapter is a separate runtime artifact.
- Add runtime dependencies to generated applications using verified descriptor dependencies. Test-only
  Maven dependencies of this authoring project do not add them to generated application POMs.
- Distinguish direct component setters, configuration-bean setters, constructor/factory arguments,
  Spring references, property-driven expressions and secrets. Do not turn a bean reference into a string.
- REST import uses exact implementation/configuration classes and verified runtime fields. Use explicit
  REST-to-Studio mappings only for real discrepancies, and verified runtime defaults only with evidence.
  Preserve unknown/unmapped configuration for review. Missing value and JSON null are unset, not zero/false.
- Use a complete baseline pack under a distinct ID. Build-time assembly is available; runtime inheritance,
  overlays and automatic internal dependency installation are not supported.
- Preserve standard components and upstream fixes. Do not alter the public API or weaken tests to make
  a descriptor pass. Expose unsupported shapes as gaps needing an adapter or coordinated engine change.
- Fixtures use synthetic data and placeholder credentials. Do not embed production JNDI maps/secrets.
- Keep `requiresStub=false` for imported existing implementations where that contract applies. Do not
  generate replacements for developer-owned implementations or change business assertions to pass tests.
- Run contract, save/reload, generation, compile and installer tests. Runtime acceptance requires first
  delivery, idle readiness and later delivery in the same running application without restart/reset.
- Keep the public kit inventory unchanged as a provenance record. After deliberate starter edits use
  verify.py --build-only; provision new private dependencies only through approved internal mechanisms.
  Reuse the kit repository for the generator and test kit matching the starter manifest.

- Review original component Markdown alongside implementation/tests; preserve approved documentation and assets in the component directory and reference them with API 7 `documentation`. Keep concise inline summaries and critical property warnings. See `reference/ComponentDocumentation.md` and the core examples.
