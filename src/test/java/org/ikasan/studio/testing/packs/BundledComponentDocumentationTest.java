package org.ikasan.studio.testing.packs;

import java.util.Set;
import java.util.stream.Collectors;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class BundledComponentDocumentationTest {
    @ParameterizedTest
    @ValueSource(strings = {"V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1"})
    void packagedGuidesCoverCoreComponentsAndPreserveImportantVersionSpecificGuidance(String pack) throws Exception {
        Set<String> documented = ComponentLibrary.getIkasanComponents(pack).values().stream()
                .filter(component -> component.getDocumentation() != null)
                .map(ComponentMeta::getName).collect(Collectors.toSet());
        assertEquals(33, documented.size());
        assertTrue(documented.contains("Debug Flow Event"));
        for (String name : documented) {
            String markdown = guide(pack, name);
            String displayName = ComponentLibrary.getIkasanComponentByKeyMandatory(pack, name).getDisplayName();
            assertTrue(markdown.startsWith("# " + name + "\n")
                    || markdown.startsWith("# " + displayName + "\n"), name);
            assertTrue(markdown.contains("## Overview"), name);
        }
        assertTrue(guide(pack, "Default List Splitter").contains("| Same list | 3 | CC |"));
        assertTrue(guide(pack, "Generic Consumer").contains("submitNow(String)"));
        assertTrue(guide(pack, "Scheduled Consumer").contains("cronExpression=*/5 * * * * ?"));
        assertTrue(guide(pack, "Flow").contains("allowDbOverwrite defaults to false"));
        assertTrue(guide(pack, "Converter").contains("16 MiB"));
        assertTrue(guide(pack, "Spring JMS Consumer").contains(pack.equals("V3.3.9") ? "javax.jms" : "jakarta.jms"));
        assertEquals(pack.equals("V3.3.9"), guide(pack, "Logging Producer").contains("compiled replacement pattern uninitialised"));
    }

    private static String guide(String pack, String name) throws Exception {
        return ComponentDocumentation.load(pack, ComponentLibrary.getIkasanComponentByKeyMandatory(pack, name)).markdown();
    }
}
