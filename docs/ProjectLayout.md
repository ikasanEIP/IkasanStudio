# Application project layout

New projects created through **Set up Ikasan Studio Project…** or the optional Studio archetype 1.0.4-SNAPSHOT use the familiar Ikasan deployment structure:

```text
pom.xml                       Parent reactor and shared build settings
jar/
  pom.xml                     Application reactor and component dependencies
  generated/                  Studio-owned Java/configuration and the saved model
  user/                       Developer-owned Java and resources
  user-flow-tests/            Created on demand for developer-owned flow tests
bin/
  ikasan.sh                   Created when the module is configured; developer-owned thereafter
  simple-env.sh               Developer-owned JVM environment settings
  ikasan.bat                  Windows launcher
  simple-env.bat              Developer-owned Windows JVM environment settings
distribution/
  pom.xml                     Deployment assembly and application dependency
  distribution.xml            Editable ZIP contents
```

`jar/generated/src/main/model/model.json` remains the source of truth. Keep it in version control. The application is built from `jar/generated/` and `jar/user/`; this separation prevents regeneration from replacing business implementations. New application and implementation artifacts include the project name (for example, `orders-generated` and `orders-user`), avoiding collisions between projects installed into the same Maven repository.

Existing projects with root-level `generated/` and `user/` remain supported in place. Studio does not move their files, introduce deployment modules, or change their Maven coordinates automatically. Most existing guides use paths relative to the application reactor: for a new project, that reactor is `jar/`; for a legacy project, it is the workspace root.

## Distribution profiles

The tree above shows **Studio Standalone**, the default in the bundled packs. Choose a profile during project setup or use **Tools → Ikasan Studio → Distribution Profile…** in a configured project. For a project locked to an earlier bundled revision, first use **Tools → Ikasan Studio → Versions & Meta-Packs → Adopt Installed Meta-Pack Revision…** and review the revision change.

| Profile | Contents of the versioned directory in the ZIP | Configuration |
| --- | --- | --- |
| Studio Standalone | `bin/ikasan.sh`, `bin/ikasan.bat`, environment files, application and runtime JARs in `lib/` | Generated settings in `config/` |
| Ikasan Shell | Official Shell launchers at the top level, `simple-env.sh` and `.bat`, executable application and Shell JARs in `lib/` | `config/application.properties` imports the generated `config/module.properties` |
| Ikasan Shell with Configuration Service | Shell launchers at the top level, `config-service-env.sh` and `.bat`, executable application and Shell JARs in `lib/` | The Shell and application each contact the service. The application JAR contains the connection settings. There is no external `config/` directory. |

Source import looks for `org.ikasan:ikasan-shell-distribution` in the original distribution POM or assembly. A configuration-service environment file and no packaged application settings suggest the configuration-service profile. Studio reads this evidence without running the old build or copying its scripts. Cancel the suggestion to keep the existing packaging and continue importing configuration.

1. For Shell, enter the **Deployment name** expected by CI and the configuration service. It controls the ZIP directory and application filename independently of IntelliJ's project name. Check the project version in the root POM separately.
2. Select the independent H2 JAR if Shell should start an H2 server. This leaves the application's datasource unchanged. The migration files come from the matching Shell distribution where available. Including them never runs a database migration. Check the deployment's persistence path and database settings before using any migration command.
3. Choose **Review Distribution Changes**. Inspect the proposed POMs, assembly and new scripts, then **Apply Distribution Changes**. Studio saves the reviewed changes together and requests a Maven reload. Existing environment files stay on disk when switching profiles. Review their contents before reusing a profile.
4. Commit the reviewed project files. CI can run `mvn clean verify` from the workspace root with the application's JDK. The default Shell archive is `distribution/target/<deployment>-distribution-<version>-dist.zip`. Inside it, find `<deployment>-<version>/lib/<deployment>-<version>.jar`. Maven publication coordinates still come from the POMs. Check the CI artifact selector and service name against a known working deployment.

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
    shell/spring-security-crypto.jar
