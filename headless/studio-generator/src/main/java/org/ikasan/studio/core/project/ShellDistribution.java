package org.ikasan.studio.core.project;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.ikasan.studio.core.metapack.loading.MetaPackResources;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;

/** The published Shell ZIP owns the launchers, Shell JAR and version-specific database tools. */
final class ShellDistribution {
    private ShellDistribution() { }

    static Map<String, String> seeds(DistributionSettings settings, MetaPackManifest pack) throws IOException {
        Map<String, String> files = new LinkedHashMap<>();
        if (settings.profile().configService()) {
            files.put("bin/config-service-env.sh", """
                    #!/bin/bash
                    # Supply the server address and credentials in the deployment environment.
                    export MODULE_NAME="@studio.distribution.name@"
                    export CONFIG_SERVICE_URL
                    """);
            files.put("bin/config-service-env.bat", String.join("\r\n",
                    "@echo off", "set \"MODULE_NAME=@studio.distribution.name@\"",
                    "rem The published Shell batch files check %$CONFIG_SERVICE_...% before setting defaults.",
                    "if defined CONFIG_SERVICE_URL set \"$CONFIG_SERVICE_URL=1\"",
                    "if defined CONFIG_SERVICE_BOOTSTRAP_LOCATION set \"$CONFIG_SERVICE_BOOTSTRAP_LOCATION=1\"",
                    "if defined CONFIG_SERVICE_PROPERTIES set \"$CONFIG_SERVICE_PROPERTIES=1\"", ""));
            // The Shell and application are separate JVMs. The application must also contact the service.
            files.put("distribution/config-service/config/application.properties", """
                    spring.application.name=@studio.distribution.name@
                    spring.config.import=configserver:
                    spring.cloud.config.uri=${CONFIG_SERVICE_URL:http://localhost:8880}
                    """);
            if (pack.deployment().shellNeedsCrypto()) {
                files.put("distribution/config-service/ikasan-config-service.sh", serviceLauncher());
                files.put("distribution/config-service/ikasan-config-service.bat", serviceLauncherWindows());
            }
        } else {
            files.put("bin/simple-env.sh", "#!/bin/bash\n# Configure the Ikasan Shell environment here.\n");
            files.put("bin/simple-env.bat", "@echo off\r\nrem Configure the Ikasan Shell environment here.\r\n");
            files.put("distribution/shell/application.properties", """
                    # Loaded by Ikasan Shell and the application from the extracted distribution root.
                    spring.config.import=file:./config/module.properties
                    lib.dir=./lib
                    persistence.dir=./persistence
                    module.jar.name=@studio.distribution.name@
                    """);
        }
        // Only the two environment files for this profile may be seeded by a pack.
        for (Map.Entry<String, String> file : files.entrySet()) {
            if (!file.getKey().startsWith("bin/")) continue;
            String resource = "studio/metapack/" + pack.id() + "/distribution/" + file.getKey();
            try (InputStream source = MetaPackResources.open(resource)) {
                if (source == null) continue;
                byte[] bytes = source.readNBytes(65537);
                String text = new String(bytes, StandardCharsets.UTF_8);
                if (bytes.length > 65536 || text.isBlank() || text.indexOf(0) >= 0)
                    throw new IOException("Invalid distribution environment template " + resource);
                file.setValue(text);
            }
        }
        return files;
    }

    // Some published Shell JARs omit TextEncryptor, required even for a plaintext Config Server.
    // Boot's PropertiesLauncher loads the missing dependency without modifying the Shell JAR.
    private static String serviceLauncher() {
        return """
                #!/bin/bash
                cd -- "$(dirname -- "$0")" || exit 1
                if [[ -f ./config-service-env.sh ]]; then . ./config-service-env.sh; fi
                JAVA=java
                if [[ -n "$JAVA_HOME" ]]; then JAVA="$JAVA_HOME/bin/java"; fi
                CONFIG_SERVICE_PROPERTIES=${CONFIG_SERVICE_PROPERTIES:--Dspring.config.import=configserver:}
                exec "$JAVA" -Dspring.cloud.config.enabled=true \\
                  "-Dspring.cloud.bootstrap.location=file:${CONFIG_SERVICE_BOOTSTRAP_LOCATION:-$HOME/bootstrap.properties}" \\
                  "-Dspring.cloud.config.uri=${CONFIG_SERVICE_URL:-http://localhost:8880}" $CONFIG_SERVICE_PROPERTIES \\
                  "-Dspring.application.name=$MODULE_NAME" -Dloader.path=lib/shell/ \\
                  -cp "lib/ikasan-shell-@version.ikasan@.jar" org.springframework.boot.loader.launch.PropertiesLauncher "$@"
                """;
    }

