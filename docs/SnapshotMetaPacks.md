# Snapshot meta-packs

The built-in packs are **V3.3.9**, **V4.1.6**, **V5.1.0** and **V5.2.1**. Both Ikasan 5 packs require
**JDK 25 LTS** and are available without enabling snapshot support. The unused
V5.0.1-SNAPSHOT pack and its bundled activation payload have been removed.

For independently installed packs targeting experimental Ikasan runtimes, enable
**Settings → Tools → Ikasan Studio → Allow snapshot meta-packs**. This makes installed
snapshot runtimes available when creating or importing modules. The setting does
not download or install a pack. Use **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs… → Install from JAR…**
and follow its restart guidance when installing external packs.

Disabling the setting hides snapshot runtimes from new selections; installed
resources remain available to existing projects. Snapshot detection uses the
manifest's runtime version, rather than the pack artifact's revision.

[Version migration](IkasanVersionMigration.md) supports V3.3.9 ↔ V4.1.6 and V5.1.0 → V5.2.1. See the
[5.1.0 pack](../headless/studio-pack-v5-release/README.md) for its
verification evidence and runtime limitations, and
[independent packs](IndependentMetaPackArtifacts.md) for authoring and packaging.

## Unavailable or unwanted external packs

If an outdated `V5.0.1-SNAPSHOT` installation is reported, the warning offers
**Remove after Restart…** directly. Confirm only if no project still needs the pack,
then restart IntelliJ IDEA. Studio retains a copy for recovery. The full maintenance
dialog is a separate, explicit choice under **Tools → Ikasan Studio → Versions & Meta-Packs → Manage Meta-Packs…**.
For other unavailable packs, the warning offers access to that manager. Validation
details remain below the recovery instructions.

If the external pack is not listed or **Remove** is disabled, close IntelliJ IDEA
before moving its JAR out of the IDE configuration directory under
`ikasan-studio/meta-packs`. Keep the JAR if existing projects may need it restored.
Bundled packs are maintained through plugin updates, rather than external-pack removal.
