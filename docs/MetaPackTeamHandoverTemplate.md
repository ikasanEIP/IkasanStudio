# Team meta-pack handover

> **Maintainer setup** — Copy this file into the private pack repository as `HANDOVER.md`
> or merge it with the existing team entry point. Complete the brackets locally from
> reviewed evidence. Replace example paths and commands with tested ones. For unknowns,
> record the missing evidence and responsible team. Remove this note before sharing.
> Never copy the completed file back to Studio.

## Start here

This repository maintains **[pack ID]** for **[Ikasan release]**. Our reference component
is **[name and descriptor path]**. It receives [input] and produces [observable result].
[Team or role and support channel] owns this pack. [Link to the current component inventory]
shows which components are implemented, tested or pending.

For a new Copilot session, open the pack root and use this request.

> Read HANDOVER.md, AGENTS.md and .github/copilot-instructions.md. Check the working tree.
> Follow the setup and reference test below without changing tracked files. Report what
> ran, the first failure and where to obtain any missing prerequisite. Do not publish,
> push or replace dependencies. Keep private material in the approved environment.

## Where to get access

| Need | Approved location, request route and responsible team |
| --- | --- |
| Pack repository, working branch and review process | [internal remote, base branch and reviewers] |
| Studio checkout or offline authoring kit | [internal mirror or archive, tested revision, target v4 or v5 and checksum source] |
| Runtime library, sources if needed and Maven plugins | [repository, settings setup and owner for missing artifacts] |
| Development tools and approved AI use | [installation and access instructions] |
| Optional deployment checks | [test service, configuration owner, launch procedure, CI plan and expected artifact selector] |

Use the approved credentials mechanism. Keep tokens, Maven settings, local configuration
values, logs and build output out of Git. Do not send private code, names, fixtures,
screenshots or reports to public Studio. Report generic issues with synthetic examples.

## First run from a clean clone

Run from the pack root. Start with `git status --short --branch` and `git rev-parse HEAD`.
Check [POM and manifest paths] for [pack ID and version, generator API, baseline pack
revision, runtime BOM, application JDK and supported profiles]. Record intentional
differences in [baseline notes]. Keep the existing pack ID and model revision locks.

1. Verify `python --version`, `java -version` and `mvn -version`. Authoring needs Python
   3.10+, JDK 17 and Maven 3.8.6 or newer Maven 3.x. Application builds use JDK 17
   for Ikasan 4.1.6 and JDK 25 for 5.1.0. [How to select both JDKs on this team.]
2. Prepare the matching kit once in the location recorded in `.mvn/maven.config`.
   The example assumes sibling directories and the project Maven defaults.
   [Maintainer, adapt these paths to the team checkout and list extra application
   variables separately.] In PowerShell for a new V5 kit use

   ```powershell
   $Kit = '..\Meta-Data-Authoring-Kit'
   git -C ..\IkasanStudio rev-parse HEAD
   python ..\IkasanStudio\downloads\prepare_kit.py v5 "$Kit"
   ```

   For V4 use `v4` and a different directory. With an approved extracted archive run
   `python "$Kit\verify.py"`. Reuse a matching verified kit. To update, choose a
   fresh directory or close the kit and append `--upgrade` to the setup command.
   The old kit and caches move to a sibling backup after the new kit passes verification.
   Compare [approved hashes and receipt] with `build-receipt.json`.
   The receipt records the build base, which can precede the commit carrying the ZIP.
   Keep `dependency-repository/` pristine. The public starter test checks the kit only.
3. Provision [exact private build dependencies and approved commands] into the writable
   pack cache. Build **this repository** on JDK 17. Set IntelliJ's project Maven
   repository to the same absolute directory.

   ```powershell
   mvn clean package
   mvn clean verify
   ```

   Use `package` to get the IDE JAR and `verify` for installer tests. A maintainer
   reviews `configure_maven.py` changes once per approved tooling update using
   `docs/MAVEN_SETUP.md` in the kit. Report unexpected checksum differences.

   Expect [tests and binary pack JAR path]. Check [archive contents and manifest].
   `verify.py --build-only` targets the public starter. Use the private build above.
