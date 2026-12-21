package org.ikasan.studio.core.project;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.PackageDeclaration;
import com.github.javaparser.ast.body.BodyDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Stream;
import org.apache.maven.model.Model;
import org.apache.maven.model.Plugin;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.importer.IkasanRuntimeImport;
import org.ikasan.studio.core.importer.IkasanRuntimeImport.Inventory;
import org.ikasan.studio.core.importer.IkasanRuntimeImport.ObservedComponent;
import org.ikasan.studio.core.importer.ReferenceSources;
import org.ikasan.studio.core.importer.SourceModuleImport;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.importer.SourceModuleImport.FactoryAdaptation;
import org.ikasan.studio.core.importer.SourceModuleImport.FileChoice;
import org.ikasan.studio.core.importer.SourceModuleImport.SpringRegistration;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.FlowOwnership.Original;
import org.ikasan.studio.core.project.MavenProjectBootstrap.Change;
import org.ikasan.studio.core.project.MavenProjectBootstrap.Options;
import org.ikasan.studio.core.project.MavenProjectBootstrap.Plan;

/** Opt-in adoption of an existing Maven reactor. Does not execute any checkout code. */
public final class ExistingModuleAdoption {
    private ExistingModuleAdoption() { }

    public record Row(String flow, List<String> components, Original original, boolean managed) { }
    public record Injection(String owner, String type, String field, String location) { }
    public record Inspection(String name, String pack, String javaVersion, List<Row> rows, List<String> findings, List<String> launchers,
                             List<Injection> injections, String fingerprint, ApplicationLayout currentLayout) { }
    public record Request(String json, Set<String> managed, List<Path> references, boolean spring, boolean preservePom) {
        public Request(String json, Set<String> managed, List<Path> references, boolean spring) {
            this(json, managed, references, spring, true);
        }

        public Request {
            managed = Set.copyOf(managed);
            references = List.copyOf(references);
        }
    }
    public record Preview(Request request, Inspection inspection, Plan writes, List<String> findings,
                          List<ReferenceSources.Evidence> references, String report) { }

    public record Builder(String configuration, String bean, String location) { }
    public record DiscoveredFlow(String name, List<Builder> candidates, List<ObservedComponent> components) { }
    public record Discovery(int formatVersion, String artifact, String runtimeModule, String ikasanVersion,
                            List<DiscoveredFlow> flows, List<String> launchers, List<Injection> injections) { }

    /** Read-only evidence. No Studio model, component mapping, class loading, generation or Maven execution. */
    public static Discovery discover(Path root, String metadata, Runnable cancelled) throws Exception {
        root = root.toAbsolutePath().normalize();
        Model jar = applicationPom(root);
        Inventory runtime = metadata == null ? null : IkasanRuntimeImport.inventory(metadata);
        Sources sources = sources(root, null, false, null, cancelled);
        Set<String> names = new LinkedHashSet<>();
        if (runtime != null) names.addAll(runtime.flows().keySet());
        names.addAll(sources.bindings().keySet());
        List<DiscoveredFlow> flows = new ArrayList<>();
        for (String name : names) {
            flows.add(new DiscoveredFlow(name, List.copyOf(sources.bindings().getOrDefault(name, List.of())),
                    runtime == null ? List.of() : runtime.flows().getOrDefault(name, List.of())));
        }
        return new Discovery(1, jar.getArtifactId(), runtime == null ? null : runtime.name(),
                runtime == null ? null : runtime.ikasanVersion(), List.copyOf(flows), sources.launchers(), sources.injections());
    }

    private static Model applicationPom(Path root) throws Exception {
        Model parent = MavenProjectBootstrap.parse(read(root, "pom.xml"));
        Model jar = MavenProjectBootstrap.parse(read(root, "jar/pom.xml"));
        if (!parent.getModules().contains("jar") || !"jar".equals(jar.getPackaging()))
            throw new IOException("Open the Maven reactor that builds the application under jar/.");
        return jar;
    }

