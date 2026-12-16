# What the pack should describe

A component descriptor describes a concrete palette entry. It is not a place to implement the
shared library's business rules. The library continues to own that behaviour; Studio configures it.
Read schemas/component.schema.json and reference/METAPACK.md alongside the public example.

| Evidence from the library | Pack treatment |
| --- | --- |
| Actual concrete runtime class | implementingClass; use the runtime class, not the builder class |
| Builder really constructs that concrete class | Existing builder template can be used if signatures match |
| Usable direct constructor and supported setters | Direct construction, as in Example Uppercase Converter |
| Constructor arguments, Spring references or unusual configuration wiring | Dedicated supported template or separate internal runtime adapter; no guessed schema fields |
| Scalar configuration parameter | Verified propertyDataType, setter/config binding and external property label |
| List<String> or Map<String,String> | Supported typed collection metadata; test empty, escaping and external overrides |
| Arbitrary nested objects, expressions or non-string map entries | Explicit configuration bean/adapter or documented unsupported shape; do not pretend it is a string map |
| Existing implementation referenced by runtime import | Preserve it; do not generate a replacement business stub |
| Runtime Maven library | Component `jarDependencies` for the application, plus explicit authoring test dependencies |
| Deployment credentials | Secret/password treatment and synthetic fixture placeholders; no real values in the pack |

## Application layout

Run `python verify.py` in the kit root on JDK 17 to build the starter. Install the pack JAR
and create a **separate scratch application** in Studio. Use JDK 17 for the V4 application
or JDK 25 for V5. Paths below start at the application workspace root.

1. **Check generation.** Studio selects the directories and creates the Maven build.
   `jar/pom.xml` compiles `generated/src/main/java/` and `jar/src/main/java/` into one JAR.
   Check that it resolves your runtime library from the component descriptor. Keep
   business logic and Spring wiring in the developer tree. Regenerate after an edit and
   verify it survives. Keep `generated/src/main/model/model.json` under version control.
2. **Prove the settings order.** Use a real component property and synthetic test data.
   For example, for a project named `orders` with a boolean debug setting, use the
   following files. Replace `orders.publisher.debug` with the actual binding key.

   | File | Test value |
   | --- | --- |
   | `generated/src/main/resources/application.properties` | Check the generated default and import. Change defaults through Studio. |
   | `config/orders.properties` | Set `orders.publisher.debug=${publisher.debug}` and `publisher.debug=false` on separate lines. |
   | `jar/src/test/resources/orders-override.properties` | Set `publisher.debug=true`. Keep the seeded `persistence.dir=./jar/persistence`. |
   | `config/local/local-execution-overrides.properties` | Temporarily set `publisher.debug=false`. Keep this file out of Git. |

   With **Project defaults**, expect `false`. With the suggested **local** set, expect
   `true` before adding the private value and `false` afterwards. Relaunch between checks.
   Inspect the bound Java value. Check saved configuration sets and external overrides if
   results differ. See [settings and file names](../reference/ProjectLayout.md#application-settings-and-local-overrides).
3. **Check deployment.** Run `mvn clean verify` from the application root. Studio creates
   the standard assembly. The pack declares profiles under `distribution` in `metapack.json`
   and can supply environment files under `studio/metapack/<id>/distribution/bin/`.
   Both API 8 starters default to `IKASAN_SHELL_CONFIG_SERVICE`. Check that the Shell
   and application both retrieve the correct settings. The file-based `IKASAN_SHELL`
   profile includes shared settings. Compare the [archive contents](../reference/ProjectLayout.md#distribution-profiles)
   with CI. Neither profile should ship test or private overrides.

Older Studio projects may use `user/src/` and `studio-local.properties`. Leave those paths
in place. For [an existing Maven checkout](../reference/ExistingModuleAdoption.md), respect
the recorded flow owners and original deployment build. When importing into a separate
project, check the [reviewed configuration files](../reference/SourceAssistedModuleImport.md)
and the selected Run and Debug set before diagnosing a missing property.

## Language and factory wiring

Use Java for generated applications, runtime adapters, authoring helpers and tests. A Kotlin adapter
is appropriate when a specific IntelliJ API makes it necessary. Document the API it wraps and keep
application and pack logic in Java.

Keep component construction behind the library's public API. Generated Java should show how
Spring obtains the factory, the name and type of any bean the flow injects, and how the factory
gets its arguments. For `create(suffix, prefix)`, preserve argument order and map each value to
its original configuration setting. Give separately configured instances distinct identities.
If the runtime export lacks a required value, surface the choice for review.

Compile and start representative generated flows with the published binary dependency. Verify the
bindings for two instances where supported, and exercise export, import and regeneration for
components that support runtime import. See the [component wiring contract](../reference/METAPACK.md#component-wiring-contracts).

For REST-aware components, runtimeConfigurationProperties declares verified bindings.
runtimeConfigurationClass must match the reported configuration class, or it is derived from the
configuration property's usageDataType. runtimeConfigurationMappings is REST name → Studio name,
only for actual discrepancies. Do not fuzzy-match names. runtimeConfigurationDefaults suppresses
review only when the same configuration class and a verified typed default match. Inherited builder
overrides matter: a Java field initializer alone may not describe the constructed component's default.

A missing value member or explicit JSON null is unset. Preserve it without inventing 0, false or an
empty string. Conversely false and 0 are real configured values. Unknown values remain provenance
and actionable review; copying configuration into provenance does not mean it was applied.

Use the starter contract and archive tests as references, not their passing results as certification of
new components. Include an assertion on the constructed runtime class and meaningful property values,
not merely a generated source substring. Keep production/shared classes outside the resource-only JAR.

The public kit does not contain a universal Java-to-meta-pack extractor. Copilot inventories and
implements against explicit evidence, one component at a time. A REST export alone cannot reveal
constructors, required injected dependencies, every default or all builder behaviour.
