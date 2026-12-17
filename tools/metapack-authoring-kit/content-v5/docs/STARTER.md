# VdiExampleIkasan5 — complete public API 8 starter

Joining an existing project? Start in that checkout with its `HANDOVER.md` and build
its own POM. See `reference/CustomMetaPackHandover.md` in the kit for setup.

This standalone Maven project authors one resource-only pack:
`org.ikasan.metapack:vdi-ikasan5-metapack:1.0.4`. It is assembled from the current official V5.1.0
resource tree with its own ID and revision. No Studio checkout or Gradle build is needed on the VDI.
After preparing the kit, run `mvn clean package` here on JDK 17. Run `mvn clean verify`
for installer checks. If you move this starter, follow `docs/MAVEN_SETUP.md` in the kit.

The generated application uses Ikasan 5.1.0/JDK 25 LTS, not the authoring JDK. The public example
model connects an Event Generating Consumer to a Dev Null Producer and is rendered by the restart
probe at `target/demo-render/model.json`. This is generation evidence, not runtime delivery evidence.
The Dev Null Producer descriptor has `"paletteGroup": "Example"` to demonstrate API 6 filtering;
all other untagged standard components remain under Core. No private/shared component is included.

If starting a new private pack, choose a distinct ID and Maven coordinates, keep the manifest/runtime
contract, and adapt the tests and archive paths consistently. For an existing pack, preserve
its source and ID. Use the public engine/test-kit repository
and verify the existing pack independently. Tag actual private components `"paletteGroup": "Shared"`
(or another consistent pack-defined group) and keep `generatorApiVersion` at least 8.

The kit sets `distribution.defaultProfile` to `IKASAN_SHELL_CONFIG_SERVICE`. This puts the Shell
launchers and `config-service-env.sh` directly in the versioned directory inside
`<deployment>-distribution-<version>.zip`. Set `CONFIG_SERVICE_URL` at deployment and supply the
module settings through that service. For a file-based deployment select `IKASAN_SHELL`.
Keep the matching version pins. Use a separate JDK 25 application for the
[layout checks](../docs/GENERATION_RULES.md#application-layout). Review
[deployment defaults and environment files](../reference/METAPACK.md#distribution-profiles-generator-api-8).
Verify the [Shell layout](../reference/ProjectLayout.md#distribution-profiles) with your deployment tooling.

The kit provides the current official baseline and tests. It does not install private runtime libraries
or generated application dependencies. Keep the authoring artifact and actual runtime libraries separate.
