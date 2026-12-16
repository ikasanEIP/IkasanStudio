package org.ikasan.studio.core.configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.ikasan.studio.core.configuration.EnvironmentProperties.Preview;
import org.ikasan.studio.core.configuration.EnvironmentProperties.Selection;
import org.ikasan.studio.core.configuration.LocalConfigurationImport.Candidate;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Reference;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Status;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Use;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalConfigurationImportTest {
    @TempDir Path directory;
    private static final String TEST_FILE = "jar/src/test/resources/orders-override.properties";
    private static final String MODULE = "orders.debug=${debug.flag}\nendpoint=${host}:${port}\nmode=module\n";
    private static final String GENERATED = "port=8000\nmode=generated\n";
    private static final String LOCAL = "# private\r\ndebug.flag=false\r\nhost=${local.host}\r\nmode=local\r\nport=${inactive}\r\n";

    private Path root() { return directory.resolve("studio/jar"); }
    private Candidate candidate() { return new Candidate(directory.resolve("checkout"), TEST_FILE); }

    private Path write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, text, StandardCharsets.ISO_8859_1);
    }

    @Test void stagesSharedModuleAndLocalOverridesWithLaunchPrecedenceAndNoPackagedTestValues() throws Exception {
        Path application = write(root().resolve(EnvironmentProperties.APPLICATION_CONFIGURATION), GENERATED);
        Path execution = write(root().resolve(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES), "port=9090\n");
        Path original = write(candidate().checkout().resolve(TEST_FILE), LOCAL);
        Preview module = EnvironmentProperties.preview(root(), Selection.developerOwned(MODULE));
        LocalConfigurationImport plan = LocalConfigurationImport.preview(root(), candidate());
        PropertyPlaceholderReview review = plan.inspect(MODULE, GENERATED);
        assertThat(review.references().stream().filter(Reference::needsReview).map(Reference::key))
                .containsExactly("local.host");
        assertThat(review.definition("mode")).isEqualTo(new Use("mode", TEST_FILE, 4));
        assertThat(review.definition("port")).isEqualTo(new Use("port", EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES, 1));
        assertThat(review.references()).anyMatch(ref -> ref.key().equals("debug.flag") && ref.status() == Status.OVERRIDE);
        assertThat(review.overrides()).filteredOn(key -> key.replaces() != null)
                .extracting(key -> key.replaces().file()).containsExactly("studio-local.properties", "application.properties", TEST_FILE);
        LocalConfigurationImport updated = plan.withText(review.addValues(plan.text(), Map.of("local.host", "private.local")));
        assertThat(updated.inspect(MODULE, GENERATED).outstanding()).isZero();
        Path copy = updated.files(root()).get(0);
        assertThat(copy).doesNotExist();
        assertThat(updated.files(root())).containsExactly(copy, execution);
        EnvironmentProperties.apply(root(), List.of(module), true, updated);
        assertThat(copy.startsWith(root().resolve("config/local"))).isTrue();
        assertThat(Files.readString(copy)).isEqualTo(LOCAL + "local.host=private.local\r\n");
        assertThat(Files.readString(copy.resolveSibling(".gitignore"))).isEqualTo("*\n");
        assertThat(Files.readString(original)).isEqualTo(LOCAL);
        assertThat(Files.readString(execution)).isEqualTo("port=9090\n");
        assertThat(Files.readString(root().resolve(EnvironmentProperties.USER_CONFIGURATION))).isEqualTo(MODULE);
        assertThat(Files.readString(application)).isEqualTo(GENERATED + "spring.config.import=" + EnvironmentProperties.USER_IMPORT + "\n");
        LocalConfigurationImport another = LocalConfigurationImport.preview(root(), candidate());
        assertThat(another.files(root()).get(0)).isNotEqualTo(copy);
    }

    @Test void changesToEitherOverrideInvalidateTheWholeTransaction() throws Exception {
        Path application = write(root().resolve(EnvironmentProperties.APPLICATION_CONFIGURATION), GENERATED);
        Path original = write(candidate().checkout().resolve(TEST_FILE), "debug.flag=false\n");
        Preview module = EnvironmentProperties.preview(root(), Selection.developerOwned(MODULE));
        LocalConfigurationImport plan = LocalConfigurationImport.preview(root(), candidate());
        assertThat(plan.files(root())).hasSize(1);
        Files.writeString(original, "debug.flag=true\n");
        assertThatThrownBy(() -> EnvironmentProperties.apply(root(), List.of(module), true, plan))
                .isInstanceOf(IOException.class).hasMessageContaining("changed");
        Files.writeString(original, "debug.flag=false\n");
        write(root().resolve(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES), "port=9090\n");
        assertThatThrownBy(() -> EnvironmentProperties.apply(root(), List.of(module), true, plan))
                .isInstanceOf(IOException.class).hasMessageContaining("changed");
        assertThat(Files.readString(application)).isEqualTo(GENERATED);
        assertThat(root().resolve(EnvironmentProperties.USER_CONFIGURATION)).doesNotExist();
        assertThat(plan.files(root()).get(0).getParent()).doesNotExist();
    }

    @Test void detectsCrossFileCyclesAndRejectsTestLaunchControls() throws Exception {
        Path original = write(candidate().checkout().resolve(TEST_FILE), "host=${service.host}\n");
        LocalConfigurationImport plan = LocalConfigurationImport.preview(root(), candidate());
        PropertyPlaceholderReview review = plan.inspect("service.host=${host}\n", null);
        assertThat(review.references()).extracting(Reference::status).containsExactly(Status.CYCLE, Status.CYCLE);
        Files.writeString(original, "spring.config.import=file:other.properties\n");
        assertThatThrownBy(() -> LocalConfigurationImport.preview(root(), candidate())).isInstanceOf(IOException.class)
                .hasMessageContaining("launch-control");
        assertThatThrownBy(() -> new Candidate(directory, "../src/test/resources/application.properties"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
