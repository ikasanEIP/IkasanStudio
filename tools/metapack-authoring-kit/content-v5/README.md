# Ikasan 5.1.0 — API 8 offline meta-pack authoring kit

This public kit supplies a complete **VdiExampleIkasan5** pack, the matching Studio generator and test
kit, public Maven build dependencies, sources, schemas and authoring guidance. No private shared
components are included. The example uses a distinct ID so it can coexist with V5.1.0.

- Meta-pack authoring: **JDK 17**, Maven 3.8.6 or newer Maven 3.x, Python 3.10+.
- Generated applications: **Ikasan 5.1.0 / JDK 25 LTS**.
- **Generator API 8** includes `distribution` profiles, `paletteGroup` and bundled `documentation`.
- New projects use **Ikasan Shell with Configuration Service**. Select **Ikasan Shell** for file-based deployment.
- Official baseline revision and build provenance: `build-receipt.json`.

## Verify the public kit on the VDI

If you ran `downloads/prepare_kit.py` successfully, the starter has already passed these checks.
For an existing private project, continue with the private pack instructions below.

Extract the ZIP into a writable folder (e.g. `C:\ikasan5-kit`), preserving the original archive.
Set JAVA_HOME and PATH to an approved JDK 17; install/use approved Python and Maven. From the
extracted kit root run:

```sh
python verify.py --maven /path/to/mvn
```

On Windows use `py -3 verify.py --maven "C:\path\to\maven\bin\mvn.cmd"` if necessary. The verifier
checks the SHA-256 inventory, copies the bundled public repository to `work/maven-repository`, and
runs Maven `clean install` **offline** with neutral settings. Tests check API 8, release/JDK metadata,
group membership, deterministic model rendering, resource-only packaging and installation/discovery
in separate JVMs. No Gradle, Kotlin, IntelliJ SDK, Studio checkout or network is needed for this build.

Equivalent command from `starter/` after the work repository has been prepared (substitute absolute
paths if running from a different directory):

```sh
mvn -B -o -nsu -s ../settings.xml -gs ../settings.xml -Dmaven.repo.local=../work/maven-repository clean install
```

The JAR is `starter/target/vdi-ikasan5-metapack-1.0.3.jar`. A prebuilt copy and public model are in
`samples/`. Install the matching development plugin from `plugin/` if included, then install the
pack through **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs… → Install from JAR…** and restart the IDE. Select
`VdiExampleIkasan5` in a scratch project alongside V5.1.0. The palette has **All**, **Core**, and
**Example**: the public Dev Null Producer alone is tagged Example as a grouping demonstration.

Follow the [application layout checks](docs/GENERATION_RULES.md#application-layout)
in a separate scratch project on JDK 25. Choose **Studio Standalone** for a local demo
without a configuration server. Verify the [deployment ZIP](reference/ProjectLayout.md#distribution-profiles)
separately with the profile your CI uses.

## Continue an existing private pack

Start with the pack's `HANDOVER.md` and the [first-run checks](reference/CustomMetaPackHandover.md#join-an-existing-pack).
Maintainers can [prepare that file once](reference/CustomMetaPackHandover.md#hand-over-an-existing-pack)
using the [blank template](reference/MetaPackTeamHandoverTemplate.md). Keep the completed
copy in the team repository.

Do **not** replace the existing pack's source or change its ID. The kit is a public baseline and
an offline source of the matching `studio-generator` and `studio-test-kit` artifacts, both at
`0.1.0-SNAPSHOT`. Those Maven coordinates are mutable development artifacts; older API 5 or 6 copies
with the same coordinates are not equivalent. Use the kit's verified **new** isolated repository
for the private project, adding private library dependencies through approved internal provisioning.

1. Run the verifier above to prepare `work/maven-repository`. Leave `dependency-repository/`
   pristine; it contains the original public artifacts and checksums.
2. Open the existing private project in your approved IDE and set its Maven local repository to the
   **absolute** path of `work/maven-repository`. For command-line builds use
   `-Dmaven.repo.local=<absolute-path>` with your normal approved Maven settings. Use `-o -nsu` for
   offline builds after all needed private artifacts have been provisioned. Do not use the kit's
   neutral public settings to fetch internal dependencies.
3. Keep `generatorApiVersion: 8` and `"paletteGroup": "Shared"` on the relevant private descriptors.
   Keep the actual 5.1.0 BOM, Java 25 and security overrides; advance the private pack revision when
   changing released content. Verify matching POM/manifest revisions.
4. For service-based deployment, set `distribution.defaultProfile` to `IKASAN_SHELL_CONFIG_SERVICE`
   in the private manifest. See `docs/STARTER.md` for the ZIP layout. Existing projects can switch
   through **Tools → Ikasan Studio → Distribution Profile…**.
5. Run your private pack's own `mvn clean verify` on JDK 17, then compile and run a representative
   generated application with JDK 25, using your approved internal Maven repository.

Public verification uses an isolated offline repository. Specify a separate application
cache with `--repository` and use `--resolve` only with approved repositories.
Avoid merging caches. Repository identities, private artifacts and snapshot revisions may differ.
If using another local repository is unavoidable, a maintainer should explicitly install the kit's
matching generator and test-kit binary/POM/source artifacts and provision their declared public
transitive dependencies through the approved route. Keep an inventory of the artifact hashes and
Studio commit. No change to corporate network/proxy settings is required for the public offline build.

## Check the generated application

Run `python verify_application.py --generate-only --output preview` in the extracted kit
for a fresh workspace using the prebuilt sample. The [application acceptance guide](docs/APPLICATION_ACCEPTANCE.md)
covers your own pack JAR and model, JDK 25 compilation, ZIP inspection and delivery probes.
Use a new output directory for each run. `verify.py` prepares a separate application cache
with the source-root plugin. Select it with `--repository work/application-maven-repository`.
Provision other dependencies through approved settings. Use `--resolve --check-offline`
to test both resolution and an offline rebuild. Add `--runtime --shell-launch` to test
the packaged Shell launcher with a compatible profile.

## Extend the example

Already have a pack? Use the [Copilot guide](reference/MetaPackCopilotGuide.md) and
[review prompt](.github/prompts/00-review-pack.prompt.md) to compare it with this kit.

Links between the included manuals work offline. Paths marked “in the Studio checkout”
refer to additional maintainer material outside the kit.

Use `reference/ComponentDocumentation.md` for source-first Markdown authoring and the bundled core examples. Use `docs/WORKFLOW.md`, `docs/GENERATION_RULES.md`, `schemas/`, `reference/`, and the staged
`.github/prompts/` (also copied into `starter/`). Choose a stable private ID/coordinates and revision
before real use. The full copied V5 baseline supports existing standard components; no runtime
inheritance is implied. Prove factory creation, property binding, instance isolation and generated
application behaviour with the actual library before scaling up.

After intentional starter edits, use `python verify.py --build-only` to build offline without checking
original starter hashes. Use `python verify.py --inventory-only` to check the pristine public files.
Keep private source, pack descriptors, configuration, screenshots and runtime reports inside work.
Use Copilot only under your organisation's approved processing policy.

**Limits:** authoring dependencies and test plugins are bundled; arbitrary future private artifacts,
full generated-application dependencies and JDK/Maven executables are not. The starter renders a
representative application but does not compile/run it on JDK 25. Separate runtime acceptance must
verify first delivery, idle readiness and later delivery without restart. Public verification does not
certify the private pack or resolve upstream runtime rollback limitations.