    public static Inspection inspect(Path root, String json, Runnable cancelled) throws Exception {
        root = root.toAbsolutePath().normalize();
        Module module = model(json);
        ApplicationLayout layout = new ApplicationLayout(module.getIdentity(), true);
        ApplicationLayout current = ApplicationLayout.readIfPresent(root);
        FlowOwnership existing = FlowOwnership.read(root, current);
        if (existing == null && (MavenProjectBootstrap.isStudioProject(root) || Files.exists(root.resolve("generated"))
                || StudioProjectLayout.common(root)))
            throw new IOException("The generated directory or Studio project already exists. Open its existing model.");
        if (existing != null) {
            if (current == null || !current.name().equals(layout.name())
                    || !json.equals(read(root, ProjectArtifactRenderer.MODEL)))
                throw new IOException("Use the saved model to change ownership of an adopted project.");
            existing.validate(module);
        }
        applicationPom(root);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (String path : List.of("pom.xml", "jar/pom.xml", layout.defaults(), layout.testOverrides(),
                "jar/src/main/resources/application.properties", "distribution/pom.xml", "distribution/distribution.xml",
                StudioProjectLayout.COMMON, StudioProjectLayout.ADOPTION, StudioProjectLayout.LEGACY_COMMON,
                StudioProjectLayout.LEGACY_ADOPTION, ProjectArtifactRenderer.MODEL)) {
            String bytes = MavenProjectBootstrap.bytes(root, path);
            digest.update((path + "=" + bytes + "\n").getBytes(StandardCharsets.UTF_8));
            if (bytes != null && (path.equals(layout.defaults()) || path.endsWith("/application.properties"))) {
                String value = EnvironmentProperties.parse(new String(Base64.getDecoder().decode(bytes),
                        StandardCharsets.ISO_8859_1)).getProperty("module.name");
                if (value != null && !value.contains("${") && !layout.name().equals(value.trim()))
                    throw new IOException("Module name in " + path + " differs from " + layout.name());
            }
        }
        Sources sources = sources(root, module.getApplicationPackageName(), existing != null, digest, cancelled);
        List<String> findings = new ArrayList<>(sources.findings());
        List<Row> rows = new ArrayList<>();
        Set<String> names = new TreeSet<>();
        for (Flow flow : module.getFlows()) {
            String name = flow.getIdentity();
            if (!names.add(name)) throw new IOException("Duplicate flow in the imported model " + name);
            List<Builder> matches = sources.bindings().getOrDefault(name, List.of());
            Builder match = matches.size() == 1 ? matches.get(0) : null;
            Original original = match == null ? null : new Original(match.configuration(), match.bean(),
                    match.location(), FlowOwnership.definition(flow));
            boolean managed = existing != null && !existing.original().containsKey(name);
            if (existing != null && !managed && (original == null
                    || !original.configuration().equals(existing.original().get(name).configuration())
                    || !original.bean().equals(existing.original().get(name).bean())))
                throw new IOException("The original @Bean changed for " + name + ". Review its owner first.");
            if (original == null && !managed)
                findings.add(name + "   No unique, isolated public flow @Bean was verified. Review before generating this flow.");
            rows.add(new Row(name, flow.getFlowElementsNoExternalEndPoints().stream()
                    .map(FlowElement::getComponentName).toList(), original, managed));
        }
        if (rows.isEmpty()) throw new IOException("Import a model containing at least one flow.");
        for (String name : sources.bindings().keySet())
            if (!names.contains(name)) findings.add("Original flow absent from the imported model   " + name);
        MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(module.getMetaVersion());
        return new Inspection(layout.name(), pack.id(), pack.javaVersion(), List.copyOf(rows), List.copyOf(findings),
                sources.launchers(), sources.injections(), HexFormat.of().formatHex(digest.digest()), current);
    }

