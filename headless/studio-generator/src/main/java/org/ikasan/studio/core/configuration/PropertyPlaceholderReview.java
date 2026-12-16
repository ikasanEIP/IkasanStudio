package org.ikasan.studio.core.configuration;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import org.ikasan.studio.core.configuration.GeneratedPropertiesComparison.SourceBlock;

/** Static review of the project defaults that will exist after import. Never reads the IDE environment. */
public final class PropertyPlaceholderReview {
    public enum Status { MISSING, CYCLE, CHECK, DEFAULT, LOCAL, GENERATED, OVERRIDE }
    public record Layer(String file, String text) { }
    public record Use(String property, String file, int line) { }
    public record OverrideKey(Use declaration, Use replaces, boolean changesValue) { }
    public record Reference(String key, Status status, List<Use> uses) {
        public boolean needsReview() {
            return status == Status.MISSING || status == Status.CYCLE || status == Status.CHECK;
        }
    }

    private final List<Reference> references;
    private final Map<String, Use> definitions;
    private final List<OverrideKey> overrides;
    private final Set<String> missing = new LinkedHashSet<>();

    private PropertyPlaceholderReview(List<Reference> references, Map<String, Use> definitions, List<OverrideKey> overrides) {
        this.references = List.copyOf(references);
        this.definitions = Map.copyOf(definitions);
        this.overrides = List.copyOf(overrides);
        for (Reference ref : references) if (ref.status() == Status.MISSING) missing.add(ref.key());
    }

    public List<Reference> references() { return references; }
    public Use definition(String key) { return definitions.get(key); }
    public List<OverrideKey> overrides() { return overrides; }
    public long outstanding() { return references.stream().filter(Reference::needsReview).count(); }
    public boolean hasMissing() { return !missing.isEmpty(); }

    public static PropertyPlaceholderReview inspect(String pending, String generated) throws IOException {
        return inspect(pending, generated, List.of());
    }

    /** Same order as the local launch. Only effective declarations contribute references and cycles. */
    public static PropertyPlaceholderReview inspect(String pending, String generated, List<Layer> overrides) throws IOException {
        Scanner scanner = new Scanner();
        if (generated != null) scanner.load(generated, "application.properties", Status.GENERATED);
        scanner.load(pending, "studio-local.properties", Status.LOCAL);
        for (Layer layer : overrides) scanner.load(layer.text(), layer.file(), Status.OVERRIDE);
        return scanner.review();
    }

    /** A file used for lookup is never a launch dependency. */
    public Map<String, String> matchingValues(String text) throws IOException {
        Properties candidates = EnvironmentProperties.parse(text);
        Map<String, String> matches = new LinkedHashMap<>();
        for (String key : missing) if (candidates.containsKey(key)) matches.put(key, candidates.getProperty(key));
        return Map.copyOf(matches);
    }

    /** Preserve the staged text, including comments, escapes, line endings and the placeholders themselves. */
    public String addValues(String pending, Map<String, String> additions) throws IOException {
        if (additions.isEmpty()) return pending;
        if (!missing.containsAll(additions.keySet())) throw new IOException("Only missing placeholder keys can be added.");
        String newline = pending.contains("\r\n") ? "\r\n" : pending.contains("\r") ? "\r" : "\n";
        StringBuilder result = new StringBuilder(pending);
        if (!pending.isEmpty() && !pending.endsWith("\n") && !pending.endsWith("\r")) result.append(newline);
        // Terminate any unfinished continuation at the end of the original file.
        if (pending.stripTrailing().endsWith("\\")) result.append(newline);
        for (String key : missing) {
            if (additions.containsKey(key)) {
                result.append(GeneratedPropertiesComparison.declaration(key, additions.get(key))).append(newline);
            }
        }
        EnvironmentProperties.Selection selected = EnvironmentProperties.Selection.developerOwned(result.toString());
        EnvironmentProperties.validateImport(selected);
        return selected.text();
    }

