package org.ikasan.studio.core.configuration;

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compares logical keys while retaining the original text of each source declaration. */
public final class GeneratedPropertiesComparison {
    private static final Pattern LINE = Pattern.compile("[^\\r\\n]*(?:\\r\\n|\\r|\\n|$)");

    public record Property(String key, String sourceValue, String generatedValue) {
        public boolean isNew() { return generatedValue == null; }
    }

    record SourceBlock(String text, String key, int line) { }

    private final List<Property> properties;
    private final List<SourceBlock> blocks;

    private GeneratedPropertiesComparison(List<Property> properties, List<SourceBlock> blocks) {
        this.properties = List.copyOf(properties);
        this.blocks = List.copyOf(blocks);
    }

    public static GeneratedPropertiesComparison compare(String source, String generated) throws IOException {
        Properties sourceValues = EnvironmentProperties.parse(source);
        Properties generatedValues = EnvironmentProperties.parse(generated);
        List<Property> properties = new ArrayList<>();
        List<SourceBlock> blocks = declarations(source);
        for (SourceBlock block : blocks) {
            String key = block.key();
            if (key != null) properties.add(new Property(key, sourceValues.getProperty(key), generatedValues.getProperty(key)));
        }
        if (properties.size() != sourceValues.size()) {
            throw new IOException("Could not read every source property. Review its line continuations and try again.");
        }
        return new GeneratedPropertiesComparison(properties, blocks);
    }

    /** Split validated properties into logical declarations with their original physical line numbers. */
    static List<SourceBlock> declarations(String source) throws IOException {
        List<SourceBlock> blocks = new ArrayList<>();
        Matcher lines = LINE.matcher(source);
        int start = 0;
        int nextLine = 1;
        while (start < source.length() && lines.find()) {
            int firstLine = nextLine++;
            String line = lines.group();
            int first = 0;
            while (first < line.length() && " \t\f".indexOf(line.charAt(first)) >= 0) first++;
            boolean declaration = first < line.length() && "#!\r\n".indexOf(line.charAt(first)) < 0;
            if (declaration) {
                while (continues(lines.group()) && lines.end() < source.length() && lines.find()) {
                    nextLine++;
                }
            }
            String text = source.substring(start, lines.end());
            start = lines.end();
            String key = null;
            if (declaration) {
                Properties parsed = new Properties();
                parsed.load(new StringReader(text));
                key = parsed.stringPropertyNames().stream().findFirst().orElse(null);
            }
            blocks.add(new SourceBlock(text, key, firstLine));
        }
        return blocks;
    }

    private static boolean continues(String line) {
        int end = line.length();
        while (end > 0 && (line.charAt(end - 1) == '\r' || line.charAt(end - 1) == '\n')) end--;
        int start = end;
        while (start > 0 && line.charAt(start - 1) == '\\') start--;
        return (end - start) % 2 != 0;
    }

    public List<Property> properties() {
        return properties;
    }

    public String applySelection(Map<String, String> selectedValues) throws IOException {
        Map<String, String> original = new HashMap<>();
        for (Property property : properties) original.put(property.key(), property.sourceValue());
        StringBuilder result = new StringBuilder();
        for (SourceBlock block : blocks) {
            if (block.key() == null) {
                result.append(block.text());
            } else if (selectedValues.containsKey(block.key())) {
                String value = selectedValues.get(block.key());
                result.append(value.equals(original.get(block.key())) ? block.text() : rewrite(block, value));
            }
        }
        return result.toString();
    }

    private static String rewrite(SourceBlock block, String value) throws IOException {
        String text = block.text();
        return declaration(block.key(), value) + (text.endsWith("\r\n") ? "\r\n" : text.endsWith("\n") ? "\n" : text.endsWith("\r") ? "\r" : "");
    }

    static String declaration(String key, String value) throws IOException {
        Properties property = new Properties();
        property.setProperty(key, value);
        StringWriter writer = new StringWriter();
        property.store(writer, null);
        String encoded = writer.toString();
        String newline = System.lineSeparator();
        return encoded.substring(encoded.indexOf(newline) + newline.length(), encoded.length() - newline.length());
    }
}
