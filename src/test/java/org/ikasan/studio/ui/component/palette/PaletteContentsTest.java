package org.ikasan.studio.ui.component.palette;

import java.util.List;
import java.util.Set;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.ComponentTypeMeta;
import org.ikasan.studio.ui.model.PaletteItem;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaletteContentsTest {
    private final ComponentMeta ftp = component("FTP Consumer", "Consumer", 1, null);
    private final ComponentMeta broker = component("Broker", "Broker", 2, null);
    private final ComponentMeta sharedBroker = component("Shared Add Event Id Broker", "Broker", 2, "Shared");
    private final ComponentMeta sharedFilter = component("Payload Filter", "Filter", 3, "Shared");
    private final List<ComponentMeta> components = List.of(sharedFilter, sharedBroker, ftp, broker);

    @Test void defaultsToCoreAndDiscoversPackDefinedGroups() {
        assertThat(PaletteContents.groups(components)).containsExactly("Core", "Shared");
        assertThat(names(PaletteContents.rows(components, "", "Core", Set.of()))).containsExactly("FTP Consumer", "Broker");
        assertThat(names(PaletteContents.rows(components, "", "Shared", Set.of()))).containsExactly("Shared Add Event Id Broker", "Payload Filter");
        assertThat(names(PaletteContents.rows(components, "", null, Set.of()))).containsExactly("FTP Consumer", "Broker", "Shared Add Event Id Broker", "Payload Filter");
    }

    @Test void matchesCaseInsensitiveWordsAcrossNameCategoryAndGroup() {
        assertThat(names(PaletteContents.rows(components, "  EVENT broker  ", null, Set.of()))).containsExactly("Shared Add Event Id Broker");
        assertThat(names(PaletteContents.rows(components, "shared payload", "Shared", Set.of()))).containsExactly("Payload Filter");
        assertThat(PaletteContents.rows(components, "payload", "Core", Set.of())).isEmpty();
        assertThat(PaletteContents.rows(components, "not found", null, Set.of())).isEmpty();
    }

    @Test void collapsedCategoryKeepsHeaderButNoDraggableComponents() {
        List<PaletteItem> rows = PaletteContents.rows(components, "", null, Set.of("Broker"));
        assertThat(names(rows)).containsExactly("FTP Consumer", "Payload Filter");
        assertThat(rows.stream().filter(PaletteItem::isCategory).filter(PaletteItem::isCollapsed)
                .map(PaletteContentsTest::name)).containsExactly("Broker");
        assertThat(names(PaletteContents.rows(components, "broker", null, Set.of()))).containsExactly("Broker", "Shared Add Event Id Broker");
    }

    private static ComponentMeta component(String name, String type, int order, String group) {
        return ComponentMeta.builder().name(name).paletteGroup(group).componentType(type)
                .componentTypeMeta(ComponentTypeMeta.builder().componentShortType(type).paletteDisplayOrder(order).build()).build();
    }

    private static List<String> names(List<PaletteItem> rows) {
        return rows.stream().filter(item -> !item.isCategory()).map(PaletteContentsTest::name).toList();
    }

    private static String name(PaletteItem item) {
        return item.getIkasanPaletteElementViewHandler().getComponentMeta().getName();
    }
}
