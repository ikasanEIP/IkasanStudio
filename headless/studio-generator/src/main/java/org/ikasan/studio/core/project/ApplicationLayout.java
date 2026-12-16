package org.ikasan.studio.core.project;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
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
public record ApplicationLayout(String name, boolean adopted) {
    public ApplicationLayout(String name) { this(name, false); }

    public ApplicationLayout {
        if (!DistributionSettings.validName(name)) throw new IllegalArgumentException("Invalid module file name");
    }

    public static ApplicationLayout read(Path root) throws IOException {
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(EnvironmentProperties.safePath(root, StudioProjectLayout.COMMON))) {
            properties.load(reader);
        }
        String mode = properties.getProperty("ownership", "studio");
        if (!List.of("studio", "adopted").contains(mode)) throw new IOException("Unknown Studio ownership mode");
        return new ApplicationLayout(properties.getProperty("module"), mode.equals("adopted"));
    }

    public String marker() { return "module=" + name + "\nownership=" + (adopted ? "adopted" : "studio") + "\n"; }
    public String defaults() {
        // Both names are reserved by Spring Boot or the Shell distribution.
        String file = name.equalsIgnoreCase("application") || name.equalsIgnoreCase("module") ? name + "-defaults" : name;
        return "config/" + file + ".properties";
    }
    public String testOverrides() { return "jar/src/test/resources/" + name + "-override.properties"; }

    /** Studio starts local Run and Debug from the workspace root. Keep runtime data out of deployment settings. */
    public static final String INITIAL_TEST_OVERRIDES = """
            # Local test defaults. Keep private settings in config/local/.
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
