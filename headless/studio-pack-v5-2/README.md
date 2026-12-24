# Ikasan 5.2.1 release pack

Studio bundles `V5.2.1` revision `1.0.0` alongside [V5.1.0](../studio-pack-v5-release/README.md).
Select it for new applications or [preview an upgrade from V5.1.0](../../docs/IkasanVersionMigration.md#upgrade-from-ikasan-510-to-521).
Both packs use generator API 8 and JDK 25 for applications.

The manifest imports the [5.2.1 standalone BOM](https://repo.maven.apache.org/maven2/org/ikasan/ikasan-eip-standalone-bom/5.2.1/ikasan-eip-standalone-bom-5.2.1.pom).
It retains the ActiveMQ client and broker overrides and all three distribution profiles.
The 5.2.1 Shell already bundles Spring Security Crypto, so the Configuration Service profile
uses the supplied launchers without the 5.1.0 workaround. The 5.2.1 Blue Console uses `/login`
and `/flows`. The compatibility fixture exercises form authentication, the flow list, the
`/modules` redirect with its query parameters and the module metadata endpoint.
It also tests the generated resolver against immediate, nested and unrelated causes, and checks
native logging registration on a debug launch and its absence from normal startup settings.
See [what to check after the update](../../docs/IkasanVersionMigration.md#what-to-check-after-the-update)
for editing rules and removing persistent log triggers.

## Maintaining the pack

`prepareCatalogue` copies the shared library and templates from the 5.1.0 source tree at build time,
sets the descriptor IDs and points help links to the [5.2.1 source tag](https://github.com/ikasanEIP/ikasan/tree/ikasaneip-5.2.1).
The resulting JAR is self-contained. This module owns its manifest and directional migration rules.
Files here take precedence over shared files at the same relative path. The Exception Resolver
descriptor opts into `supportsExceptionCauses` with its matching flow template. The Module descriptor
opts into `nativeLogTriggers` with the debug properties template and omits the older Java log listener.
Review shared changes against both runtimes and update each affected revision. Keep changes specific
to 5.2.1 in this module. Never edit generated files under `build/`.

## Verification

From the Studio repository root, run the pack tests on the Studio toolchain. The migration test
uses both packs to preview, apply and restore an actual 5.1.0 reactor, then exports the upgraded
project under `build/migration-fixtures/`. It checks developer files, the model lock, the Maven
version and the catalogue mappings.

```sh
./gradlew -p headless :studio-pack-v5-2:test :studio-pack-v5-2:jar
./gradlew test --tests '*DistributionProfileTest' -PstudioDistributionMaven=V5.2.1 -PstudioDistributionJdk=/path/to/jdk25
```

For the separate Maven runtime checks, including local transports, dependency audits and injected
transaction failures, use the shared verifier. Omitting the version selects 5.1.0.

```sh
python3 headless/studio-pack-v5-release/scripts/verify.py --ikasan-version 5.2.1 --java-home /path/to/jdk25
```

Review the selected module’s `build/verification/` reports. Pack tests alone cannot establish
live delivery, transaction rollback or deployment compatibility.
The [24 December verification](../../docs/Ikasan521Verification-2026-12-24.md) records
six failed rollback checks on the released 5.2.1 runtime.
