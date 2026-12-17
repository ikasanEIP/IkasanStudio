# Internal acceptance record

For each component record the source revision, runtime library coordinates/hash, pack revision,
Ikasan/JDK version, generated example and test report paths. Replace "pending" with evidence, not
with an assumption that the public starter's results apply to the private component.

- Inventory covers inherited APIs, constructor/factory/wiring and real configuration types.
- Metadata passes schema/semantic validation with no invented or unused fields.
- Palette identity, help and property grouping make the supported operation understandable.
- Generated POM resolves the actual internal library and converges on the intended Ikasan runtime.
- Generated code compiles and constructs the shared subclass, not merely the standard base class.
- Configured strings, booleans, numeric zero, lists/maps and empty/unset values bind as intended.
- Secret values are absent from checked-in fixtures, pack resources, reports and external handovers.
- Model save/reload is stable and developer-owned implementation code is preserved.
- REST imports select the right runtime class and apply only verified configuration bindings.
- First delivery, idle readiness and later delivery pass without application/flow restart or bean reset.
- Configured failure policy/rollback and explicit stop release resources as appropriate.
- [Check versions and reproducibility](MAVEN_SETUP.md#repeatable-builds-and-coordinated-versions). Two clean packages produce the same JAR SHA-256. Record the hash.
- Actual JAR passes installer validation and contains only the complete pack's allowed resources.
- Reinstalling the identical external JAR leaves the installation unchanged. Changed bytes under its existing revision are rejected.
- Install, IDE restart, selection, generation and revision update/rollback work in the target Studio build.

## Generated application and deployment

Use the [application acceptance runner](APPLICATION_ACCEPTANCE.md) with your pack JAR,
saved model and approved probe. Record the report path, model and pack hashes, required
library hashes and ZIP selector. Keep separate records for the public example and your
own application. Mark unavailable checks as incomplete. Record `build.offlineRepeat`
when checking cache readiness. Use `--runtime --shell-launch` to verify a packaged
Shell script and record the OS. The verifier leaves CI deployment to the deployment team.

Record the test project, JDK, profile, commands and results for the [layout checks](GENERATION_RULES.md#application-layout).

- [ ] `mvn clean verify` passes at the application root. `jar/pom.xml` compiles both source trees into one application JAR.
- [ ] Regeneration preserves the saved model, developer edits in `jar/src/` and shared `config/<name>.properties`.
- [ ] The component binds the expected value with **Project defaults**, test overrides and private overrides. Local backups use the intended persistence path.
- [ ] Check each advertised [profile](../reference/ProjectLayout.md#distribution-profiles). The CI selector matches the ZIP. Inspect the extracted launchers, application JAR, Shell libraries and any selected H2 or migration files. Exclude test and private settings, including inside nested JARs.
- [ ] For Shell, verify `<deployment>-distribution-<version>.zip` contains `<deployment>-<version>/lib/<deployment>-<version>.jar`. Check file-based settings or both service lookups as appropriate. Record actual startup and delivery separately from launcher help.
- [ ] For an adopted checkout, confirm the original CI build and delegated flows still work. Mark this check inapplicable for a fresh project.

Contract/generation checks and actual application-runtime evidence are separate. Record any unavailable
external systems as incomplete prerequisites. Do not publish a pack as certified from JSON validation alone.
