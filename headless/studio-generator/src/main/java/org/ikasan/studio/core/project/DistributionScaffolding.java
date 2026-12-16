package org.ikasan.studio.core.project;

import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;

/** Maintains required Maven settings; scripts and assembly customisations are seeded only when missing. */
public final class DistributionScaffolding {
    private DistributionScaffolding() { }
    public record FileChange(String path, String previous, String content) { }
    private record PomInput(String source, String canonical, Model model) { }

    public static List<FileChange> prepare(Path workspace, MetaPackManifest pack) throws Exception {
        return prepare(workspace, pack, null);
    }

    public static DistributionSettings current(Path workspace, MetaPackManifest pack) throws Exception {
        if (!StudioProjectLayout.managedDistribution(workspace))
            throw new IllegalArgumentException("Distribution profiles require a Studio project with jar/ and distribution/.");
        Model root = read(workspace.resolve("pom.xml")).model();
        return DistributionSettings.read(root.getProperties(), root.getArtifactId(), pack,
                Files.exists(workspace.resolve("distribution/distribution.xml"), LinkOption.NOFOLLOW_LINKS));
    }

    /** An explicit selection is used only during initial setup or a reviewed profile change. */
    public static List<FileChange> prepare(Path workspace, MetaPackManifest pack, DistributionSettings selection) throws Exception {
        if (!StudioProjectLayout.managedDistribution(workspace)) return List.of();
        for (String directory : List.of("jar", "generated", "jar/generated", "distribution", "bin"))
            if (Files.isSymbolicLink(workspace.resolve(directory)))
                throw new IllegalArgumentException("Scaffolding does not follow symbolic links: " + directory);
        Map<String, FileChange> changes = new LinkedHashMap<>();
        PomInput rootInput = read(workspace.resolve("pom.xml"));
        Model root = rootInput.model();
        String descriptorPath = "distribution/distribution.xml";
        Path descriptorFile = workspace.resolve(descriptorPath);
        if (Files.isSymbolicLink(descriptorFile)) throw new IllegalArgumentException("Assembly must not be a symbolic link.");
        boolean existing = Files.exists(descriptorFile);
        DistributionSettings previous = DistributionSettings.read(root.getProperties(), root.getArtifactId(), pack, true);
        DistributionSettings settings = selection != null ? selection
                : DistributionSettings.read(root.getProperties(), root.getArtifactId(), pack, existing);
        String shellCrypto = DistributionSettings.PREFIX + "shellNeedsCrypto";
        boolean previousCrypto = Boolean.parseBoolean(root.getProperties().getProperty(shellCrypto));
        boolean needsCrypto = settings.profile().configService() && pack.deployment().shellNeedsCrypto();
        if (needsCrypto) root.getProperties().setProperty(shellCrypto, "true");
        else root.getProperties().remove(shellCrypto);
        settings.write(root.getProperties(), pack);
        new IkasanPomModel(root).applyBuildContract(pack);
        if (!root.getModules().contains("jar")) root.addModule("jar");
        if (!root.getModules().contains("distribution")) root.addModule("distribution");
        Model application = read(workspace.resolve(StudioProjectLayout.common(workspace) ? "jar/pom.xml" : "jar/generated/pom.xml")).model();
        String group = root.getGroupId() != null ? root.getGroupId() : root.getParent() == null ? null : root.getParent().getGroupId();
        String version = root.getVersion() != null ? root.getVersion() : root.getParent() == null ? null : root.getParent().getVersion();
        if (group == null || version == null || application.getArtifactId() == null)
            throw new IllegalArgumentException("The project must declare or inherit Maven groupId/version and declare the application artifactId.");
        root.getProperties().setProperty("studio.application.groupId", application.getGroupId() != null
                ? application.getGroupId() : group);
        root.getProperties().setProperty("studio.application.artifactId", application.getArtifactId());
        root.getProperties().setProperty("studio.application.version", application.getVersion() != null
                ? application.getVersion() : version);
        PomInput distributionInput = read(workspace.resolve("distribution/pom.xml"));
        Model distribution = distributionInput.model();
        if (selection != null || !existing) DistributionBuild.seedCoordinates(root, distribution, pack);
        DistributionBuild.configure(root, distribution, pack, previous, settings);
        putPom(changes, workspace, "pom.xml", rootInput);
        if (distribution.getDependencies().stream().noneMatch(d -> "${studio.application.artifactId}".equals(d.getArtifactId()))) {
            Dependency dependency = new Dependency();
            dependency.setGroupId("${studio.application.groupId}");
            dependency.setArtifactId("${studio.application.artifactId}");
            dependency.setVersion("${studio.application.version}");
            distribution.addDependency(dependency);
        }
        if (distribution.getBuild() == null) distribution.setBuild(new Build());
        Plugin assembly = distribution.getBuild().getPlugins().stream()
                .filter(p -> "maven-assembly-plugin".equals(p.getArtifactId())
                        && (p.getGroupId() == null || "org.apache.maven.plugins".equals(p.getGroupId())))
                .findFirst().orElse(null);
        if (assembly == null) {
            assembly = new Plugin();
            assembly.setGroupId("org.apache.maven.plugins");
            assembly.setArtifactId("maven-assembly-plugin");
            assembly.setVersion("3.7.1");
            distribution.getBuild().addPlugin(assembly);
        }
        if (assembly.getExecutions().stream().noneMatch(e -> e.getGoals().contains("single"))) {
            PluginExecution execution = new PluginExecution();
            execution.setId("studio-distribution");
            execution.setPhase("package");
            execution.addGoal("single");
            execution.setConfiguration(assemblyConfiguration(settings.profile().shell() && assembly.getConfiguration() == null));
            assembly.addExecution(execution);
        } else if (selection != null && assembly.getConfiguration() == null
                && (settings.profile().shell() || previous.profile().shell())) {
            // A changed ZIP filename can break CI. Only update a stock execution on explicit review.
            boolean shell = settings.profile().shell();
            for (PluginExecution execution : assembly.getExecutions()) {
                if ("studio-distribution".equals(execution.getId()) && "package".equals(execution.getPhase())
                        && execution.getGoals().equals(List.of("single"))
                        && assemblyConfiguration(!shell).equals(execution.getConfiguration()))
                    execution.setConfiguration(assemblyConfiguration(shell));
            }
        }
        DistributionBuild.checkAssembly(distribution, assembly, settings);
        putPom(changes, workspace, "distribution/pom.xml", distributionInput);
        String proposed = descriptor(workspace, settings, needsCrypto);
        String previousStock = descriptor(workspace, previous, previousCrypto);
        if (!existing) seed(changes, workspace, descriptorPath, proposed);
        else if (!proposed.equals(previousStock)) {
            String current = Files.readString(descriptorFile);
            String normalized = current.replace("\r\n", "\n");
            if (!normalized.equals(previousStock) && (previous.profile().shell() || !normalized.equals(previousStock.replace(STANDALONE_SCRIPTS, ""))))
                throw new IllegalArgumentException("Custom distribution/distribution.xml detected. Move it aside and merge your changes after switching profiles.");
            put(changes, workspace, descriptorPath, current, proposed);
        }
        if (settings.profile().shell()) {
            ShellDistribution.seeds(settings, pack).forEach((path, content) -> seed(changes, workspace, path, content));
            return List.copyOf(changes.values());
        }
        seed(changes, workspace, "bin/ikasan.sh", launcher());
        seed(changes, workspace, "bin/simple-env.sh", "#!/bin/sh\n# Developer-owned JVM options. Use JAVA_HOME to select the module JDK.\n# JAVA_OPTS=\"-Xms256m -Xmx1g\"\n");
        seed(changes, workspace, "bin/ikasan.bat", windowsLauncher());
        seed(changes, workspace, "bin/simple-env.bat", "@echo off\r\nrem Developer-owned JVM options; JAVA_HOME selects the module JDK.\r\nrem set JAVA_OPTS=-Xms256m -Xmx1g\r\n");
        return List.copyOf(changes.values());
    }

