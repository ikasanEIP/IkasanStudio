package org.ikasan.studio.core.configuration;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.ikasan.studio.core.configuration.EnvironmentProperties.Preview;
import org.ikasan.studio.core.configuration.EnvironmentProperties.Selection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.*;

class EnvironmentPropertiesTest {
    @TempDir Path root;

    @Test void generatedComparisonMatchesByKeyAndRetainsSourceOrderAndFormatting() throws Exception {
        String source = "# source comment\r\n"
                + "server.port: 10002\r\n"
                + "custom.list=one,\\\r\n two\r\n"
                + "same : value\r\n"
                + "custom.key=${EXTERNAL_VALUE}";
        write(EnvironmentProperties.APPLICATION_CONFIGURATION, "same=value\nserver.port=8080\n");

        GeneratedPropertiesComparison comparison = EnvironmentProperties.compareGenerated(root, source);
        assertThat(comparison.properties()).containsExactly(
                new GeneratedPropertiesComparison.Property("server.port", "10002", "8080"),
                new GeneratedPropertiesComparison.Property("custom.list", "one,two", null),
                new GeneratedPropertiesComparison.Property("same", "value", "value"),
                new GeneratedPropertiesComparison.Property("custom.key", "${EXTERNAL_VALUE}", null));
        assertThat(comparison.applySelection(Map.of("custom.list", "one,two", "custom.key", "${EXTERNAL_VALUE}",
                "server.port", "9090"))).isEqualTo(
                "# source comment\r\nserver.port=9090\r\ncustom.list=one,\\\r\n two\r\ncustom.key=${EXTERNAL_VALUE}");
        assertThat(Files.readString(root.resolve(EnvironmentProperties.APPLICATION_CONFIGURATION)))
                .isEqualTo("same=value\nserver.port=8080\n");
    }

    @Test void sharedPackSeedsOnlyTheLocalExecutionSettings() throws Exception {
        Properties shared = EnvironmentProperties.parse(EnvironmentProperties.initialLocalExecutionOverrides("SharedIkasan5"));
        assertThat(shared).containsOnly(
                entry("logging.config", ""), entry("jvm.ssl.opts", ""),
                entry("server.ssl.key-store", ""), entry("server.ssl.enabled", "false"));
        assertThat(EnvironmentProperties.initialLocalExecutionOverrides("V5.1.0")).isEmpty();
    }

    @Test void createsMissingDeveloperConfigurationWithoutReplacingExistingContents() throws Exception {
        Path file = root.resolve(EnvironmentProperties.USER_CONFIGURATION);
        EnvironmentProperties.createDeveloperConfiguration(root);
        assertThat(file).isRegularFile();
        assertThat(Files.readString(file)).isEmpty();

        Files.writeString(file, "logging.config=\n");
        EnvironmentProperties.createDeveloperConfiguration(root);
        assertThat(Files.readString(file)).isEqualTo("logging.config=\n");
    }

    private Path write(String relative, String contents) throws Exception {
        Path path = root.resolve(relative);
        Files.createDirectories(path.getParent());
        Files.writeString(path, contents, StandardCharsets.ISO_8859_1);
        return path;
    }

    // Explicit CRLF and continuation bytes are part of the preservation contract.
    @SuppressWarnings("TextBlockMigration")
    @Test void preservesCommentsEscapesPlaceholdersAndIndependentEnvironmentFiles() throws Exception {
        String text = "# bespoke café\r\ncustom.endpoint=${SERVICE_URL:http://localhost}\r\n"
                + "custom.message=\\u65e5\\u672c\r\ncustom.list=one,\\\r\n two\r\n";
        Preview dev = EnvironmentProperties.preview(root, new EnvironmentProperties.Selection(text, "dev", false));
        Preview integration = EnvironmentProperties.preview(root, new EnvironmentProperties.Selection("custom.endpoint=https://int\n", "int", false));
        EnvironmentProperties.apply(root, List.of(dev, integration), false);
        assertThat(Files.readAllBytes(root.resolve("config/application-dev.properties")))
                .isEqualTo(text.getBytes(StandardCharsets.ISO_8859_1));
        assertThat(Files.readString(root.resolve("config/application-int.properties"))).contains("https://int");
        assertThat(EnvironmentProperties.parse(text).getProperty("custom.message")).isEqualTo("日本");
        assertThat(root.resolve("generated")).doesNotExist();
    }