    private record Sources(Map<String, List<Builder>> bindings, List<String> launchers,
                           List<Injection> injections, List<String> findings) { }

    private static Sources sources(Path root, String applicationPackage, boolean adopted,
                                   MessageDigest digest, Runnable cancelled) throws IOException {
        Path sources = MavenProjectBootstrap.safe(root, "jar/src/main/java");
        if (!Files.isDirectory(sources)) throw new IOException("Missing application sources under jar/src/main/java.");
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        Map<String, List<Builder>> bindings = new TreeMap<>();
        List<String> launchers = new ArrayList<>();
        List<Injection> injections = new ArrayList<>();
        List<String> findings = new ArrayList<>();
        long total = 0;
        try (Stream<Path> paths = Files.walk(sources)) {
            List<Path> files = paths.limit(10001).sorted().toList();
            if (files.size() > 10000) throw new IOException("Application source tree exceeds 10,000 entries.");
            for (Path path : files) {
                cancelled.run();
                if (Files.isSymbolicLink(path)) throw new IOException("Cannot review a linked source " + path);
                if (!path.toString().endsWith(".java")) continue;
                if ((total += Files.size(path)) > 64L * 1024 * 1024 || Files.size(path) > 2L * 1024 * 1024)
                    throw new IOException("Source tree exceeds the adoption review limit.");
                String relative = root.relativize(path).toString().replace('\\', '/');
                byte[] bytes = Files.readAllBytes(path);
                if (digest != null) {
                    digest.update(relative.getBytes(StandardCharsets.UTF_8));
                    digest.update(bytes);
                }
                ParseResult<CompilationUnit> parsed = parser.parse(new String(bytes, StandardCharsets.UTF_8));
                if (!parsed.isSuccessful()) throw new IOException("Cannot review Java source " + relative);
                CompilationUnit unit = parsed.getResult().orElseThrow();
                String pkg = unit.getPackageDeclaration().map(PackageDeclaration::getNameAsString).orElse("");
                if (relative.startsWith("jar/src/main/java/org/ikasan/studio/boot/imported/") && adopted) continue;
                if (applicationPackage != null && (inPackage(pkg, "org.ikasan.studio.boot") || inPackage(pkg, applicationPackage))) {
                    if (!unit.findAll(AnnotationExpr.class).isEmpty() || inPackage(pkg, "org.ikasan.studio.boot"))
                        throw new IOException("Choose an empty Studio application package to isolate Spring scanning from " + relative);
                }
                for (TypeDeclaration<?> type : unit.getTypes()) {
                    if (type.isAnnotationPresent("SpringBootApplication") || type.isAnnotationPresent("SpringBootConfiguration")) {
                        findings.add("Original entry point   " + relative);
                        if (type.getMethodsByName("main").stream().anyMatch(m -> m.isPublic() && m.isStatic()
                                && m.getType().isVoidType() && m.getParameters().size() == 1
                                && Set.of("String[]", "java.lang.String[]").contains(m.getParameter(0).getTypeAsString())))
                            launchers.add(type.getFullyQualifiedName().orElseThrow());
                        continue;
                    }
                    if (type.isAnnotationPresent("Configuration")) {
                        for (FieldDeclaration field : type.getFields()) {
                            if (!field.isAnnotationPresent("Resource") && !field.isAnnotationPresent("Autowired")) continue;
                            for (VariableDeclarator variable : field.getVariables()) {
                                if (!variable.getType().isClassOrInterfaceType()) continue;
                                String declared = variable.getType().asClassOrInterfaceType().getNameWithScope();
                                String qualified = unit.getImports().stream()
                                        .filter(i -> !i.isStatic() && !i.isAsterisk() && i.getNameAsString().endsWith("." + declared))
                                        .map(ImportDeclaration::getNameAsString).findFirst().orElse(declared);
                                if (!qualified.startsWith("org.ikasan.builder."))
                                    injections.add(new Injection(type.getFullyQualifiedName().orElseThrow(), qualified,
                                            variable.getNameAsString(), relative + ":" + variable.getBegin().orElseThrow().line));
                            }
                        }
                    }
                    if (!type.isPublic() || type.getAnnotations().size() != 1
                            || doesNotReferTo(unit, type.getAnnotation(0).getNameAsString(), "org.springframework.context.annotation.Configuration")
                            || !type.isClassOrInterfaceDeclaration() || type.asClassOrInterfaceDeclaration().isAbstract()
                            || type.asClassOrInterfaceDeclaration().isInterface()
                            || !type.asClassOrInterfaceDeclaration().getExtendedTypes().isEmpty()
                            || type.getMembers().stream().anyMatch(BodyDeclaration::isTypeDeclaration)) continue;
                    List<MethodDeclaration> beans = type.getMethods().stream().filter(m -> m.isAnnotationPresent("Bean")).toList();
                    if (beans.size() != 1) continue;
                    MethodDeclaration method = beans.get(0);
                    if (!method.isPublic() || doesNotReferTo(unit, method.getTypeAsString(), "org.ikasan.spec.flow.Flow")
                            || method.getAnnotations().size() != 1 || !method.getAnnotation(0).isMarkerAnnotationExpr()
                            || doesNotReferTo(unit, method.getAnnotation(0).getNameAsString(), "org.springframework.context.annotation.Bean")) continue;
                    List<MethodCallExpr> calls = method.findAll(MethodCallExpr.class).stream()
                            .filter(call -> call.getNameAsString().equals("getFlowBuilder")).toList();
                    if (calls.size() != 1 || calls.get(0).getArguments().size() != 1
                            || !calls.get(0).getArgument(0).isStringLiteralExpr()) continue;
                    String name = calls.get(0).getArgument(0).asStringLiteralExpr().asString();
                    Builder original = new Builder(type.getFullyQualifiedName().orElseThrow(), method.getNameAsString(),
                            relative + ":" + method.getBegin().orElseThrow().line);
                    bindings.computeIfAbsent(name, key -> new ArrayList<>()).add(original);
                }
            }
        }
        return new Sources(bindings, List.copyOf(launchers), List.copyOf(injections), List.copyOf(findings));
    }

