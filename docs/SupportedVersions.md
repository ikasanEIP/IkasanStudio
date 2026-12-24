# Supported versions

This page describes the repository configuration for the public beta. Check the release notes of the version you install: an older download may contain different packs or IDE requirements. See [Installation](Installation.md) for availability and installation routes.

| Layer | Repository configuration |
| --- | --- |
| IntelliJ minimum | IDEA 2024.2, platform build 242 |
| Compilation target | IDEA Community 2024.3.7 |
| Configured binary compatibility checks | IDEA Community 2024.2 and 2024.3.7; IDEA 2026.3.1 |
| Default bundled Ikasan packs | V3.3.9, V4.1.6, V5.1.0 and V5.2.1 |
| V3.3.9 project JDK | Java 11 |
| V4.1.6 project JDK | Java 17 |
| V5.1.0 and V5.2.1 project JDK | Java 25 (LTS) |
| Plugin development toolchain | Java 17; optional native MCP module uses a Java 21 toolchain and emits JVM 17 bytecode |

Run IntelliJ using its supplied runtime. Configure the generated project's SDK, Maven runner/importer and Application Run/Debug JRE for its Ikasan version. Changing the project SDK does not require replacing IntelliJ's runtime.

The descriptor has no upper IDE build limit. That permits installation on later IDEs; it is not a claim that future releases have been tested. Binary verification also does not replace interactive installation, upgrade, uninstall and project smoke tests. The [14 September audit](ReleaseAudit-2026-09-14.md) is historical evidence for that checkout, not certification of a newer beta. Re-run the [release-candidate gates](ReleaseCandidateVerification.md) for each release and record its outstanding checks.

Both [V5.1.0](../headless/studio-pack-v5-release/README.md) and [V5.2.1](../headless/studio-pack-v5-2/README.md) are bundled releases. Opening a project keeps its saved runtime and pack revision. The unused 5.0.1 snapshot pack has been removed. Independently installed experimental packs use the [snapshot setting](SnapshotMetaPacks.md); normal plugin/CLI classpaths contain released V3/V4/V5 packs. Historic V3.3.x/V4.0.x/VHS references are not additional supported packs. Use the supported [migration workflow](IkasanVersionMigration.md) to move between V3.3.9 and V4.1.6 or upgrade from V5.1.0 to V5.2.1. Review custom Java and run application tests after migration.

Injected failures on both Ikasan 5 releases expose transaction rollback errors in JMS, FTP
and SFTP. Review the [5.1.0 evidence](Ikasan510Verification-2026-10-29.md) and
[5.2.1 evidence](Ikasan521Verification-2026-12-24.md) before relying on recovery in these flows.

The [19 November API maintenance report](CompatibilityWarnings-2026-11-19.md) records
compatibility checks and the reasons for retained deprecated/experimental API usages.
These checks do not replace candidate-specific installation and workflow testing.
