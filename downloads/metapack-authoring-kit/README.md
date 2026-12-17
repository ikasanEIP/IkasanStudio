# Ikasan 4.1.6 offline meta-pack authoring kit · API 8

## Set up from a Git checkout

On the VDI, pull IkasanStudio and run this from its root. Use Python 3.10+, JDK 17 and
Maven 3.8.6 or newer Maven 3.x. Choose a short **new** path outside both repositories.

```powershell
python downloads/prepare_kit.py v4 C:\ik4
```

Use `py -3` or `python3` if needed. On Linux use a destination such as `~/ik4`.
Append `--maven "C:\path\to\mvn.cmd"` if Maven is outside PATH. The command checks the
two ZIPs against SHA-256, verifies the kit inventory and builds the public starter offline.
By default it refuses existing folders and leaves your normal Maven cache untouched.
If Maven fails during a fresh installation, fix the
reported problem and retry with `python C:\ik4\verify.py`. To check files alone use
`--inventory-only`, then run `verify.py` before building a pack.

## Use the prepared kit

- **Existing pack** — Read its `HANDOVER.md` and [reproduce the team's reference test](../../docs/CustomMetaPackHandover.md#join-an-existing-pack).
  Maintainers can [prepare the handover once](../../docs/CustomMetaPackHandover.md#hand-over-an-existing-pack).
  Keep the source, ID and settings. Point IntelliJ's project Maven
  local repository at `C:\ik4\work\maven-repository`. Use your approved Maven settings to
  provision any additional private dependencies there. Run the following in the pack repository.

  ```powershell
  mvn -o -nsu "-Dmaven.repo.local=C:\ik4\work\maven-repository" clean verify
  ```

- **New pack** — Read the extracted README and start with `starter/` (`SharedIkasan4`).
  See the [developer handover](../../docs/CustomMetaPackHandover.md#start-here).
- **Testing** — Use the matching development plugin in `plugin/`. The starter defaults to
  **Ikasan Shell with Configuration Service**. Verify the generated application on JDK 17
  and check the actual deployment ZIP and CI selector separately.

Check `build-receipt.json` for the Studio base, generator API and baseline revision.
An older `0.1.0-SNAPSHOT` may contain incompatible binaries. Keep `dependency-repository/`
and `application-seed/` unchanged.

## Update a prepared kit

Use a fresh folder or close programs using the existing kit and run this from Studio.

```powershell
python downloads/prepare_kit.py v4 C:\ik4 --upgrade
```

Only target an extracted kit for this Ikasan version. The command verifies the replacement
offline before switching. It preserves the old kit, edited starter and caches under
`C:\ik4-previous-<unique>\kit`. It does not merge edits or caches. Re-provision private
dependencies using approved settings. Keep your own pack in its existing repository.

## Check a generated application

From the prepared kit run `python verify_application.py --generate-only --output C:\checks\v4`.
Use the [acceptance guide](../../tools/metapack-authoring-kit/content/docs/APPLICATION_ACCEPTANCE.md) for
a full application build on JDK 17, distribution inspection and delivery checks.
Use `--repository C:\ik4\work\application-maven-repository` to start with the bundled
source-root plugin. The remaining application dependencies require an approved cache
or an authorised `--resolve --check-offline` run.

## Manual download

Download both ZIPs and `SHA256SUMS.txt` from this directory using **Download raw file**.
Compare each SHA-256 with the list before extraction. These are ordinary ZIPs with different
files. Extract both into the same empty parent directory, keeping their shared root intact.

```powershell
Get-FileHash -Algorithm SHA256 *.zip
python -m zipfile -e ikasan-metapack-authoring-kit-part1.zip .
python -m zipfile -e ikasan-metapack-authoring-kit-part2.zip .
cd ikasan-metapack-authoring-kit
python verify.py
```

Use the extracted directory in place of `C:\ik4` above. The kit contains public authoring
dependencies only. [Other target (Ikasan 5)](../metapack-authoring-kit-v5/README.md) ·
[Refresh the downloads](../../tools/metapack-authoring-kit/README.md#refresh-the-git-downloads)