```

The published 4.1.6 and 5.1.0 Shell JARs lack `TextEncryptor`. Their configuration clients require it even for plain text. These two packs copy the application's resolved Spring Security Crypto library into `lib/shell/`. Studio supplies the two `ikasan-config-service` launchers under `distribution/config-service/`. They use Spring Boot's `PropertiesLauncher` to load that library alongside the unmodified Shell JAR. Keep the additional directory in CI. Version 3.3.9 already includes the library and uses the original launchers.

## Building and running

Run `mvn clean verify` from the workspace root with the JDK required by the selected Ikasan version. Unzip `distribution/target/*-dist.zip`, change to its versioned directory and set `JAVA_HOME` and `PATH` to the deployment JDK.

- **Studio Standalone** runs in the foreground. Use `sh bin/ikasan.sh` or `bin\ikasan.bat`. Set JVM options in the matching `bin/simple-env` file.
- **Ikasan Shell** uses `bash ./ikasan-simple.sh help` or `.\ikasan-simple.bat help` to list commands. Use `start-module` in place of `help` when the module settings are ready. Edit `distribution/shell/application.properties` in the source project to adjust Shell paths for the next build.
- **Ikasan Shell with Configuration Service** uses `bash ./ikasan-config-service.sh help` or `.\ikasan-config-service.bat help`. Set `CONFIG_SERVICE_URL` in the deployment environment. The default is `http://localhost:8880`. Supply credentials through your deployment's normal secret handling. The service must provide the full application settings as well as Shell settings such as `module.name`, `lib.dir`, `persistence.dir`, and ports. Set `module.jar.name` to the deployment name if it differs from `module.name`. Test the service lookup, application startup and flow delivery in the target environment.

Shell uses the published `org.ikasan:ikasan-shell-distribution` ZIP for the selected runtime. Maven repackages only the distribution module using Spring Boot. Its executable JAR contains the separate generated and user libraries, so IDE classpaths and flow tests keep their ordinary JARs.

Newly generated builds exclude Studio's `studio-local.properties`, harness settings, flow-test wiring and local execution overrides from packaged libraries. The configuration-service profile also excludes the generated `application.properties`. Move any required local values to the deployment's configuration source. Inspect generated application settings, custom resources and scripts for environment data before publishing. These exclusions target known filenames.

### Checking an existing deployment pipeline

1. Compare the artifact selector, published Maven coordinates, ZIP root and application JAR name with a known working release. Set the deployment name and project version independently. Run `mvn clean verify` from the workspace root after a profile switch.
2. Extract the ZIP into an empty directory. Check that the target host retains executable permissions and that CI keeps the subdirectories under `lib/`. Studio normalises the Shell environment scripts to Unix line endings for Bash and Windows line endings for batch files when building the archive.
3. Run the matching Shell `help` command in a test environment. For a service deployment, confirm that it requests the correct module name. Run `start-module` and check the application logs for completed startup. The application makes its own configuration request. A PID alone only confirms that a process was launched.
4. Check the expected flows in the module's Blue Console. Send test input, confirm delivery, leave the module idle, then confirm a second delivery without restarting it.

## Running flow tests

For flow tests from the workspace root, use `mvn -pl jar/user-flow-tests -am test`. Alternatively, run `mvn -pl user-flow-tests -am test` from `jar/`. Legacy projects continue using the latter command at their workspace root.

IntelliJ Run/Debug, independent H2, the local harness, environment settings and test fixtures use the application reactor as their working directory. Local overrides and runtime data therefore live under `jar/config/`, `jar/temporary-files/`, and other application-relative locations in new projects. Workspace instructions and the AI proposal inbox remain at the workspace root.

## What generation maintains

Studio maintains the parent POM's selected Ikasan/Java contract, required reactor modules, and properties identifying the application artifact. It adds the required application dependency and assembly execution to `distribution/pom.xml`, preserving other dependencies, modules and explicit plugin settings. The selected meta-pack supplies the runtime/BOM and Java settings.

Studio records the selected profile, deployment name and H2 choices in the root POM under `studio.distribution.*`. Use the action to change them so that the POMs and descriptor stay aligned. Regeneration seeds missing files and preserves existing launchers and descriptors. An explicit switch can replace the previous stock descriptor after review. Studio stops if it would replace a customised descriptor. Keep a copy, move it aside, then review the new descriptor and merge the customisations. Maven model updates can normalise formatting and comments.

Generation prepares these updates together with application code, rejects stale or unsaved scaffolding edits, and rolls the batch back on failure. Reviewed V3/V4 migration snapshots include affected parent and distribution settings so restoration can recover the complete version contract. This does not add a supported V5 migration route.

## Developing the archetype locally

Build/install the new archetype with `mvn -f ikasan-studio-ancillary/ikasan-studio-project-archetype/pom.xml install`, then explicitly choose version `1.0.4-SNAPSHOT` when creating a Maven project from it. Existing published archetype versions continue to create their original layout. A local archetype build is separate from a plugin ZIP or Marketplace publication.
