package org.ikasan.studio.core.configuration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Layer;

/** An isolated snapshot of a local launch. Test settings never enter the packaged resource. */
public final class LocalConfigurationImport {
    public record Candidate(Path checkout, String source) {
        public Candidate {
            checkout = checkout.toAbsolutePath().normalize();
            Path path = Path.of(source);
            if (path.isAbsolute() || !path.normalize().equals(path) || path.startsWith("..")
                    || path.getParent() == null || !path.getParent().endsWith(Path.of("src/test/resources"))
                    || !source.endsWith(".properties")) {
                throw new IllegalArgumentException("Expected a module test properties file.");
            }
        }

        public boolean available() {
            try {
                return Files.isRegularFile(EnvironmentProperties.safePath(checkout, source), LinkOption.NOFOLLOW_LINKS);
            } catch (IOException unsafe) {
                return false;
            }
        }

        private String read() throws IOException {
            Path path = EnvironmentProperties.safePath(checkout, source);
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Unavailable override: " + source);
            String text = EnvironmentProperties.read(path);
            if (text == null) throw new IOException("Unavailable override: " + source);
            return text;
        }
    }

    private final Candidate candidate;
    private final String original;
    private final String text;
    private final String execution;
    private final String folder;

    private LocalConfigurationImport(Candidate candidate, String original, String text, String execution, String folder) {
        this.candidate = candidate;
        this.original = original;
        this.text = text;
        this.execution = execution;
        this.folder = folder;
    }

    public static LocalConfigurationImport preview(Path root, Candidate candidate) throws IOException {
        String original = candidate.read();
        EnvironmentProperties.validateImport(EnvironmentProperties.Selection.developerOwned(original));
        String execution = executionOverrides(root);
        if (execution != null) EnvironmentProperties.validateImport(EnvironmentProperties.Selection.developerOwned(execution));
        return new LocalConfigurationImport(candidate, original, original, execution,
                EnvironmentProperties.LOCAL_IMPORTS + "/" + UUID.randomUUID());
    }

    private static String executionOverrides(Path root) throws IOException {
        return EnvironmentProperties.read(EnvironmentProperties.safePath(root, EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES));
    }

    public String source() { return candidate.source(); }
    public String text() { return text; }
    public boolean hasExecutionOverrides() { return execution != null; }

    public LocalConfigurationImport withText(String updated) {
        return new LocalConfigurationImport(candidate, original, updated, execution, folder);
    }

    public PropertyPlaceholderReview inspect(String module, String generated) throws IOException {
        Layer local = new Layer(source(), text);
        return PropertyPlaceholderReview.inspect(module, generated, execution == null ? List.of(local)
                : List.of(local, new Layer(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES, execution)));
    }

    /** Explicit files only. Avoid Spring's implicit application.properties search and sibling profiles. */
    private String copy() {
        return folder + "/local-" + Path.of(source()).getFileName();
    }

    public List<Path> files(Path root) {
        Path base = root.toAbsolutePath().normalize();
        Path first = base.resolve(copy());
        return execution == null ? List.of(first) : List.of(first, base.resolve(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES));
    }

    /** Join the same stale-check and rollback transaction as the module properties. */
    void stage(Path root, Map<Path, String> writes) throws IOException {
        if (!original.equals(candidate.read()) || !Objects.equals(execution, executionOverrides(root))) {
            throw new IOException("Local overrides changed since preview. Revert and review the configuration again.");
        }
        EnvironmentProperties.Selection selection = EnvironmentProperties.Selection.developerOwned(text);
        EnvironmentProperties.validateImport(selection);
        Path directory = EnvironmentProperties.safePath(root, folder);
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Local configuration directory already exists.");
        writes.put(directory.resolve(".gitignore"), "*\n");
        writes.put(EnvironmentProperties.safePath(root, copy()), selection.text());
    }
}