4. Select a separate writable application cache with `--repository` using [approved settings
   and first-run resolution command]. The authoring cache omits some application dependencies and plugins.
   The kit seeds `$Kit\work\application-maven-repository` with the source-root plugin.
   The application verifier defaults to offline. With approved repositories use
   `--resolve --check-offline` to provision and confirm an offline rebuild.
   Check [runtime coordinates, approved artifact source and SHA-256].
   Investigate differing hashes before asserting that two builds are equivalent.

## Reproduce the reference test

[Give the exact command from the pack root, including the script, new output path,
JDK, repository and any prerequisites. Include an offline repeat command. Reference the
committed model, developer source, safe properties and reviewed probe by relative path.]

Use the freshly built pack JAR and the team model. For the underlying options read
`docs/APPLICATION_ACCEPTANCE.md` in the kit. Run the file-based profile first if supported.
Use `--require-library` for each expected runtime JAR. Check `report.json` for
`supplied-model`, pack and model hashes, profile, ZIP name and library hashes.

- **Positive test** — [Expected bound settings, business output and correlation check.]
  Verify startup, first delivery, running through [idle interval] and later delivery
  in the same process without restarting the flow or resetting components.
- **Negative test** — [Command for a disposable fixture and the exact assertion meant
  to fail.] A build, startup or access error cannot prove that assertion works.
  Keep the original fixture intact and repeat the positive test afterwards.
- **Failure** — Preserve the run directory. Read `report.json` and the appropriate
  `generation.log`, `build.log` or `application.log`. [Where to find probe diagnostics.]
  Use a fresh output path on retry. Report missing coordinates, settings or permissions
  to the owner listed above without disclosing values.

## Change one component

[Point to a working descriptor, template, help, dependency declaration and matching tests.
Describe how to add a component, run focused checks, install or update the resource-only
JAR, and review model revision adoption on a copy.] Preserve the public factory API,
Spring registration, argument order, configuration and per-instance identity. Keep runtime
code in the library. Update the inventory, tests and this handover with any changed steps.

Read `docs/CustomMetaPackHandover.md` and `docs/MetaPackCopilotGuide.md` in the Studio
checkout, or the same files under `reference/` in the kit. Review later guidance against
the tested baseline before upgrading. [How the team approves and records upgrades.]

## Rebuild and change versions

From the configured pack root on JDK 17, run `mvn clean package` for normal edits.
Before distributing a JAR, compare two builds with the prepared kit.

```powershell
python "$Kit\pack.py" check
python "$Kit\pack.py" reproduce --offline
```

Use [approved revision policy and release owner]. Identical bytes need no version
change and reinstallation is a no-op. Investigate a checksum mismatch on unchanged
inputs. For changed content intended for installation, use an unused revision.
Preview `python "$Kit\pack.py" set-version <target>` and review the file list before
adding `--apply`. Include [extra test fixture paths using `--model`, if any].
Commit the POM, manifest and matching acceptance locks together with the updated
evidence. Run `mvn clean verify` and the reference test. Use **Update from JAR…**
for the new build. Leave application revision adoption to each project owner.
For older pack tests and one-time setup see `docs/MAVEN_SETUP.md` in the kit.

## Evidence and open work

[Link to the internal record with date, pack commit and JAR hash, Studio and kit revisions,
application library origin and hashes, commands, outcomes and owners of outstanding work.]
Record pack tests, generated build, ZIP inspection, binding, live delivery, IDE checks,
Shell launch, Configuration Service and CI deployment separately. The runner starts
a JVM directly unless `--runtime --shell-launch` is selected. Record the OS and profile.
CI remains a separate check. Keep `file-evidence/`, `probe-evidence/` and any raw
`--probe-log` diagnostics private.
Record which teammate reproduced the results from a fresh clone and when.