    private static String serviceLauncherWindows() {
        return String.join("\r\n", "@echo off", "setlocal", "pushd \"%~dp0\" || exit /b 1",
                "if exist config-service-env.bat call config-service-env.bat",
                "set \"JAVA_EXE=java\"", "if defined JAVA_HOME set \"JAVA_EXE=%JAVA_HOME%\\bin\\java.exe\"",
                "if not defined CONFIG_SERVICE_URL set \"CONFIG_SERVICE_URL=http://localhost:8880\"",
                "if not defined CONFIG_SERVICE_BOOTSTRAP_LOCATION set \"CONFIG_SERVICE_BOOTSTRAP_LOCATION=%USERPROFILE%/bootstrap.properties\"",
                "if not defined CONFIG_SERVICE_PROPERTIES set \"CONFIG_SERVICE_PROPERTIES=-Dspring.config.import=configserver:\"",
                "\"%JAVA_EXE%\" -Dspring.cloud.config.enabled=true ^",
                "  \"-Dspring.cloud.bootstrap.location=file:%CONFIG_SERVICE_BOOTSTRAP_LOCATION%\" ^",
                "  \"-Dspring.cloud.config.uri=%CONFIG_SERVICE_URL%\" %CONFIG_SERVICE_PROPERTIES% ^",
                "  \"-Dspring.application.name=%MODULE_NAME%\" -Dloader.path=lib/shell/ ^",
                "  -cp \"lib\\ikasan-shell-@version.ikasan@.jar\" org.springframework.boot.loader.launch.PropertiesLauncher %*",
                "set \"RESULT=%ERRORLEVEL%\"", "popd", "exit /b %RESULT%", "");
    }

    static String assembly(DistributionSettings settings, boolean needsCrypto) {
        String env = settings.profile().configService() ? "config-service-env" : "simple-env";
        String configuration = settings.profile().configService() ? "" : """
                    <file>
                      <source>shell/application.properties</source>
                      <outputDirectory>config</outputDirectory>
                      <filtered>true</filtered>
                    </file>
                    <file>
                      <source>../jar/generated/src/main/resources/application.properties</source>
                      <outputDirectory>config</outputDirectory>
                      <destName>module.properties</destName>
                    </file>
                """;
        String h2 = settings.independentH2() ? """
                    <dependencySet>
                      <outputDirectory>lib</outputDirectory>
                      <useProjectArtifact>false</useProjectArtifact>
                      <useTransitiveDependencies>false</useTransitiveDependencies>
                      <includes><include>com.h2database:h2:jar</include></includes>
                    </dependencySet>
                """ : "";
        String excludes = settings.migrationTools() ? "" : "<exclude>lib/migration/**</exclude>";
        if (needsCrypto) {
            configuration += """
                    <file>
                      <source>config-service/ikasan-config-service.sh</source>
                      <outputDirectory>/</outputDirectory><filtered>true</filtered><fileMode>0755</fileMode><lineEnding>unix</lineEnding>
                    </file>
                    <file>
                      <source>config-service/ikasan-config-service.bat</source>
                      <outputDirectory>/</outputDirectory><filtered>true</filtered><lineEnding>dos</lineEnding>
                    </file>
                    """;
            excludes += "<exclude>ikasan-config-service.sh</exclude><exclude>ikasan-config-service.bat</exclude>";
        }
        String crypto = needsCrypto ? """
                    <dependencySet>
                      <outputDirectory>lib/shell</outputDirectory>
                      <outputFileNameMapping>spring-security-crypto.jar</outputFileNameMapping>
                      <useProjectArtifact>false</useProjectArtifact>
                      <useStrictFiltering>true</useStrictFiltering>
                      <includes><include>org.springframework.security:spring-security-crypto:jar</include></includes>
                    </dependencySet>
                """ : "";
        String exclude = excludes.isEmpty() ? "" : "<unpackOptions><excludes>" + excludes + "</excludes></unpackOptions>";
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <assembly xmlns="http://maven.apache.org/ASSEMBLY/2.2.0">
                  <id>dist</id>
                  <formats><format>zip</format></formats>
                  <baseDirectory>${studio.distribution.name}-${project.version}</baseDirectory>
                  <files>
                    <file>
                      <source>../bin/%1$s.sh</source>
                      <outputDirectory>/</outputDirectory><filtered>true</filtered><fileMode>0755</fileMode><lineEnding>unix</lineEnding>
                    </file>
                    <file>
                      <source>../bin/%1$s.bat</source>
                      <outputDirectory>/</outputDirectory><filtered>true</filtered><lineEnding>dos</lineEnding>
                    </file>
                %2$s  </files>
                  <dependencySets>
                    <dependencySet>
                      <outputDirectory>lib</outputDirectory>
                      <useProjectArtifact>true</useProjectArtifact>
                      <includes><include>${project.groupId}:${project.artifactId}:jar</include></includes>
                      <outputFileNameMapping>${studio.distribution.name}-${project.version}.jar</outputFileNameMapping>
                    </dependencySet>
                %3$s    <dependencySet>
                      <outputDirectory>/</outputDirectory>
                      <useProjectArtifact>false</useProjectArtifact>
                      <useTransitiveDependencies>false</useTransitiveDependencies>
                      <includes><include>org.ikasan:ikasan-shell-distribution:zip</include></includes>
                      <unpack>true</unpack>
                      %4$s
                    </dependencySet>
                  </dependencySets>
                </assembly>
                """.formatted(env, configuration, h2 + crypto, exclude);
    }
}
