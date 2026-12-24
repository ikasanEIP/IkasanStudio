package org.ikasan.studio.testing.packs;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.JarInputStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.Coordinate;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.Distribution;
import org.ikasan.studio.core.project.DistributionDetection;
import org.ikasan.studio.core.project.DistributionScaffolding;
import org.ikasan.studio.core.project.DistributionScaffolding.FileChange;
import org.ikasan.studio.core.project.DistributionSettings;
import org.ikasan.studio.core.project.MavenProjectBootstrap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.ikasan.studio.core.metapack.model.DistributionProfile.*;

@Tag("packs")
class DistributionProfileTest {
    @TempDir Path root;

    @Test void recommendsUsingTheSelectedReactorWithoutExecutingOrCopyingLegacyFiles() throws Exception {
        Path checkout = Files.createDirectories(root.resolve("services/orders"));
        Path dist = Files.createDirectory(checkout.resolve("distribution"));
        Path env = Files.createDirectories(checkout.resolve("bin")).resolve("config-service-env.sh");
        Files.writeString(env, "exit 1");
        assertThat(DistributionDetection.suggest(root, "services/orders/jar")).isEmpty();
        Path descriptor = dist.resolve("distribution.xml");
        Files.writeString(descriptor, """
                <assembly><dependencySets><dependencySet><includes>
                  <include>org.ikasan:ikasan-shell-distribution:zip:${version.ikasan}</include>
                </includes></dependencySet></dependencySets></assembly>
                """);
        assertThat(DistributionDetection.suggest(root, "services/orders/jar")).contains(IKASAN_SHELL_CONFIG_SERVICE);
        assertThat(DistributionDetection.suggest(root, "services/another/jar")).isEmpty();
        Files.writeString(dist.resolve("pom.xml"), """
                <project><dependencies><dependency>
                    <groupId>org.ikasan</groupId><artifactId>ikasan-shell-distribution</artifactId>
                    <exclusions><exclusion><groupId>*</groupId><artifactId>*</artifactId></exclusion></exclusions>
                </dependency></dependencies></project>
                """);
        Files.writeString(descriptor, "<assembly><outputDirectory>orders/config</outputDirectory></assembly>");
        assertThat(DistributionDetection.suggest(checkout, "jar")).contains(IKASAN_SHELL);
        Files.writeString(descriptor, "<assembly>");
        assertThat(DistributionDetection.suggest(checkout, "jar")).contains(IKASAN_SHELL_CONFIG_SERVICE);
        Files.writeString(dist.resolve("pom.xml"), "<project/>");
        Files.writeString(descriptor, "<!DOCTYPE assembly><assembly><include>org.ikasan:ikasan-shell-distribution:zip</include></assembly>");
        assertThat(DistributionDetection.suggest(checkout, "jar")).isEmpty();
        assertThat(Files.readString(env)).isEqualTo("exit 1");
    }

    @Test void appliesPackCoordinatesOnceOnExplicitReviewAndKeepsExistingParent() throws Exception {
        MetaPackManifest pack = setup("V4.1.6", STUDIO_STANDALONE);
        Distribution deployment = new Distribution(IKASAN_SHELL_CONFIG_SERVICE, List.of(DistributionProfile.values()),
                "3.5.15", "4.3.4", true, true, new Coordinate("org.example", "enterprise-parent", "1.2.3"),
                List.of(new Coordinate("org.example", "custom-runtime", "1.0.0")));
        MetaPackManifest custom = new MetaPackManifest(2, pack.id(), pack.ikasanVersion(), pack.javaVersion(),
                pack.dependencyManagement(), pack.compatibilityOverrides(), "1.0.0", 8, pack.mavenPlugins(), deployment);
        assertThat(DistributionScaffolding.prepare(root, custom)).isEmpty();
        DistributionSettings defaults = DistributionSettings.defaults(custom, "imported-orders");
        change(custom, defaults);
        Path parent = root.resolve("pom.xml");
        assertThat(Files.readString(parent)).contains("enterprise-parent", "imported-orders");
        assertThat(Files.readString(root.resolve("distribution/pom.xml"))).containsOnlyOnce("custom-runtime");
        Files.writeString(parent, Files.readString(parent).replace("enterprise-parent", "team-parent"));
        assertThat(DistributionScaffolding.prepare(root, custom, defaults)).isEmpty();
        assertThat(Files.readString(parent)).contains("team-parent");
    }

