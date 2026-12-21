package org.ikasan.studio.core.generator;

import org.apache.maven.model.Dependency;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.maven.model.Model;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.project.DistributionScaffolding;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.core.configuration.EnvironmentProperties;

/** Shared Studio-owned project rendering for IDE migration and offline preview; never writes files. */
public final class ProjectArtifactRenderer {
    public static final String MODEL = "generated/src/main/model/model.json";
    private ProjectArtifactRenderer() { }

    public static Map<String, String> render(Path workspace, Module module) throws Exception {
        Path application = StudioProjectLayout.applicationRoot(workspace);
        ApplicationLayout layout = ApplicationLayout.readIfPresent(workspace);
        boolean common = layout != null;
        Map<String, String> rendered = render(module,
                Files.readString(application.resolve(StudioProjectLayout.applicationPom(application))), layout);
        if (application.equals(workspace) && !common) return rendered;
        Map<String, String> files = new LinkedHashMap<>();
        rendered.forEach((path, text) -> files.put(StudioProjectLayout.applicationPath(workspace, path), text));
        if (common) {
            FlowOwnership owners = FlowOwnership.read(workspace, layout);
            if (owners != null) owners.applyTo(module, files);
            files.computeIfPresent(EnvironmentProperties.APPLICATION_CONFIGURATION, (key, text) -> layout.properties(text));
            files.computeIfPresent("generated/IKASAN_STUDIO.md", (key, text) -> StudioProjectLayout.guidance(text));
        } else files.put("jar/generated/IKASAN_STUDIO.md", AiProjectContractGenerator.studioGuide(module.getMetaVersion(), true));
        files.put("pom.xml", Files.readString(workspace.resolve("pom.xml")));
        if (StudioProjectLayout.managedDistribution(workspace))
            files.put("distribution/pom.xml", Files.readString(workspace.resolve("distribution/pom.xml")));
        for (DistributionScaffolding.FileChange change : DistributionScaffolding.prepare(workspace,
                ComponentLibrary.getMetaPackManifest(module.getMetaVersion())))
            files.put(change.path(), change.content());
        return files;
    }

    public static Map<String, String> render(Module module, String rootPom) throws Exception {
        return render(module, module, rootPom);
    }

    /** Adoption and ordinary regeneration respect the application's existing Maven contract. */
    public static Map<String, String> render(Module module, String rootPom, ApplicationLayout layout) throws Exception {
        if (layout == null || !layout.preservePom()) return render(module, rootPom);
        return renderSources(module, rootPom);
    }

    public static Map<String, String> render(Module sourceModule, Module module, String rootPom) throws Exception {
        Model mavenModel = new MavenXpp3Reader().read(new StringReader(rootPom));
        Set<String> targetDependencies = module.getAllUniqueSortedJarDependencies().stream()
                .map(ProjectArtifactRenderer::coordinate).collect(Collectors.toSet());
        // Unversioned dependencies contributed by a source component can disappear from
        // the target BOM (e.g. javax JAXB -> Jakarta). Keep explicit overrides and custom
        // declarations; remove only an unchanged source-pack declaration no longer needed.
        mavenModel.getDependencies().removeIf(existing -> existing.getVersion() == null
                && !targetDependencies.contains(coordinate(existing))
                && sourceModule.getAllUniqueSortedJarDependencies().stream().anyMatch(source ->
                coordinate(existing).equals(coordinate(source))
                        && (source.getVersion() == null || "org.ikasan".equals(source.getGroupId()))
                        && Objects.equals(existing.getType(), source.getType())
                        && Objects.equals(existing.getClassifier(), source.getClassifier())
                        && Objects.equals(scope(existing), scope(source))
                        && existing.getSystemPath() == null && !existing.isOptional()
                        && existing.getExclusions().isEmpty()));
        IkasanPomModel pom = new IkasanPomModel(mavenModel);
        MetaPackManifest manifest = ComponentLibrary.getMetaPackManifest(module.getMetaVersion());
        pom.applyBuildContract(manifest);
        for (Dependency dependency : module.getAllUniqueSortedJarDependencies()) {
            Dependency copy = dependency.clone();
            if ("org.ikasan".equals(copy.getGroupId())) copy.setVersion(null);
            pom.checkIfDependancyAlreadyExists(copy);
        }
        return renderSources(module, pom.getModelAsString());
    }

    private static Map<String, String> renderSources(Module module, String applicationPom) throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        files.put(MODEL, ModelTemplate.create(module));
        files.put("pom.xml", applicationPom);
        java(files, Generator.STUDIO_BOOT_PACKAGE, "Application", ApplicationTemplate.create(module));
        java(files, Generator.STUDIO_BOOT_PACKAGE, "ModuleConfig", ModuleConfigTemplate.create(module));
        java(files, Generator.STUDIO_BOOT_PACKAGE, "StudioInjectController", StudioInjectControllerTemplate.create(module));
        files.put(IndependentH2Template.PATH, IndependentH2Template.create());
        files.put("generated/src/main/resources/application.properties", PropertiesTemplate.create(module));
        files.put(HarnessOverridesTemplate.JAVA_PATH, HarnessOverridesTemplate.javaSource());
        files.put(HarnessOverridesTemplate.PATH, HarnessOverridesTemplate.create(module));
        files.put(ModuleTestWiring.PATH, ModuleTestWiring.create(module));
        for (Flow flow : module.getFlows()) {
            String pkg = Generator.STUDIO_FLOW_PACKAGE + "." + flow.getJavaPackageName();
            java(files, pkg, FlowsComponentFactoryTemplate.COMPONENT_FACTORY_CLASS_NAME + flow.getJavaClassName(), FlowsComponentFactoryTemplate.create(pkg, module, flow));
            java(files, pkg, flow.getJavaClassName(), FlowTemplate.create(pkg, module, flow));
            for (FlowElement component : flow.getFlowElementsNoExternalEndPoints()) {
                for (ComponentProperty property : component.getUserSuppliedClassProperties()) {
                    if (property.getMeta().isProtectFromOverwrite() || property.getMeta().isNoStubRequired()) continue;
                    String userPkg = GeneratorUtils.getUserImplementedClassesPackageName(module, flow);
                    String clazz = StudioBuildUtils.toJavaClassName(property.getValueString());
                    java(files, userPkg, clazz, FlowsUserImplementedClassPropertyTemplate.create(module.getMetaVersion(),
                            property, userPkg, clazz, GeneratorUtils.getUniquePrefix(module, flow, component)));
                }
            }
        }
        files.put("generated/IKASAN_STUDIO.md", AiProjectContractGenerator.studioGuide(module.getMetaVersion()));
        files.put("generated/src/main/model/model.schema.json", AiProjectContractGenerator.modelSchema());
        files.put("generated/src/main/model/component-catalogue.json", AiProjectContractGenerator.componentCatalogue(module.getMetaVersion()));
        if (files.values().stream().anyMatch(value -> value == null || value.isBlank())) throw new IllegalStateException("A migration artifact is empty.");
        return files;
    }

    private static String coordinate(Dependency dependency) {
        return dependency.getGroupId() + ":" + dependency.getArtifactId();
    }
    private static String scope(Dependency dependency) {
        return dependency.getScope() == null ? "compile" : dependency.getScope();
    }

    private static void java(Map<String, String> files, String pkg, String name, String content) {
        String path = "generated/src/main/java/" + pkg.replace('.', '/') + "/" + name + ".java";
        if (files.putIfAbsent(path, content) != null) throw new IllegalStateException("Duplicate generated path: " + path);
    }
}