    private static boolean doesNotReferTo(CompilationUnit unit, String declared, String required) {
        if (required.equals(declared)) return false;
        int split = required.lastIndexOf('.');
        if (!required.substring(split + 1).equals(declared)) return true;
        List<String> explicitImports = unit.getImports().stream().filter(i -> !i.isAsterisk() && !i.isStatic())
                .map(ImportDeclaration::getNameAsString).filter(name -> name.endsWith("." + declared)).toList();
        if (!explicitImports.isEmpty()) return !explicitImports.equals(List.of(required));
        return unit.getImports().stream().noneMatch(i -> !i.isStatic() && i.isAsterisk()
                && i.getNameAsString().equals(required.substring(0, split)));
    }

    private static boolean inPackage(String pkg, String base) {
        return pkg.equals(base) || pkg.startsWith(base + ".");
    }

    private static String read(Path root, String path) throws IOException {
        Path file = MavenProjectBootstrap.safe(root, path);
        if (!Files.isRegularFile(file) || Files.size(file) > 64L * 1024 * 1024)
            throw new IOException("Expected a regular project file up to 64 MiB at " + path);
        return Files.readString(file);
    }

    private static Module model(String json) throws Exception {
        return ComponentIO.validatePersistedModuleJson(json, "existing application", false);
    }

