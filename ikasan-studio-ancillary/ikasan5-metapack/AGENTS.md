# External Ikasan 5 pack authoring

For an existing pack, compare it with the matching release and preserve intentional
customisations. Use `docs/MetaPackCopilotGuide.md` in the Studio checkout or
`reference/MetaPackCopilotGuide.md` in the offline kit when available.

This directory is an independently buildable Maven project. Keep its POM free of parent
or relative-path dependencies on the Studio checkout. Resources under src/main/resources
are the complete distributable pack; tests must not leak into its JAR. Test with mvn verify.
Use Studio's published/local test kit only in test scope. The resource-only authoring build
uses Java 17; generated applications target Java 25 and the exact released BOM in metapack.json.
Keep POM and manifest pack revisions aligned. Preserve the pack ID for existing models;
use a distinct ID when adapting this project for another runtime/library. Advance the pack
revision when changing published content. Never change business expectations or suppress
rollback diagnostics to claim runtime readiness. See README.md for the installation demo.

## Authoring rules

Use Java for generated applications, runtime adapters, authoring helpers and tests. Use a small
Kotlin adapter only for a specific IntelliJ API and document that dependency.

Use the published library API for component construction. Make Spring registration, bean names and
types, the factory call and the origin and order of its arguments visible in generated Java. Preserve
configuration placeholders and give distinct instances distinct identities. Flag missing information
from runtime exports for review. Verify generated wiring with the published binary, including
export, import and regeneration where runtime import is supported.

## Verify the application layout

Build the pack here with JDK 17. Install it in Studio and generate a separate application.
Run `mvn clean verify` from that workspace root using the application's JDK.

- Studio owns the layout. The application POM `jar/pom.xml` compiles `generated/src/main/java`
  and `jar/src/main/java` into one JAR. Declare compile dependencies in `jarDependencies`.
  Keep the model in `generated/src/main/model/model.json`. Preserve developer implementations
  and Spring wiring under `jar/src`, including edits made after the first generation.
- Test the suggested `local` configuration in order. Generated `application.properties`
  imports shared `config/<name>.properties`. Team defaults in
  `jar/src/test/resources/<name>-override.properties` follow. Private
  `config/local/local-execution-overrides.properties` wins last. Keep the last two files
  out of deployment archives. New local defaults place runtime backups under `jar/persistence/`.
- Leave older reactors in place. When Studio is enabled in an existing checkout, respect
  its recorded flow owners and existing deployment build.
- Studio builds the stock assembly. API 8 packs declare supported profiles and a default
  in `metapack.json`. Check the actual deployment ZIP under `distribution/target/` and
  the settings available at startup. Keep organisation-specific values outside the pack.
