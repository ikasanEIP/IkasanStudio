package org.ikasan.studio.core.project;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import org.apache.maven.model.Build;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.model.Resource;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generator.ModuleTestWiring;

/** One Maven application compiles Studio sources alongside the existing developer tree. */
public record ApplicationLayout(String name, boolean adopted, boolean preservePom) {
    public ApplicationLayout(String name) { this(name, false); }
    public ApplicationLayout(String name, boolean adopted) { this(name, adopted, false); }

    public ApplicationLayout {
        if (!DistributionSettings.validName(name)) throw new IllegalArgumentException("Invalid module file name");
        if (preservePom && !adopted) throw new IllegalArgumentException("Only an adopted application can preserve its POM.");
    }

    /** Only the original split reactors can be used without a layout file. */
    public static ApplicationLayout readIfPresent(Path root) throws IOException {
        if (StudioProjectLayout.common(root)) return read(root);
        if (StudioProjectLayout.missingConfiguration(root))
            throw new IOException("Missing " + StudioProjectLayout.COMMON
                    + ". Restore the project configuration from version control or reopen the project to review recovery.");
        return null;
    }

    public static ApplicationLayout read(Path root) throws IOException {
        boolean legacy = Files.exists(root.resolve(StudioProjectLayout.LEGACY_COMMON), LinkOption.NOFOLLOW_LINKS);
        if (legacy && Files.exists(root.resolve(StudioProjectLayout.COMMON), LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Found both " + StudioProjectLayout.COMMON + " and " + StudioProjectLayout.LEGACY_COMMON
                    + ". Review the two files and keep one project configuration.");
        String path = legacy ? StudioProjectLayout.LEGACY_COMMON : StudioProjectLayout.COMMON;
        Path file = EnvironmentProperties.safePath(root, path);
        if (!Files.isRegularFile(file) || Files.size(file) > 64 * 1024)
            throw new IOException("Expected a project configuration file up to 64 KiB at " + path);
        Properties properties;
        try {
            properties = EnvironmentProperties.parse(Files.readString(file));
        } catch (IOException invalid) {
            throw new IOException("Check " + path + ". " + invalid.getMessage(), invalid);
        }
        if (!legacy && !"2".equals(properties.getProperty("formatVersion")))
            throw new IOException("Unsupported or missing formatVersion in " + path + ". This Studio version reads format 2.");
        if (!legacy && !".".equals(properties.getProperty("applicationRoot")))
            throw new IOException("Expected applicationRoot=. in " + path);
        String mode = properties.getProperty("ownership", legacy ? "studio" : "");
        if (!List.of("studio", "adopted").contains(mode))
            throw new IOException("Expected ownership=studio or ownership=adopted in " + path);
        String name = properties.getProperty("module");
        if (!DistributionSettings.validName(name)) throw new IOException("Invalid or missing module name in " + path);
        // Projects adopted before this option existed already use the meta-pack's Maven contract.
        String preserve = properties.getProperty("preservePom", "false");
        if (!List.of("true", "false").contains(preserve) || ("true".equals(preserve) && !"adopted".equals(mode)))
            throw new IOException("Expected preservePom=true or false in " + path + ". Only adopted projects can use true.");
        return new ApplicationLayout(name, mode.equals("adopted"), Boolean.parseBoolean(preserve));
    }

    public String marker() {
        return """
                # Ikasan Studio project configuration. Commit this file with the model and source code.

                # Studio uses this format version to read the project settings. Keep it at 2.
                formatVersion=2

                # Base name for the shared properties in config/ and the test overrides in jar/src/test/resources/.
                # Renaming the module on the canvas leaves these filenames unchanged.
                module=%s

                # With 'studio', Studio manages the distribution. With 'adopted', the original build
                # controls packaging and ikasan-studio-flow-owners.json records who builds each flow.
                ownership=%s

                # Maven workspace relative to this file. Keep the dot because generated/ and jar/ are here.
                applicationRoot=.
                """.formatted(name, adopted ? "adopted" : "studio") + (adopted ? """

                # With true, the team maintains jar/pom.xml after the initial source and launcher setup.
                # Review dependencies for new components. With false, generation applies the pack's Maven settings.
                preservePom=%s
                """.formatted(preservePom) : "");
    }
    public String defaults() {
        // Both names are reserved by Spring Boot or the Shell distribution.
        String file = name.equalsIgnoreCase("application") || name.equalsIgnoreCase("module") ? name + "-defaults" : name;
        return "config/" + file + ".properties";
    }
    public String testOverrides() { return "jar/src/test/resources/" + name + "-override.properties"; }

    /** Studio starts local Run and Debug from the workspace root. Keep runtime data out of deployment settings. */
    public static final String INITIAL_TEST_OVERRIDES = """
            # Local test defaults. Keep private settings in config/local/.
            # Store Ikasan backup data and manifests under jar/ when running from the workspace root.
            persistence.dir=./jar/persistence
            """;

    public String properties(String text) {
        return text.replace(EnvironmentProperties.USER_IMPORT, "optional:file:./" + defaults());
    }

    public void configure(Model application) {
        if (!"jar".equals(application.getPackaging())) throw new IllegalArgumentException("Expected a Maven JAR in jar/pom.xml");
        if (application.getBuild() == null) application.setBuild(new Build());
        Build build = application.getBuild();
        if (build.getResources().isEmpty()) build.addResource(resource("src/main/resources"));
        build.addResource(resource("${project.basedir}/../generated/src/main/resources"));
        if (build.getTestResources().isEmpty()) build.addTestResource(resource("src/test/resources"));
        build.addTestResource(resource("${project.basedir}/../generated/src/test/resources"));
        Plugin plugin = build.getPlugins().stream().filter(p -> "build-helper-maven-plugin".equals(p.getArtifactId())
                && "org.codehaus.mojo".equals(p.getGroupId())).findFirst().orElse(null);
        if (plugin == null) {
            plugin = new Plugin();
            plugin.setGroupId("org.codehaus.mojo");
            plugin.setArtifactId("build-helper-maven-plugin");
            plugin.setVersion("1.6");
            build.addPlugin(plugin);
        }
        addSource(plugin, "studio-generated", "generate-sources", "add-source", "main");
        addSource(plugin, "studio-verification", "generate-test-sources", "add-test-source", "test");
    }

    private static void addSource(Plugin plugin, String id, String phase, String goal, String tree) {
        if (plugin.getExecutions().stream().anyMatch(e -> id.equals(e.getId())))
            throw new IllegalArgumentException("Existing " + id + " execution requires review in jar/pom.xml");
        PluginExecution execution = new PluginExecution();
        execution.setId(id);
        execution.setPhase(phase);
        execution.addGoal(goal);
        Xpp3Dom config = new Xpp3Dom("configuration");
        Xpp3Dom sources = new Xpp3Dom("sources");
        Xpp3Dom source = new Xpp3Dom("source");
        source.setValue("${project.basedir}/../generated/src/" + tree + "/java");
        sources.addChild(source);
        config.addChild(sources);
        execution.setConfiguration(config);
        plugin.addExecution(execution);
    }

    /** Production JARs exclude Studio's wiring metadata. Give just this resource to the test reactor. */
    public static void configureFlowTests(Model tests) {
        if (tests.getBuild() == null) tests.setBuild(new Build());
        Build build = tests.getBuild();
        if (build.getTestResources().isEmpty()) build.addTestResource(resource("src/test/resources"));
        String wiring = ModuleTestWiring.PATH;
        int separator = wiring.lastIndexOf('/');
        Resource mapping = resource("${project.basedir}/../" + wiring.substring(0, separator));
        mapping.addInclude(wiring.substring(separator + 1));
        build.addTestResource(mapping);
    }

    private static Resource resource(String path) {
        Resource resource = new Resource();
        resource.setDirectory(path);
        return resource;
    }

    public List<String> localOverrides() {
        return List.of(testOverrides(), EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES);
    }
}