    private static final class Scanner {
        private final Map<String, Use> definitions = new LinkedHashMap<>();
        private final Map<String, Status> origins = new HashMap<>();
        private final List<OverrideKey> overrides = new ArrayList<>();
        private final Map<String, String> values = new HashMap<>();
        private final Map<String, Set<Use>> uses = new LinkedHashMap<>();
        private final Set<String> required = new HashSet<>();
        private final Set<Use> manual = new LinkedHashSet<>();
        private final Set<String> cycles = new HashSet<>();
        private final Set<String> visited = new HashSet<>();

        void load(String text, String file, Status origin) throws IOException {
            Properties properties = EnvironmentProperties.parse(text);
            for (SourceBlock block : GeneratedPropertiesComparison.declarations(text)) {
                if (block.key() == null) continue;
                Use declaration = new Use(block.key(), file, block.line());
                Use previous = definitions.put(block.key(), declaration);
                origins.put(block.key(), origin);
                String value = properties.getProperty(block.key());
                String before = values.put(block.key(), value);
                if (origin == Status.OVERRIDE) {
                    overrides.add(new OverrideKey(declaration, previous, before != null && !before.equals(value)));
                }
            }
        }

        PropertyPlaceholderReview review() {
            // Only the effective declaration can require other keys, regardless of file or declaration order.
            for (Use use : definitions.values()) scan(use, values.get(use.property()), 0);
            List<String> path = new ArrayList<>();
            for (String key : uses.keySet()) checkCycles(key, path);
            List<Reference> rows = new ArrayList<>();
            uses.forEach((key, locations) -> rows.add(new Reference(key, status(key), List.copyOf(locations))));
            for (Use use : manual) rows.add(new Reference(use.property(), Status.CHECK, List.of(use)));
            rows.sort(Comparator.comparing(Reference::status).thenComparing(Reference::key));
            return new PropertyPlaceholderReview(rows, definitions, overrides);
        }

        private Status status(String key) {
            if (cycles.contains(key)) return Status.CYCLE;
            return origins.getOrDefault(key, required.contains(key) ? Status.MISSING : Status.DEFAULT);
        }

        // Parse active branches only. Never expand values into strings or execute expressions.
        private void scan(Use owner, String text, int depth) {
            if (depth > 32) { manual.add(owner); return; }
            int from = 0;
            int start;
            while ((start = text.indexOf("${", from)) >= 0) {
                int end = start + 2;
                int nesting = 0;
                int separator = -1;
                for (; end < text.length(); end++) {
                    char ch = text.charAt(end);
                    if (ch == '{') nesting++;
                    if (ch == '}') {
                        if (nesting == 0) break;
                        nesting--;
                    }
                    if (ch == ':' && nesting == 0 && separator < 0) separator = end;
                }
                if (end == text.length()) { manual.add(owner); return; }
                from = end + 1;
                if (start > 0 && text.charAt(start - 1) == '\\') continue;
                String key = text.substring(start + 2, separator < 0 ? end : separator);
                if (key.isBlank() || key.contains("{") || key.contains("\\") || key.codePoints().anyMatch(Character::isISOControl)) {
                    manual.add(owner);
                    continue;
                }
                uses.computeIfAbsent(key, ignored -> new LinkedHashSet<>()).add(owner);
                if (separator < 0) required.add(key);
                else if (!definitions.containsKey(key)) scan(owner, text.substring(separator + 1, end), depth + 1);
            }
        }

        // Traverse reverse references. A cycle is the same in either direction.
        private void checkCycles(String key, List<String> path) {
            int start = path.indexOf(key);
            if (start >= 0) { cycles.addAll(path.subList(start, path.size())); return; }
            if (!visited.add(key)) return;
            if (path.size() >= 128) {
                if (definitions.containsKey(key)) manual.add(definitions.get(key));
                return;
            }
            path.add(key);
            for (Use use : uses.getOrDefault(key, Set.of())) checkCycles(use.property(), path);
            path.remove(path.size() - 1);
        }
    }
}
