# VDI meta-pack authoring kit — maintained source

This is the **tracked** source of a transferable public authoring kit. Commit this directory,
the maintained Maven example and the Studio changes it depends on. Generated ZIPs, artifact
repositories, logs and reports live under ignored target-specific `build/metapack-authoring-kit*/` directories.
Do not add private shared-component sources, JARs, descriptors, configuration or credentials here.

For a **new pack**, [build a current kit](#build-here-then-transfer-the-generated-zip) and send the
ZIP and checksum to the developer. On the VDI, start with the extracted README and `python verify.py`.
Check `generatorApiVersion` in `build-receipt.json` before using a previously built kit.

The [two-part V4 download](../../downloads/metapack-authoring-kit/README.md) contains API 1 and
the [single V5 download](../../downloads/metapack-authoring-kit-v5/README.md) contains API 6.
Both predate API 7 component documentation and API 8 distribution profiles. Normal kit builds
write only to `build/` and leave those archived downloads unchanged.

Two independent targets are supported:

| Target | Runtime / generated application JDK | Authoring JDK | Starter |
| --- | --- | --- | --- |
| `--target v4` (default) | Ikasan 4.1.6 / JDK 17 | 17 | `SharedIkasan4`, API 8, maintained Maven example |
| `--target v5` | Ikasan 5.1.0 / JDK 25 LTS | 17 | `VdiExampleIkasan5`, API 8, current official V5 baseline and independent Maven test host |

Both starters default to **Ikasan Shell with Configuration Service**. Use **Ikasan Shell** for
a deployment with file-based settings. The bundled Ikasan 4 and 5 packs use that file-based default.

Both are complete resource packs. The examples are public teaching components, **not** implementations
of any organisation's shared library. V5 demonstrates `paletteGroup` by tagging the standard Dev Null
Producer as Example; its distinct ID avoids conflicts with existing private packs. It retains the
released BOM, security overrides and Maven plugin defaults. The V5 receipt records baseline and kit
revisions; advance `V5_REVISION` and aligned starter/documentation/archive paths for changed delivered bytes.
Both ship public engine/test-kit sources, schema/reference documents, Copilot prompts, an isolated
Maven dependency repository, inventory and build receipt. By default it also ships the matching
local **development** plugin ZIP. Its existing plugin version is not a new Marketplace release.

## Build here, then transfer the generated ZIP

Prerequisites: Python 3.10+, an approved JDK 17, Maven 3.8.6 or newer Maven 3.x and the Studio checkout's populated
Gradle cache. Set JAVA_HOME/PATH normally. No corporate Maven settings or credentials are copied.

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
API 6 grouping, API 7 bundled documentation and separate-JVM install/restart discovery. V5 also proves the public repository
works offline with an alternate Maven settings mirror ID. JDK 25 application compilation and runtime
acceptance are separate checks; the V5 kit includes authoring dependencies, not the full runtime dependency graph. Failure leaves diagnostics under the target-specific build directory;
it does not produce a successful final archive. Existing output directories cause a refusal rather
than being overwritten. Preserve needed output, then remove the builder-owned output directory
before rebuilding. `--without-plugin` explicitly omits the plugin, requiring a compatible Studio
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
