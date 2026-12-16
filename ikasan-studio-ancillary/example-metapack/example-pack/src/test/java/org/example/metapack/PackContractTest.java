package org.example.metapack;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import javax.tools.ToolProvider;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.testkit.MetaPackContract;
import org.ikasan.studio.testkit.MetaPackTestKit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PackContractTest extends MetaPackContract {
    @Override protected String packId() { return "ExampleIkasan4"; }
    @Override protected Module sampleModule() throws Exception {
        Flow flow = Flow.flowBuilder().metapackVersion(packId()).name("Greeting").build();
        FlowElement consumer = element(flow, "Scheduled Consumer", "Every five seconds");
        consumer.setPropertyValue("cronExpression", "0/5 * * * * ?");
        flow.setConsumer(consumer);
        for (String name : List.of("Example Sample Text Converter", "Example Uppercase Converter", "Example Logging Producer")) {
            flow.getFlowRoute().getFlowElements().add(element(flow, name, name));
        }
        return Module.moduleBuilder().version(packId()).name("Example")
            .applicationPackageName("org.example.application").port("8080")
            .h2PortNumber("8092").h2WebPortNumber("8093").flows(List.of(flow)).build();
    }
    private FlowElement element(Flow flow, String type, String name) throws Exception {
        return FlowElementFactory.createFlowElement(packId(), ComponentLibrary.getIkasanComponentByKeyMandatory(packId(), type), flow, flow.getFlowRoute(), name);
    }
    @Test void generatorApiDeclarationCoversTheCopiedBaseline() throws Exception {
        ObjectMapper json = new ObjectMapper();
        JsonNode baseline = json.readTree(Path.of("target/baseline/studio/metapack/V4.1.6/metapack.json").toFile());
        try (InputStream input = getClass().getResourceAsStream("/studio/metapack/ExampleIkasan4/metapack.json")) {
            assertNotNull(input);
            JsonNode example = json.readTree(input);
            int required = baseline.path("generatorApiVersion").asInt(1);
            assertTrue(example.path("generatorApiVersion").asInt(1) >= required,
                "The example copies the baseline's descriptors and templates and must declare at least generator API " + required);
        }
    }
    @Test void offersServicePackagingWithTheRuntimeVersionsFromItsBaseline() throws Exception {
        MetaPackManifest.Distribution distribution = ComponentLibrary.getMetaPackManifest(packId()).deployment();
        JsonNode baseline = new ObjectMapper().readTree(Path.of("target/baseline/studio/metapack/V4.1.6/metapack.json").toFile())
                .path("distribution");
        assertEquals(DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE, distribution.defaultProfile());
        assertEquals(baseline.path("springBootVersion").asText(), distribution.springBootVersion());
        assertEquals(baseline.path("configClientVersion").asText(), distribution.configClientVersion());
    }
    @Test void writesSampleAndChecksCustomComponentRendering() throws Exception {
        Module sample = sampleModule();
        Files.createDirectories(Path.of("target/samples"));
        Files.writeString(Path.of("target/samples/model.json"), ModelTemplate.create(sample));
        String factory = MetaPackTestKit.render(sample).values().stream().filter(text -> text.contains("class ComponentFactory")).findFirst().orElseThrow();
        assertTrue(factory.contains("new org.example.metapack.UppercaseConverter()"));
        assertTrue(factory.contains("new org.example.metapack.LoggingProducer()"));
        Path source = Path.of("target/compiled-sample/org/example/application/ComponentFactoryGreeting.java");
        Files.createDirectories(source.getParent());
        Files.writeString(source, factory);
        ByteArrayOutputStream diagnostics = new ByteArrayOutputStream();
        int result = ToolProvider.getSystemJavaCompiler().run(null, diagnostics, diagnostics,
            "-classpath", System.getProperty("java.class.path"), "-d", "target/compiled-sample", source.toString());
        assertEquals(0, result, diagnostics.toString(StandardCharsets.UTF_8));
    }
}
