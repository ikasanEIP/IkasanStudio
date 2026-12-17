# Build the meta-pack with Maven

From the **pack root** on JDK 17, run `mvn clean package`. Select the resulting pack
JAR in **Manage Meta-Packs → Install from JAR…**. Use `mvn clean verify` before review
to include the packaged JAR and installer tests. The generated application's build
and delivery checks run separately.

## One-time setup for each developer

Use the Studio revision and folder name in the team's handover. For example, open the
pack root in a workspace with these sibling directories.

```text
workspace/
  IkasanStudio/
  Meta-Data-Authoring-Kit/    created by the preparation command
  team-pack/                 your existing checkout
```

Check `mvn -version` for Maven 3.8.6 or newer Maven 3.x and Java 17. For Ikasan 5.1.0
run the following from `team-pack/`. For Ikasan 4.1.6 substitute `v4`. Use a separate
kit per target. If the approved kit is already prepared, skip the Python command.

```sh
python ../IkasanStudio/downloads/prepare_kit.py v5 ../Meta-Data-Authoring-Kit
mvn clean package
```

The kit's own `starter/` works immediately after preparation. An existing pack needs
the one-time maintainer change below. Once committed, every developer uses the same
two steps above. Daily builds only need Maven and the prepared files. No `KIT`,
`STUDIO_HOME`, application JDK or private application cache is needed by these defaults.
Use your team's approved settings for extra dependencies. Use `mvn -o clean package`
to require offline operation once all of them are available.

## Once per pack repository, by a maintainer

Keep the existing checkout. For a brand new pack copy `starter/` including `.mvn/`,
excluding build output. From the destination pack root preview the proposed changes.
Inspect the diff before applying it.

```sh
python ../Meta-Data-Authoring-Kit/configure_maven.py .
python ../Meta-Data-Authoring-Kit/configure_maven.py . --apply
mvn clean package
mvn clean verify
git status --short --untracked-files=all
```

Review and commit the pack POM (`pom.xml` or the V4 reactor's `example-pack/pom.xml`)
and `.mvn/maven.config` together in the **pack** repository.
Record the approved kit version, paths and preparation command in `HANDOVER.md`. Test
from a second checkout. The helper preserves pack identity, versions, tests and source.
A repeated apply with the same inputs makes no change. Check your revision policy
before installing changed bytes under a previously installed pack version.

The helper recognises a single pack in `src/main/resources/studio/metapack/` or
the V4 example reactor with an `example-pack/` module. If you have custom Maven
options, Enforcer rules or another layout, merge the starter defaults manually.
Keep your other options and checks. Use one argument per line. Change the starter's
`-Dmaven.repo.local=../work/maven-repository` to the path from your pack root, such
as `-Dmaven.repo.local=../Meta-Data-Authoring-Kit/work/maven-repository`. Avoid spaces
in that relative path. Never commit absolute paths or machine settings.

## How the checks work

* Maven reads `.mvn/maven.config`. It selects the kit's writable `work/maven-repository`,
  suppresses snapshot updates and sets a fixed archive timestamp for repeatable JARs.
  Keep the original `dependency-repository/` intact. There is no global install step.
* The POM runs Maven Enforcer in `validate`. It checks the Java and Maven versions
  and compares the generator and test kit JARs and POMs against the tracked SHA-256
  values. The V4 starter also checks the V4 baseline. Different tools can have the
  same `0.1.0-SNAPSHOT` coordinates. Keep the approval of new hashes separate from
  routine workstation setup.
* Run from the root. If IntelliJ supplies its own repository, set the project's
  Maven local repository to the absolute path of the same `work/maven-repository`,
  enable `.mvn/maven.config` options and reimport. An explicit
  `-Dmaven.repo.local=<absolute-path>` overrides the default for CI or a different
  layout. A pack build still needs the same pinned artifacts. Use an explicit separate
  repository for nested application or library builds that pick up this `.mvn/`.
* With unchanged inputs and tooling, two clean packages should give the same SHA-256.
  Compare using `Get-FileHash` or `sha256sum`. The timestamp controls archive dates.
  It cannot make changed resources, line endings, dependency versions or POMs identical.

## Troubleshooting and upgrades

| Symptom | Action |
| --- | --- |
| Maven reports the wrong Java version | Set `JAVA_HOME` and `PATH` for JDK 17. Check `mvn -version` in this shell or the IDE's Maven runner. |
| Missing plugin or Studio dependency | Maven can resolve plugins and dependencies before running validation. Check the sibling kit and `.mvn/maven.config`, then run `mvn validate` for the checks alone. If you only extracted the kit, run `python verify.py` from the kit root. |
| Maven created a directory before the kit was prepared | Preserve the incomplete directory under a different name, then prepare the kit at the agreed path. |
| Wrong Studio checksum | Check which kit the team approved and the repository Maven is using. Restore the matching kit. Do not change the expected hashes just to get a green build. |
| Kit missing `configure_maven.py` | Use an updated download. An older API 8 kit may predate project Maven defaults. |
| Extra plugin or dependency unavailable | Provision the exact coordinate through approved settings in the appropriate cache. Keep private libraries out of the public kit files. |

For a planned upgrade, use `prepare_kit.py` with `--upgrade` on the existing kit.
The previous kit and work are backed up. Re-run the maintainer preview, review the
tooling changes, re-test and commit any approved checksum changes with the handover.
For older packs awaiting adoption use `mvn -o -nsu "-Dmaven.repo.local=<absolute-kit-path>/work/maven-repository" clean verify`
after provisioning dependencies. Keep the generated application's repository separate.
