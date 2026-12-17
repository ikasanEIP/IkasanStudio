# VDI meta-pack authoring kit — maintained source

This is the **tracked** source of a transferable public authoring kit. Commit this directory,
the maintained Maven example and the Studio changes it depends on. Generated ZIPs, artifact
repositories, logs and reports live under ignored target-specific `build/metapack-authoring-kit*/` directories.
Do not add private shared-component sources, JARs, descriptors, configuration or credentials here.

**On the VDI** use the [two-part V4 download](../../downloads/metapack-authoring-kit/README.md)
or the [single V5 download](../../downloads/metapack-authoring-kit-v5/README.md) from your Git checkout.
Both include API 8. See the [one-command setup](../../docs/CustomMetaPackHandover.md#restricted-network--vdi-authoring-kit).
For a new pack, start with the extracted README and the verified `starter/` directory.
Check `generatorApiVersion` in `build-receipt.json` before using a previously extracted kit.

After preparation, run `mvn clean package` in `starter/`. The builder repeats packaging
offline using the project's default repository, compares the JAR bytes with the verified
sample and records the SHA-256 in `build-receipt.json`. See [Maven setup](content/docs/MAVEN_SETUP.md)
to adopt these defaults in an existing pack or a copy outside the kit.

When joining an existing pack, begin with its `HANDOVER.md`. Maintainers can
[prepare the team handover](../../docs/CustomMetaPackHandover.md#hand-over-an-existing-pack)
using the blank template in `reference/`. The completed copy stays in the team repository.

For a baseline review, use the [Copilot guide](../../docs/MetaPackCopilotGuide.md) and
`.github/prompts/00-review-pack.prompt.md` from the extracted kit to compare the current
implementation with the matching baseline before updating it.

Two independent targets are supported:

| Target | Runtime / generated application JDK | Authoring JDK | Starter |
| --- | --- | --- | --- |
| `--target v4` (default) | Ikasan 4.1.6 / JDK 17 | 17 | `SharedIkasan4`, API 8, maintained Maven example |
| `--target v5` | Ikasan 5.1.0 / JDK 25 LTS | 17 | `VdiExampleIkasan5`, API 8, current official V5 baseline and independent Maven test host |

Both starters default to **Ikasan Shell with Configuration Service**. Use **Ikasan Shell** for
a deployment with file-based settings. The bundled Ikasan 4 and 5 packs use that file-based default.

Both kits include complete resource packs with public teaching components. V5 demonstrates
`paletteGroup` by tagging the standard Dev Null Producer as Example. It retains the
released BOM, security overrides and Maven plugin defaults. The V5 receipt records baseline
and kit revisions. Advance `V5_REVISION` and aligned starter, documentation and archive paths
when changing the delivered pack.

Both kits ship public engine and test-kit sources, schemas, reference documents, Copilot
prompts, an isolated Maven dependency repository, an inventory and a build receipt.
By default each includes a matching local **development** plugin ZIP for testing.

## Repeatable kit builds

Use the same Studio sources and revision, JDK, Maven, Gradle and Python toolchain,
plugin input and dependency bytes. The builder removes volatile Resolver comments
from the isolated public repositories, sorts repository markers and dates the local
install metadata and receipt from `SOURCE_DATE_EPOCH` or the Git commit time. An
export without Git metadata defaults to 1980-01-01 UTC. The receipt's `sourceDateUtc`
records this input date. Record actual test times in the build log. Generated
download archives and their checksum files are excluded from the source dirty flag.

The builder compares clean package output with the verified sample. CI also runs
`python ../pack.py reproduce --offline` inside each prepared starter. For an existing
project follow the [version and adoption procedure](content/docs/MAVEN_SETUP.md#repeatable-builds-and-coordinated-versions).

## Check a generated application

Follow the [acceptance runner guide](content/docs/APPLICATION_ACCEPTANCE.md). Both kits include
`verify_application.py`, the closed Java generator classpath and a file delivery fixture.
The builder generates a workspace using the packaged sample on JDK 17. The optional Maven
and runtime checks use a separate application cache and JDK. `verify.py` initializes
`work/application-maven-repository` from `application-seed/`. The builder exercises
the source-root plugin's `add-source` and `add-test-source` goals offline. The application
still needs its BOM, remaining plugins and runtime artifacts. Once approved, use
`--resolve --check-offline` with the application cache to verify a repeatable offline build.
See `report.json` in each run's output directory. Never package private workspaces or reports.

## What to check before handover

1. Check `build-receipt.json` for the intended runtime, baseline revision, API 8 and the
   Studio commit. Transfer the matching ZIP and SHA-256 file from the same build.
2. In the extracted kit, follow `README.md` and `docs/WORKFLOW.md`. Both targets share
   `docs/GENERATION_RULES.md`, `docs/ACCEPTANCE.md` and the configuration and release prompts.
   The builder copies the target's Copilot instructions into `starter/.github/`.
3. Use `reference/ProjectLayout.md` and `reference/METAPACK.md` offline.
   Studio owns the [application layout](../../docs/ProjectLayout.md). The pack declares the component
   dependencies and supported deployment profiles. Check a scratch application with
   sibling `generated/` and `jar/` trees, the **local** overrides and the actual CI ZIP.
   The pack build and the application's `mvn clean verify` are separate checks.

## Build here, then transfer the generated ZIP

Use Python 3.10+, an approved JDK 17, Maven 3.8.6 or newer Maven 3.x and a populated
Gradle cache. Set JAVA_HOME and PATH. No corporate Maven settings or credentials are copied.
For V4, cache the [example's Red Hat dependency](../../ikasan-studio-ancillary/example-metapack/README.md#build)
before assembly. The read-through mirror can only fetch missing files from Maven Central.
For a repeat build, preserve the **whole** previous target directory under another name
first, including its ZIP, receipt, logs and any writable repository. The builder expects a fresh destination.

```sh
# Run the command for your target with Maven on PATH, or append --maven /path/to/mvn.
python3 tools/metapack-authoring-kit/build_kit.py --target v4
python3 tools/metapack-authoring-kit/build_kit.py --target v5
python3 -m unittest discover -s tools/metapack-authoring-kit -p 'test_*.py'
```

The builder runs headless Gradle publication-artifact tasks, seeds **only** generator, test-kit and
the selected official baseline pack artifacts, and builds the maintained Maven example against an initially isolated Maven
repository. A loopback read-through mirror supplies only requested Maven files from the specified
artifact cache (`~/.m2/repository` by default), then the Gradle module artifact cache, falling back to public Maven Central. It never copies
the entire cache or reads Maven settings/server credentials. It pins default lifecycle plugins so
Maven versions cannot silently select different plugin versions. Artifact/repository licenses remain
applicable; included JAR notices are retained. Check organisational approval for redistribution.

The builder then runs the consumer verifier **offline**, including pack contracts and packaged-JAR
installer validation. V4 also compiles generated Java; V5 verifies model/flow/scaffold rendering,
API 6 grouping, API 7 bundled documentation and separate-JVM install/restart discovery. Both builds
verify offline use with an alternate Maven mirror ID. JDK 25 application compilation and runtime
acceptance are separate checks. The V5 kit includes the authoring dependencies. A failed build
leaves diagnostics under the target-specific build directory. `--without-plugin` explicitly omits
the plugin, requiring a compatible Studio
installation on the VDI. Internal/private component dependencies are intentionally not in this kit.

Outputs:

```text
build/metapack-authoring-kit-v5/
  ikasan5-metapack-authoring-kit.zip
  ikasan5-metapack-authoring-kit.zip.sha256
  ikasan5-metapack-authoring-kit/   # unpacked public bundle
  *.log
```

V4 continues to use `build/metapack-authoring-kit/` and `ikasan-metapack-authoring-kit.zip`.
Transfer the ZIP and SHA-256 by your approved route. The VDI needs Python, JDK 17 and Maven; these
executables are not bundled. Git, the Studio checkout, Ikasan source and Dashboard source are not
needed on the VDI. The repository source ZIP contains the builder and its inputs. The builder
assembles the target-specific starter and offline Maven repository.

## Refresh the Git downloads

Maintainers can add `--refresh-downloads` to either build command above. Use it when publishing
a new generator, test kit, baseline, starter or matching plugin. Normal builds leave `downloads/`
alone. Preserve previous build directories first, as for a standalone build.

```sh
python3 tools/metapack-authoring-kit/build_kit.py --target v4 --refresh-downloads
python3 tools/metapack-authoring-kit/build_kit.py --target v5 --refresh-downloads
```

After successful validation the builder stages two complementary V4 ZIPs or one V5 ZIP, checks
each archive against the 100 MiB limit and replaces that target's files and SHA-256 list.
Tracked downloads always include the matching development plugin. Check the receipt, inventory
and licenses, then test each refreshed target with `python3 downloads/prepare_kit.py` using
the target and a fresh destination. Commit the ZIPs and their checksums together. The receipt
identifies the Studio base used to build the kit. The commit delivering it will be later.
Keep work repositories, credentials and private artifacts out of Git.

## Private adaptations

Read the bundled README on the VDI. Keep all private adaptations there. Treat the adapted pack as
internal too: class names, property names and templates can disclose internal implementation details.

## Evidence and limits

`build-receipt.json` records the Studio commit, dirty-worktree flag, baseline/runtime/API choices,
requested dependency paths and build outcome (including authoring and generated-application JDKs). `inventory.json` hashes every shipped file except
itself. SHA-256 detects accidental changes; it is not a signature or proof of publisher identity.
The offline test proves the public starter's dependencies are available, **not** arbitrary future
private dependencies or runtime certification of the shared library. Test the extracted ZIP on the
VDI OS as well; current maintainer evidence is recorded in the build receipt and local log files.

To change runtime release, revise the maintained baseline/starter and rerun the entire build rather
than globally replacing version strings. There is no runtime overlay/base-pack inheritance support.
