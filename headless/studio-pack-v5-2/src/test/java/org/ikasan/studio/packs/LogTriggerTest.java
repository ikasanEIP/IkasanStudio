package org.ikasan.studio.packs;

import java.util.ArrayList;
import java.util.List;
import org.ikasan.studio.core.generator.PropertiesTemplate;
import org.ikasan.studio.core.generator.StudioGeneratorException;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowRoute;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_POSITION;
import org.ikasan.studio.core.model.ikasan.instance.decorator.Decorator;
import org.junit.jupiter.api.Test;

import static org.ikasan.studio.packs.DevelopmentFixtureTest.element;
import static org.junit.jupiter.api.Assertions.*;

class LogTriggerTest {
    @Test void debugUpdatesOnlySelectedTriggersAndSurvivesReload() throws Exception {
        String pack = "V5.2.1";
        FlowElement output = element("Dev Null Producer", "Output");
        Flow flow = Flow.flowBuilder().metapackVersion(pack).name("Example Flow")
                .consumer(element("Event Generating Consumer", "Input")).build();
        flow.setFlowRoute(FlowRoute.flowRouteBuilder().flow(flow).flowElements(new ArrayList<>(List.of(output))).build());
        Module module = Module.moduleBuilder().version(pack).name("Orders").applicationPackageName("org.example")
                .port("8080").h2PortNumber("8092").h2WebPortNumber("8093").flows(List.of(flow)).build();
        assertFalse(PropertiesTemplate.create(module).contains("logTriggers["));
        module.getRemovedLogTriggers().add(new Module.LogTrigger("Example Flow", DECORATOR_POSITION.BEFORE, "Output"));
        output.addDecorator(Decorator.decoratorBuilder().type("LogWiretap").name("AFTER Output").configurationId("0").build());
        String properties = PropertiesTemplate.create(module);
        assertTrue(properties.contains("studio-local.properties\n#---\nspring.config.activate.on-profile=studio-debug | debug"));
        assertTrue(properties.contains("logTriggers[0]=Example Flow,before,Output,DELETE"));
        assertTrue(properties.contains("logTriggers[1]=Example Flow,after,Output,INSERT"));
        assertFalse(properties.contains("deleteAllLogTriggers"));
        Module loaded = ComponentIO.validatePersistedModuleJson(ComponentIO.toValidatedModuleJson(module), "triggers", false);
        assertEquals(properties, PropertiesTemplate.create(loaded));
        loaded.getRemovedLogTriggers().add(new Module.LogTrigger("Example Flow", DECORATOR_POSITION.AFTER, "Output"));
        assertEquals(properties, PropertiesTemplate.create(loaded), "Adding a trigger back cancels its deletion");
        loaded.getRemovedLogTriggers().add(new Module.LogTrigger("Other, Flow", DECORATOR_POSITION.AFTER, "Output"));
        assertThrows(StudioGeneratorException.class, () -> PropertiesTemplate.create(loaded));
    }
}
