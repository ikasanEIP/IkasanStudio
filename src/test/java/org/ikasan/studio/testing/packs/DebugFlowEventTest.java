package org.ikasan.studio.testing.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.generator.DebugFlowEventComponentTemplate;
import org.ikasan.studio.core.generator.FlowTemplate;
import org.ikasan.studio.core.generator.FlowsUserImplementedComponentTemplate;
import org.ikasan.studio.core.generator.GeneratorUtils;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowRoute;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class DebugFlowEventTest {
    @Test
    void debugPayloadKeepsItsHistoricalModelKey() throws Exception {
        for (String pack : List.of("V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1")) {
            ComponentMeta payload = ComponentLibrary.getIkasanComponentByKeyMandatory(pack, "Debug Transition");
            assertEquals("Debug Payload", payload.getDisplayName());
            assertEquals(ComponentMeta.DEBUG_KEY, payload.getAdditionalKey());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1"})
    void eventProbeRendersAsConverterAndPreservesTheUpstreamPayloadContract(String pack) throws Exception {
        Flow flow = TestFixtures.getEventGeneratingConsumerCustomConverterDevNullProducerFlow(pack);
        FlowRoute route = flow.getFlowRoute();
        FlowElement converter = route.getFlowElements().get(0);
        converter.setPropertyValue("userImplementedClassName", "MyConverter");
        ComponentMeta meta = ComponentLibrary.getIkasanComponentByKeyMandatory(pack, "Debug Flow Event");
        FlowElement probe = FlowElement.flowElementBuilder().componentMeta(meta).componentName("InspectEvent").build();
        probe.setContainingFlowRoute(route);
        probe.setPropertyValue("userImplementedClassName", "InspectEvent");
        route.getFlowElements().add(1, probe);
        Module module = TestFixtures.getMyFirstModuleIkasanModule(pack, new ArrayList<>(List.of(flow)));
        assertTrue(meta.isDebug());
        assertNull(probe.getProperty("fromType"));
        assertNull(probe.getProperty("toType"));
        assertEquals("java.lang.Integer", probe.getEffectiveInputTypeDescription());
        assertEquals("java.lang.Integer", probe.getEffectiveOutputTypeDescription());
        Module restored = ComponentIO.validatePersistedModuleJson(ModelTemplate.create(module), "debug probe", false);
        Flow restoredFlow = restored.getFlows().get(0);
        FlowElement restoredProbe = restoredFlow.getFlowRoute().getFlowElements().get(1);
        assertTrue(restoredProbe.getComponentMeta().isFlowEventDebug());
        assertTrue(FlowTemplate.create("example", restored, restoredFlow).contains(".converter(\"InspectEvent\","));
        String java = FlowsUserImplementedComponentTemplate.create(
                GeneratorUtils.getUserImplementedClassesPackageName(restored, restoredFlow), restored, restoredFlow, restoredProbe);
        assertTrue(java.contains("extends DebugFlowEventComponent"));
        assertTrue(java.contains("debug(EventSnapshot snapshot)"));
        assertFalse(java.contains("convert("));
        assertFalse(java.contains("snapshotValue("));
        assertTrue(DebugFlowEventComponentTemplate.isRequired(restored));
        String base = DebugFlowEventComponentTemplate.create(restored);
        assertTrue(base.contains("final FlowEvent<?, ?> convert(FlowEvent<?, ?> event)"));
        assertTrue(base.contains("return event;"));
        String smokeDirectory = System.getenv("STUDIO_DEBUG_EVENT_SMOKE_DIR");
        if (smokeDirectory != null && "V5.1.0".equals(pack)) {
            Files.writeString(Path.of(smokeDirectory).resolve("InspectEvent.java"), java);
            Files.writeString(Path.of(smokeDirectory).resolve("DebugFlowEventComponent.java"), base);
        }
    }
}
