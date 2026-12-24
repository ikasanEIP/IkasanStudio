# Application project layout

New projects created by **Set up Ikasan Studio Project…** or the updated optional Maven archetype have one application JAR. The application POM compiles generated and developer Java together.

```text
pom.xml                                      Parent reactor
ikasan-studio.properties                     Shared Studio project settings
ikasan-studio-flow-owners.json               Flow ownership in adopted projects only
generated/
  src/main/model/model.json                  Saved Studio model
  src/main/java/                             Studio-owned Java
  src/main/resources/application.properties  Generated defaults
  src/test/                                  Optional generated verification tests
jar/
  pom.xml                                    Application build and dependencies
  persistence/                               Local Ikasan backup data and manifests (runtime)
  src/main/java/                             Developer Java and Spring configuration
  src/main/resources/                        Developer resources
  src/test/java/                             Existing application tests
  src/test/resources/<name>-override.properties
config/
  <name>.properties                          Shared application settings
  local/local-execution-overrides.properties  Private settings
bin/                                         Launchers and environment files
distribution/                                Deployment POM and assembly
user-flow-tests/                             Optional developer-owned flow tests
```

Commit the model, Studio project settings, source and safe application settings together. Preserve `generated/src/main/model/` when cleaning. Maven's build helper adds the sibling Java trees to `jar/`. A project named `orders` produces one application artifact named `orders-jar`.

### Studio project settings

Open **`ikasan-studio.properties` beside the parent `pom.xml`** to see how Studio recognises the project. Studio adds a comment above every setting. These settings belong to the whole team. The running application reads its own configuration from the files described below.

| Setting in an example project | What Studio uses it for |
| --- | --- |
| `formatVersion=2` | Identifies the project file format. Leave this at 2 when upgrading Ikasan or changing meta-packs. |
| `module=orders` | Locates `config/orders.properties` and `jar/src/test/resources/orders-override.properties`. Changing the display name on the canvas keeps these paths stable. |
| `ownership=studio` | Studio maintains the distribution. For `adopted`, the existing build controls packaging. Commit `ikasan-studio-flow-owners.json` alongside the settings and use [the adoption review](ExistingModuleAdoption.md) to transfer flows. |
| `applicationRoot=.` | The directory containing this file is the Maven workspace. Keep the dot for sibling `generated/` and `jar/` directories. |
| `preservePom=true` | For adopted projects only. After initial setup the team maintains the application POM, including dependencies for new components. New adoptions default to `true`. Earlier projects without this setting continue to use the pack's Maven settings during generation. |

New projects ignore the entire `.ikasan-studio/` directory. It holds local history and recovery copies, which may contain source code or private settings. Leave it out of version control.

**If the file is missing**, restore it from version control and select **Retry** in Studio. Generation pauses while the configuration is missing or inconsistent. For a Studio-managed project, Studio can offer a preview when the parent and application POMs, shared settings filename and generated configuration import agree. Check the displayed settings before selecting **Recreate ikasan-studio.properties**. Studio checks the evidence again and never replaces an existing file. If Studio cannot establish ownership, restore the original files together. Never switch an adopted project to `studio` to bypass an ownership warning.

**Existing projects** can keep `.ikasan-studio-project`, `.ikasan-studio/layout.properties` and, if present, `.ikasan-studio/flow-owners.json`. Keep those files tracked while using that format. Opening or saving the project does not rename them.

To switch a sibling-layout project deliberately, first check that everyone uses a Studio version that reads the visible file. Close the project and move the `module` and `ownership` settings from the old layout file into `ikasan-studio.properties` alongside `formatVersion=2` and `applicationRoot=.`. Move any ownership file to `ikasan-studio-flow-owners.json`. Remove the old layout file and `.ikasan-studio-project` in the same change. Review the Git diff before ignoring `/.ikasan-studio/`. Reopen the project and check the model, packaging and local configuration paths. Keep older split `user/` or `jar/user/` reactors in their original format.

### Application settings and local overrides

1. Studio writes generated defaults to `generated/src/main/resources/application.properties`. It imports `config/<name>.properties` from the working directory. Use this second file for shared settings and placeholders. For setup the name starts as the project's artifact ID. For [an existing module](ExistingModuleAdoption.md) it comes from the imported module. Changing the diagram name leaves this file in place. The reserved names `application` and `module` use `-defaults` for the shared file.
2. Studio offers a `local` configuration set for Run and Debug. It loads `jar/src/test/resources/<name>-override.properties` then `config/local/local-execution-overrides.properties` when present. Later settings take precedence. Keep team-safe test defaults in the first file and developer-specific settings in the Git-ignored second file. Review both before launching. Existing saved sets retain their selections.
3. Studio Standalone and file-based Shell ZIPs include the shared file. The configuration-service profile obtains deployment settings from the service. Test resources and `config/local/` stay outside those distributions. Check any custom assemblies separately.