    @Test void supportsOlderStockAssemblyAndStopsBeforeRemovingCustomRepackageChanges() throws Exception {
        MetaPackManifest pack = setup("V4.1.6", STUDIO_STANDALONE);
        Path descriptor = root.resolve("distribution/distribution.xml");
        Files.writeString(descriptor, Files.readString(descriptor)
                .replaceFirst("<includes>.*?</includes>", "").replace("\n", "\r\n"));
        change(pack, new DistributionSettings(IKASAN_SHELL, "orders", true, true));
        Path pom = root.resolve("distribution/pom.xml");
        Files.writeString(pom, Files.readString(pom).replace("</mainClass>", "</mainClass><classifier>custom</classifier>"));
        DistributionSettings standalone = new DistributionSettings(STUDIO_STANDALONE, "orders", false, false);
        assertThatThrownBy(() -> DistributionScaffolding.prepare(root, pack, standalone))
                .hasMessageContaining("studio-shell-repackage");
        assertThat(Files.readString(pom)).contains("<classifier>custom</classifier>");
    }

    private MetaPackManifest setup(String id, DistributionProfile profile) throws Exception {
        MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(id);
        Files.writeString(root.resolve("pom.xml"), """
                <project><modelVersion>4.0.0</modelVersion><groupId>org.example</groupId>
                  <artifactId>orders</artifactId><version>1.2.3</version></project>
                """);
        DistributionSettings settings = new DistributionSettings(profile, "orders", profile.shell(),
                profile.shell() && pack.deployment().migrationTools());
        MavenProjectBootstrap.Options options = new MavenProjectBootstrap.Options(id, "org.example", 8181, settings);
        MavenProjectBootstrap.apply(root, MavenProjectBootstrap.prepare(root, options), () -> {});
        assertThat(DistributionScaffolding.current(root, pack)).isEqualTo(settings);
        assertThat(DistributionScaffolding.prepare(root, pack)).isEmpty();
        return pack;
    }

    private void change(MetaPackManifest pack, DistributionSettings settings) throws Exception {
        List<FileChange> changes = DistributionScaffolding.prepare(root, pack, settings);
        for (FileChange change : changes) {
            Path target = root.resolve(change.path());
            Files.createDirectories(target.getParent());
            Files.writeString(target, change.content());
        }
        assertThat(DistributionScaffolding.current(root, pack)).isEqualTo(settings);
        assertThat(DistributionScaffolding.prepare(root, pack)).isEmpty();
    }

    @ParameterizedTest @ValueSource(strings = {"V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1"})
    void switchesProfilesWithoutRepackagingTheApplicationReactor(String id) throws Exception {
        MetaPackManifest pack = setup(id, STUDIO_STANDALONE);
        Path pom = root.resolve("distribution/pom.xml");
        Path descriptor = root.resolve("distribution/distribution.xml");
        String generated = Files.readString(root.resolve("jar/pom.xml"));
        Files.writeString(root.resolve("bin/simple-env.sh"), "# customised");
        change(pack, new DistributionSettings(IKASAN_SHELL_CONFIG_SERVICE, "orders", true, false));
        assertThat(Files.readString(pom)).contains("spring-boot-maven-plugin", "spring-cloud-config-client",
                "ikasan-shell-distribution", "org.ikasan.studio.boot.Application",
                "<appendAssemblyId>false</appendAssemblyId>");
        assertThat(Files.readString(descriptor)).contains("lib/migration/**", "config-service-env").doesNotContain("module.properties");
        change(pack, new DistributionSettings(IKASAN_SHELL, "orders", false, pack.deployment().migrationTools()));
        assertThat(Files.readString(pom)).doesNotContain("spring-cloud-config-client", "<artifactId>h2</artifactId>");
        assertThat(Files.readString(descriptor)).contains("module.properties").doesNotContain("config-service-env");
        change(pack, new DistributionSettings(STUDIO_STANDALONE, "orders", false, false));
        assertThat(Files.readString(pom)).doesNotContain("spring-boot-maven-plugin", "ikasan-shell-distribution", "appendAssemblyId");
        assertThat(Files.readString(root.resolve("jar/pom.xml"))).isEqualTo(generated);
        assertThat(Files.readString(root.resolve("bin/simple-env.sh"))).isEqualTo("# customised");
    }