    public static Preview prepare(Path root, Request request, Runnable cancelled) throws Exception {
        Inspection inspection = inspect(root, request.json(), cancelled);
        Module module = model(request.json());
        MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(module.getMetaVersion());
        boolean first = inspection.currentLayout() == null;
        ApplicationLayout layout = first ? new ApplicationLayout(inspection.name(), true, request.preservePom())
                : inspection.currentLayout();
        Map<String,Original> delegated = new TreeMap<>();
        List<String> findings = new ArrayList<>(inspection.findings());
        Set<String> beanNames = new TreeSet<>();
        for (Row row : inspection.rows()) {
            if (request.managed().contains(row.flow())) continue;
            if (row.managed() || row.original() == null)
                throw new IOException("Review Studio ownership for " + row.flow() + ". An original @Bean cannot safely be used.");
            if (!beanNames.add(row.original().bean())) throw new IOException("Duplicate original bean " + row.original().bean());
            delegated.put(row.flow(), row.original());
        }
        for (Injection injection : inspection.injections()) {
            if (delegated.values().stream().anyMatch(source -> source.configuration().equals(injection.owner())))
                findings.add(injection.location() + "   Verify the original injection " + injection.field()
                        + " of type " + injection.type() + " is registered in the Studio launch.");
        }
        FlowOwnership owners = new FlowOwnership(module.getApplicationPackageName(), delegated);
        String previousPom = read(root, "jar/pom.xml");
        Model jar = MavenProjectBootstrap.parse(previousPom);
        if (first) {
            layout.configure(jar);
            for (Plugin plugin : jar.getBuild().getPlugins()) {
                if (!"spring-boot-maven-plugin".equals(plugin.getArtifactId())) continue;
                Xpp3Dom config = (Xpp3Dom) plugin.getConfiguration();
                if (config == null) { config = new Xpp3Dom("configuration"); plugin.setConfiguration(config); }
                if (config.getChild("mainClass") == null) {
                    Xpp3Dom main = new Xpp3Dom("mainClass");
                    if (inspection.launchers().size() != 1)
                        throw new IOException("Set the existing Spring Boot Maven plugin mainClass in jar/pom.xml before enabling Studio. "
                                + "Studio could not identify a unique original launcher.");
                    main.setValue(inspection.launchers().get(0));
                    config.addChild(main);
                    findings.add("Maven will keep packaging " + main.getValue()
                            + ". Studio Run and Debug use org.ikasan.studio.boot.Application. Check the CI launcher before deployment.");
                } else {
                    findings.add("Existing Maven mainClass retained. Check which entry point CI launches.");
                }
            }
        }
        Map<String,String> output = new LinkedHashMap<>();
        String configuredPom = first ? MavenProjectBootstrap.xml(jar) : previousPom;
        if (first && layout.preservePom()) configuredPom = AdoptionPom.integrate(previousPom, configuredPom);
        Map<String,String> rendered = ProjectArtifactRenderer.render(module, configuredPom, layout);
        owners.applyTo(module, rendered);
        if (first) {
            if (!Files.exists(MavenProjectBootstrap.safe(root, EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES)))
                output.put(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES, EnvironmentProperties.initialLocalExecutionOverrides(module.getMetaVersion()));
            if (!Files.exists(MavenProjectBootstrap.safe(root, layout.defaults())))
                output.put(layout.defaults(), "# Shared application settings. Keep credentials outside this file.\n");
            if (!Files.exists(MavenProjectBootstrap.safe(root, layout.testOverrides())))
                output.put(layout.testOverrides(), ApplicationLayout.INITIAL_TEST_OVERRIDES);
            String ignore = Files.exists(MavenProjectBootstrap.safe(root, ".gitignore")) ? read(root, ".gitignore") : "";
            output.put(".gitignore", ignore + "\n# Private Studio settings and runtime data\n/jar/persistence/\n/config/local/\n\n"
                    + StudioProjectLayout.GIT_IGNORE);
        }
        output.put(StudioProjectLayout.ownershipFile(root), owners.document());
        String applicationPom = rendered.remove("pom.xml");
        if (layout.preservePom()) {
            findings.add("The project maintains jar/pom.xml. Check the effective build against Ikasan "
                    + pack.ikasanVersion() + " and Java " + pack.javaVersion() + " before running Studio.");
            findings.add("Review the pack dependencies against the existing classpath, including inherited dependencies.");
            module.getAllUniqueSortedJarDependencies().forEach(dependency ->
                    findings.add("Pack dependency   " + dependency.getManagementKey()
                            + (dependency.getVersion() == null ? "" : "   " + dependency.getVersion())));
        } else if (!first && MavenProjectBootstrap.xml(jar).equals(applicationPom)) applicationPom = previousPom;
        output.put("jar/pom.xml", applicationPom);
        rendered.computeIfPresent(EnvironmentProperties.APPLICATION_CONFIGURATION, (path, text) -> layout.properties(text));
        rendered.computeIfPresent("generated/IKASAN_STUDIO.md", (path, text) -> StudioProjectLayout.guidance(text));
        for (String generated : rendered.keySet()) {
            if (generated.startsWith("generated/src/main/java/")) {
                String java = "jar/" + generated.substring("generated/".length());
                if (Files.exists(MavenProjectBootstrap.safe(root, java)))
                    throw new IOException(java + " would duplicate a generated class. Review the implementation package.");
            }
            if (!generated.startsWith("generated/src/main/resources/")) continue;
            String resource = "jar/" + generated.substring("generated/".length());
            if (Files.exists(MavenProjectBootstrap.safe(root, resource)))
                throw new IOException(resource + " would collide with generated settings. Use Import Module into a fresh project to compare configuration.");
        }
        if (first) output.putAll(rendered);
        else {
            // Promotion creates only the newly managed builders. Never rewrite unrelated, previously reviewed files.
            FlowOwnership previous = FlowOwnership.read(root);
            for (Flow flow : module.getFlows()) {
                if (!previous.original().containsKey(flow.getIdentity()) || delegated.containsKey(flow.getIdentity())) continue;
                String dir = "generated/src/main/java/org/ikasan/studio/boot/flow/" + flow.getJavaPackageName() + "/";
                rendered.forEach((path, text) -> { if (path.startsWith(dir)) output.put(path, text); });
            }
        }
        Path staging = Files.createTempDirectory("studio-adoption-");
        List<ReferenceSources.Evidence> references;
        try {
            for (Map.Entry<String,String> entry : rendered.entrySet()) stage(staging, entry.getKey(), entry.getValue());
            stage(staging, "jar/pom.xml", output.get("jar/pom.xml"));
            stage(staging, StudioProjectLayout.COMMON, layout.marker());
            // Use a disposable destination to run the normal importer. Original Java is never moved.
            Analysis analysis = SourceModuleImport.analyse(root.resolve("jar"), staging, cancelled);
            Set<String> selected = new LinkedHashSet<>();
            for (FileChoice choice : analysis.files()) {
                if (!choice.destination().equals("jar/" + choice.source())) continue;
                selected.add(choice.source());
                if (choice.source().startsWith("src/main/java/org/ikasan/studio/boot/imported/"))
                    stage(staging, choice.destination(), read(root, choice.destination()));
            }
            if (!first) analysis = SourceModuleImport.analyse(root.resolve("jar"), staging, cancelled);
            List<String> injectedTypes = inspection.injections().stream().map(Injection::type).distinct().toList();
            references = ReferenceSources.inspect(request.references(), analysis, injectedTypes, cancelled);
            SpringRegistration registration = SourceModuleImport.previewSpringRegistration(analysis, selected, Map.of());
            if (registration != null && request.spring()) {
                for (String type : registration.components()) {
                    if (inspection.rows().stream().anyMatch(row -> row.original() != null && row.original().configuration().equals(type)))
                        throw new IOException("A flow configuration cannot also be registered as a factory " + type);
                }
                if (Files.exists(MavenProjectBootstrap.safe(root, registration.destination())))
                    throw new IOException("Existing registration must be preserved " + registration.destination());
                output.put(registration.destination(), registration.javaSource());
                for (FactoryAdaptation edit : registration.adaptations()) {
                    if (!edit.destination().equals("jar/" + edit.source()) || !read(root, edit.destination()).equals(edit.originalJavaSource()))
                        throw new IOException("Original factory changed " + edit.source());
                    output.put(edit.destination(), edit.javaSource());
                }
            }
            analysis.inlineFactoryCalls().forEach(call -> findings.add(call.location() + "   " + call.bean().name()
                    + "   Verify " + call.factoryClass() + " after Maven reload."));
            findings.addAll(analysis.notes().stream().filter(note -> note.startsWith("Cannot parse")).toList());
        } finally { MavenProjectBootstrap.removeTree(staging); }
        if (first) output.put(StudioProjectLayout.COMMON, layout.marker());
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<String,String> entry : output.entrySet()) {
            String path = entry.getKey();
            String previous = MavenProjectBootstrap.bytes(root, path);
            String content = MavenProjectBootstrap.encode(entry.getValue().getBytes(StandardCharsets.UTF_8));
            if (!content.equals(previous)) changes.add(new Change(path, previous, content));
        }
        if (changes.isEmpty()) throw new IOException("No changes to save.");
        String report = "jar/import-reviews/" + UUID.nameUUIDFromBytes((inspection.fingerprint() + owners.document())
                .getBytes(StandardCharsets.UTF_8)) + ".md";
        StringBuilder summary = new StringBuilder("# Existing module review\n\n");
        for (Row row : inspection.rows()) summary.append("- ").append(row.flow()).append(" — ")
                .append(delegated.containsKey(row.flow()) ? delegated.get(row.flow()).location() : "Studio").append("\n");
        if (!delegated.isEmpty()) summary.append("\nOriginal flow builders still require their Spring dependencies. Verify their injected fields and method parameters in the Studio launch before deployment.\n");
        summary.append("\n## Application changes\n\n");
        changes.forEach(change -> summary.append("- ").append(change.path()).append("\n"));
        findings.forEach(note -> summary.append("- ").append(note).append("\n"));
        if (!request.references().isEmpty()) {
            summary.append("\n## Reference sources\n\n");
            if (references.isEmpty()) summary.append("No matching public types were found.\n");
            for (ReferenceSources.Evidence entry : references) {
                summary.append("- ").append(entry.type()).append(" — ").append(entry.coordinates())
                        .append(" (requested ").append(entry.requiredVersion() == null ? "version unknown" : entry.requiredVersion())
                        .append(entry.versionMatches() ? ", declared version matches)" : ", version unverified or different)")
                        .append("   ").append(String.join(", ", entry.declarations())).append("\n");
            }
        }
        summary.append("\nReview unresolved Spring registrations after Maven reload. Verify local settings, startup and message delivery before deployment.\n");
        if (MavenProjectBootstrap.bytes(root, report) != null) throw new IOException("Review report already exists " + report);
        changes.add(0, new Change(report, null, MavenProjectBootstrap.encode(summary.toString().getBytes(StandardCharsets.UTF_8))));
        Options options = new Options(module.getMetaVersion(), module.getApplicationPackageName(), Integer.parseInt(module.getPort()));
        return new Preview(request, inspection, new Plan(options, pack.packVersion(), request.json(), changes, List.of()),
                List.copyOf(findings), references, report);
    }

    private static void stage(Path staging, String path, String text) throws IOException {
        Path file = MavenProjectBootstrap.safe(staging, path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
    }

    public static Path apply(Path root, Preview preview, Runnable cancelled) throws Exception {
        root = root.toAbsolutePath().normalize();
        Preview current = prepare(root, preview.request(), cancelled);
        if (!current.equals(preview)) throw new IOException("Sources, build settings or reference evidence changed. Preview again.");
        return MavenProjectBootstrap.commit(root, current.writes(), false, cancelled);
    }
}