    private static Xpp3Dom assemblyConfiguration(boolean shell) {
        Xpp3Dom configuration = new Xpp3Dom("configuration");
        Xpp3Dom descriptors = new Xpp3Dom("descriptors");
        Xpp3Dom descriptor = new Xpp3Dom("descriptor");
        descriptor.setValue("${project.basedir}/distribution.xml");
        descriptors.addChild(descriptor);
        configuration.addChild(descriptors);
        if (shell) {
            // The Shell build finalName already contains the deployment name, "-distribution" and version.
            Xpp3Dom appendId = new Xpp3Dom("appendAssemblyId");
            appendId.setValue("false");
            configuration.addChild(appendId);
        }
        return configuration;
    }

    private static void seed(Map<String, FileChange> changes, Path root, String path, String content) {
        for (Path part = root.resolve(path); part != null && part.startsWith(root); part = part.getParent())
            if (Files.isSymbolicLink(part)) throw new IllegalArgumentException("Scaffolding does not follow symbolic links: " + part);
        if (!Files.exists(root.resolve(path))) put(changes, root, path, null, content);
    }
    private static void putPom(Map<String, FileChange> changes, Path root, String path, PomInput input) throws Exception {
        String rendered = xml(input.model());
        if (!rendered.equals(input.canonical())) put(changes, root, path, input.source(), rendered);
    }
    private static void put(Map<String, FileChange> changes, Path root, String path, String previous, String content) {
        Path file = root.resolve(path);
        for (Path part = file; part != null && part.startsWith(root); part = part.getParent())
            if (Files.isSymbolicLink(part)) throw new IllegalArgumentException("Scaffolding does not follow symbolic links: " + part);
        if (!content.equals(previous)) changes.put(path, new FileChange(path, previous, content));
    }
    private static PomInput read(Path path) throws Exception {
        if (Files.isSymbolicLink(path)) throw new IllegalArgumentException("Scaffolding does not follow symbolic links: " + path);
        String source = Files.readString(path);
        Model model = new MavenXpp3Reader().read(new StringReader(source));
        return new PomInput(source, xml(model), model);
    }
    private static String xml(Model model) throws Exception {
        StringWriter text = new StringWriter();
        new MavenXpp3Writer().write(text, model);
        return text.toString();
    }
    private static String descriptor(Path workspace, DistributionSettings settings, boolean crypto) throws Exception {
        String xml = assembly(settings, crypto);
        if (!StudioProjectLayout.common(workspace)) return xml;
        xml = xml.replace("../jar/generated/", "../generated/");
        if (settings.profile().configService()) return xml;
        String module = ApplicationLayout.read(workspace).defaults();
        String file = "<file><source>../" + module + "</source><outputDirectory>config</outputDirectory></file>";
        return xml.contains("</files>") ? xml.replace("</files>", file + "</files>")
                : xml.replace("<dependencySets>", "<files>" + file + "</files>\n  <dependencySets>");
    }

