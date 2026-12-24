package org.ikasan.studio.packs;

import com.fasterxml.jackson.databind.JsonNode;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.migration.MigrationArtifacts;
import org.ikasan.studio.core.migration.MigrationRules;
import org.ikasan.studio.core.migration.MigrationWorkspace;
import org.ikasan.studio.core.migration.MigrationWorkspace.Change;
import org.ikasan.studio.core.migration.ModelMigration;
import org.ikasan.studio.core.migration.ModelMigration.Plan;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.ikasan.studio.core.project.DistributionScaffolding;
import org.ikasan.studio.core.project.DistributionScaffolding.FileChange;
import org.ikasan.studio.core.project.DistributionSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class MigrationFixtureTest {
    private static final String SOURCE = "V5.1.0";
    private static final String TARGET = "V5.2.1";

    @Test void mapsTheEntireCatalogueAndOnlyOffersAnExplicitForwardUpgrade() throws Exception {
        MigrationRules rules = MigrationRules.load(SOURCE, TARGET);
        assertEquals(ComponentLibrary.getIkasanComponents(SOURCE).keySet(), rules.componentMappings().keySet());
        for (Map.Entry<String, String> mapping : rules.componentMappings().entrySet()) {
            assertEquals(ComponentLibrary.getIkasanComponentByKeyMandatory(SOURCE, mapping.getKey()).getComponentType(),
                    ComponentLibrary.getIkasanComponentByKeyMandatory(TARGET, mapping.getValue()).getComponentType());
        }
        assertTrue(rules.typePrefixes().isEmpty());
        assertTrue(rules.userImportPrefixes().isEmpty());
        assertEquals(List.of(TARGET), ModelMigration.runtimeTargets(SOURCE));
        assertTrue(ModelMigration.runtimeTargets(TARGET).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> MigrationRules.load(TARGET, SOURCE));
        assertThrows(IllegalArgumentException.class, () -> MigrationRules.load("V4.1.6", TARGET));
    }

    @Test void upgradesAndRestoresAReactorWithoutChangingUserFiles(@TempDir Path temporary) throws Exception {
        Path root = Path.of(System.getProperty("studio.v5.migration", temporary.toString()));
        ReactorFixtureTest.render(root);
        Path model = root.resolve(MigrationArtifacts.MODEL);
        String source = Files.readString(model);
        Map<Path, byte[]> original = contents(root);
        assertFalse(ModelMigration.analysePackChange(source, TARGET).canApply());
        Plan plan = ModelMigration.analyse(source, TARGET);
        assertTrue(plan.canApply(), plan.report());
        List<Change> changes = MigrationWorkspace.prepare(root, MigrationArtifacts.render(
                root, plan, Files.readString(root.resolve("jar/pom.xml"))));
        assertUnchanged(original, root);
        for (Change change : changes) {
            assertFalse(change.path().startsWith("jar/src/") || change.path().startsWith("user-flow-tests/"),
                    change.path());
        }
        MigrationWorkspace.commit(root, changes, plan.report());
        JsonNode updated = StudioJson.newObjectMapper().readTree(Files.readString(model));
        assertEquals("5.2.1", updated.at("/module/ikasanVersion").asText());
        assertEquals(TARGET, updated.at("/studio/metaPack").asText());
        assertEquals(ComponentLibrary.getMetaPackManifest(TARGET).packVersion(), updated.at("/studio/metaPackRevision").asText());
        for (String path : List.of("pom.xml", "jar/pom.xml")) {
            String pom = Files.readString(root.resolve(path));
            assertTrue(pom.contains("<version.ikasan>5.2.1</version.ikasan>"), path);
            assertTrue(pom.contains("<version>5.2.1</version>"), path);
            assertFalse(pom.contains("5.1.0"), path);
        }
        assertFalse(ModelMigration.analyse(Files.readString(model), SOURCE).canApply());
        MigrationWorkspace.commit(root, MigrationWorkspace.prepareRestore(root, MigrationWorkspace.latest(root)), "Restore");
        assertUnchanged(original, root);
        MigrationWorkspace.commit(root, changes, plan.report());
    }

    @Test void configServiceKeepsItsSettingsAndUsesTheNewShellLaunchers(@TempDir Path root) throws Exception {
        ReactorFixtureTest.render(root);
        MetaPackManifest previous = ComponentLibrary.getMetaPackManifest(SOURCE);
        MetaPackManifest next = ComponentLibrary.getMetaPackManifest(TARGET);
        DistributionSettings settings = new DistributionSettings(
                DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE, "orders", false, true);
        for (FileChange change : DistributionScaffolding.prepare(root, previous, settings)) {
            Path file = root.resolve(change.path());
            Files.createDirectories(file.getParent());
            Files.writeString(file, change.content());
        }
        Path assembly = root.resolve("distribution/distribution.xml");
        assertTrue(Files.readString(assembly).contains("spring-security-crypto.jar"));
        Path environment = root.resolve("bin/config-service-env.sh");
        Files.writeString(environment, "# Developer-owned deployment settings\n");
        Map<Path, byte[]> original = contents(root);
        Plan plan = ModelMigration.analyse(Files.readString(root.resolve(MigrationArtifacts.MODEL)), TARGET);
        Map<String, String> artifacts = MigrationArtifacts.render(root, plan, Files.readString(root.resolve("jar/pom.xml")));
        MigrationWorkspace.commit(root, MigrationWorkspace.prepare(root, artifacts), plan.report());
        assertEquals(settings, DistributionScaffolding.current(root, next));
        assertArrayEquals(original.get(root.relativize(environment)), Files.readAllBytes(environment));
        String upgraded = Files.readString(assembly);
        assertFalse(upgraded.contains("spring-security-crypto.jar"));
        assertFalse(upgraded.contains("config-service/ikasan-config-service"));
        assertFalse(Files.readString(root.resolve("pom.xml")).contains("studio.distribution.shellNeedsCrypto"));
        assertTrue(DistributionScaffolding.prepare(root, next).isEmpty());
        MigrationWorkspace.commit(root, MigrationWorkspace.prepareRestore(root, MigrationWorkspace.latest(root)), "Restore");
        assertUnchanged(original, root);
    }

    private static Map<Path, byte[]> contents(Path root) throws IOException {
        Map<Path, byte[]> files = new LinkedHashMap<>();
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                if (!path.startsWith(root.resolve(MigrationWorkspace.HISTORY))) {
                    files.put(root.relativize(path), Files.readAllBytes(path));
                }
            }
        }
        return files;
    }

    private static void assertUnchanged(Map<Path, byte[]> original, Path root) throws IOException {
        Map<Path, byte[]> actual = contents(root);
        assertEquals(original.keySet(), actual.keySet());
        original.forEach((path, bytes) -> assertArrayEquals(bytes, actual.get(path), path.toString()));
    }
}
