package org.ikasan.studio.testing.packs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.importer.SourceModuleImport;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowRoute;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.ExistingModuleAdoption;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Builder;
import org.ikasan.studio.core.project.ExistingModuleAdoption.DiscoveredFlow;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Discovery;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Preview;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Request;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExistingModuleAdoptionTest {
    @TempDir Path root;
    private static final String PACK = "V4.1.6";
    private static final String ORIGINAL = "jar/src/main/java/legacy/Orders.java";
    private static final String FLOW = "generated/src/main/java/org/ikasan/studio/boot/flow/orders/Orders.java";
    private static final String SOURCE = """
            package legacy;
            import org.springframework.context.annotation.Bean;
            import org.springframework.context.annotation.Configuration;
            import org.ikasan.spec.flow.Flow;
            @Configuration
            public class Orders {
                @org.springframework.beans.factory.annotation.Autowired
                private org.ikasan.builder.BuilderFactory builderFactory;
                @Bean public Flow orders() {
                    return builderFactory.getModuleBuilder("orders").getFlowBuilder("Orders")
                        .consumer("Receive", builderFactory.getComponentBuilder().eventGeneratingConsumer().build())
                        .producer("Send", builderFactory.getComponentBuilder().devNullProducer().build()).build();
                }
            }
            """;
    private void write(String path, String text) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    private String fixture(String... additionalFlows) throws Exception {
        write("pom.xml", """
                <project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>orders-parent</artifactId>
                <version>1.0</version><packaging>pom</packaging><modules><module>jar</module></modules></project>""");
        write("jar/pom.xml", """
                <project><modelVersion>4.0.0</modelVersion>
                <parent><groupId>example</groupId><artifactId>orders-parent</artifactId><version>1.0</version></parent>
                <artifactId>orders</artifactId><properties><custom>keep</custom></properties></project>""");
        write(ORIGINAL, SOURCE);
        write("config/orders.properties", "module.name=orders\nflag=${local.flag}\n");
        write("jar/src/test/resources/orders-override.properties", "local.flag=false\n");
        write("distribution/distribution.xml", "<assembly><!--custom--></assembly>");
        write("bin/run.sh", "# custom");
        List<Flow> flows = new ArrayList<>();
        flows.add(sampleFlow("Orders"));
        for (String name : additionalFlows) flows.add(sampleFlow(name));
        Module module = TestFixtures.getMyFirstModuleIkasanModule(PACK, flows);
        module.setName("orders");
        return ModelTemplate.create(module);
    }

    private Flow sampleFlow(String name) throws Exception {
        Flow flow = TestFixtures.getUnbuiltFlow(PACK).name(name).consumer(TestFixtures.getEventGeneratingConsumer(PACK)).build();
        flow.setFlowRoute(FlowRoute.flowRouteBuilder().flow(flow)
                .flowElements(new ArrayList<>(List.of(TestFixtures.getDevNullProducer(PACK)))).build());
        return flow;
    }

    @Test void discoveryKeepsUnmappedAndAmbiguousEvidenceSeparateFromOwnership() throws Exception {
        fixture();
        write("jar/src/main/java/legacy/Other.java", SOURCE.replace("class Orders", "class Other"));
        write("jar/src/main/java/legacy/More.java", SOURCE.replace("class Orders", "class More")
                .replace("\"Orders\"", "\"Extra\""));
        String metadata = """
                {"name":"orders","ikasanVersion":"2.7","flows":[
                  {"name":"Orders","consumer":{"componentName":"Input"},"flowElements":[
                    {"componentName":"Audit","componentType":"Broker","implementingClass":"example.Unknown"}]},
                  {"name":"orders","consumer":{"componentName":"Another"},"flowElements":[]}]}
                """;
        Discovery result = ExistingModuleAdoption.discover(root, metadata, () -> { });
        assertThat(result.flows()).extracting(DiscoveredFlow::name).containsExactly("Orders", "orders", "Extra");
        assertThat(result.flows().get(0).candidates()).extracting(Builder::configuration)
                .containsExactly("legacy.Orders", "legacy.Other");
        assertThat(result.flows().get(0).components().get(1).implementation()).isEqualTo("example.Unknown");
        assertThat(result.flows().get(1).candidates()).isEmpty();
        assertThat(result.flows().get(2).components()).isEmpty();
        assertThat(result.flows().get(2).candidates()).hasSize(1);
        assertThatThrownBy(() -> ExistingModuleAdoption.discover(root, metadata.replace("\"Another\"", "42"), () -> { }))
                .hasMessageContaining("componentName");
        assertThatThrownBy(() -> ExistingModuleAdoption.discover(root, metadata + "{}", () -> { }))
                .hasMessageContaining("one JSON document");
        assertThatThrownBy(() -> ExistingModuleAdoption.discover(root, null, () -> { throw new CancellationException(); }))
                .isInstanceOf(CancellationException.class);
        assertThat(root.resolve("generated")).doesNotExist();
        assertThat(root.resolve(StudioProjectLayout.COMMON)).doesNotExist();
    }

    @Test void preservesTheOriginalBuildThroughPromotionAndOfflineRendering() throws Exception {
        String json = fixture();
        String parent = Files.readString(root.resolve("pom.xml"));
        String existing = Files.readString(root.resolve("jar/pom.xml"))
                .replace("</properties>", "<maven.compiler.release>${team.java}</maven.compiler.release></properties>")
                .replace("</project>", """
                        <dependencies><dependency><groupId>org.ikasan</groupId><artifactId>ikasan-test</artifactId>
                        <version>${team.version}</version><scope>test</scope></dependency></dependencies>
                        <build><plugins><plugin><groupId>org.apache.maven.plugins</groupId>
                        <artifactId>maven-surefire-plugin</artifactId><version>3.5.2</version>
                        <configuration><includes><include>**/*Spec.java</include></includes></configuration>
                        </plugin></plugins></build></project>""");
        write("jar/pom.xml", existing);
        String test = "jar/src/test/java/legacy/OrdersSpec.java";
        write(test, "package legacy; public class OrdersSpec {}");
        Preview initial = ExistingModuleAdoption.prepare(root, new Request(json, Set.of(), List.of(), false), () -> { });
        assertThat(initial.writes().changes()).noneMatch(c -> c.path().startsWith("jar/src/"));
        assertThat(initial.findings()).anyMatch(note -> note.contains("ikasan-eip-standalone"));
        ExistingModuleAdoption.apply(root, initial, () -> { });
        assertThat(ApplicationLayout.read(root).preservePom()).isTrue();
        String pom = Files.readString(root.resolve("jar/pom.xml"));
        assertThat(pom).contains("studio-generated", "${team.java}", "${team.version}", "**/*Spec.java", "3.5.2")
                .doesNotContain("ikasan-eip-standalone-bom", "maven-compiler-plugin", "<version.ikasan>");
        write("jar/pom.xml", pom + "\n<!-- developer edit -->\n");
        String current = Files.readString(root.resolve("jar/pom.xml"));
        String saved = Files.readString(root.resolve(ProjectArtifactRenderer.MODEL));
        Preview transfer = ExistingModuleAdoption.prepare(root,
                new Request(saved, Set.of("Orders"), List.of(), false, false), () -> { });
        assertThat(transfer.writes().changes()).noneMatch(c -> c.path().equals("jar/pom.xml"));
        ExistingModuleAdoption.apply(root, transfer, () -> { });
        assertThat(Files.readString(root.resolve("jar/pom.xml"))).isEqualTo(current);
        Module module = ComponentIO.validatePersistedModuleJson(saved, "adopted", false);
        assertThat(ProjectArtifactRenderer.render(root, module).get("jar/pom.xml")).isEqualTo(current);
        assertThat(Files.readString(root.resolve("pom.xml"))).isEqualTo(parent);
        assertThat(Files.readString(root.resolve(test))).isEqualTo("package legacy; public class OrdersSpec {}");
    }

    @Test void canExplicitlyRequestPackMavenSettingsAndRejectsInvalidProtection() throws Exception {
        Preview preview = ExistingModuleAdoption.prepare(root, new Request(fixture(), Set.of(), List.of(), false, false), () -> { });
        ExistingModuleAdoption.apply(root, preview, () -> { });
        assertThat(Files.readString(root.resolve("jar/pom.xml"))).contains("ikasan-eip-standalone-bom", "maven-compiler-plugin");
        assertThat(ApplicationLayout.read(root).preservePom()).isFalse();
        write(StudioProjectLayout.COMMON, Files.readString(root.resolve(StudioProjectLayout.COMMON))
                .replace("preservePom=false", "preservePom=tru"));
        assertThatThrownBy(() -> ApplicationLayout.read(root)).hasMessageContaining("preservePom");
    }

    @Test void initialIntegrationOnlyInsertsIntoTheActiveBuildAndKeepsCommentsAndWindowsLineEndings() throws Exception {
        String json = fixture();
        String profile = "<profiles><profile><id>other</id><build><plugins/></build></profile></profiles>";
        String existing = Files.readString(root.resolve("jar/pom.xml")).replace("</project>", """
                <!-- Team settings. Preserve this comment and the literal </build> here. -->
                <build>
                  <resources><resource><directory>custom</directory><filtering>true</filtering></resource></resources>
                  <plugins>
                    <plugin>
                      <groupId>org.codehaus.mojo</groupId><artifactId>build-helper-maven-plugin</artifactId>
                      <version>3.6.0</version>
                      <executions><execution><id>own</id><phase>compile</phase></execution></executions>
                    </plugin>
                    <plugin>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-maven-plugin</artifactId>
                      <configuration/>
                    </plugin>
                  </plugins>
                </build>
                """ + profile + "\n</project>\n").replace("\n", "\r\n");
        write("jar/pom.xml", existing);
        write("jar/src/main/java/legacy/Boot.java", """
                package legacy;
                @org.springframework.boot.autoconfigure.SpringBootApplication
                public class Boot { public static void main(String[] args) {} }
                """);
        Preview initial = ExistingModuleAdoption.prepare(root, new Request(json, Set.of(), List.of(), false), () -> { });
        ExistingModuleAdoption.apply(root, initial, () -> { });
        String integrated = Files.readString(root.resolve("jar/pom.xml"));
        assertThat(integrated).startsWith(existing.substring(0, existing.indexOf("</resources>")))
                .endsWith(profile + "\r\n</project>\r\n")
                .contains("<version>3.6.0</version>", "<id>own</id><phase>compile</phase>", "<mainClass>legacy.Boot</mainClass>")
                .containsOnlyOnce("build-helper-maven-plugin").containsOnlyOnce("<id>studio-generated</id>");
        assertThat(integrated.replace("\r\n", "")).doesNotContain("\n");
    }

    @Test void delegatesOriginalThenPromotesFromSavedModelWithoutReplacingLegacySources() throws Exception {
        String json = fixture();
        Preview plan = ExistingModuleAdoption.prepare(root, new Request(json, Set.of(), List.of(), true), () -> { });
        assertThat(plan.inspection().rows().get(0).original().bean()).isEqualTo("orders");
        assertThat(root.resolve("generated")).doesNotExist();
        String originalPom = Files.readString(root.resolve("jar/pom.xml"));
        Path backup = ExistingModuleAdoption.apply(root, plan, () -> { });
        assertThat(Files.readString(root.resolve("ikasan-studio.properties"))).contains("ownership=adopted");
        assertThat(root.resolve("ikasan-studio-flow-owners.json")).isRegularFile();
        assertThat(root.resolve(StudioProjectLayout.LEGACY_ADOPTION)).doesNotExist();
        assertThat(Files.readString(backup.resolve("original/jar/pom.xml"))).isEqualTo(originalPom);
        assertThat(Files.readString(root.resolve("jar/pom.xml"))).contains("<custom>keep</custom>", "../generated/src/main/java");
        assertThat(StudioProjectLayout.managedDistribution(root)).isFalse();
        assertThat(Files.readString(root.resolve(FLOW))).contains("Import(legacy.Orders.class)", "Qualifier(\"orders\")")
                .doesNotContain("@Bean", "getFlowBuilder");
        assertThat(Files.readString(root.resolve("generated/src/main/resources/application.properties")))
                .contains("optional:file:./config/orders.properties").doesNotContain("studio-local.properties");
        String saved = Files.readString(root.resolve(ProjectArtifactRenderer.MODEL));
        Module model = ComponentIO.validatePersistedModuleJson(saved, "test", false);
        assertThat(ProjectArtifactRenderer.render(root, model).get(FLOW)).isEqualTo(Files.readString(root.resolve(FLOW)));
        assertThat(SourceModuleImport.analyse(root.resolve("jar"), root, () -> { }).files())
                .allMatch(f -> f.destination().startsWith("jar/src/"));
        Preview promotion = ExistingModuleAdoption.prepare(root, new Request(saved, Set.of("Orders"), List.of(), true), () -> { });
        ExistingModuleAdoption.apply(root, promotion, () -> { });
        assertThat(FlowOwnership.read(root).original()).isEmpty();
        assertThat(Files.readString(root.resolve(FLOW))).contains("getFlowBuilder").doesNotContain("legacy.Orders.class");
        assertThat(Files.readString(root.resolve(ORIGINAL))).isEqualTo(SOURCE);
        assertThat(Files.readString(root.resolve("distribution/distribution.xml"))).contains("custom");
        assertThat(Files.readString(root.resolve("bin/run.sh"))).isEqualTo("# custom");
        assertThat(Files.readString(root.resolve("jar/src/test/resources/orders-override.properties"))).isEqualTo("local.flag=false\n");
        assertThat(Files.readString(root.resolve("config/orders.properties"))).contains("${local.flag}");
    }

    @Test void legacyAdoptionKeepsItsOriginalOwnershipPathWhenPromotingAFlow() throws Exception {
        Preview initial = ExistingModuleAdoption.prepare(root, new Request(fixture(), Set.of(), List.of(), true), () -> { });
        ExistingModuleAdoption.apply(root, initial, () -> { });
        Files.move(root.resolve(StudioProjectLayout.ADOPTION), root.resolve(StudioProjectLayout.LEGACY_ADOPTION));
        Files.delete(root.resolve(StudioProjectLayout.COMMON));
        Files.writeString(root.resolve(StudioProjectLayout.LEGACY_COMMON), "module=orders\nownership=adopted\n");
        assertThat(FlowOwnership.read(root).original()).isNotEmpty();
        String saved = Files.readString(root.resolve(ProjectArtifactRenderer.MODEL));
        Preview promotion = ExistingModuleAdoption.prepare(root, new Request(saved, Set.of("Orders"), List.of(), true), () -> { });
        ExistingModuleAdoption.apply(root, promotion, () -> { });
        assertThat(FlowOwnership.read(root).original()).isEmpty();
        assertThat(root.resolve(StudioProjectLayout.ADOPTION)).doesNotExist();
        assertThat(root.resolve(StudioProjectLayout.COMMON)).doesNotExist();
    }

    @Test void seedsLocalPersistenceOnlyWhenTheModuleHasNoTestOverrides() throws Exception {
        String json = fixture();
        Path overrides = root.resolve("jar/src/test/resources/orders-override.properties");
        Files.delete(overrides);
        Preview plan = ExistingModuleAdoption.prepare(root, new Request(json, Set.of(), List.of(), true), () -> { });
        ExistingModuleAdoption.apply(root, plan, () -> { });
        assertThat(Files.readString(overrides)).contains("persistence.dir=./jar/persistence");
        assertThat(Files.readAllLines(root.resolve(".gitignore"))).contains("/jar/persistence/");
        assertThat(root.resolve("jar/persistence")).doesNotExist();
    }

    @Test void rejectsStaleInputsAndCancellationRestoresThePom() throws Exception {
        Request request = new Request(fixture(), Set.of(), List.of(), true);
        Preview plan = ExistingModuleAdoption.prepare(root, request, () -> { });
        write(ORIGINAL, SOURCE + "\n// developer edit");
        assertThatThrownBy(() -> ExistingModuleAdoption.apply(root, plan, () -> { })).hasMessageContaining("changed");
        assertThat(root.resolve("generated")).doesNotExist();
        write(ORIGINAL, SOURCE);
        AtomicInteger afterWrites = new AtomicInteger();
        assertThatThrownBy(() -> ExistingModuleAdoption.apply(root, plan, () -> {
            if (Files.exists(root.resolve(StudioProjectLayout.ADOPTION)) && afterWrites.incrementAndGet() == 5)
                throw new CancellationException();
        })).isInstanceOf(IOException.class).hasRootCauseInstanceOf(CancellationException.class);
        assertThat(root.resolve(StudioProjectLayout.COMMON)).doesNotExist();
        assertThat(Files.readString(root.resolve("jar/pom.xml"))).doesNotContain("studio-generated");
        assertThat(Files.readString(root.resolve(ORIGINAL))).isEqualTo(SOURCE);
        ExistingModuleAdoption.apply(root, plan, () -> { });
        assertThat(root.resolve(ProjectArtifactRenderer.MODEL)).isRegularFile();
    }

    @Test
    @EnabledIfSystemProperty(named = "studioDistributionMaven", matches = "V4.1.6")
    void buildsDelegatedAndPromotedFlowInTheExistingReactor() throws Exception {
        String json = fixture("Audit");
        write("jar/src/main/java/legacy/Audit.java", SOURCE.replace("Orders", "Audit").replace("orders()", "audit()"));
        write("jar/pom.xml", Files.readString(root.resolve("jar/pom.xml")).replace("</properties></project>", """
                  <maven.compiler.source>17</maven.compiler.source><maven.compiler.target>17</maven.compiler.target>
                </properties>
                <dependencyManagement><dependencies><dependency>
                  <groupId>org.ikasan</groupId><artifactId>ikasan-eip-standalone-bom</artifactId>
                  <version>4.1.6</version><type>pom</type><scope>import</scope>
                </dependency></dependencies></dependencyManagement>
                <build><plugins>
                  <plugin><artifactId>maven-compiler-plugin</artifactId><version>3.8.0</version></plugin>
                  <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.2.5</version></plugin>
                </plugins></build>
                <dependencies>
                  <dependency><groupId>org.ikasan</groupId><artifactId>ikasan-eip-standalone</artifactId></dependency>
                  <dependency><groupId>org.ikasan</groupId><artifactId>ikasan-h2-standalone-persistence</artifactId></dependency>
                  <dependency><groupId>org.ikasan</groupId><artifactId>ikasan-test-endpoint</artifactId></dependency>
                  <dependency><groupId>junit</groupId><artifactId>junit</artifactId><version>4.13.2</version><scope>test</scope></dependency>
                  <dependency><groupId>org.mockito</groupId><artifactId>mockito-core</artifactId><version>3.12.4</version><scope>test</scope></dependency>
                </dependencies></project>"""));
        String legacyTest = "jar/src/test/java/legacy/OrdersTest.java";
        String legacyTestSource = """
                package legacy;
                import org.ikasan.builder.BuilderFactory;
                import org.ikasan.spec.flow.Flow;
                import org.junit.Test;
                import org.springframework.context.annotation.AnnotationConfigApplicationContext;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Import;
                import static org.junit.Assert.*;
                import static org.mockito.Mockito.*;
                public class OrdersTest {
                    @Configuration @Import({Orders.class, Audit.class})
                    static class OriginalModule { }

                    @Test public void originalBuilderRegistersOrders() {
                        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
                            BuilderFactory factory = mock(BuilderFactory.class, RETURNS_DEEP_STUBS);
                            context.getBeanFactory().registerSingleton("builderFactory", factory);
                            context.register(OriginalModule.class);
                            context.refresh();
                            assertSame(context.getBean("orders", Flow.class), context.getBean(Orders.class).orders());
                            assertSame(context.getBean("audit", Flow.class), context.getBean(Audit.class).audit());
                            assertEquals(2, context.getBeansOfType(Flow.class).size());
                            verify(factory.getModuleBuilder("orders")).getFlowBuilder("Orders");
                        }
                    }
                }
                """;
        write(legacyTest, legacyTestSource);
        verifyReactor();
        write("jar/src/test/java/org/ikasan/studio/boot/OriginalFlowTest.java", """
                package org.ikasan.studio.boot;
                import org.ikasan.builder.BuilderFactory;
                import org.ikasan.spec.flow.Flow;
                import org.ikasan.studio.boot.flow.audit.Audit;
                import org.ikasan.studio.boot.flow.orders.Orders;
                import org.junit.Test;
                import org.springframework.context.annotation.AnnotationConfigApplicationContext;
                import static org.junit.Assert.*;
                import static org.mockito.Mockito.*;

                public class OriginalFlowTest {
                    @Test public void registersEachFlowOnceAndInjectsBothBuildersByType() throws Exception {
                        boolean delegated = Orders.class.isAnnotationPresent(org.springframework.context.annotation.Import.class);
                        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
                            context.getBeanFactory().registerSingleton("builderFactory", mock(BuilderFactory.class, RETURNS_DEEP_STUBS));
                            if (!delegated) {
                                // Only the promoted builder has its own component factory.
                                Class<?> factory = Orders.class.getDeclaredField("componentFactory").getType();
                                context.getBeanFactory().registerSingleton("componentFactory", mock(factory, RETURNS_DEEP_STUBS));
                            }
                            context.register(Orders.class, Audit.class);
                            context.refresh();
                            ModuleConfig module = new ModuleConfig();
                            context.getAutowireCapableBeanFactory().autowireBean(module);
                            assertSame(context.getBean(Orders.class), module.orders);
                            assertSame(context.getBean(Audit.class), module.audit);
                            assertEquals(2, context.getBeansOfType(Flow.class).size());
                            assertSame(context.getBean("audit", Flow.class), module.audit.getAudit());
                            assertSame(context.getBean(delegated ? "orders" : "getOrders", Flow.class), module.orders.getOrders());
                            assertEquals(delegated, context.containsBean("orders"));
                        }
                    }
                }
                """);
        for (Set<String> selected : List.of(Set.<String>of(), Set.of("Orders"))) {
            Preview preview = ExistingModuleAdoption.prepare(root, new Request(json, selected, List.of(), false), () -> { });
            ExistingModuleAdoption.apply(root, preview, () -> { });
            verifyReactor();
            assertThat(FlowOwnership.read(root).original()).containsKey("Audit").hasSize(2 - selected.size());
            assertThat(Files.readString(root.resolve(legacyTest))).isEqualTo(legacyTestSource);
            assertThat(root.resolve("jar/target/classes/org/ikasan/studio/boot/flow/orders/Orders.class")).isRegularFile();
            assertThat(root.resolve("jar/target/surefire-reports/TEST-org.ikasan.studio.boot.OriginalFlowTest.xml")).exists();
            json = Files.readString(root.resolve(ProjectArtifactRenderer.MODEL));
        }
    }

    private void verifyReactor() throws Exception {
        Path log = root.resolve("build.log");
        String executable = System.getProperty("os.name").startsWith("Windows") ? "mvn.cmd" : "mvn";
        ProcessBuilder builder = new ProcessBuilder(executable, "-B", "-ntp", "clean", "verify")
                .directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        String home = System.getProperty("studioDistributionJdk", "");
        if (!home.isBlank()) builder.environment().put("JAVA_HOME", home);
        Process process = builder.start();
        try {
            assertThat(process.waitFor(5, TimeUnit.MINUTES)).isTrue();
            assertThat(process.exitValue()).as(Files.readString(log)).isZero();
        } finally { process.destroyForcibly(); }
        assertThat(root.resolve("jar/target/classes/legacy/Orders.class")).isRegularFile();
        assertThat(Files.readString(root.resolve("jar/target/surefire-reports/TEST-legacy.OrdersTest.xml")))
                .contains("originalBuilderRegistersOrders").doesNotContain("<skipped");
    }

    @Test void matchesOnlyDeclaredReferenceVersionsAndRechecksPublicApiBeforeApplying() throws Exception {
        String json = fixture();
        write(ORIGINAL, SOURCE.replace("@Bean public", "@jakarta.annotation.Resource library.ExternalFactory factory;\n    @Bean public"));
        write("jar/pom.xml", Files.readString(root.resolve("jar/pom.xml")).replace("</project>", """
                <dependencies><dependency><groupId>example</groupId><artifactId>library</artifactId>
                <version>2.1</version></dependency></dependencies></project>"""));
        String library = """
                <project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>library</artifactId>
                <version>2.1</version></project>""";
        String java = "package library; public class ExternalFactory { public String create(String key) { return key; } }";
        String path = "reference/lib/src/main/java/library/ExternalFactory.java";
        write(path, java);
        write("reference/lib/pom.xml", library);
        Request request = new Request(json, Set.of(), List.of(root.resolve("reference")), true);
        Preview preview = ExistingModuleAdoption.prepare(root, request, () -> { });
        assertThat(preview.references()).singleElement().satisfies(evidence -> {
            assertThat(evidence.type()).isEqualTo("library.ExternalFactory");
            assertThat(evidence.versionMatches()).isTrue();
            assertThat(evidence.declarations()).containsExactly("String create(String key)");
        });
        assertThat(preview.findings()).anyMatch(note -> note.contains("factory") && note.contains("Orders.java:"));
        assertThat(preview.writes().changes()).noneMatch(file -> file.path().startsWith("reference/") || file.path().contains("ExternalFactory"));
        write(path, java.replace("create", "createOther"));
        assertThatThrownBy(() -> ExistingModuleAdoption.apply(root, preview, () -> { })).hasMessageContaining("changed");
        write("reference/lib/pom.xml", library.replace("2.1", "2.0"));
        Preview changed = ExistingModuleAdoption.prepare(root, request, () -> { });
        assertThat(changed.references().get(0).versionMatches()).isFalse();
        assertThat(root.resolve("generated")).doesNotExist();
    }

    @Test void protectsOriginalFlowsAndTheDeploymentWhenOwnershipIsLost() throws Exception {
        Preview preview = ExistingModuleAdoption.prepare(root, new Request(fixture(), Set.of(), List.of(), true), () -> { });
        ExistingModuleAdoption.apply(root, preview, () -> { });
        Module model = ComponentIO.validatePersistedModuleJson(Files.readString(root.resolve(ProjectArtifactRenderer.MODEL)), "saved", false);
        model.getFlows().get(0).setDescription("Edited original flow");
        assertThatThrownBy(() -> FlowOwnership.read(root).validate(model)).hasMessageContaining("Orders");
        Files.move(root.resolve(StudioProjectLayout.ADOPTION), root.resolve("saved-ownership.json"));
        assertThat(StudioProjectLayout.managedDistribution(root)).isFalse();
        assertThatThrownBy(() -> ProjectArtifactRenderer.render(root, model)).hasMessageContaining("flow-owners.json");
    }

    @Test void keepsTheOriginalBootLauncherWhenPackagingAnAdoptedApplication() throws Exception {
        String json = fixture();
        write("jar/src/main/java/legacy/Boot.java", """
                package legacy;
                @org.springframework.boot.autoconfigure.SpringBootApplication
                public class Boot { public static void main(String[] args) {} }
                """);
        write("jar/pom.xml", Files.readString(root.resolve("jar/pom.xml")).replace("</project>", """
                <build><plugins><plugin><groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-maven-plugin</artifactId></plugin></plugins></build></project>"""));
        Preview plan = ExistingModuleAdoption.prepare(root, new Request(json, Set.of(), List.of(), true), () -> { });
        ExistingModuleAdoption.apply(root, plan, () -> { });
        assertThat(Files.readString(root.resolve("jar/pom.xml"))).contains("<mainClass>legacy.Boot</mainClass>");
    }

    @Test void similarNamesFromDifferentLibrariesDoNotQualifyAsSpringOrIkasan() throws Exception {
        String json = fixture();
        for (String qualified : List.of("org.ikasan.spec.flow.Flow", "org.springframework.context.annotation.Bean",
                "org.springframework.context.annotation.Configuration")) {
            write(ORIGINAL, SOURCE.replace(qualified, "other" + qualified.substring(qualified.lastIndexOf('.'))));
            assertThat(ExistingModuleAdoption.inspect(root, json, () -> { }).rows().get(0).original()).isNull();
        }
    }

    @Test void ambiguousOrConditionalOwnerCannotBeSilentlyImported() throws Exception {
        String json = fixture();
        write(ORIGINAL, SOURCE.replace("@Bean public", "@Bean @org.springframework.context.annotation.Profile(\"dev\") public"));
        assertThatThrownBy(() -> ExistingModuleAdoption.prepare(root, new Request(json, Set.of(), List.of(), true), () -> { }))
                .hasMessageContaining("Orders");
        assertThat(root.resolve("generated")).doesNotExist();
    }
}
