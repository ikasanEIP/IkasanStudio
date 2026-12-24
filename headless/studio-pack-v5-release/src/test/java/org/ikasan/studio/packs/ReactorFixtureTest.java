package org.ikasan.studio.packs;

import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generator.FlowTestScaffold;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.StringReader;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Map.Entry;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.ikasan.studio.core.generator.FlowTestScaffold.Scaffold;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.DistributionScaffolding.FileChange;
import org.ikasan.studio.core.project.DistributionScaffolding;

/** Verifies real archetype module boundaries rather than a consolidated compilation POM. */
class ReactorFixtureTest {
    @TempDir Path temporary;
    private static final Path ARCHETYPE = Path.of("ikasan-studio-ancillary/ikasan-studio-project-archetype/src/main/resources/archetype-resources");

    @Test void exportsArchetypeReactorWithGeneratedFlowTests() throws Exception {
        render(Path.of(System.getProperty("studio.v5.reactor", temporary.toString())));
    }

    static void render(Path destination) throws Exception {
        Map<String,String> source = RuntimeTransportFixtureTest.render("smtp-generated");
        Module module = ComponentIO.deserializeModuleInstanceString(source.get("generated/src/main/model/model.json"), "V5 reactor fixture");
        Model rootModel = new MavenXpp3Reader().read(new StringReader(archetype("pom.xml")));
        IkasanPomModel jar = new IkasanPomModel(new MavenXpp3Reader().read(new StringReader(archetype("jar/pom.xml"))));
        jar.applyBuildContract(ComponentLibrary.getMetaPackManifest(DevelopmentFixtureTest.PACK));
        IkasanPomModel rootPom = new IkasanPomModel(rootModel);
        rootPom.applyBuildContract(ComponentLibrary.getMetaPackManifest(DevelopmentFixtureTest.PACK));
        for (Dependency dependency : module.getAllUniqueSortedJarDependencies()) {
            Dependency managed = dependency.clone();
            if ("org.ikasan".equals(managed.getGroupId())) managed.setVersion(null);
            jar.checkIfDependancyAlreadyExists(managed);
        }
        rootModel.addModule("user-flow-tests");
        String parent = rootPom.getModelAsString();
        String application = jar.getModelAsString();
        Scaffold scaffold = FlowTestScaffold.render(module, module.getFlows().get(0), parent, application);
        LinkedHashMap<String,String> files = new LinkedHashMap<>();
        files.put("pom.xml", parent);
        files.put("jar/pom.xml", application);
        ApplicationLayout layout = new ApplicationLayout("v5-reactor");
        files.put(StudioProjectLayout.COMMON, layout.marker());
        files.put(layout.defaults(), "# Shared settings\n");
        files.put("user-flow-tests/pom.xml", scaffold.files().get("user-flow-tests/pom.xml"));
        for (Entry<String,String> file : source.entrySet()) {
            String path = file.getKey();
            if (path.startsWith("src/main/java/org/example/")) files.put("jar/" + path, file.getValue());
            else if (path.startsWith("src/main/")) files.put("generated/" + path, file.getValue());
            else if (path.startsWith("src/test/")) files.put("user-flow-tests/" + path, file.getValue());
            else if (path.startsWith("generated/")) files.put(path, file.getValue());
        }
        files.computeIfPresent(EnvironmentProperties.APPLICATION_CONFIGURATION, (path, text) -> layout.properties(text));
        assertTrue(files.get("user-flow-tests/pom.xml").contains("<include>studio-flow-test-wiring.json</include>"));
        assertEquals("25", rootPom.getProperty("maven.compiler.source"));
        assertTrue(files.get("user-flow-tests/pom.xml").contains("<artifactId>v5-reactor-jar</artifactId>"));
        assertTrue(files.containsKey("jar/src/main/java/org/example/transport/transport/TransportConverter.java"));
        assertFalse(files.containsKey("generated/src/main/java/org/example/transport/transport/TransportConverter.java"));
        Files.createDirectories(destination.resolve("jar"));
        Files.createDirectories(destination.resolve("distribution"));
        Files.writeString(destination.resolve("distribution/pom.xml"), archetype("distribution/pom.xml"));
        for (Entry<String,String> file : files.entrySet()) {
            Path target = destination.resolve(file.getKey());
            Files.createDirectories(target.getParent()); Files.writeString(target, file.getValue());
        }
        for (FileChange file :
                DistributionScaffolding.prepare(destination,
                        ComponentLibrary.getMetaPackManifest(DevelopmentFixtureTest.PACK))) {
            Path target = destination.resolve(file.path());
            Files.createDirectories(target.getParent());
            Files.writeString(target, file.content());
        }
    }

    private static String archetype(String path) throws Exception {
        return Files.readString(ARCHETYPE.resolve(path)).replace("${groupId}", "org.example.v5review")
                .replace("${rootArtifactId}", "v5-reactor").replace("${artifactId}", "v5-reactor")
                .replace("${version}", "1.0-SNAPSHOT");
    }
}