    private static String assembly(DistributionSettings settings, boolean needsCrypto) {
        return settings.profile().shell() ? ShellDistribution.assembly(settings, needsCrypto) : standaloneAssembly();
    }

    private static final String STANDALONE_SCRIPTS = "<includes><include>ikasan.sh</include><include>ikasan.bat</include>"
                + "<include>simple-env.sh</include><include>simple-env.bat</include></includes>";
    private static String standaloneAssembly() {
        return """
                <?xml version="1.0" encoding="UTF-8"?>
                <assembly xmlns="http://maven.apache.org/ASSEMBLY/2.2.0">
                  <id>dist</id>
                  <formats><format>zip</format></formats>
                  <baseDirectory>${project.parent.artifactId}-${project.version}</baseDirectory>
                  <fileSets>
                    <fileSet><directory>../bin</directory><outputDirectory>bin</outputDirectory>%s<fileMode>0755</fileMode></fileSet>
                    <fileSet><directory>../jar/generated/src/main/resources</directory><outputDirectory>config</outputDirectory>
                      <includes><include>application.properties</include><include>logback-spring.xml</include></includes>
                    </fileSet>
                  </fileSets>
                  <dependencySets>
                    <dependencySet><outputDirectory>lib</outputDirectory><useProjectArtifact>false</useProjectArtifact>
                      <scope>runtime</scope><unpack>false</unpack>
                    </dependencySet>
                  </dependencySets>
                </assembly>
                """.formatted(STANDALONE_SCRIPTS);
    }
    private static String launcher() {
        return """
                #!/bin/sh
                # Developer-owned launcher. Runs in the foreground; service managers own process lifecycle.
                set -eu
                APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
                cd "$APP_HOME"
                if [ -f "$APP_HOME/bin/simple-env.sh" ]; then . "$APP_HOME/bin/simple-env.sh"; fi
                JAVA=java
                if [ -n "${JAVA_HOME:-}" ]; then JAVA="$JAVA_HOME/bin/java"; fi
                # JAVA_OPTS intentionally accepts separate JVM arguments; application arguments remain quoted.
                exec "$JAVA" ${JAVA_OPTS:-} -cp "$APP_HOME/config:$APP_HOME/lib/*" org.ikasan.studio.boot.Application "$@"
                """;
    }

    private static String windowsLauncher() {
        return String.join("\r\n",
                "@echo off", "setlocal", "set \"APP_HOME=%~dp0..\"",
                "cd /d \"%APP_HOME%\" || exit /b 1",
                "if exist \"%APP_HOME%\\bin\\simple-env.bat\" call \"%APP_HOME%\\bin\\simple-env.bat\"",
                "set \"JAVA_EXE=java\"",
                "if defined JAVA_HOME set \"JAVA_EXE=%JAVA_HOME%\\bin\\java.exe\"",
                "\"%JAVA_EXE%\" %JAVA_OPTS% -cp \"%APP_HOME%\\config;%APP_HOME%\\lib\\*\" org.ikasan.studio.boot.Application %*",
                "exit /b %ERRORLEVEL%", "");
    }
}
