package org.ikasan.metapack;

import java.nio.file.Path;
import java.util.List;
import javax.xml.parsers.DocumentBuilderFactory;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElementFactory;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.testkit.MetaPackContract;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

import static org.junit.jupiter.api.Assertions.*;

class PackContractTest extends MetaPackContract {
    @Override protected String packId() { return "VdiExampleIkasan5"; }

    @Override protected Module sampleModule() throws Exception {
        String id = packId();
        Flow flow = Flow.flowBuilder().metapackVersion(id).name("Example Flow").build();
        flow.setConsumer(FlowElementFactory.createFlowElement(id,
                ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Event Generating Consumer"),
                flow, flow.getFlowRoute(), "Input"));
        flow.getFlowRoute().getFlowElements().add(FlowElementFactory.createFlowElement(id,
                ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Dev Null Producer"),
                flow, flow.getFlowRoute(), "Output"));
        return Module.moduleBuilder().version(id).name("Example").applicationPackageName("org.example.demo")
                .port("8080").h2PortNumber("8092").h2WebPortNumber("8093").flows(List.of(flow)).build();
    }

    @Test void pomRevisionMatchesManifest() throws Exception {
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(Path.of("pom.xml").toFile());
        assertEquals(ComponentLibrary.getMetaPackManifest(packId()).packVersion(),
                document.getElementsByTagName("version").item(0).getTextContent());
    }

    @Test void loadsIndependentlyWithApiEightAndReleasedRuntime() throws Exception {
        assertEquals(List.of(packId()), ComponentLibrary.getMetapackList(false));
        MetaPackManifest manifest = ComponentLibrary.getMetaPackManifest(packId());
        assertEquals(2, manifest.schemaVersion());
        assertEquals(8, manifest.generatorApiVersion());
        assertTrue(manifest.deployment().supportedProfiles().contains(manifest.deployment().defaultProfile()));
        assertEquals("5.1.0", manifest.ikasanVersion());
        assertEquals("25", manifest.javaVersion());
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("com.intellij.openapi.application.ApplicationManager"));
    }

    @Test void copiedComponentDocumentationIsAvailable() throws Exception {
        assertTrue(ComponentDocumentation.load(packId(), ComponentLibrary.getIkasanComponentByKeyMandatory(
                packId(), "Default List Splitter")).markdown().contains("| Same list | 3 | CC |"));
    }

    @Test void paletteGroupIsReadWithoutChangingCoreComponents() throws Exception {
        assertEquals("Example", ComponentLibrary.getIkasanComponentByKeyMandatory(packId(), "Dev Null Producer").getPaletteGroup());
        assertNull(ComponentLibrary.getIkasanComponentByKeyMandatory(packId(), "Event Generating Consumer").getPaletteGroup());
    }
}
