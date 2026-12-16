# Ikasan 5.1.0 / API 6 offline meta-pack authoring kit

This archived ZIP predates component documentation and distribution profiles. For a new pack,
start with the [developer handover](../../docs/CustomMetaPackHandover.md#start-here) and
[build the current API 8 kit](../../tools/metapack-authoring-kit/README.md) using `--target v5`.
For the sibling `generated/` and `jar/` [application layout](../../docs/ProjectLayout.md),
use the freshly built kit and its matching plugin. Check `generatorApiVersion` in
`build-receipt.json` before transferring it. The steps below describe the archived API 6 kit.

Download `ikasan5-metapack-authoring-kit.zip` and its `.sha256` file using GitHub's **Download raw file** button.
This is one ordinary ZIP; the earlier [V4 kit](../metapack-authoring-kit/README.md) remains separate.
Verify its SHA-256, extract to a writable directory, then read the extracted README:

```text
python -m zipfile -e ikasan5-metapack-authoring-kit.zip .
cd ikasan5-metapack-authoring-kit
python verify.py
```

Use `python3` or `py -3` if that is your approved Python launcher. Set JAVA_HOME/PATH to JDK 17 and
use Maven 3.8.6 or newer Maven 3.x. This public authoring build is fully offline and requires no Gradle
or Studio/Ikasan/Dashboard checkout. Generated applications target Ikasan 5.1.0 and JDK 25 LTS.
The kit contains the matched API 6 generator/test-kit artifacts, public transitive authoring
dependencies (including RE2/J 1.9), complete V5 baseline example, sources, schemas and development
plugin ZIP. The `VdiExampleIkasan5` starter intentionally has a distinct ID and demonstrates palette
filtering with a public component. No private shared components, credentials, or private dependencies
are included, and the kit does not certify generated application runtime delivery.

For an existing `SharedIkasan5` pack, retain its ID and source. Use the kit's newly prepared
`work/maven-repository` with approved private dependency provisioning instead of republishing
Studio's Gradle modules on the VDI. See the extracted README for exact steps and limits.

The build receipt and inventory inside the kit identify the exact Studio source commit, pack
baseline, artifact checksums and tested scope. The plugin is a captured development build, not a
Marketplace release. The maintained [kit builder](../../tools/metapack-authoring-kit/README.md)
produces a fresh V5 distribution with `--target v5`; normal builds write only to ignored `build/`.
