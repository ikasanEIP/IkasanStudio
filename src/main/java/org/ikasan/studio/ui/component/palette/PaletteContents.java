package org.ikasan.studio.ui.component.palette;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.ui.model.PaletteItem;

/** Derives visible rows from a pack without changing its component metadata. */
final class PaletteContents {
    static final String CORE = "Core";

    private PaletteContents() { }

    static String group(ComponentMeta meta) {
        return meta.getPaletteGroup() == null ? CORE : meta.getPaletteGroup();
    }

    static String category(ComponentMeta meta) {
        return meta.getComponentTypeMeta().getComponentShortType();
    }

    static List<String> groups(List<ComponentMeta> components) {
        return components.stream().map(PaletteContents::group).distinct()
                .sorted(Comparator.comparing((String name) -> !CORE.equals(name)).thenComparing(Comparator.naturalOrder())).toList();
    }

    static List<PaletteItem> rows(List<ComponentMeta> components, String search, String group, Set<String> collapsed) {
        String[] terms = search.strip().toLowerCase(Locale.ROOT).split("\\s+");
        Map<String, List<ComponentMeta>> categories = new LinkedHashMap<>();
        components.stream().filter(meta -> group == null || group.equals(group(meta)))
                .filter(meta -> matches(meta, terms))
                .sorted(Comparator.comparing(ComponentMeta::getPaletteDisplayOrder).thenComparing(ComponentMeta::getName))
                .forEach(meta -> categories.computeIfAbsent(category(meta), key -> new ArrayList<>()).add(meta));
        List<PaletteItem> rows = new ArrayList<>();
        categories.forEach((category, members) -> {
            PaletteItem header = new PaletteItem(category, members.get(0));
            header.setCollapsed(collapsed.contains(category));
            rows.add(header);
            if (!header.isCollapsed()) members.forEach(meta -> rows.add(new PaletteItem(meta)));
        });
        return rows;
    }

    private static boolean matches(ComponentMeta meta, String[] terms) {
        String text = (meta.getDisplayName() + " " + meta.getName() + " " + category(meta) + " " + group(meta)).toLowerCase(Locale.ROOT);
        for (String term : terms) if (!text.contains(term)) return false;
        return true;
    }
}