    @Test void previewsChangedRemovedAndOverridingKeysWithoutValues() throws Exception {
        write("config/application-dev.properties", "custom.value=old-secret\nobsolete=true\n");
        write("config/application.properties", "custom.value=shared\n");
        Path generated = write("generated/src/main/resources/application.properties", "custom.value=runtime-secret\n");
        Preview preview = EnvironmentProperties.preview(root,
                new EnvironmentProperties.Selection("custom.value=new-secret\nnew.key=hello\n", "dev", false));
        assertThat(preview.changes()).containsExactly(
                new EnvironmentProperties.Change("custom.value", "changed"),
                new EnvironmentProperties.Change("new.key", "added"),
                new EnvironmentProperties.Change("obsolete", "removed"));
        assertThat(preview.changes().toString()).doesNotContain("secret");
        assertThat(preview.generatedOverrides()).containsExactly("custom.value");
        assertThat(preview.sharedOverrides()).containsExactly("custom.value");
        assertThatThrownBy(() -> EnvironmentProperties.apply(root, List.of(preview), false)).hasMessageContaining("Approve replacement");
        EnvironmentProperties.apply(root, List.of(preview), true);
        assertThat(Files.readString(generated)).isEqualTo("custom.value=runtime-secret\n");
        assertThat(Files.readString(root.resolve("config/application-dev.properties"))).doesNotContain("obsolete");
    }

    @Test void refusesStaleOrDuplicateDestinationsBeforeWritingAnything() throws Exception {
        Preview dev = EnvironmentProperties.preview(root, new EnvironmentProperties.Selection("x=1", "dev", false));
        Preview integration = EnvironmentProperties.preview(root, new EnvironmentProperties.Selection("x=2", "int", false));
        write("config/application-int.properties", "x=changed-by-user");
        assertThatThrownBy(() -> EnvironmentProperties.apply(root, List.of(dev, integration), true))
                .hasMessageContaining("changed since preview");
        assertThat(root.resolve("config/application-dev.properties")).doesNotExist();
        assertThatThrownBy(() -> EnvironmentProperties.apply(root, List.of(dev, dev), false))
                .hasMessageContaining("Multiple imports");
        assertThat(root.resolve("config/application-dev.properties")).doesNotExist();
    }

    @Test void localFilesAreIgnoredAndDoNotTouchShareableFiles() throws Exception {
        write(".gitignore", "target/\n!config/local/\n");
        write("config/application-dev.properties", "x=shared");
        Preview preview = EnvironmentProperties.preview(root, new EnvironmentProperties.Selection("x=local", "dev", true));
        EnvironmentProperties.apply(root, List.of(preview), false);
        assertThat(Files.readString(root.resolve("config/local/application-dev.properties"))).isEqualTo("x=local");
        assertThat(Files.readString(root.resolve("config/application-dev.properties"))).isEqualTo("x=shared");
        assertThat(Files.readString(root.resolve(".gitignore"))).startsWith("target/\n!config/local/\n")
                .endsWith("/config/local/\n");
    }

    @Test void rejectsSymlinkDestinationsIncludingGitignoreBeforeWriting() throws Exception {
        Path outside = Files.createTempDirectory(root, "outside");
        Files.createSymbolicLink(root.resolve("config"), outside);
        assertThatThrownBy(() -> EnvironmentProperties.preview(root, new EnvironmentProperties.Selection("x=1", "dev", false)))
                .hasMessageContaining("symbolic links");
        Files.delete(root.resolve("config"));
        Preview preview = EnvironmentProperties.preview(root, new EnvironmentProperties.Selection("x=1", "dev", true));
        Files.createSymbolicLink(root.resolve(".gitignore"), outside.resolve("ignore"));
        assertThatThrownBy(() -> EnvironmentProperties.apply(root, List.of(preview), false)).hasMessageContaining("symbolic links");
        assertThat(root.resolve("config/local/application-dev.properties")).doesNotExist();
    }

    @Test void validatesProfilesAndPropertiesRatherThanSilentlyChangingMeaning() throws Exception {
        for (String profile : List.of("../prod", "dev,int", "studio-debug", "a/b", "dev.properties"))
            assertThatThrownBy(() -> new EnvironmentProperties.Selection("x=1", profile, false)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> EnvironmentProperties.parse("x=1\nx=2")).hasMessageContaining("Duplicate property key");
        assertThatThrownBy(() -> EnvironmentProperties.parse("x=\\uZZZZ")).hasMessageContaining("Invalid properties");
        assertThatThrownBy(() -> EnvironmentProperties.parse("x=1\n#---\nx=2")).hasMessageContaining("multi-document");
        for (String key : List.of("spring.profiles.active", "spring.config.import", "spring.config.location"))
            assertThatThrownBy(() -> EnvironmentProperties.preview(root,
                    new EnvironmentProperties.Selection(key + "=other", "dev", false))).hasMessageContaining("launch-control");
        Selection pasted = new EnvironmentProperties.Selection("hello=日本", "", false);
        assertThat(pasted.relativePath()).isEqualTo("config/application.properties");
        EnvironmentProperties.apply(root, List.of(EnvironmentProperties.preview(root, pasted)), false);
        Properties loaded = new Properties();
        try (InputStream stream = Files.newInputStream(root.resolve(pasted.relativePath()))) { loaded.load(stream); }
        assertThat(loaded.getProperty("hello")).isEqualTo("日本");
    }
}
