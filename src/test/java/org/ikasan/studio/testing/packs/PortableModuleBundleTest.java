package org.ikasan.studio.testing.packs;

import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.generator.FlowsUserImplementedComponentTemplate;
import org.ikasan.studio.core.generator.GeneratorUtils;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import java.nio.charset.StandardCharsets;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.MetaPackArchive;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.MavenProjectBootstrap;
import org.ikasan.studio.core.project.PortableModuleBundle;
import org.ikasan.studio.core.project.PortableModuleBundle.Bundle;
import org.ikasan.studio.core.project.PortableModuleBundle.Identity;
import org.ikasan.studio.core.project.PortableModuleBundle.Plan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import static org.assertj.core.api.Assertions.*;

class PortableModuleBundleTest {
    @TempDir Path root;

    private Path project(String name, String pack) throws Exception {
        Path workspace = Files.createDirectory(root.resolve(name));
        Files.writeString(workspace.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion><groupId>org.example</groupId>
                <artifactId>%s</artifactId><version>1.0-SNAPSHOT</version>
                </project>
                """.formatted(name));
        MavenProjectBootstrap.apply(workspace, MavenProjectBootstrap.prepare(workspace,
                new MavenProjectBootstrap.Options(pack, "org.example." + name, 10080)), () -> {});
        return workspace;
    }
    private void write(Path root, String path, byte[] content) throws Exception {
        Path target = root.resolve(path);
        Files.createDirectories(target.getParent());
        Files.write(target, content);
    }

    @ParameterizedTest
    @ValueSource(strings = {"V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1"})
    void roundTripPreservesUserBytesAndDestinationIdentity(String pack) throws Exception {
        Path source = project("projectA", pack);
        Path target = project("projectB", pack);
        Flow flow = TestFixtures.getEventGeneratingConsumerCustomConverterDevNullProducerFlow(pack);
        Module module = TestFixtures.getMyFirstModuleIkasanModule(pack, new ArrayList<>(List.of(flow)));
        String userPath = "jar/src/main/java/co/uk/test/Bean.java";
        byte[] code = "package co.uk.test; public class Bean {}\r\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] binary = new byte[] {0, 1, 2, (byte)255};
        write(source, userPath, code);
        write(source, "jar/src/test/resources/sample.bin", binary);
        write(source, "jar/target/ignored.bin", binary);
        write(source, "LOCAL_TEST_ENVIRONMENT.md", "local-only".getBytes());
        String userPom = Files.readString(source.resolve("jar/pom.xml")).replace("</dependencies>",
                "<dependency><groupId>com.example</groupId><artifactId>custom-lib</artifactId><version>2.0</version></dependency></dependencies>");
        Files.writeString(source.resolve("jar/pom.xml"), userPom);
        Path archive = PortableModuleBundle.export(source, module, root, () -> {});
        Bundle bundle = PortableModuleBundle.readBundle(archive);
        assertThat(bundle.flowCount()).isEqualTo(1);
        assertThat(bundle.canChangePackage()).isFalse();
        assertThat(bundle.userFiles()).contains("user/src/main/java/co/uk/test/Bean.java", "user/src/test/resources/sample.bin")
                .noneMatch(path -> path.contains("target/") || path.endsWith("-override.properties") || path.contains("LOCAL_TEST"));
        Plan plan = PortableModuleBundle.prepare(target, bundle, new Identity("Project B", "co.uk.test", "18080", "18081", "18082"));
        assertThat(target.resolve(userPath)).doesNotExist();
        assertThat(plan.report()).contains("Project B", "custom-lib");
        Path snapshot = PortableModuleBundle.apply(target, plan);
        assertThat(snapshot).isRegularFile();
        assertThat(snapshot.toString()).contains("module-imports");
        assertThat(Files.readAllBytes(target.resolve(userPath))).isEqualTo(code);
        assertThat(Files.readAllBytes(target.resolve("jar/src/test/resources/sample.bin"))).isEqualTo(binary);
        assertThat(Files.readString(target.resolve("jar/pom.xml"))).contains("projectB-jar", "custom-lib").doesNotContain("projectA-jar");
        assertThat(Files.readString(target.resolve("jar/pom.xml"))).contains("projectB-jar").doesNotContain("projectA-jar");
        Module imported = ComponentIO.validatePersistedModuleJson(Files.readString(target.resolve(ProjectArtifactRenderer.MODEL)), "imported", false);
        assertThat(imported.getIdentity()).isEqualTo("Project B");
        assertThat(imported.getPort()).isEqualTo("18080");
        assertThat(imported.getFlows()).hasSize(1);
        assertThat(ModelTemplate.create(imported)).isEqualTo(ModelTemplate.create(plan.module()));
        assertThatThrownBy(() -> PortableModuleBundle.prepare(target, bundle, Identity.of(imported)))
                .hasMessageContaining("blank");
    }

    @Test
    void reviewsAndImportsAgainstTheActiveRevisionWithoutChangingTheActiveLibrary() throws Exception {
        String pack = "V3.3.9";
        String installed = ComponentLibrary.getMetaPackManifest(pack).packVersion();
        String retainedRevision = "0.0.1-previous";
        Path bundled = Path.of("src/main/resources/studio/metapack", pack);
        Path retained = root.resolve("retained.jar");
        try (ZipOutputStream jar = new ZipOutputStream(Files.newOutputStream(retained));
             java.util.stream.Stream<Path> resources = Files.walk(bundled)) {
            for (Path resource : resources.filter(Files::isRegularFile).toList()) {
                String name = bundled.relativize(resource).toString().replace('\\', '/');
                jar.putNextEntry(new ZipEntry("studio/metapack/" + pack + "/" + name));
                byte[] bytes = Files.readAllBytes(resource);
                if (name.equals("metapack.json")) {
                    bytes = new String(bytes, StandardCharsets.UTF_8).replace(installed, retainedRevision)
                            .getBytes(StandardCharsets.UTF_8);
                }
                jar.write(bytes);
                jar.closeEntry();
            }
        }
        Path packDirectory = root.resolve("packs");
        Path history = Files.createDirectories(packDirectory.resolve(".history").resolve(pack));
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(retained)));
        Path retainedJar = Files.move(retained, history.resolve(hash + ".jar"));

        Path source = project("source", pack);
        Path target = project("destination", pack);
        Path targetModel = target.resolve(ProjectArtifactRenderer.MODEL);
        String blank = Files.readString(targetModel);
        Module original = TestFixtures.getMyFirstModuleIkasanModule(pack,
                new ArrayList<>(List.of(TestFixtures.getEventGeneratingConsumerCustomConverterDevNullProducerFlow(pack))));
        Path archive = ComponentLibrary.inspectRevision(MetaPackArchive.open(retainedJar), () -> {
            assertThat(ComponentLibrary.getMetaPackManifest(pack).packVersion()).isEqualTo(retainedRevision);
            return PortableModuleBundle.export(source, original, root, () -> {});
        });

        assertThatThrownBy(() -> PortableModuleBundle.readBundle(archive)).hasMessageContaining(retainedRevision);
        assertThatThrownBy(() -> PortableModuleBundle.readBundle(archive, root.resolve("empty")))
                .isInstanceOfSatisfying(PortableModuleBundle.MissingRetainedRevisionException.class, missing -> {
                    assertThat(missing.pack()).isEqualTo(pack);
                    assertThat(missing.requiredRevision()).isEqualTo(retainedRevision);
                    assertThat(missing.installedRevision()).isEqualTo(installed);
                });
        Bundle bundle = PortableModuleBundle.readBundle(archive, packDirectory);
        assertThat(bundle.upgrade().previous()).isEqualTo(retainedRevision);
        assertThat(bundle.upgrade().installed()).isEqualTo(installed);
        assertThat(bundle.upgrade().changedGeneratedFiles()).contains(ProjectArtifactRenderer.MODEL);
        assertThat(ComponentLibrary.getMetaPackManifest(pack).packVersion()).isEqualTo(installed);
        Plan plan = PortableModuleBundle.prepare(target, bundle, bundle.identity());
        assertThat(plan.report()).contains(retainedRevision, installed, ProjectArtifactRenderer.MODEL);
        assertThat(Files.readString(targetModel)).isEqualTo(blank);
        PortableModuleBundle.apply(target, plan);
        String imported = Files.readString(targetModel);
        assertThat(imported).contains(installed).doesNotContain(retainedRevision);
        assertThat(ComponentIO.validatePersistedModuleJson(imported, "imported", false).getFlows()).hasSize(1);
    }

    @Test
    void importsActualCustomConverterAndRebasesFlowTestModule() throws Exception {
        Path source = project("source", "V5.1.0");
        Path target = project("destination", "V5.1.0");
        Flow flow = TestFixtures.getEventGeneratingConsumerCustomConverterDevNullProducerFlow("V5.1.0");
        Module module = TestFixtures.getMyFirstModuleIkasanModule("V5.1.0", new ArrayList<>(List.of(flow)));
        FlowElement converter = flow.getFlowElementsNoExternalEndPoints().stream()
                .filter(component -> "My Custom Converter".equals(component.getIdentity())).findFirst().orElseThrow();
        // A real Studio property edit normalises the implementation name to a Java class name.
        converter.setPropertyValue("userImplementedClassName", "MyConverter");
        String pkg = GeneratorUtils.getUserImplementedClassesPackageName(module, flow);
        String src = "jar/src/main/java/" + pkg.replace('.', '/') + "/";
        String implementation = FlowsUserImplementedComponentTemplate.create(pkg, module, flow, converter)
                .replace("throw new UnsupportedOperationException(\"Conversion has not been implemented\");", "return new Bean().length(payload);");
        write(source, src + "MyConverter.java", implementation.getBytes(StandardCharsets.UTF_8));
        write(source, src + "Bean.java", ("package " + pkg + "; public class Bean { public int length(String text) { return text.length(); } }").getBytes(StandardCharsets.UTF_8));
        write(source, "user-flow-tests/pom.xml", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <parent><groupId>org.example</groupId><artifactId>source</artifactId><version>1.0-SNAPSHOT</version></parent>
                <artifactId>user-flow-tests</artifactId>
                <dependencies>
                <dependency><groupId>org.example</groupId><artifactId>source-jar</artifactId><version>1.0-SNAPSHOT</version><scope>test</scope></dependency>
                <dependency><groupId>junit</groupId><artifactId>junit</artifactId><version>4.13.2</version><scope>test</scope></dependency>
                </dependencies>
                </project>
                """.getBytes(StandardCharsets.UTF_8));
        String test = """
                package org.example;
                public class BeanTest {
                    @org.junit.Test public void convertsText() throws Exception {
                        org.junit.Assert.assertEquals(Integer.valueOf(5), new %s.MyConverter().convert("hello"));
                    }
                }
                """.formatted(pkg);
        write(source, "user-flow-tests/src/test/java/org/example/BeanTest.java", test.getBytes(StandardCharsets.UTF_8));
        Bundle bundle = PortableModuleBundle.readBundle(PortableModuleBundle.export(source, module, root, () -> {}));
        assertThatThrownBy(() -> PortableModuleBundle.prepare(target, bundle, new Identity("Destination", "org.example.changed", "18080", "18081", "18082")))
                .hasMessageContaining("original application package");
        Plan plan = PortableModuleBundle.prepare(target, bundle, new Identity("Destination", module.getApplicationPackageName(), "18080", "18081", "18082"));
        PortableModuleBundle.apply(target, plan);
        assertThat(Files.readString(target.resolve(src + "MyConverter.java"))).isEqualTo(implementation);
        assertThat(Files.readString(target.resolve("user-flow-tests/pom.xml"))).contains("<artifactId>destination</artifactId>", "destination-jar", "maven-surefire-plugin").doesNotContain("source-jar", "<artifactId>source</artifactId>");
        assertThat(Files.readString(target.resolve("pom.xml"))).contains("<module>user-flow-tests</module>").doesNotContain("source-jar");
        assertThat(Files.readString(target.resolve("user-flow-tests/src/test/java/org/example/BeanTest.java"))).isEqualTo(test);
        String destination = System.getenv("STUDIO_PORTABLE_SMOKE_EXPORT");
        if (destination != null) {
            Path output = Path.of(destination);
            try (java.util.stream.Stream<Path> paths = Files.walk(target)) {
                for (Path path : paths.toList()) {
                    Path relative = target.relativize(path);
                    if (relative.startsWith(".ikasan-studio")) continue;
                    Path to = output.resolve(relative);
                    if (Files.isDirectory(path)) Files.createDirectories(to);
                    else Files.copy(path, to);
                }
            }
        }
    }

