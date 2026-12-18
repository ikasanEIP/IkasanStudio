package org.ikasan.studio.testing.packs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.core.project.MavenProjectBootstrap;
import org.ikasan.studio.core.project.ProjectConfigurationRecovery;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProjectConfigurationTest {
    @TempDir Path root;
    private static final ApplicationLayout ORDERS = new ApplicationLayout("orders");

    private Path setup() throws Exception {
        Files.writeString(root.resolve("pom.xml"), """
                <project><modelVersion>4.0.0</modelVersion><groupId>org.example</groupId>
                <artifactId>orders</artifactId><version>1.0</version></project>
                """);
        MavenProjectBootstrap.Plan plan = MavenProjectBootstrap.prepare(root,
                new MavenProjectBootstrap.Options("V4.1.6", "org.example", 8080));
        MavenProjectBootstrap.apply(root, plan, () -> { });
        return root.resolve("ikasan-studio.properties");
    }

    @Test void setupAndArchetypeExplainEachSettingAndProduceTheSameVisibleFile() throws Exception {
        String text = Files.readString(setup());
        String archetype = Files.readString(Path.of("ikasan-studio-ancillary/ikasan-studio-project-archetype",
                "src/main/resources/archetype-resources/ikasan-studio.properties"));
        assertThat(text).isEqualTo(archetype.replace("$rootArtifactId", "orders").replace("\r\n", "\n"));
        List<String> lines = text.lines().toList();
        List<String> settings = lines.stream().filter(line -> line.contains("=") && !line.startsWith("#")).toList();
        assertThat(settings).containsExactly("formatVersion=2", "module=orders", "ownership=studio", "applicationRoot=.");
        for (String setting : settings) assertThat(lines.get(lines.indexOf(setting) - 1)).startsWith("# ");
        assertThat(ApplicationLayout.read(root)).isEqualTo(ORDERS);
        assertThat(root.resolve(StudioProjectLayout.LEGACY_COMMON)).doesNotExist();
        assertThat(root.resolve(StudioProjectLayout.LEGACY_MARKER)).doesNotExist();
        String ignore = Files.readString(root.resolve(".gitignore"));
        assertThat(ignore).contains("/.ikasan-studio/", "!/ikasan-studio.properties", "!/ikasan-studio-flow-owners.json");
        Path archetypeIgnore = Path.of("ikasan-studio-ancillary/ikasan-studio-project-archetype",
                "src/main/resources/archetype-resources/.gitignore");
        assertThat(Files.readString(archetypeIgnore).replace("\r\n", "\n"))
                .endsWith(ignore.substring(ignore.indexOf("# Keep project settings")));
    }

    @Test void legacyFilesRemainReadableAndAreNeverSilentlyReplaced() throws Exception {
        Path legacy = root.resolve(StudioProjectLayout.LEGACY_COMMON);
        Files.createDirectories(legacy.getParent());
        Files.writeString(legacy, "module=orders\nownership=studio\n");
        Files.writeString(root.resolve(StudioProjectLayout.LEGACY_MARKER), "formatVersion=2\napplicationRoot=.\n");
        assertThat(ApplicationLayout.readIfPresent(root)).isEqualTo(ORDERS);
        assertThat(StudioProjectLayout.managedDistribution(root)).isTrue();
        assertThat(ProjectConfigurationRecovery.preview(root)).isEmpty();
        Path visible = root.resolve(StudioProjectLayout.COMMON);
        assertThat(visible).doesNotExist();
        Files.writeString(visible, ORDERS.marker());
        assertThatThrownBy(() -> ApplicationLayout.readIfPresent(root)).isInstanceOf(IOException.class)
                .hasMessageContaining("both").hasMessageContaining("layout.properties");
    }

    @ParameterizedTest
    @ValueSource(strings = {"formatVersion=3", "applicationRoot=jar", "module=../other", "ownership=other", "module=orders\nmodule=other"})
    void refusesInvalidOrAmbiguousSettings(String replacement) throws Exception {
        String key = replacement.substring(0, replacement.indexOf('='));
        String invalid = ORDERS.marker().replaceFirst("(?m)^" + key + "=.*", replacement);
        Files.writeString(root.resolve(StudioProjectLayout.COMMON), invalid);
        assertThatThrownBy(() -> ApplicationLayout.readIfPresent(root)).isInstanceOf(IOException.class);
        assertThat(ProjectConfigurationRecovery.preview(root)).isEmpty();
    }

    @Test void generationStopsUntilTheUserReviewsAndRecreatesAMissingConfiguration() throws Exception {
        Path file = setup();
        String text = Files.readString(file);
        Module module = ComponentIO.validatePersistedModuleJson(Files.readString(root.resolve(ProjectArtifactRenderer.MODEL)), "test", false);
        Files.delete(file);
        assertThatThrownBy(() -> ProjectArtifactRenderer.render(root, module)).hasMessageContaining("ikasan-studio.properties");
        ApplicationLayout reviewed = ProjectConfigurationRecovery.preview(root).orElseThrow();
        assertThat(reviewed).isEqualTo(ORDERS);
        assertThat(file).doesNotExist();
        assertThat(Files.readString(ProjectConfigurationRecovery.create(root, reviewed))).isEqualTo(text);
        assertThat(ProjectArtifactRenderer.render(root, module)).isNotEmpty();
    }

    @Test void refusesRecoveryIfOwnershipIsUncertainOrEvidenceChangedAfterReview() throws Exception {
        Path file = setup();
        Files.delete(file);
        ApplicationLayout reviewed = ProjectConfigurationRecovery.preview(root).orElseThrow();
        for (String owner : List.of(StudioProjectLayout.ADOPTION, StudioProjectLayout.LEGACY_ADOPTION)) {
            Path record = Files.writeString(root.resolve(owner), "{}");
            assertThat(ProjectConfigurationRecovery.preview(root)).isEmpty();
            assertThatThrownBy(() -> ProjectConfigurationRecovery.create(root, reviewed)).isInstanceOf(IOException.class);
            Files.delete(record);
        }
        Path config = root.resolve("generated/src/main/resources/application.properties");
        Files.writeString(config, "spring.config.import=optional:file:./config/unrelated.properties\n");
        assertThat(ProjectConfigurationRecovery.preview(root)).isEmpty();
        assertThatThrownBy(() -> ProjectConfigurationRecovery.create(root, reviewed)).isInstanceOf(IOException.class);
        assertThat(file).doesNotExist();
    }

    @Test void neverOverwritesAFileRestoredAfterReviewOrGuessesMissingAdoptedFlows() throws Exception {
        Path file = setup();
        Files.delete(file);
        ApplicationLayout reviewed = ProjectConfigurationRecovery.preview(root).orElseThrow();
        String restored = new ApplicationLayout("orders", true).marker();
        Files.writeString(file, restored);
        assertThatThrownBy(() -> ProjectConfigurationRecovery.create(root, reviewed)).isInstanceOf(IOException.class);
        assertThat(Files.readString(file)).isEqualTo(restored);
        assertThatThrownBy(() -> FlowOwnership.read(root)).hasMessageContaining("ikasan-studio-flow-owners.json");
    }
}
