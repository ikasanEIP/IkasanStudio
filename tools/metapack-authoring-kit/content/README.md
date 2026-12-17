# Ikasan shared-component meta-pack — VDI authoring kit

Start here. This public kit builds **SharedIkasan4** for **Ikasan 4.1.6** using **JDK 17**
and **generator API 8**. You do not need to clone or build Studio, Ikasan or Dashboard.

## First use

If you ran `downloads/prepare_kit.py` successfully, steps 1–4 are complete. For an existing pack
go straight to [the private project instructions](#continue-an-existing-private-pack).

1. Extract the standalone ZIP or both Git download ZIPs into the same new writable folder. Use a short path such as `C:\ikasan-kit` on Windows. Keep the original archives.
2. Install/use approved Python 3.10+, JDK 17 and Maven 3.8.6 or newer Maven 3.x. Set JAVA_HOME and PATH.
3. From the extracted kit root run:

   ```sh
   python verify.py --maven /path/to/mvn
   ```

   On Windows use `py -3 verify.py --maven "C:\path\to\maven\bin\mvn.cmd"` if that is your
   approved Python launcher. The scripts use paths rather than shell interpolation. If your Python
   cannot launch the Maven command wrapper, use the equivalent Maven command below in your normal
   terminal. Set JAVA_HOME to your JDK 17; the Maven path alone does not choose Java.

4. The verifier checks the public SHA-256 inventory, copies the bundled repository into the writable
   `work/maven-repository`, then runs `clean install` **offline** with neutral settings. It validates
   descriptors/templates, round-trips a model, compiles the generated factory and validates the pack JAR.
5. If included, install the ZIP under `plugin/` using IntelliJ **Settings → Plugins → gear → Install Plugin
   from Disk**, then restart. This is a local development build; see `build-receipt.json` for provenance.
6. Use **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs… → Install from JAR…** to install
   `starter/example-pack/target/example-pack-0.1.2-SNAPSHOT.jar`, then restart. The equivalent prebuilt
   public example is also included at `samples/shared-ikasan4-example-pack.jar`.
7. Select `SharedIkasan4` in a scratch Studio project. The built public model example is at
   `starter/example-pack/target/samples/model.json`. Its flow uses standard scheduling and three public
   example components. No private/shared implementation is included yet.
8. Follow the [application layout checks](docs/GENERATION_RULES.md#application-layout).
   This starter defaults to **Ikasan Shell with Configuration Service**. Use **Ikasan Shell**
   for file-based deployment or **Studio Standalone** for a local demo. Verify the
   [deployment ZIP](reference/ProjectLayout.md#distribution-profiles) separately.

Keep `dependency-repository` pristine. Subsequent verification may rebuild `starter/**/target` and
install sample runtime artifacts into `work/maven-repository`; it does not modify the original
repository or public inventory. Configure IntelliJ's Maven local repository to the full path of
`work/maven-repository` when importing the starter or resolving its example runtime in a sample app.
The application's own additional Maven dependencies may require your approved internal repository.

The equivalent command, from `starter/` with an already prepared work repository, is:

```sh
mvn -B -o -nsu -s ../settings.xml -gs ../settings.xml -Dmaven.repo.local=../work/maven-repository -Djava.awt.headless=true clean install
```

Use an absolute repository path if your IDE changes the working directory. Do not remove `-o` from
the neutral-settings command to contact internal repositories: configure an approved separate Maven
profile/settings file on the VDI for intentional dependency provisioning. Never put its credentials
into this kit or send it back outside work.

## Continue an existing private pack

Start with the pack's `HANDOVER.md` and the [first-run checks](reference/CustomMetaPackHandover.md#join-an-existing-pack).
Maintainers can [prepare that file once](reference/CustomMetaPackHandover.md#hand-over-an-existing-pack)
using the [blank template](reference/MetaPackTeamHandoverTemplate.md). Keep the completed
copy in the team repository.

Keep the private source, pack ID and project settings. Use the full path of this kit's
`work/maven-repository` in IntelliJ and Maven. An older generator or test kit can share the
same `0.1.0-SNAPSHOT` version. With the kit prepared in `C:\ik4`, run
`mvn -o -nsu "-Dmaven.repo.local=C:\ik4\work\maven-repository" clean verify` in the private
project on JDK 17. Provision extra artifacts through your approved internal Maven settings.
Use the matching plugin and check the generated application and deployment ZIP separately.

## Check the generated application

Run `python verify_application.py --generate-only --output preview` in the extracted kit
for a fresh workspace using the prebuilt sample. The [application acceptance guide](docs/APPLICATION_ACCEPTANCE.md)
covers your own pack JAR and model, JDK 17 compilation, ZIP inspection and delivery probes.
Use a new output directory for each run. `verify.py` prepares a separate application cache
with the source-root plugin. Select it with `--repository work/application-maven-repository`.
Provision other dependencies through approved settings. Use `--resolve --check-offline`
to test both resolution and an offline rebuild. Add `--runtime --shell-launch` to test
the packaged Shell launcher with a compatible profile.

## Add the real shared components

Already have a pack? Use the [Copilot guide](reference/MetaPackCopilotGuide.md) and
[review prompt](.github/prompts/00-review-pack.prompt.md) to compare it with this kit.

Open `starter/` in your approved IDE. Its `.github/copilot-instructions.md` gives Copilot the pack
contract. Read `docs/WORKFLOW.md` and use the numbered prompts under `.github/prompts/`; they can be
copied into Chat if your Copilot client does not support prompt-file invocation. Start with one
component. Copilot may inspect private code only if that usage is approved by your organisation.
The IDE location does not imply that AI inference or code context remains on the VDI.

After intentional source/descriptor changes, use:

```sh
python verify.py --build-only --maven /path/to/mvn
```

`--build-only` skips public starter checksums because you deliberately changed the starter; Maven
still runs offline. Provide newly required private dependencies/plugins through your approved work
repository/cache first. Keep the build receipt/inventory from the pristine kit as a baseline record.
Run `python verify.py --inventory-only` to check the original public kit before editing it.

The starter retains example Maven coordinates and three example classes. Choose internal coordinates,
a stable pack ID and a released pack revision before production adoption; update POMs, descriptors,
manifest, Java tests and archive filenames together. Replace example runtime dependencies with your
actual library coordinates. Installing a resource-only pack does not provision application libraries.

## Contents

- `starter/`: maintained Maven example adapted to the distinct pack ID `SharedIkasan4`.
- `samples/`: prebuilt public example pack, its separate runtime JAR and its example model.
- `reference/`, `schemas/`, `public-api-source/` contain the public contract and engine/test-kit context.
  Links between the included manuals work offline. Paths marked “in the Studio checkout”
  refer to additional maintainer material outside the kit.
- `.github/`: Copilot rules and staged prompts, also copied into `starter/.github/`.
- `docs/`: workflow, inventory worksheets, generation rules, acceptance and troubleshooting.
- `dependency-repository/`: curated baseline and build/test dependencies; never a copy of user settings.
- `plugin/`: matching development plugin if requested during assembly.
- `inventory.json`, `build-receipt.json`: public checksums, baseline and verification receipt.

Keep the resulting private pack, inventories, generated examples and test reports inside work.
No private source, pack, configuration export or screenshots are needed by the external Studio maintainer.
