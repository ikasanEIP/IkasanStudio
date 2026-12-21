package org.ikasan.studio.cli;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Base64;
import java.util.Map;
import java.util.stream.Stream;
import org.ikasan.studio.core.migration.MigrationWorkspace.Snapshot;
import org.ikasan.studio.core.migration.MigrationWorkspace;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class StudioMigrationCliTest {
    @TempDir Path project;
    private int run(String... args) { return StudioMigrationCli.run(args, System.out, System.err); }

    @Test void inspectsAnUnconfiguredReactorWithoutLoadingAPackOrWritingToTheCheckout() throws Exception {
        Path source = Files.createDirectories(project.resolve("jar/src/main/java/example")).resolve("Orders.java");
        Files.writeString(project.resolve("pom.xml"), "<project><modules><module>jar</module></modules></project>");
        Files.writeString(project.resolve("jar/pom.xml"), "<project><artifactId>orders-jar</artifactId></project>");
        String java = """
                package example;
                import org.springframework.context.annotation.*;
                import org.ikasan.spec.flow.Flow;
                @Configuration public class Orders {
                    @Bean public Flow orders() { return builder.getFlowBuilder("Orders").build(); }
                }
                """;
        Files.writeString(source, java);
        Path metadata = project.resolve("metadata.json");
        Files.writeString(metadata, """
                {"name":"orders","ikasanVersion":"unavailable","flows":[
                  {"name":"Orders","consumer":{"componentName":"Receive","componentType":"Consumer",
                    "implementingClass":"example.Unknown","configuration":{"password":"never-copy"}},
                    "flowElements":[]}]}
                """);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        String[] args = {"inspect-adoption", "--project", project.toString(), "--metadata", metadata.toString()};
        try (PrintStream out = new PrintStream(output)) {
            assertEquals(0, StudioMigrationCli.run(args, out, System.err));
            String report = output.toString();
            JsonNode result = new ObjectMapper().readTree(report);
            assertEquals(1, result.path("formatVersion").asInt());
            assertEquals("orders-jar", result.path("artifact").asText());
            assertEquals("example.Orders", result.at("/flows/0/candidates/0/configuration").asText());
            assertEquals("example.Unknown", result.at("/flows/0/components/0/implementation").asText());
            assertFalse(report.contains("never-copy"));
            assertFalse(report.contains(project.toString()));
            output.reset();
            assertEquals(0, StudioMigrationCli.run(args, out, System.err));
            assertEquals(report, output.toString());
            output.reset();
            assertEquals(0, StudioMigrationCli.run(new String[]{"inspect-adoption", "--project", project.toString()}, out, System.err));
            assertTrue(new ObjectMapper().readTree(output.toString()).path("runtimeModule").isNull());
        }
        assertEquals(1, run("inspect-adoption", "--project", project.toString(), "--output", project.toString()));
        assertEquals(java, Files.readString(source));
        try (Stream<Path> files = Files.walk(project)) {
            assertEquals(4, files.filter(Files::isRegularFile).count());
        }
    }

    @Test void writesHelpAndFailuresToSeparateStreams() {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        try (PrintStream out = new PrintStream(output); PrintStream err = new PrintStream(errors)) {
            assertEquals(0, StudioMigrationCli.run(new String[]{"--help"}, out, err));
            assertTrue(output.toString().contains("Studio migration CLI"));
            assertEquals("", errors.toString());
            output.reset();
            assertEquals(1, StudioMigrationCli.run(new String[]{"unknown"}, out, err));
            assertEquals("", output.toString());
            assertTrue(errors.toString().contains("Unknown command: unknown"));
        }
    }
    private Path setup() throws Exception {
        Files.createDirectories(project.resolve("generated/src/main/model"));
        Files.createDirectories(project.resolve("user/src"));
        Files.writeString(project.resolve("user/src/Keep.java"), "// developer implementation\n");
        Files.copy(Path.of("regression-tests/migration/baseline.json"), project.resolve("generated/src/main/model/model.json"));
        Files.copy(Path.of("regression-tests/migration/project/pom.xml"), project.resolve("pom.xml"));
        return project.resolve("preview.json");
    }
    private int preview(Path plan, String target) {
        return run("preview", "--project", project.toString(), "--to", target, "--plan", plan.toString());
    }
    @Test void validatesAndRendersWithoutChangingTheSourceProject(@TempDir Path previews) throws Exception {
        setup();
        Path model = project.resolve("generated/src/main/model/model.json");
        String before = Files.readString(model), pom = Files.readString(project.resolve("pom.xml"));
        assertEquals(0, run("validate", "--project", project.toString()));
        Path output = previews.resolve("rendered");
        assertEquals(0, run("render", "--project", project.toString(), "--output", output.toString()));
        assertTrue(Files.exists(output.resolve("generated/src/main/java/org/ikasan/studio/boot/Application.java")));
        assertTrue(Files.exists(output.resolve("pom.xml")));
        assertEquals(before, Files.readString(model)); assertEquals(pom, Files.readString(project.resolve("pom.xml")));
        assertEquals(1, run("render", "--project", project.toString(), "--output", output.toString()));
        assertEquals(1, run("render", "--project", project.toString(), "--output", project.resolve("preview").toString()));
        assertFalse(Files.exists(project.resolve("preview")));
        assertEquals(1, run("validate", "--project", project.toString(), "--to", "V4.1.6"));
        Path alias = previews.resolve("project-link");
        try { Files.createSymbolicLink(alias, project); }
        catch (UnsupportedOperationException | IOException | SecurityException unsupported) { return; }
        assertEquals(1, run("render", "--project", project.toString(), "--output", alias.resolve("via-link").toString()));
        assertFalse(Files.exists(project.resolve("via-link")));
    }

    @Test void nestedWorkspaceValidatesMigratesAndRestoresDeploymentSettings(@TempDir Path previews) throws Exception {
        Path plan = setup();
        Path application = Files.createDirectory(project.resolve("jar"));
        for (String name : new String[]{"generated", "user"}) Files.move(project.resolve(name), application.resolve(name));
        Files.writeString(application.resolve(".ikasan-studio-application"), "formatVersion=1\n");
        Path archetype = Path.of("ikasan-studio-ancillary/ikasan-studio-project-archetype/src/main/resources/archetype-resources");
        for (String name : new String[]{"pom.xml", "jar/pom.xml", "jar/generated/pom.xml", "jar/user/pom.xml", "distribution/pom.xml"}) {
            Path target = project.resolve(name);
            Files.createDirectories(target.getParent());
            Files.writeString(target, Files.readString((name.startsWith("jar/") ? Path.of("headless/studio-cli/src/test/resources/legacy-nested") : archetype).resolve(name)).replace("${groupId}", "org.example")
                    .replace("${rootArtifactId}", "nested").replace("${artifactId}", "nested").replace("${version}", "1.0-SNAPSHOT"));
        }
        assertEquals(0, run("validate", "--project", project.toString()));
        Path rendered = previews.resolve("rendered");
        assertEquals(0, run("render", "--project", project.toString(), "--output", rendered.toString()));
        assertTrue(Files.exists(rendered.resolve("jar/generated/src/main/java/org/ikasan/studio/boot/Application.java")));
        assertTrue(Files.readString(rendered.resolve("pom.xml")).contains("<module>jar</module>"));
        String original = Files.readString(project.resolve("pom.xml"));
        assertEquals(0, preview(plan, "V4.1.6"));
        assertEquals(0, run("apply", "--plan", plan.toString()));
        assertTrue(Files.readString(project.resolve("pom.xml")).contains("<version.ikasan>4.1.6</version.ikasan>"));
        assertTrue(Files.readString(application.resolve("generated/src/main/model/model.json")).contains("V4.1.6"));
        Snapshot snapshot = MigrationWorkspace.latest(project);
        MigrationWorkspace.commit(project, MigrationWorkspace.prepareRestore(project, snapshot), "restore");
        assertEquals(original, Files.readString(project.resolve("pom.xml")));
        assertEquals("// developer implementation\n", Files.readString(application.resolve("user/src/Keep.java")));
    }

    @Test void previewDoesNotMutateAndApplyUsesRecoveryTransaction() throws Exception {
        Path plan=setup(); String original=Files.readString(project.resolve("pom.xml"));
        assertEquals(0, preview(plan, "V4.1.6"));
        assertEquals(original, Files.readString(project.resolve("pom.xml")));
        assertFalse(Files.exists(project.resolve(MigrationWorkspace.HISTORY)));
        assertEquals(0, run("apply", "--plan", plan.toString()));
        assertTrue(Files.readString(project.resolve("generated/src/main/model/model.json")).contains("V4.1.6"));
        assertEquals("// developer implementation\n", Files.readString(project.resolve("user/src/Keep.java")));
        assertTrue(MigrationWorkspace.latest(project).committed());
        assertEquals(1, run("apply", "--plan", plan.toString()));
    }
    @Test void optInImportsAreReviewedAppliedAndRestorable() throws Exception {
        Path plan = setup();
        Path source = project.resolve("user/src/main/java/example/Converter.java");
        Files.createDirectories(source.getParent());
        String original = "import javax.jms.Message;\r\nclass Converter {}\r\n";
        Files.writeString(source, original);
        Path test = project.resolve("user/src/test/java/ExampleTest.java");
        Files.createDirectories(test.getParent()); Files.writeString(test, original);
        assertEquals(0, run("preview", "--project", project.toString(), "--to", "V4.1.6", "--plan", plan.toString(), "--update-user-imports", "true"));
        assertEquals(original, Files.readString(source));
        assertTrue(Files.readString(Path.of(plan+".diff")).contains("+import jakarta.jms.Message;"));
        assertEquals(0, run("apply", "--plan", plan.toString()));
        assertEquals(original.replace("javax.jms", "jakarta.jms"), Files.readString(source));
        assertEquals(original, Files.readString(test));
        Snapshot snapshot = MigrationWorkspace.latest(project);
        MigrationWorkspace.commit(project, MigrationWorkspace.prepareRestore(project, snapshot), "restore");
        assertEquals(original, Files.readString(source));
    }

    @Test void importsRemainUnchangedWithoutOptIn() throws Exception {
        Path plan = setup();
        Path source = project.resolve("user/src/main/java/Converter.java");
        Files.createDirectories(source.getParent()); Files.writeString(source, "import javax.jms.Message;\n");
        assertEquals(0, preview(plan, "V4.1.6"));
        assertEquals(0, run("apply", "--plan", plan.toString()));
        assertEquals("import javax.jms.Message;\n", Files.readString(source));
    }

    @Test void rejectsStalePomAndLeavesModelUnchanged() throws Exception {
        Path plan=setup(); assertEquals(0, preview(plan,"V4.1.6"));
        Files.writeString(project.resolve("pom.xml"), "<!-- edited -->\n", StandardOpenOption.APPEND);
        assertEquals(1, run("apply", "--plan", plan.toString()));
        assertTrue(Files.readString(project.resolve("generated/src/main/model/model.json")).contains("V3.3.9"));
        assertFalse(Files.exists(project.resolve(MigrationWorkspace.HISTORY)));
    }
    @Test void rejectsChangedDeveloperFilesAndUnsupportedVersion() throws Exception {
        Path plan=setup(); assertEquals(2, preview(plan,"V5.0.0")); assertFalse(Files.exists(plan));
        assertEquals(0, preview(plan,"V4.1.6"));
        Files.writeString(project.resolve("user/src/Keep.java"), "// changed\n");
        assertEquals(1, run("apply", "--plan", plan.toString()));
    }
    @Test void allowsRenderedJsonKeyOrdering() throws Exception {
        Path plan=setup(); assertEquals(0, preview(plan,"V4.1.6"));
        ObjectMapper json=StudioJson.newObjectMapper();
        JsonNode tree=json.readTree(Files.readString(plan));
        for(JsonNode change:tree.path("changes")) {
            if (change.path("path").asText().endsWith("component-catalogue.json")) {
                String text=new String(Base64.getDecoder().decode(change.path("after").asText()), StandardCharsets.UTF_8);
                byte[] sorted=json.writer().with(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
                        .writeValueAsBytes(json.readValue(text, Map.class));
                ((ObjectNode)change).put("after", Base64.getEncoder().encodeToString(sorted));
            }
        }
        Files.writeString(plan,json.writeValueAsString(tree));
        assertEquals(0,run("apply","--plan",plan.toString()));
    }
    @Test void rejectsTamperedPreviewAndExistingDestination() throws Exception {
        Path plan=setup(); assertEquals(0, preview(plan,"V4.1.6"));
        assertEquals(1, preview(plan,"V4.1.6"));
        Files.writeString(plan, Files.readString(plan).replace("generated/src/main/resources/application.properties", "user/src/Keep.java"));
        assertEquals(1, run("apply", "--plan", plan.toString()));
        assertEquals("// developer implementation\n", Files.readString(project.resolve("user/src/Keep.java")));
    }
}
