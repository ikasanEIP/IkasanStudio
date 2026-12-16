package org.ikasan.studio.core.generator;

import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.Optional;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;

/** Explicitly generated, frozen verification; ordinary application generation never calls this renderer. */
public final class GeneratedVerification {
    public static final String DIRECTORY = "generated/src/test";
    public record Bundle(String rootPom, String originalApplicationPom, String applicationPom, Map<String, String> files) { }
    private GeneratedVerification() { }

    public static Bundle render(Module module, String modelJson, String parentXml, String applicationXml) throws Exception {
        if (module.getFlows().isEmpty()) throw new IllegalArgumentException("Add a flow before generating verification");
        MavenXpp3Reader reader = new MavenXpp3Reader();
        Model parent = reader.read(new StringReader(parentXml));
        Model application = reader.read(new StringReader(applicationXml));
        if (!"pom".equals(parent.getPackaging()) || IkasanPomModel.groupId(parent) == null || IkasanPomModel.version(parent) == null)
            throw new IllegalArgumentException("Expected a Studio parent Maven POM");
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("groupId", IkasanPomModel.groupId(parent));
        values.put("artifactId", parent.getArtifactId());
        values.put("version", IkasanPomModel.version(parent));
        values.put("applicationGroupId", application.getGroupId() == null ? IkasanPomModel.groupId(parent) : application.getGroupId());
        values.put("applicationArtifactId", application.getArtifactId());
        values.put("applicationVersion", application.getVersion() == null ? IkasanPomModel.version(parent) : application.getVersion());
        String fingerprint = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(modelJson.getBytes(StandardCharsets.UTF_8)));
        values.put("fingerprint", fingerprint);
        Map<String, String> files = new LinkedHashMap<>();
        String javaRoot = "java/org/ikasan/studio/verification/";
        for (Flow flow : module.getFlows()) {
            if (flow.getConsumer() == null) throw new IllegalArgumentException("Add a consumer to " + flow.getIdentity() + " before generating verification");
            values.put("flow", flow);
            List<Map<String, String>> components = new ArrayList<>();
            for (FlowElement component : flow.getFlowElementsNoExternalEndPoints()) {
                String contract = component.getComponentMeta().getComponentType();
                if (contract == null || contract.isBlank()) continue;
                String implementation = component.getPropertyValueAsString("userImplementedClassName");
                if (implementation == null) implementation = "";
                if (!implementation.isBlank() && !implementation.contains("."))
                    implementation = GeneratorUtils.getUserImplementedClassesPackageName(module, flow) + "." + implementation;
                String implementationContract = component.getComponentMeta().getVerificationImplementationContract();
                components.add(Map.of("name", component.getIdentity(), "javaName", component.getJavaClassName(),
                        "contract", contract, "implementation", implementation,
                        "factory", Boolean.toString(component.getComponentMeta().isUsesBuilderInFactory()),
                        "implementationContract", implementationContract == null ? contract : implementationContract));
            }
            values.put("components", components);
            String name = flow.getJavaClassName() + "VerificationTest.java";
            if (files.put(javaRoot + name, FreemarkerUtils.generateFromTemplate(module.getMetaVersion(),
                    "generatedVerificationTest_en.ftl", values)) != null)
                throw new IllegalArgumentException("Duplicate verification class name: " + name);
        }
        files.put(javaRoot + "GeneratedVerificationSupport.java", FreemarkerUtils.generateFromTemplate(module.getMetaVersion(),
                "generatedVerificationSupport_en.ftl", values));
        Model testConfiguration = reader.read(new StringReader(FreemarkerUtils.generateFromTemplate(module.getMetaVersion(),
                "generatedVerificationMaven_en.ftl", values)));
        for (Dependency dependency : testConfiguration.getDependencies()) {
            if (application.getDependencies().stream().noneMatch(d -> d.getGroupId().equals(dependency.getGroupId())
                    && d.getArtifactId().equals(dependency.getArtifactId()))) application.addDependency(dependency);
        }
        if (application.getBuild() == null) application.setBuild(new Build());
        for (Plugin plugin : testConfiguration.getBuild().getPlugins()) {
            Optional<Plugin> existing = application.getBuild().getPlugins().stream().filter(p -> p.getKey().equals(plugin.getKey())).findFirst();
            if (existing.isEmpty()) application.getBuild().addPlugin(plugin);
            else for (Dependency dependency : plugin.getDependencies()) {
                if (existing.get().getDependencies().stream().noneMatch(d -> d.getManagementKey().equals(dependency.getManagementKey())))
                    existing.get().addDependency(dependency);
            }
        }
        StringWriter applicationWriter = new StringWriter();
        new MavenXpp3Writer().write(applicationWriter, application);
        files.put("resources/studio-verification/baseline-model.json", modelJson);
        files.put("resources/studio-verification/baseline.properties", "format=1\nmodel.sha256=" + fingerprint + "\nmeta.pack=" + module.getMetaVersion() + "\n");
        files.put("resources/studio-verification/README.md", """
                # Generated verification baseline

                Studio owns the verification package and resources/studio-verification under generated/src/test. Generate/refresh explicitly; running tests never regenerates them.
                Commit these files. Refresh replaces verification tests without retaining a backup by default.
                Select "Archive existing tests" in the IDE confirmation to preserve the previous test tree, including temporary developer corrections.
                There are no TODOs or developer enablement flags.

                This first version verifies flow/component factory signatures and declared user implementation interfaces.
                Classes are loaded without initialisation; Spring and external services are not started.
                These checks cover structure and interface compatibility only.
                Add delivery, routing, exclusion and business scenarios in developer-maintained user-flow-tests.
                Their coverage depends on the scenarios implemented; passing structural checks does not establish it.
                Maven Surefire reports passed/failed/skipped checks in target/surefire-reports.

                Run mvn -pl %s -am test from the project root.
                BASELINE_MODEL_SHA256 in GeneratedVerificationSupport identifies the saved model.json at generation.
                It hashes UTF-8 model bytes, not Java sources or compiled classes; baseline.properties stores the same hash.
                Formatting-only model changes also change the hash. A mismatch warns; assertions still run unchanged.
                Before migration run and save target/surefire-reports outside target. Upgrade the application, then run
                these same tests again. Save the after reports separately and compare failures and skipped checks.
                Only after comparison, optionally use Generate/Refresh Verification Tests to establish a new baseline.
                A model-hash warning is expected after migration and is not itself a failed test.
                If an API change prevents the old tests running, retain that failure evidence before adapting tests.
                Interface incompatibilities are failures to review, never silently rewritten expectations.
                Ordinary generation and migration preserve this directory. Business tests remain in user-flow-tests.
                """.formatted(parent.getModules().contains("jar") ? "jar" : "generated"));
        String root = parentXml;
        if (parent.getModules().remove("generated-verification")) {
            StringWriter writer = new StringWriter();
            new MavenXpp3Writer().write(writer, parent);
            root = writer.toString();
        }
        return new Bundle(root, applicationXml, applicationWriter.toString(), Collections.unmodifiableMap(files));
    }
}
