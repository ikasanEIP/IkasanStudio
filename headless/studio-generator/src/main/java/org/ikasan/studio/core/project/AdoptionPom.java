package org.ikasan.studio.core.project;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.codehaus.plexus.util.xml.pull.MXParser;
import org.codehaus.plexus.util.xml.pull.XmlPullParser;

/** Insert only new build elements. Maven's model writer would discard comments throughout the POM. */
final class AdoptionPom {
    private AdoptionPom() { }

    private record Edit(int start, int end, String replacement) { }

    static String integrate(String original, String configured) throws Exception {
        Element before = buildTree(original);
        Element after = buildTree(configured);
        List<Edit> edits = new ArrayList<>();
        additions(before, after, original, configured, original.contains("\r\n") ? "\r\n" : "\n", edits);
        StringBuilder result = new StringBuilder(original);
        // Children are visited before their parent. Apply from the end to keep original offsets valid.
        edits.sort((a, b) -> Integer.compare(b.start(), a.start()));
        for (Edit edit : edits) result.replace(edit.start(), edit.end(), edit.replacement());
        String updated = result.toString();
        if (!MavenProjectBootstrap.xml(MavenProjectBootstrap.parse(updated)).equals(configured))
            throw new IOException("Could not safely add the generated roots and launcher to jar/pom.xml. Review its build configuration.");
        return updated;
    }

    private static void additions(Element before, Element after, String original, String configured, String newline,
                                  List<Edit> edits) {
        if (after.children.isEmpty()) return;
        StringBuilder extra = new StringBuilder();
        Map<String, Integer> counts = new HashMap<>();
        for (Element child : after.children) {
            int index = counts.merge(child.name, 1, Integer::sum) - 1;
            List<Element> siblings = before.byName.getOrDefault(child.name, List.of());
            if (index < siblings.size()) {
                additions(siblings.get(index), child, original, configured, newline, edits);
            } else {
                int start = configured.lastIndexOf('\n', child.start) + 1;
                extra.append(newline).append(configured.substring(start, child.end)
                        .replace("\r\n", "\n").replace("\n", newline));
            }
        }
        if (extra.isEmpty()) return;
        int start = before.close;
        String prefix = original.substring(original.lastIndexOf('\n', start) + 1, start);
        if (before.empty) {
            String indent = original.substring(original.lastIndexOf('\n', before.start) + 1, before.start);
            edits.add(new Edit(start, before.end, ">" + extra + newline + (indent.isBlank() ? indent : "")
                    + "</" + before.name + ">"));
        } else {
            if (prefix.isBlank()) start -= prefix.length();
            if (start > 0 && original.charAt(start - 1) == '\n')
                extra.delete(0, newline.length());
            edits.add(new Edit(start, start, extra + newline));
        }
    }

    // Only these containers receive additions. Ignore profiles, plugin management and arbitrary XML in plugins.
    private static boolean relevant(String parent, String name) {
        return switch (parent) {
            case "project" -> name.equals("build");
            case "build" -> name.equals("resources") || name.equals("testResources") || name.equals("plugins");
            case "plugins" -> name.equals("plugin");
            case "plugin" -> name.equals("executions") || name.equals("configuration");
            case "executions" -> name.equals("execution");
            case "configuration" -> name.equals("mainClass");
            case "resources" -> name.equals("resource");
            case "testResources" -> name.equals("testResource");
            default -> false;
        };
    }

    private static final class Element {
        final String name;
        final int start;
        final boolean empty;
        final List<Element> children = new ArrayList<>();
        final Map<String, List<Element>> byName = new HashMap<>();
        int close;
        int end;

        Element(String name, int start, boolean empty) {
            this.name = name;
            this.start = start;
            this.empty = empty;
        }
    }

    private static Element buildTree(String xml) throws Exception {
        MXParser parser = new MXParser();
        parser.setInput(new StringReader(xml));
        Deque<Element> stack = new ArrayDeque<>();
        int line = 1;
        int offset = 0;
        for (int event = parser.nextToken(); event != XmlPullParser.END_DOCUMENT; event = parser.nextToken()) {
            if (event == XmlPullParser.DOCDECL) throw new IOException("Unsupported DTD in jar/pom.xml");
            boolean open = event == XmlPullParser.START_TAG;
            if (!open && event != XmlPullParser.END_TAG) continue;
            if (parser.getDepth() != stack.size() + (open ? 1 : 0)) continue;
            if (open && !stack.isEmpty() && !relevant(stack.peek().name, parser.getName())) continue;
            while (line < parser.getLineNumber()) {
                offset = xml.indexOf('\n', offset) + 1;
                if (offset == 0) throw new IOException("Cannot locate Maven XML line in jar/pom.xml");
                line++;
            }
            int end = offset + parser.getColumnNumber() - 1;
            int start = end - parser.getText().length();
            if (!xml.startsWith(parser.getText(), start))
                throw new IOException("Cannot locate the Maven XML element in jar/pom.xml. Check its encoding and line endings.");
            if (open) {
                Element child = new Element(parser.getName(), start, parser.isEmptyElementTag());
                if (!stack.isEmpty()) {
                    stack.peek().children.add(child);
                    stack.peek().byName.computeIfAbsent(child.name, key -> new ArrayList<>()).add(child);
                }
                stack.push(child);
            } else {
                Element element = stack.pop();
                element.end = end;
                element.close = element.empty ? end - 2 : start;
                if (stack.isEmpty()) return element;
            }
        }
        throw new IOException("Missing Maven project in jar/pom.xml");
    }
}