    @Test void olderShellZipNameChangesOnlyOnReviewAndCustomNamesSurvive() throws Exception {
        MetaPackManifest pack = setup("V4.1.6", IKASAN_SHELL);
        DistributionSettings shell = DistributionScaffolding.current(root, pack);
        Path pom = root.resolve("distribution/pom.xml");
        String option = "<appendAssemblyId>false</appendAssemblyId>";
        String current = Files.readString(pom);
        assertThat(current).containsOnlyOnce(option);
        Files.writeString(pom, current.replace(option, ""));
        assertThat(DistributionScaffolding.prepare(root, pack)).isEmpty();
        change(pack, shell);
        assertThat(Files.readString(pom)).isEqualTo(current);
        String custom = current.replace(option, "<appendAssemblyId>true</appendAssemblyId><finalName>release</finalName>");
        Files.writeString(pom, custom);
        assertThat(DistributionScaffolding.prepare(root, pack, shell)).isEmpty();
        change(pack, new DistributionSettings(IKASAN_SHELL_CONFIG_SERVICE, "orders", true, true));
        assertThat(Files.readString(pom)).contains("<appendAssemblyId>true</appendAssemblyId>", "<finalName>release</finalName>");
    }

    @Test void refusesToReplaceCustomAssembly() throws Exception {
        MetaPackManifest pack = setup("V4.1.6", STUDIO_STANDALONE);
        Path descriptor = root.resolve("distribution/distribution.xml");
        Files.writeString(descriptor, "<assembly><!-- customised --></assembly>");
        assertThatThrownBy(() -> DistributionScaffolding.prepare(root, pack,
                new DistributionSettings(IKASAN_SHELL, "orders", true, true)))
                .hasMessageContaining("distribution/distribution.xml");
        assertThat(DistributionScaffolding.prepare(root, pack)).isEmpty();
    }

    private static Stream<Arguments> archiveCases() {
        String id = System.getProperty("studioDistributionMaven");
        return Arrays.stream(DistributionProfile.values()).map(profile -> Arguments.of(id, profile));
    }