Studio starts local Run and Debug from the workspace root. New `jar/src/test/resources/<name>-override.properties` files set `persistence.dir=./jar/persistence`. Ikasan creates backup metadata under `jar/persistence/ESB/` when the H2 backup service starts. The datasource URL still controls where the database lives. Deployed applications keep their own persistence settings.

Studio preserves existing overrides and backup files. To use the same path in an older project with this layout, add `persistence.dir=./jar/persistence` to the local override loaded at launch. If you need to retain existing backups, stop the application before relocating the whole `persistence/` directory. Check for existing data at the destination first.

Existing Studio projects with `jar/generated` and `jar/user` or root-level `generated` and `user` remain in place. In older guides, `user/src` corresponds to `jar/src` in the new layout. To enable Studio in a Maven checkout that already builds a module, see [Enable Studio on an existing module](ExistingModuleAdoption.md). Those projects retain their existing deployment build.

## Distribution profiles

New projects with the bundled Ikasan 4.1.6, 5.1.0 and 5.2.1 packs use **Ikasan Shell** with file-based settings, independent H2 and migration tools. Ikasan 3.3.9 defaults to **Studio Standalone**. For a shared-components deployment that gets its settings from a server, choose **Ikasan Shell with Configuration Service**. A [custom pack](../src/main/resources/studio/metapack/METAPACK.md#distribution-profiles-generator-api-8) can make this the default.

The API 8 authoring kits demonstrate the service default in `SharedIkasan4` and
`VdiExampleIkasan5`. Studio generates the stock assembly. A pack can seed environment
files from `studio/metapack/<id>/distribution/bin/` into the project's `bin/` directory.
Existing files take precedence. For Shell, Maven filters the selected environment files
and places them beside the launchers in the versioned directory in the ZIP.

Choose a profile during setup or use **Tools → Ikasan Studio → Distribution Profile…** in a configured project. Existing projects retain their selection. For a project locked to an earlier bundled revision, first use **Tools → Ikasan Studio → Versions & Meta-Packs → Adopt Installed Meta-Pack Revision…** and review the revision change.

| Profile | Contents of the versioned directory in the ZIP | Configuration |
| --- | --- | --- |
| Studio Standalone | `bin/ikasan.sh`, `bin/ikasan.bat`, environment files, application and runtime JARs in `lib/` | Generated settings in `config/` |
| Ikasan Shell | Official Shell launchers at the top level, `simple-env.sh` and `.bat`, executable application and Shell JARs in `lib/` | `config/application.properties` imports the generated `config/module.properties` |
| Ikasan Shell with Configuration Service | Shell launchers at the top level, `config-service-env.sh` and `.bat`, executable application and Shell JARs in `lib/` | The Shell and application each contact the service. The application JAR contains the connection settings. There is no external `config/` directory. |

Source import looks for `org.ikasan:ikasan-shell-distribution` in the original distribution POM or assembly. A configuration-service environment file and no packaged application settings suggest the configuration-service profile. Studio reads this evidence without running the old build or copying its scripts. Cancel the suggestion to keep the existing packaging and continue importing configuration.

1. For Shell, enter the **Deployment name** expected by CI and the configuration service. It controls the ZIP directory and application filename independently of IntelliJ's project name. Check the project version in the root POM separately.
2. Select the independent H2 JAR if Shell should start an H2 server. This leaves the application's datasource unchanged. The migration files come from the matching Shell distribution where available. Including them never runs a database migration. Check the deployment's persistence path and database settings before using any migration command.
3. Choose **Review Distribution Changes**. Inspect the proposed POMs, assembly and new scripts, then **Apply Distribution Changes**. Studio saves the reviewed changes together and requests a Maven reload. Existing environment files stay on disk when switching profiles. Review their contents before reusing a profile.
4. Commit the reviewed project files. CI can run `mvn clean verify` from the workspace root with the application's JDK. Collect `distribution/target/<deployment>-distribution-<version>.zip` for Shell. Inside it, find `<deployment>-<version>/lib/<deployment>-<version>.jar`. The version comes from the distribution POM, normally inherited from the parent.

Studio Standalone retains the `-dist.zip` suffix. Older Shell builds also retain it until you review and apply **Distribution Profile…** with the stock assembly execution. Check any CI selectors and Maven consumers before applying the change. The new Shell assembly attaches the ZIP without the `dist` classifier. A customised assembly execution may specify its own filename.

For instance, a service deployment named `orders` on Ikasan 4.1.6 with both H2 options selected produces this layout. Versions of H2 and the migration files follow the BOM and Shell ZIP.

```text
orders-1.2.3/
  config-service-env.sh   config-service-env.bat
  ikasan-config-service.sh   ikasan-config-service.bat
  ikasan-simple.sh   ikasan-simple.bat
  lib/
    orders-1.2.3.jar
    ikasan-shell-4.1.6.jar
    h2-<version>.jar
    migration/
      h2-1.4.200.jar
      h2-2.4.240.jar
      liquibase-changelog-contents.sql
    shell/spring-security-crypto.jar
```

The published 4.1.6 and 5.1.0 Shell JARs lack `TextEncryptor`. Their configuration clients require it even for plain text. These two packs copy the application's resolved Spring Security Crypto library into `lib/shell/`. Studio supplies the two `ikasan-config-service` launchers under `distribution/config-service/`. They use Spring Boot's `PropertiesLauncher` to load that library alongside the unmodified Shell JAR. Keep the additional directory in CI. Versions 3.3.9 and 5.2.1 include the library and use the original launchers. When upgrading a stock 5.1.0 Configuration Service project, review the assembly changes. Studio stops packaging the extra JAR and replacement launchers and preserves the files on disk.

## Building and running

Run `mvn clean verify` from the workspace root with the JDK required by the selected Ikasan version. Extract the ZIP from `distribution/target/`, change to its versioned directory and set `JAVA_HOME` and `PATH` to the deployment JDK.

- **Studio Standalone** runs in the foreground. Use `sh bin/ikasan.sh` or `bin\ikasan.bat`. Set JVM options in the matching `bin/simple-env` file.
- **Ikasan Shell** uses `bash ./ikasan-simple.sh help` or `.\ikasan-simple.bat help` to list commands. Use `start-module` in place of `help` when the module settings are ready. Edit `distribution/shell/application.properties` in the source project to adjust Shell paths for the next build.
- **Ikasan Shell with Configuration Service** uses `bash ./ikasan-config-service.sh help` or `.\ikasan-config-service.bat help`. Set `CONFIG_SERVICE_URL` in the deployment environment. The default is `http://localhost:8880`. Supply credentials through your deployment's normal secret handling. The service must provide the full application settings as well as Shell settings such as `module.name`, `lib.dir`, `persistence.dir`, and ports. Set `module.jar.name` to the deployment name if it differs from `module.name`. Test the service lookup, application startup and flow delivery in the target environment.

Shell uses the published `org.ikasan:ikasan-shell-distribution` ZIP for the selected runtime. Maven repackages only the distribution module using Spring Boot. The executable JAR contains the application library. Older projects retain separate generated and developer libraries.

Newly generated builds exclude Studio's `studio-local.properties`, harness settings, flow-test wiring and local execution overrides from packaged libraries. The configuration-service profile also excludes the generated `application.properties`. Move any required local values to the deployment's configuration source. Inspect generated application settings, custom resources and scripts for environment data before publishing. These exclusions target known filenames.

### Checking an existing deployment pipeline

1. Compare the artifact selector, published Maven coordinates, ZIP root and application JAR name with a known working release. Set the deployment name and project version independently. Run `mvn clean verify` from the workspace root after a profile switch.
2. Extract the ZIP into an empty directory. Check that the target host retains executable permissions and that CI keeps the subdirectories under `lib/`. Studio normalises the Shell environment scripts to Unix line endings for Bash and Windows line endings for batch files when building the archive.
3. Run the matching Shell `help` command in a test environment. For a service deployment, confirm that it requests the correct module name. Run `start-module` and check the application logs for completed startup. The application makes its own configuration request. A PID alone only confirms that a process was launched.
4. Check the expected flows in the module's Blue Console. Send test input, confirm delivery, leave the module idle, then confirm a second delivery without restarting it.

## Running flow tests

From the workspace root use `mvn -pl user-flow-tests -am test` for flow tests and `mvn -pl jar -am test` for application and verification tests. In older nested reactors, run `mvn -pl user-flow-tests -am test` and `mvn -pl generated -am test` from `jar/`.

IntelliJ Run and Debug, independent H2 and the local harness use the workspace root in new projects. Older nested projects keep `jar/` as their application working directory.

## What generation maintains

Studio maintains the parent POM's selected Ikasan/Java contract, required reactor modules, and properties identifying the application artifact. It adds the required application dependency and assembly execution to `distribution/pom.xml`, preserving other dependencies, modules and explicit plugin settings. The selected meta-pack supplies the runtime/BOM and Java settings.

Studio records the selected profile, deployment name and H2 choices in the root POM under `studio.distribution.*`. Use the action to change them so that the POMs and descriptor stay aligned. Regeneration seeds missing files and preserves existing launchers and descriptors. An explicit switch can replace the previous stock descriptor after review. Studio stops if it would replace a customised descriptor. Keep a copy, move it aside, then review the new descriptor and merge the customisations. Maven model updates can normalise formatting and comments.

Generation prepares these updates together with application code, rejects stale or unsaved scaffolding edits, and rolls the batch back on failure. Reviewed migrations between V3 and V4 and the [V5.1.0 to V5.2.1 upgrade](IkasanVersionMigration.md#upgrade-from-ikasan-510-to-521) include affected parent and distribution settings in the recovery snapshot.

## Developing the archetype locally

Build/install the new archetype with `mvn -f ikasan-studio-ancillary/ikasan-studio-project-archetype/pom.xml install`, then explicitly choose version `1.0.4-SNAPSHOT` when creating a Maven project from it. Existing published archetype versions continue to create their original layout. A local archetype build is separate from a plugin ZIP or Marketplace publication.
