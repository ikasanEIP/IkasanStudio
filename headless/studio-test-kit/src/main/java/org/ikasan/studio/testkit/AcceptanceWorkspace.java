package org.ikasan.studio.testkit;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.MetaPackArchive;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowElementFactory;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.ikasan.studio.core.project.DistributionSettings;
import org.ikasan.studio.core.project.MavenProjectBootstrap;

/** Java 17 entry point for the authoring kit. Setup and regeneration use the same engine as Studio. */
public final class AcceptanceWorkspace {
    private AcceptanceWorkspace() { }

    public record Request(String packJar, String model, String profile, String deployment,
                          String groupId, String artifactId, String version,
                          Boolean independentH2, Boolean migrationTools) { }

    public static void main(String[] args) throws Exception {
        // The kit launches this process inside a fresh evidence directory.
        if (args.length != 2 || !"request.json".equals(args[0]) || !"workspace".equals(args[1])) {
            throw new IllegalArgumentException("Expected request.json and workspace in the working directory.");
        }
        Request request;
        try (InputStream input = Files.newInputStream(Path.of("request.json"), LinkOption.NOFOLLOW_LINKS)) {
            request = StudioJson.newObjectMapper().readValue(input, Request.class);
        }
        generate(request, Path.of("workspace"));
    }

    /** Create a new workspace only. No existing application, pack or model is edited. */
    public static void generate(Request request, Path destination) throws Exception {
        MetaPackArchive archive = MetaPackArchive.open(Path.of(request.packJar()));
        ComponentLibrary.inspectRevision(archive, () -> {
            MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(archive.id());
            String json = request.model() == null ? fileExample(archive.id()) : Files.readString(Path.of(request.model()));
            Module module = MetaPackTestKit.readModel(json, "acceptance model");
            if (!archive.id().equals(module.getMetaVersion()) || module.getFlows().isEmpty())
                throw new IllegalArgumentException("Supply a model with flows for pack " + archive.id());
            DistributionProfile profile = request.profile() == null ? pack.deployment().defaultProfile()
                    : DistributionProfile.valueOf(request.profile());
            DistributionSettings settings = new DistributionSettings(profile, request.deployment(),
                    request.independentH2() == null ? profile.shell() : request.independentH2(),
                    request.migrationTools() == null ? profile.shell() && pack.deployment().migrationTools() : request.migrationTools());
            for (String coordinate : List.of(request.groupId(), request.artifactId(), request.version())) {
                if (!coordinate.matches("[A-Za-z0-9][A-Za-z0-9_.-]*"))
                    throw new IllegalArgumentException("Supply literal Maven coordinates.");
            }
            Path root = Files.createDirectory(destination.toAbsolutePath().normalize());
            // Pin the Maven 3 lifecycle fallback. Explicit plugin versions from the pack take precedence.
            Files.writeString(root.resolve("pom.xml"), """
                    <project>
                      <modelVersion>4.0.0</modelVersion>
                      <groupId>%s</groupId>
                      <artifactId>%s</artifactId>
                      <version>%s</version>
                      <build><pluginManagement><plugins><plugin>
                        <artifactId>maven-surefire-plugin</artifactId><version>3.2.5</version>
                      </plugin></plugins></pluginManagement></build>
                    </project>
                    """.formatted(request.groupId(), request.artifactId(), request.version()));
            MavenProjectBootstrap.Options options = new MavenProjectBootstrap.Options(archive.id(),
                    module.getApplicationPackageName(), Integer.parseInt(module.getPort()), settings);
            MavenProjectBootstrap.apply(root, MavenProjectBootstrap.prepare(root, options), () -> { });
            for (Map.Entry<String, String> file : ProjectArtifactRenderer.render(root, module).entrySet()) {
                Path target = root.resolve(file.getKey()).normalize();
                if (!target.startsWith(root)) throw new IllegalArgumentException("Invalid generated path");
                Files.createDirectories(target.getParent());
                Files.writeString(target, file.getValue());
            }
            return null;
        });
    }

    // A genuine polling consumer. The probe adds the second input only after a RUNNING idle interval.
    private static String fileExample(String pack) throws Exception {
        Flow flow = Flow.flowBuilder().metapackVersion(pack).name("Delivery").build();
        FlowElement input = FlowElementFactory.createFlowElement(pack,
                ComponentLibrary.getIkasanComponentByKeyMandatory(pack, "Local File Consumer"), flow, flow.getFlowRoute(), "Input");
        input.setPropertyValue("filenames", "./inbox/.*[.]txt");
        input.setPropertyValue("cronExpression", "0/1 * * * * ?");
        flow.setConsumer(input);
        FlowElement output = FlowElementFactory.createFlowElement(pack,
                ComponentLibrary.getIkasanComponentByKeyMandatory(pack, "Generic Producer"), flow, flow.getFlowRoute(), "Receipt");
        output.setPropertyValue("userImplementedClassName", "ReceiptProducer");
        output.setPropertyValue("fromType", "java.util.List<java.io.File>");
        flow.getFlowRoute().getFlowElements().add(output);
        Module module = Module.moduleBuilder().version(pack).name("acceptance").applicationPackageName("org.example.acceptance")
                .port("18080").h2PortNumber("18081").h2WebPortNumber("18082").flows(List.of(flow)).build();
        module.defaultUnsetMandatoryProperties();
        module.setPropertyValue("flowStartupType", "AUTOMATIC");
        return ModelTemplate.create(module);
    }
}