    /** Optional real reactor test. Uses Maven on PATH and the matching application JDK. */
    @ParameterizedTest(name = "Maven ZIP for {0} / {1}")
    @MethodSource("archiveCases")
    @EnabledIfSystemProperty(named = "studioDistributionMaven", matches = ".+")
    void verifyArchive(String id, DistributionProfile profile) throws Exception {
        MetaPackManifest pack = setup(id, profile);
        String deployment = profile.shell() ? "imported-orders" : "orders";
        String env = profile.configService() ? "config-service-env" : "simple-env";
        if (profile.shell()) {
            change(pack, new DistributionSettings(profile, deployment, true, pack.deployment().migrationTools()));
            // Simulate a checkout on the opposite OS. A trailing CR becomes part of MODULE_NAME in Bash.
            Path unix = root.resolve("bin/" + env + ".sh");
            Path windowsEnv = root.resolve("bin/" + env + ".bat");
            Files.writeString(unix, Files.readString(unix).replace("\n", "\r\n"));
            Files.writeString(windowsEnv, Files.readString(windowsEnv).replace("\r\n", "\n"));
        }
        Files.writeString(root.resolve("bin/unrelated-private.sh"), "do not ship");
        Path local = root.resolve("jar/src/main/resources/studio-local.properties");
        Files.createDirectories(local.getParent());
        Files.writeString(local, "local.secret=fixture-only");
        Path code = root.resolve("jar/src/main/java/example/UserCode.java");
        Files.createDirectories(code.getParent());
        Files.writeString(code, "package example; public class UserCode { org.ikasan.studio.boot.Application app; }");
        Path verification = root.resolve("generated/src/test/java/example/Check.java");
        Files.createDirectories(verification.getParent());
        Files.writeString(verification, "package example; public class Check { UserCode code; }");
        Path resource = root.resolve("generated/src/test/resources/verification.txt");
        Files.createDirectories(resource.getParent());
        Files.writeString(resource, "test only");
        Path log = root.resolve("maven.log");
        boolean windows = System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows");
        ProcessBuilder builder = new ProcessBuilder(windows ? "mvn.cmd" : "mvn", "-B", "-ntp", "clean", "verify")
                .directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        String javaHome = System.getProperty("studioDistributionJdk", "");
        if (!javaHome.isBlank()) builder.environment().put("JAVA_HOME", javaHome);
        Process process = builder.start();
        try {
            assertThat(process.waitFor(5, TimeUnit.MINUTES)).isTrue();
            assertThat(process.exitValue()).as(Files.readString(log)).isZero();
        } finally { process.destroyForcibly(); }
        assertThat(root.resolve("jar/target/test-classes/example/Check.class")).exists();
        assertThat(root.resolve("jar/target/test-classes/verification.txt")).exists();
        assertThat(root.resolve("jar/target/test-classes/orders-override.properties")).exists();
        String archiveName = deployment + "-distribution-1.2.3" + (profile.shell() ? ".zip" : "-dist.zip");
        Path zip = root.resolve("distribution/target/" + archiveName);
        try (Stream<Path> outputs = Files.list(zip.getParent())) {
            assertThat(outputs.filter(p -> p.toString().endsWith(".zip"))).containsExactly(zip);
        }
        try (ZipFile archive = new ZipFile(zip.toFile())) {
            String base = deployment + "-1.2.3/";
            assertThat(archive.stream().map(ZipEntry::getName)).allMatch(name -> name.startsWith(base));
            List<String> names = archive.stream().map(ZipEntry::getName).filter(n -> !n.endsWith("/"))
                    .map(n -> n.substring(base.length())).toList();
            assertThat(names.contains("config/orders.properties")).isEqualTo(!profile.configService());
            assertThat(names).noneMatch(n -> n.contains("local-execution-overrides") || n.contains("unrelated-private"));
            if (!profile.shell()) {
                assertThat(names).contains("bin/ikasan.sh", "config/application.properties",
                        "lib/orders-jar-1.2.3.jar");
                try (InputStream library = archive.getInputStream(archive.getEntry(base + "lib/orders-jar-1.2.3.jar"))) {
                    checkLibrary(library, false);
                }
                return;
            }
            assertThat(names).noneMatch(n -> n.startsWith("bin/"));
            if (profile.configService()) assertThat(names).noneMatch(n -> n.startsWith("config/"));
            assertThat(names).contains("ikasan-simple.sh", "ikasan-simple.bat", "ikasan-config-service.sh", "ikasan-config-service.bat",
                    "lib/ikasan-shell-" + pack.ikasanVersion() + ".jar", "lib/" + deployment + "-1.2.3.jar");
            for (String suffix : List.of("bat", "sh")) {
                try (InputStream script = archive.getInputStream(archive.getEntry(base + env + "." + suffix))) {
                    String contents = new String(script.readAllBytes(), StandardCharsets.UTF_8);
                    if (suffix.equals("sh")) assertThat(contents).doesNotContain("\r");
                    else assertThat(contents).contains("\r\n");
                    if (profile.configService()) assertThat(contents).contains(deployment);
                }
            }
            assertThat(names).anyMatch(n -> n.startsWith("lib/h2-"));
            assertThat(names.stream().filter(n -> n.startsWith("lib/") && n.lastIndexOf('/') == 3)).hasSize(3);
            boolean needsCrypto = profile.configService() && pack.deployment().shellNeedsCrypto();
            assertThat(names.contains("lib/shell/spring-security-crypto.jar")).isEqualTo(needsCrypto);
            assertThat(names.contains("lib/migration/liquibase-changelog-contents.sql")).isEqualTo(pack.deployment().migrationTools());
            assertThat(names.contains("config/application.properties")).isEqualTo(!profile.configService());
            if (profile.configService()) {
                for (String suffix : List.of("bat", "sh")) {
                    try (InputStream script = archive.getInputStream(archive.getEntry(base + "ikasan-config-service." + suffix))) {
                        String contents = new String(script.readAllBytes(), StandardCharsets.UTF_8);
                        assertThat(contents.contains("PropertiesLauncher")).isEqualTo(needsCrypto);
                        assertThat(contents).contains("ikasan-shell-" + pack.ikasanVersion() + ".jar");
                    }
                }
            } else {
                try (InputStream config = archive.getInputStream(archive.getEntry(base + "config/application.properties"))) {
                    assertThat(new String(config.readAllBytes(), StandardCharsets.UTF_8)).contains("module.jar.name=" + deployment);
                }
            }
            checkLauncher(archive, base, profile, deployment, javaHome, windows);
            try (JarInputStream app = new JarInputStream(archive.getInputStream(archive.getEntry(base + "lib/" + deployment + "-1.2.3.jar")))) {
                assertThat(app.getManifest().getMainAttributes().getValue("Start-Class")).isEqualTo("org.ikasan.studio.boot.Application");
                int count = 0;
                boolean client = false, bootstrap = false;
                for (ZipEntry entry; (entry = app.getNextEntry()) != null;) {
                    String name = entry.getName();
                    if (name.startsWith("BOOT-INF/lib/orders-")) {
                        checkLibrary(app, profile.configService());
                        count++;
                    }
                    if (name.startsWith("BOOT-INF/lib/spring-cloud-config-client-")) client = true;
                    if (name.equals("BOOT-INF/classes/config/application.properties")) {
                        bootstrap = true;
                        assertThat(new String(app.readAllBytes(), StandardCharsets.UTF_8))
                                .contains("spring.application.name=" + deployment, "spring.config.import=configserver:", "${CONFIG_SERVICE_URL:");
                    }
                    assertThat(name).doesNotContain("ikasan-shell-");
                }
                assertThat(count).isEqualTo(1);
                assertThat(client).isEqualTo(profile.configService());
                assertThat(bootstrap).isEqualTo(profile.configService());
            }
        }
    }

