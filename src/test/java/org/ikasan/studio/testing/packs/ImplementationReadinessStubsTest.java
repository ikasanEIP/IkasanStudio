package org.ikasan.studio.testing.packs;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.Map;
import java.util.TreeMap;
import org.ikasan.studio.SharedResourceExtension;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.ai.ImplementationReadiness;
import org.ikasan.studio.core.generator.FlowsUserImplementedComponentTemplate;
import org.ikasan.studio.core.generator.GeneratorUtils;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The readiness checker recognises unfinished scaffolds by their wording, so it silently misses any stub whose marker it
 * does not know. The generated Generic Consumer (demo poller), Translator and Email Converter stubs were all missed.
 * This generates every real stub in each pack, so a template that adds a marker the checker cannot see fails here.
 */
@ExtendWith(SharedResourceExtension.class)
@Tag("packs")
class ImplementationReadinessStubsTest {
    @TempDir Path root;

    @ParameterizedTest
    @MethodSource("org.ikasan.studio.testing.packs.PackExpectations#metaPacksToTest")
    void everyGeneratedStubThatContainsATodoMarkerIsReported(String pack) throws Exception {
        Module live = TestFixtures.getMyFirstModuleIkasanModule(pack, new ArrayList<>());
        Map<String,ComponentMeta> all = ComponentLibrary.getIkasanComponents(pack);
        List<String> withMarker = new ArrayList<>();
        for (Entry<String,ComponentMeta> entry : new TreeMap<>(all).entrySet()) {
            ComponentMeta meta = entry.getValue();
            if (!meta.isGeneratesUserImplementedClass() || meta.isModule() || meta.isFlow() || meta.isEndpoint()
                    || meta.isRouter() || meta.isExceptionResolver()) continue;
            Flow flow = new Flow(pack);
            flow.setName("Flow" + entry.getKey().replaceAll("[^A-Za-z0-9]", ""));
            live.getFlows().add(flow);
            ComponentMeta consumerMeta = meta.isConsumer() ? meta : all.get("Event Generating Consumer");
            FlowElement consumer = FlowElementFactory.createFlowElement(pack, consumerMeta, flow, flow.getFlowRoute(), meta.isConsumer() ? "Subject" : "Start");
            consumer.defaultUnsetMandatoryProperties();
            StudioBuildUtils.substituteAllPlaceholderInPascalCase(live, flow, consumer);
            flow.setConsumer(consumer);
            if (!meta.isConsumer()) {
                FlowElement element = FlowElementFactory.createFlowElement(pack, meta, flow, flow.getFlowRoute(), "Subject");
                element.defaultUnsetMandatoryProperties();
                StudioBuildUtils.substituteAllPlaceholderInPascalCase(live, flow, element);
                flow.getFlowRoute().insertFlowElement(0, element);
            }
        }
        Path model = root.resolve("generated/src/main/model/model.json");
        Files.createDirectories(model.getParent());
        Files.writeString(model, ComponentIO.toValidatedModuleJson(live));
        for (Flow flow : live.getFlows()) {
            String userPackage = GeneratorUtils.getUserImplementedClassesPackageName(live, flow);
            for (FlowElement component : flow.getFlowElementsNoExternalEndPoints()) {
                if (!(component instanceof FlowUserImplementedElement)) continue;
                String className = (String) component.getProperty("userImplementedClassName").getValue();
                String source = FlowsUserImplementedComponentTemplate.create(userPackage, live, flow, component);
                Path file = root.resolve("user/src/main/java").resolve(userPackage.replace('.', '/')).resolve(className + ".java");
                Files.createDirectories(file.getParent());
                Files.writeString(file, source);
                if (source.lines().anyMatch(line -> line.strip().matches("//\\s*@?TODO\\b.*"))) withMarker.add(flow.getIdentity());
            }
        }
        List<String> flagged = ImplementationReadiness.scanProject(root).findings().stream()
                .map(ImplementationReadiness.Finding::flow).distinct().toList();

        assertThat(withMarker).as(pack + ": the stubs are expected to contain scaffold markers").isNotEmpty();
        assertThat(flagged).as(pack + ": every stub with a TODO marker must be reported").containsAll(withMarker);

        // A layout migration moves developer sources without changing the model or the stubs.
        Files.move(root.resolve("user"), root.resolve("jar"));
        Path layout = root.resolve(StudioProjectLayout.COMMON);
        Files.createDirectories(layout.getParent());
        Files.writeString(layout, new ApplicationLayout("example").marker());
        List<ImplementationReadiness.Finding> migrated = ImplementationReadiness.scanProject(root).findings();
        assertThat(migrated).noneMatch(finding -> "MISSING_SOURCE".equals(finding.code()));
        assertThat(migrated).filteredOn(finding -> finding.file().startsWith("jar/src/main/java/"))
                .extracting(ImplementationReadiness.Finding::flow).containsAll(withMarker);
    }
}
