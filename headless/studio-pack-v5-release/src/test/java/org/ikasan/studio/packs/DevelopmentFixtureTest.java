package org.ikasan.studio.packs;

import java.io.InputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.Map.Entry;
import java.util.Map;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.ikasan.studio.core.generator.*;
import org.ikasan.studio.core.generator.FlowTestScaffold.Scaffold;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.BomImport;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_POSITION;
import org.ikasan.studio.core.model.ikasan.instance.decorator.Decorator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/** Rendering is portable; Maven compilation is a separate, explicit Java 25 development gate. */
class DevelopmentFixtureTest {
    static final String PACK = System.getProperty("studio.v5.pack", "V5.1.0");
    @TempDir Path temporary;

    @Test void rendersApplicationAgainstReleaseBom() throws Exception {
        FlowElement consumer = element("Event Generating Consumer", "Input");
        FlowElement producer = element("Dev Null Producer", "Output");
        Flow flow = Flow.flowBuilder().metapackVersion(PACK).name("Example Flow").consumer(consumer).build();
        flow.setFlowRoute(FlowRoute.flowRouteBuilder().flow(flow).flowElements(new ArrayList<>(List.of(producer))).build());
        Module module = Module.moduleBuilder().version(PACK).name("Ikasan5Review")
                .applicationPackageName("org.example").port("8080").h2PortNumber("8092")
                .h2WebPortNumber("8093").flows(new ArrayList<>(List.of(flow))).build();
        boolean testRecovery = ComponentLibrary.getExceptionResolverMetaMandatory(PACK).isSupportsExceptionCauses();
        if (testRecovery) {
            // Keep the delivery test independent. A flow with a resolver requires a bespoke test path.
            Flow recovery = Flow.flowBuilder().metapackVersion(PACK).name("Recovery Check")
                    .consumer(element("Event Generating Consumer", "Source")).build();
            recovery.setFlowRoute(FlowRoute.flowRouteBuilder().flow(recovery)
                    .flowElements(new ArrayList<>(List.of(element("Dev Null Producer", "Sink")))).build());
            ExceptionResolver resolver = new ExceptionResolver(PACK, recovery);
            for (String action : List.of("stop", "ignoreException", "excludeEvent")) {
                resolver.addExceptionResolution(ExceptionResolution.exceptionResolutionBuilder().metapackVersion(PACK)
                        .exceptionsCaught("java.lang.IllegalStateException.class").theAction(action)
                        .causeClass(action.equals("stop") ? null : "java.io.IOException.class")
                        .directCauseOnly(action.equals("ignoreException")).build());
            }
            recovery.setExceptionResolver(resolver);
            module.getFlows().add(recovery);
        }
        if (module.getComponentMeta().isNativeLogTriggers()) {
            module.getRemovedLogTriggers().add(new Module.LogTrigger(flow.getIdentity(), DECORATOR_POSITION.AFTER, "Output"));
            producer.addDecorator(Decorator.decoratorBuilder().type("LogWiretap").name("BEFORE Output")
                    .configurationId("0").build());
        }
        Map<String,String> files = render(module);
        // The console fixture supplies the recovery assertions in place of the generated TODO scenario.
        if (testRecovery) files.remove("src/test/java/org/ikasan/studio/flowtests/RecoveryCheckFlowTest.java");
        try (InputStream input = Objects.requireNonNull(getClass().getResourceAsStream("/application/console.java.txt"))) {
            files.put("src/test/java/org/ikasan/studio/flowtests/BlueConsoleTest.java",
                    new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        Path destination = Path.of(System.getProperty("studio.v5.fixture", temporary.toString()));
        for (Entry<String,String> file : files.entrySet()) {
            Path target = destination.resolve(file.getKey()); Files.createDirectories(target.getParent());
            Files.writeString(target, file.getValue());
        }
    }

    static Map<String, String> render(Module module) throws Exception {
        MetaPackManifest manifest = ComponentLibrary.getMetaPackManifest(PACK);
        assertEquals("25", manifest.javaVersion());
        assertEquals(2, manifest.compatibilityOverrides().size());
        assertTrue(manifest.compatibilityOverrides().stream().allMatch(override ->
                "org.apache.activemq".equals(override.groupId()) && "6.3.3".equals(override.version())),
                "V5 keeps its runtime BOM and adds only the verified ActiveMQ security upgrade");
        Model model = new Model();
        model.setModelVersion("4.0.0"); model.setGroupId("org.ikasan.studio.probe");
        model.setArtifactId("ikasan5-review"); model.setVersion("1.0-SNAPSHOT");
        IkasanPomModel pom = new IkasanPomModel(model);
        pom.addProperty("version.ikasan", manifest.ikasanVersion());
        pom.addProperty("maven.compiler.release", manifest.javaVersion());
        pom.addProperty("project.build.sourceEncoding", "UTF-8");
        for (BomImport bom : manifest.dependencyManagement()) pom.addOrUpdateBomImport(bom.groupId(), bom.artifactId(), bom.version());
        for (Dependency dependency : module.getAllUniqueSortedJarDependencies()) pom.checkIfDependancyAlreadyExists(dependency.clone());
        Build build = new Build();
        Plugin compiler = new Plugin();
        compiler.setArtifactId("maven-compiler-plugin"); compiler.setVersion("3.15.0"); build.addPlugin(compiler);
        model.setBuild(build);
        Map<String, String> files = new LinkedHashMap<>();
        // IkasanPomModel updates its supplied Model; use its serializer to preserve all changes.
        files.put("pom.xml", pom.getModelAsString());
        putJava(files, Generator.STUDIO_BOOT_PACKAGE, "Application", ApplicationTemplate.create(module));
        putJava(files, Generator.STUDIO_BOOT_PACKAGE, "ModuleConfig", ModuleConfigTemplate.create(module));
        putJava(files, Generator.STUDIO_BOOT_PACKAGE, "StudioInjectController", StudioInjectControllerTemplate.create(module));
        putJava(files, Generator.STUDIO_BOOT_PACKAGE, "StudioHarnessOverrides", HarnessOverridesTemplate.javaSource());
        for (Flow flow : module.getFlows()) {
            String pkg = Generator.STUDIO_FLOW_PACKAGE + "." + flow.getJavaPackageName();
            putJava(files, pkg, flow.getJavaClassName(), FlowTemplate.create(pkg, module, flow));
            putJava(files, pkg, FlowsComponentFactoryTemplate.COMPONENT_FACTORY_CLASS_NAME + flow.getJavaClassName(),
                    FlowsComponentFactoryTemplate.create(pkg, module, flow));
        }
        files.put("src/main/resources/application.properties", PropertiesTemplate.create(module));
        files.put("generated/src/main/model/model.json", ModelTemplate.create(module));
        files.put("src/main/resources/studio-flow-test-wiring.json", ModuleTestWiring.create(module));
        String parent = "<project><modelVersion>4.0.0</modelVersion><groupId>org.ikasan.studio.probe</groupId>"
                + "<artifactId>parent</artifactId><version>1.0-SNAPSHOT</version><packaging>pom</packaging>"
                + "<properties><version.ikasan>" + manifest.ikasanVersion() + "</version.ikasan></properties></project>";
        String application = "<project><modelVersion>4.0.0</modelVersion><groupId>org.ikasan.studio.probe</groupId>"
                + "<artifactId>probe-application</artifactId><version>1.0-SNAPSHOT</version></project>";
        for (Flow flow : module.getFlows()) {
            Scaffold scaffold = FlowTestScaffold.render(module, flow, parent, application);
            Model tests = new MavenXpp3Reader().read(new StringReader(scaffold.files().get("user-flow-tests/pom.xml")));
            if (build.getPlugins().size() == 1)
                for (Plugin plugin : tests.getBuild().getPlugins()) build.addPlugin(plugin.clone());
            for (Dependency dependency : tests.getDependencies()) {
                if (!"probe-application".equals(dependency.getArtifactId())) pom.checkIfDependancyAlreadyExists(dependency.clone());
            }
            for (Entry<String,String> file : scaffold.files().entrySet()) {
                if (file.getKey().startsWith("user-flow-tests/src/"))
                    files.put(file.getKey().substring("user-flow-tests/".length()), file.getValue());
            }
        }
        files.computeIfPresent("src/test/resources/module-test.properties", (path, text) -> text + "\nserver.address=127.0.0.1\n");
        files.put("pom.xml", pom.getModelAsString());
        assertTrue(files.values().stream().noneMatch(code -> code.contains("javax.annotation.Resource")),
                "Spring 7 injection must use Jakarta annotations");
        assertTrue(files.get("src/main/java/org/ikasan/studio/boot/ModuleConfig.java").contains("jakarta.annotation.Resource"));
        assertTrue(files.get("pom.xml").contains("<version.ikasan>" + manifest.ikasanVersion() + "</version.ikasan>"));
        assertFalse(files.get("pom.xml").contains("6.2.4"));
        return files;
    }

    static FlowElement element(String key, String name) throws Exception {
        FlowElement result = FlowElement.flowElementBuilder().componentMeta(ComponentLibrary.getIkasanComponentByKeyMandatory(PACK, key))
                .componentName(name).build();
        result.defaultUnsetMandatoryProperties();
        return result;
    }
    static void putJava(Map<String, String> files, String pkg, String name, String code) {
        files.put("src/main/java/" + pkg.replace('.', '/') + "/" + name + ".java", code);
    }
}