    @Test
    void excludesProjectCreationMetadataAndAcceptsOlderArchivesWithoutOverwritingDestination() throws Exception {
        Path source = project("source", "V5.1.0");
        Path destination = project("destination", "V5.1.0");
        Module module = TestFixtures.getMyFirstModuleIkasanModule("V5.1.0", new ArrayList<>());
        String archetype = "user/src/main/resources/META-INF/maven/archetype.xml";
        String metadata = "user/src/main/resources/META-INF/maven/archetype-metadata.xml";
        String ordinary = "user/src/main/resources/META-INF/maven/custom.xml";
        String ordinarySimilar = "user/src/main/resources/archetype-resources-extra/pom.xml";
        List<String> scaffold = List.of(archetype, metadata,
                "user/src/main/resources/archetype-resources/pom.xml",
                "user/src/main/resources/archetype-resources/src/main/java/App.java",
                "user/src/main/resources/archetype-resources/src/test/java/AppTest.java");
        for (String path : scaffold) {
            write(source, "jar/" + path.substring(5), new byte[]{1});
            write(destination, "jar/" + path.substring(5), new byte[]{2});
        }
        write(source, "jar/" + ordinary.substring(5), new byte[]{3});
        write(source, "jar/" + ordinarySimilar.substring(5), new byte[]{4});
        Path exported = PortableModuleBundle.export(source, module, root, () -> {});
        try (java.util.zip.ZipFile archive = new java.util.zip.ZipFile(exported.toFile())) {
            for (String path : scaffold) assertThat(archive.getEntry(path)).isNull();
            assertThat(archive.getEntry(ordinary)).isNotNull();
        }
        // Simulate the original exporter used on the VDI, which included these descriptors.
        Path legacy = root.resolve("older.ikasan.zip");
        try (java.util.zip.ZipInputStream input = new java.util.zip.ZipInputStream(Files.newInputStream(exported));
             ZipOutputStream output = new ZipOutputStream(Files.newOutputStream(legacy))) {
            ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                output.putNextEntry(new ZipEntry(entry.getName()));
                input.transferTo(output);
                output.closeEntry();
            }
            for (String path : scaffold) {
                output.putNextEntry(new ZipEntry(path));
                output.write(1);
                output.closeEntry();
            }
        }
        Bundle bundle = PortableModuleBundle.readBundle(legacy);
        assertThat(bundle.userFiles()).contains(ordinary, ordinarySimilar).doesNotContainAnyElementsOf(scaffold);
        Identity identity = new Identity("Destination", "org.example.destination", "18080", "18081", "18082");
        Plan plan = PortableModuleBundle.prepare(destination, bundle, identity);
        assertThat(plan.report()).contains("archetype metadata", "destination metadata is preserved");
        assertThat(plan.changes()).noneMatch(change -> scaffold.contains(change.path().replaceFirst("^jar/", "user/")));
        PortableModuleBundle.apply(destination, plan);
        for (String path : scaffold) assertThat(Files.readAllBytes(destination.resolve("jar/" + path.substring(5)))).isEqualTo(new byte[]{2});
        assertThat(Files.readAllBytes(destination.resolve("jar/" + ordinarySimilar.substring(5)))).isEqualTo(new byte[]{4});
        assertThat(Files.readAllBytes(destination.resolve("jar/" + ordinary.substring(5)))).isEqualTo(new byte[]{3});
    }

    @Test
    void rejectsConflictAndStalePreviewWithoutChangingDestination() throws Exception {
        Path source = project("projectA", "V5.1.0");
        Path target = project("projectB", "V5.1.0");
        Module module = TestFixtures.getMyFirstModuleIkasanModule("V5.1.0", new ArrayList<>());
        String relative = "jar/src/main/resources/data.bin";
        write(source, relative, new byte[]{1});
        Bundle bundle = PortableModuleBundle.readBundle(PortableModuleBundle.export(source, module, root, () -> {}));
        write(target, relative, new byte[]{2});
        Identity identity = new Identity("Project B", "org.example.projectB", "19080", "19081", "19082");
        assertThatThrownBy(() -> PortableModuleBundle.prepare(target, bundle, identity)).hasMessageContaining("overwrite");
        Files.delete(target.resolve(relative));
        Plan plan = PortableModuleBundle.prepare(target, bundle, identity);
        write(target, relative, new byte[]{3});
        assertThatThrownBy(() -> PortableModuleBundle.apply(target, plan)).hasMessageContaining("changed after preview");
        assertThat(Files.readAllBytes(target.resolve(relative))).isEqualTo(new byte[]{3});
        assertThat(Files.readString(target.resolve(ProjectArtifactRenderer.MODEL))).isEqualTo(plan.blankModel());
    }

    @Test
    void importsLegacySourceIntoNestedTargetAndRejectsDifferentPack() throws Exception {
        Path legacy = Files.createDirectory(root.resolve("legacy"));
        Path nested = project("destination", "V5.1.0");
        Path incompatible = project("incompatible", "V4.1.6");
        Module module = TestFixtures.getMyFirstModuleIkasanModule("V5.1.0", new ArrayList<>());
        Files.writeString(legacy.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion><groupId>org.example</groupId>
                <artifactId>legacy</artifactId><version>1.0-SNAPSHOT</version><packaging>pom</packaging>
                <modules><module>user</module><module>generated</module></modules></project>
                """);
        for (String child : List.of("user", "generated")) {
            write(legacy, child + "/pom.xml", ("""
                    <project xmlns="http://maven.apache.org/POM/4.0.0">
                    <modelVersion>4.0.0</modelVersion>
                    <parent><groupId>org.example</groupId><artifactId>legacy</artifactId><version>1.0-SNAPSHOT</version></parent>
                    <artifactId>%s</artifactId></project>
                    """.formatted(child)).getBytes(StandardCharsets.UTF_8));
        }
        write(legacy, "user/src/main/resources/fixture.txt", new byte[]{1, 2, 3});
        Bundle bundle = PortableModuleBundle.readBundle(PortableModuleBundle.export(legacy, module, root, () -> {}));
        Identity identity = new Identity("Destination", "org.example.destination", "18080", "18081", "18082");
        assertThat(bundle.canChangePackage()).isTrue();
        assertThatThrownBy(() -> PortableModuleBundle.prepare(incompatible, bundle, identity))
                .hasMessageContaining("V5.1.0");
        Plan plan = PortableModuleBundle.prepare(nested, bundle, identity);
        PortableModuleBundle.apply(nested, plan);
        assertThat(Files.readAllBytes(nested.resolve("jar/src/main/resources/fixture.txt"))).isEqualTo(new byte[]{1, 2, 3});
        assertThat(plan.module().getApplicationPackageName()).isEqualTo("org.example.destination");
        assertThat(nested.resolve("user")).doesNotExist();
    }

    @Test
    void importWriteFailureRollsBackUserResourcesAndPom() throws Exception {
        Path workspace = project("target", "V5.1.0");
        String pomPath = "jar/pom.xml";
        byte[] original = Files.readAllBytes(workspace.resolve(pomPath));
        String resource = "jar/src/main/resources/file.bin";
        write(workspace, "jar/src/main/resources/not-directory", new byte[]{9});
        org.ikasan.studio.core.migration.MigrationWorkspace.Change first =
                org.ikasan.studio.core.migration.MigrationWorkspace.prepareModuleImportChange(workspace, pomPath, new byte[]{1});
        org.ikasan.studio.core.migration.MigrationWorkspace.Change second =
                org.ikasan.studio.core.migration.MigrationWorkspace.prepareModuleImportChange(workspace, resource, new byte[]{2});
        org.ikasan.studio.core.migration.MigrationWorkspace.Change failure =
                org.ikasan.studio.core.migration.MigrationWorkspace.prepareModuleImportChange(workspace,
                        "jar/src/main/resources/not-directory/child", new byte[]{3});
        assertThatThrownBy(() -> org.ikasan.studio.core.migration.MigrationWorkspace.commitModuleImport(workspace,
                List.of(first, second, failure), "test")).hasMessageContaining("restoring original files");
        assertThat(Files.readAllBytes(workspace.resolve(pomPath))).isEqualTo(original);
        assertThat(workspace.resolve(resource)).doesNotExist();
        assertThat(Files.readAllBytes(workspace.resolve("jar/src/main/resources/not-directory"))).isEqualTo(new byte[]{9});
    }

    @Test
    void rejectsUnrecognisedArchiveEntriesBeforeWriting() throws Exception {
        Path archive = root.resolve("invalid.ikasan.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
            zip.putNextEntry(new ZipEntry("generated/ignored.txt"));
            zip.write(1);
        }
        assertThatThrownBy(() -> PortableModuleBundle.readBundle(archive)).hasMessageContaining("Unsupported");
    }
}
