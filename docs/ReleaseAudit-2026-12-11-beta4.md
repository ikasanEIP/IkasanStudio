# Release candidate evidence — Ikasan Studio 1.0.0-beta.4

**11 December 2026 — candidate preparation, not publication approval.**

The adoption headline is **no Ikasan archetype required**. Start with a normal IntelliJ Java/Maven
project, choose the Studio setup action, select the runtime and JDK, and use the designer.
The optional archetype remains supported. The Marketplace description and version-specific
change notes in README.md and CHANGELOG.md describe this workflow.

## Candidate identity

- Version: `1.0.0-beta.4` (unique prerelease on the `beta` channel, promoted from the
  development `1.0.0-beta.4-SNAPSHOT` line).
- Artifact: `build/distributions/ikasanstudio-1.0.0-beta.4.zip`.
- SHA-256: `43043bf73c202e9a5da52a4652c852356467b65813b85595a2fde02a6ce5cdb5`.
- Base commit: `c627708a43d92ddbcdf98d533e920b5c0ccf490d`.
- Working-tree patch fingerprint: `08221a33d67fdd59ac5127c2de9ac6df80b8024bfed248a86acaef6dbe6982ab` (SHA-256 of `git diff HEAD --binary`,
  excluding the previously modified nightly ZIP and this audit). The build contains local
  staged/unstaged product changes; it is not yet a clean recorded release commit.
- The archive is unsigned. No signing inputs or Marketplace publishing token were present
  in the local environment. No publication, tag, push or signing was performed.

## Automated evidence

| Gate | Result |
| --- | --- |
| `./gradlew -p headless --offline cleanTest test` | PASS — 766 tests, no failures, errors or skips |
| `./gradlew --offline cleanTest test -PstudioSandboxDirectory=build/verification-sandbox-beta4` | PASS — 2,025 tests, no failures, errors or skips |
| `buildPlugin` | PASS — unique beta.4 ZIP; isolated searchable-options startup loaded IkasanStudio 1.0.0-beta.4 |
| `verifyReleaseArchive` | PASS — 1600 source resources and 746 Studio classes; all three bundled packs |
| `verifyPlugin` (verifier 1.411) | PASS — all three IDEs compatible; no binary compatibility errors |

### Binary compatibility

| IDE | Exact build | Verdict | Deprecated usages | Experimental usages |
| --- | --- | --- | ---: | ---: |
| IDEA Community 2024.2 | IC-242.20224.300 | Compatible | 1 | 13 |
| IDEA Community 2024.3.7 | IC-243.28141.18 | Compatible | 1 | 13 |
| IDEA 2026.3.1 | IU-263.8311.190 | Compatible | 12 | 13 |

The verifier exited successfully. Its remaining deprecation/experimental API findings are maintenance
items, not proof of future compatibility: review the exact `deprecated-usages.txt` and
`experimental-api-usages.txt` reports for the Java URL constructor, modern editor/navigation,
Markdown, terminal, save-dialog and Maven APIs. Run the interactive acceptance checks on
the supported boundaries before release. The locally installed newest IDE emitted optional
layout-component warnings, but the verifier completed with a compatible verdict.

The packaged descriptor contains the registered setup action, bundle export and version-specific
onboarding notes. The prior focused Maven smoke test compiled an imported Ikasan 5 application,
custom converter and bean on JDK 25 and passed its copied unit test; that is feature evidence,
not a replacement for the exact candidate's interactive install/upgrade matrix.

Reports: `build/reports/tests/test/`, `headless/*/build/reports/tests/test/`,
`build/reports/release/archive.json`, and `build/reports/pluginVerifier/`.
Startup log: `build/verification-sandbox-beta4/ikasanstudio/IC-2024.3.7/log/idea.log`.
The verifier uses exact locally installed/cached IDEA versions to avoid an additional download,
validated against the pinned version and product; CI defaults to normal IDE resolution.

## Notice review and remaining gates

The archive inventory lists existing embedded third-party licences. Review binaries without
embedded licence/notice entries before publication, in particular the separately supplied
Ikasan spec and mediator libraries, JavaParser, JCL-over-SLF4J, JSpecify and RE2J.
Local Maven POM declarations list Apache 2.0 / LGPL 3.0 for JavaParser, Apache 2.0 for
JCL-over-SLF4J and JSpecify, and the Go licence for RE2J; the Ikasan library POMs do not
directly declare their notices. This inventory is not legal approval. Project-built Studio
JARs and searchable options are covered by the included project licence.

Before submission:

- Record a clean release source commit and obtain matching Travis/GitHub/CodeQL gate results.
- Complete the exact ZIP's clean-profile, upgrade, uninstall and workflow acceptance, including
  ordinary Maven setup without the Ikasan archetype, portable bundle reuse, and source navigation.
  Follow [release verification](ReleaseCandidateVerification.md) and
  [manual checklist](MarketplaceReleaseManualChecklist.md).
- Confirm signing and listing/channel ownership, notice review, and maintainer sign-off.
  Install-test the exact signed artifact if signing changes the package, and record its hash.
- Publish only after an explicit decision; verify the Marketplace-delivered version and channel.

The latest stable compatibility boundary is [IDEA 2026.3.1, build 263.8311.190](https://www.jetbrains.com/idea/download/).
The oldest and compilation-target baselines remain 2024.2 and 2024.3.7.