    /** Run the actual packaged launcher with its own class loader, without starting any flows. */
    private void checkLauncher(ZipFile archive, String base, DistributionProfile profile, String deployment,
                               String javaHome, boolean windows) throws Exception {
        String launcher = (profile.configService() ? "ikasan-config-service" : "ikasan-simple") + (windows ? ".bat" : ".sh");
        Path working = Files.createDirectory(root.resolve("extracted"));
        for (ZipEntry entry : archive.stream().filter(e -> !e.isDirectory()).toList()) {
            Path destination = working.resolve(entry.getName().substring(base.length())).normalize();
            assertThat(destination.startsWith(working)).isTrue();
            Files.createDirectories(destination.getParent());
            try (InputStream input = archive.getInputStream(entry)) {
                Files.copy(input, destination);
            }
        }
        ProcessBuilder launch = windows ? new ProcessBuilder("cmd.exe", "/d", "/c", launcher, "help")
                : new ProcessBuilder("bash", launcher, "help");
        if (!javaHome.isBlank()) launch.environment().put("JAVA_HOME", javaHome);
        if (!profile.configService()) {
            runShellHelp(launch, working);
            return;
        }
        AtomicBoolean requested = new AtomicBoolean();
        HttpServer service = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        service.createContext("/" + deployment + "/", exchange -> {
            requested.set(true);
            byte[] body = """
                    {"name":"%s","profiles":["default"],"propertySources":[{"name":"test","source":{
                       "module.name":"%s","lib.dir":"./lib","persistence.dir":"./persistence","h2.db.port":19012,"server.port":19011
                    }}]}
                    """.formatted(deployment, deployment).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream response = exchange.getResponseBody()) { response.write(body); }
        });
        service.start();
        try {
            launch.environment().put("CONFIG_SERVICE_URL", "http://127.0.0.1:" + service.getAddress().getPort());
            launch.environment().put("CONFIG_SERVICE_BOOTSTRAP_LOCATION", working.resolve("bootstrap.properties").toString());
            launch.environment().remove("CONFIG_SERVICE_PROPERTIES");
            runShellHelp(launch, working);
            assertThat(requested).as("Shell requested settings for %s", deployment).isTrue();
        } finally { service.stop(0); }
    }

    private void runShellHelp(ProcessBuilder launch, Path working) throws Exception {
        Path log = root.resolve("shell.log");
        Process shell = launch.directory(working.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertThat(shell.waitFor(90, TimeUnit.SECONDS)).isTrue();
            String output = Files.readString(log);
            assertThat(shell.exitValue()).as(output).isZero();
            assertThat(output).contains("start-module");
        } finally { shell.destroyForcibly(); }
    }

    private static void checkLibrary(InputStream input, boolean configService) throws IOException {
        try (ZipInputStream jar = new ZipInputStream(new ByteArrayInputStream(input.readAllBytes()))) {
            List<String> classes = new java.util.ArrayList<>();
            for (ZipEntry entry; (entry = jar.getNextEntry()) != null;) {
                classes.add(entry.getName());
                assertThat(entry.getName()).doesNotContain("verification.txt", "Check.class", "orders-override.properties", "studio-local.properties", "studio-harness.properties", "studio-flow-test-wiring.json");
                if (configService) assertThat(entry.getName()).isNotEqualTo("application.properties");
            }
            assertThat(classes).contains("example/UserCode.class", "org/ikasan/studio/boot/Application.class")
                    .doesNotContain("orders-override.properties");
        }
    }
}
