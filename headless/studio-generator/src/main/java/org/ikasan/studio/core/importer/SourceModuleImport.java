package org.ikasan.studio.core.importer;
import org.ikasan.studio.core.project.StudioProjectLayout;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.Position;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.ImportDeclaration;
import com.github.javaparser.ast.Node;
import com.github.javaparser.ast.PackageDeclaration;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.Parameter;
import com.github.javaparser.ast.body.TypeDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.ArrayInitializerExpr;
import com.github.javaparser.ast.expr.AssignExpr;
import com.github.javaparser.ast.expr.BinaryExpr;
import com.github.javaparser.ast.expr.ClassExpr;
import com.github.javaparser.ast.expr.EnclosedExpr;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MemberValuePair;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.NameExpr;
import com.github.javaparser.ast.expr.ObjectCreationExpr;
import com.github.javaparser.ast.expr.SimpleName;
import com.github.javaparser.ast.expr.SingleMemberAnnotationExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;
import com.github.javaparser.ast.stmt.ReturnStmt;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.printer.configuration.DefaultConfigurationOption;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration.ConfigOption;
import com.github.javaparser.printer.configuration.DefaultPrinterConfiguration;
import com.github.javaparser.printer.configuration.PrinterConfiguration;
import java.io.*;
import java.io.OutputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Exclusion;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generation.JavaSourceNames;
import org.ikasan.studio.core.generator.DebugTransitionComponentTemplate;
import org.ikasan.studio.core.generator.DeepCopyUtilTemplate;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Candidate;
import org.ikasan.studio.core.importer.SourceCheckoutIdentity.Inspection;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.model.ikasan.instance.Module;

/** Offline, source-assisted import. Never loads application classes, runs Maven, or changes the source checkout. */
public final class SourceModuleImport {
    private SourceModuleImport() { }
    private static final Set<String> SKIP = Set.of(".git", ".idea", "target", "build", ".gradle", "node_modules", "generated");
    private static final int LIMIT = 10_000;
    private static final long MAX_BYTES = 2 * 1024 * 1024;
    private static final String UNSCANNED_PROVIDER = "Copied Spring provider is outside destination component scanning: ";
    private static final Set<String> SPRING_COMPONENTS = Set.of(
            "Component", "Configuration", "Service", "Repository", "Controller", "RestController");

    public record FileChoice(String source, String destination, String bytes, String previous,
                             boolean recommended, boolean wiring, String reason, boolean identicalToDestination, String originalBytes) {
        public FileChoice(String source, String destination, String bytes, String previous,
                          boolean recommended, boolean wiring, String reason, boolean identicalToDestination) {
            this(source, destination, bytes, previous, recommended, wiring, reason, identicalToDestination, bytes);
        }
        public FileChoice(String source, String destination, String bytes, String previous,
                          boolean recommended, boolean wiring, String reason) {
            this(source, destination, bytes, previous, recommended, wiring, reason,
                    previous != null && Objects.equals(bytes, previous));
        }
    }
    public enum SupportStatus { SUPPLIED, ORIGINAL_DIFFERS, DESTINATION_DIFFERS, DESTINATION_MISSING, UNVERIFIED }
    /** Studio-provided support classes; only explicit reviewed copies become developer customisations. */
    public record ManagedFile(String source, String destination, String bytes, String current, SupportStatus status,
                              boolean identicalToDestination) {
        /** Cached during background analysis; encoded-byte equality retains comments, whitespace and line endings. */
        public ManagedFile(String source, String destination, String bytes, String current, SupportStatus status) {
            this(source, destination, bytes, current, status, current != null && Objects.equals(bytes, current));
        }
    }
    public static final String SUPPORT_CUSTOMISATIONS = "user/import-reviews/support-customisations.txt";
    private static final Map<String, String> SUPPORT_CLASSES = Map.of(
            DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_PACKAGE + "." + DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_CLASS_NAME,
            "user/src/main/java/" + DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_PACKAGE.replace('.', '/') + "/" + DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_CLASS_NAME + ".java",
            DeepCopyUtilTemplate.DEEP_COPY_UTIL_PACKAGE + "." + DeepCopyUtilTemplate.DEEP_COPY_UTIL_CLASS_NAME,
            "user/src/main/java/" + DeepCopyUtilTemplate.DEEP_COPY_UTIL_PACKAGE.replace('.', '/') + "/" + DeepCopyUtilTemplate.DEEP_COPY_UTIL_CLASS_NAME + ".java");
    public record BeanRequirement(String name, String type, String generatedFile, int line,
                                  List<String> sourceDefinitions, boolean generatedProvider) {
        public BeanRequirement(String name, String type, String generatedFile, int line, List<String> sourceDefinitions) {
            this(name, type, generatedFile, line, sourceDefinitions, false);
        }
    }
    public enum ReviewKind { BEAN, SOURCE, RESOURCE, WIRING, DEPENDENCY, SUPPORT_COMPARE, SUPPORT_REPAIR, SCAN, BEAN_LOSS }
    public record ReviewAction(ReviewKind kind, String subject, List<String> evidence) { }
    public record PropertyFile(String source, String text, String environment, String moduleName) {
        public PropertyFile(String source, String text, String environment) {
            this(source, text, environment, null);
        }
    }
    public record DependencyChoice(String id, Dependency dependency, boolean importable, String reason) { }
    public record Analysis(Path sourceRoot, Path destinationRoot, List<FileChoice> files,
                           List<BeanRequirement> beans, List<PropertyFile> properties,
                           List<DependencyChoice> dependencies, List<String> notes, String originalPom, Map<String, String> generatedInputs,
                           List<ManagedFile> managedFiles, Map<String, String> supportInputs, SourceCheckoutIdentity.Check identity,
                           InlineWiring inlineWiring, Map<BeanRequirement, String> resolvedLibraryFactories,
                           Map<BeanRequirement, String> libraryProblems) {
        public Analysis(Path sourceRoot, Path destinationRoot, List<FileChoice> files,
                        List<BeanRequirement> beans, List<PropertyFile> properties, List<DependencyChoice> dependencies,
                        List<String> notes, String originalPom, Map<String, String> generatedInputs,
                        List<ManagedFile> managedFiles, Map<String, String> supportInputs, SourceCheckoutIdentity.Check identity) {
            this(sourceRoot, destinationRoot, files, beans, properties, dependencies, notes, originalPom,
                    generatedInputs, managedFiles, supportInputs, identity, new InlineWiring(List.of(), List.of()), Map.of(), Map.of());
        }

        public List<InlineFactoryCall> inlineFactoryCalls() {
            return inlineWiring.factories();
        }

        /** Only a source file present in the saved, reviewed destination may stand in for a library factory. */
        public Path copiedFactorySource(InlineFactoryCall call) {
            String path = StudioProjectLayout.developerRoot(destinationRoot) + "src/main/java/" + call.factoryClass().replace('.', '/') + ".java";
            return files.stream().anyMatch(file -> file.previous() != null && file.destination().equals(path))
                    ? destinationRoot.resolve(path) : null;
        }

        public Analysis withResolvedLibraryFactories(Map<BeanRequirement, String> resolved) {
            return withLibraryReview(resolved, Map.of());
        }

        public Analysis withLibraryReview(Map<BeanRequirement, String> resolved, Map<BeanRequirement, String> problems) {
            return new Analysis(sourceRoot, destinationRoot, files, beans, properties, dependencies, notes, originalPom,
                    generatedInputs, managedFiles, supportInputs, identity, inlineWiring, Map.copyOf(resolved), Map.copyOf(problems));
        }

        /** The source transfer never relies on the pre-import IDE classpath. */
        public Analysis forSourceTransfer() {
            if (inlineFactoryCalls().isEmpty()) return this;
            return new Analysis(sourceRoot, destinationRoot, files, beans, properties, dependencies, notes, originalPom,
                    generatedInputs, managedFiles, supportInputs, identity,
                    new InlineWiring(List.of(), inlineWiring.constructions()), Map.of(), Map.of());
        }

        public PropertyFile suggestedProperties() {
            String expected = identity.expected();
            List<PropertyFile> reactor = properties.stream()
                    .filter(file -> SourceCheckoutIdentity.reactorProperties(file.source())).toList();
            if (reactor.isEmpty()) {
                List<PropertyFile> main = properties.stream().filter(file ->
                        file.source().equals("src/main/resources/application.properties")
                                || file.source().endsWith("/src/main/resources/application.properties")).toList();
                return main.size() == 1 ? main.get(0) : null;
            }
            if (!SourceCheckoutIdentity.literal(expected)) return null;
            List<PropertyFile> exact = reactor.stream().filter(file -> expected.equals(file.moduleName())).toList();
            if (!exact.isEmpty()) return exact.size() == 1 ? exact.get(0) : null;
            List<PropertyFile> named = reactor.stream()
                    .filter(file -> !SourceCheckoutIdentity.literal(file.moduleName())
                            && Path.of(file.source()).getFileName().toString().equals(expected + ".properties")).toList();
            return named.size() == 1 ? named.get(0) : null;
        }
    }

    /** Normal and explicitly customisable support sources share the same protected import path. */
    public static List<FileChoice> importableFiles(Analysis analysis) {
        List<FileChoice> result = new ArrayList<>(analysis.files());
        analysis.managedFiles().stream().filter(file -> supportDestination(file.destination()))
                .map(file -> new FileChoice(file.source(), file.destination(), file.bytes(), file.current(), false, false,
                        supportDescription(file.status()))).forEach(result::add);
        return List.copyOf(result);
    }

    private static String supportMarker(Path destination) {
        return StudioProjectLayout.resolveApplicationFile(SUPPORT_CUSTOMISATIONS, StudioProjectLayout.common(destination));
    }

    private static boolean supportDestination(String path) {
        return SUPPORT_CLASSES.containsValue(path.startsWith("jar/src/") ? "user/" + path.substring(4) : path);
    }

    public static boolean preserveSupportCustomisation(Path root, String packageName, String className) throws IOException {
        String destination = StudioProjectLayout.developerRoot(root) + "src/main/java/" + packageName.replace('.', '/') + "/" + className + ".java";
        return supportDestination(destination) && Files.exists(safe(root, destination), LinkOption.NOFOLLOW_LINKS)
                && supportCustomisations(existing(safe(root, supportMarker(root)))).contains(destination);
    }

    private static Set<String> supportCustomisations(String encoded) throws IOException {
        Set<String> paths = new TreeSet<>();
        if (encoded != null) for (String path : decode(encoded).lines().toList()) {
            if (path.isBlank() || path.startsWith("#")) continue;
            if (!supportDestination(path)) throw new IOException("Invalid support customisation path: " + path);
            paths.add(path);
        }
        return paths;
    }

    private record JavaSource(Path path, String relative, String bytes, CompilationUnit unit, String pkg, boolean wiring) { }

    public static Analysis analyse(Path sourceDirectory, Path destinationDirectory, Runnable checkCancelled) throws Exception {
        return analyse(sourceDirectory, destinationDirectory, null, checkCancelled);
    }

    public static Analysis analyse(Path sourceDirectory, Path destinationDirectory, String sourceModule,
                                   Runnable checkCancelled) throws Exception {
        Inspection inspection = SourceCheckoutIdentity.inspect(sourceDirectory, destinationDirectory, checkCancelled);
        Candidate candidate = sourceModule == null ? inspection.automaticCandidate()
                : inspection.candidates().stream().filter(c -> c.directory().equals(sourceModule)).findFirst().orElse(null);
        if (candidate == null) throw new IOException("Multiple source modules found. Choose the source module before analysing.");
        Path source = inspection.sourceRoot(), destination = inspection.destinationRoot();
        List<String> notes = new ArrayList<>();
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        Map<String, JavaSource> classes = new TreeMap<>();
        Set<String> ambiguous = new TreeSet<>();
        List<JavaSource> units = new ArrayList<>();
        List<PropertyFile> properties = new ArrayList<>();
        List<Path> poms = new ArrayList<>();
        long sourceBytes = 0;
        for (Path file : inventory(source, destination, checkCancelled)) {
            checkCancelled.run();
            if (!inspection.includes(candidate, file)) continue;
            String relative = relative(source, file);
            if (relative.endsWith(".java") || relative.endsWith(".properties") || file.getFileName().toString().equals("pom.xml")) {
                sourceBytes += Files.size(file);
                if (sourceBytes > 64L * 1024 * 1024) throw new IOException("Source analysis exceeds 64 MiB; select a narrower module directory.");
            }
            if (relative.endsWith("/src/main/java/module-info.java") || relative.equals("src/main/java/module-info.java")) continue;
            if (relative.endsWith(".java") && (relative.startsWith("src/main/java/") || relative.contains("/src/main/java/"))) {
                byte[] bytes = read(file);
                ParseResult<CompilationUnit> result = parser.parse(new String(bytes, StandardCharsets.UTF_8));
                if (!result.isSuccessful() || result.getResult().isEmpty()) {
                    notes.add("Cannot parse source; review manually: " + relative); continue;
                }
                CompilationUnit unit = result.getResult().get();
                String pkg = unit.getPackageDeclaration().map(PackageDeclaration::getNameAsString).orElse("");
                boolean wiring = unit.getTypes().stream().anyMatch(t -> t.getAnnotations().stream()
                        .anyMatch(a -> Set.of("Configuration", "SpringBootApplication", "SpringBootConfiguration").contains(a.getName().getIdentifier())));
                wiring |= unit.findAll(MethodDeclaration.class).stream().anyMatch(m -> m.getAnnotations().stream()
                        .anyMatch(a -> a.getName().getIdentifier().equals("Bean")));
                JavaSource java = new JavaSource(file, relative, encode(bytes), unit, pkg, wiring);
                units.add(java);
                for (TypeDeclaration<?> type : unit.getTypes()) {
                    String name = (pkg.isEmpty() ? "" : pkg + ".") + type.getNameAsString();
                    if (classes.putIfAbsent(name, java) != null) ambiguous.add(name);
                }
            } else if (relative.endsWith(".properties") && (relative.startsWith("config/") || relative.contains("/config/")
                    || relative.startsWith("src/main/resources/") || relative.contains("/src/main/resources/"))) {
                String name = file.getFileName().toString();
                String text = new String(read(file), StandardCharsets.ISO_8859_1);
                String moduleName = null;
                if (SourceCheckoutIdentity.reactorProperties(relative)) {
                    try {
                        moduleName = EnvironmentProperties.parse(text).getProperty("module.name");
                    } catch (IOException invalid) {
                        // Keep the file available for explicit review.
                    }
                }
                properties.add(new PropertyFile(relative, text,
                        name.startsWith("application-") ? name.substring(12, name.length() - 11) : "", moduleName));
            } else if (file.getFileName().toString().equals("pom.xml")) poms.add(file);
        }
        ambiguous.forEach(name -> { classes.remove(name); notes.add("Ambiguous class in multiple source modules; no automatic match: " + name); });
        if (units.isEmpty()) throw new IOException("No Java sources found under src/main/java. Select the original Maven project or reactor directory.");
        List<ManagedFile> managed = new ArrayList<>();
        Map<String, String> supportInputs = new TreeMap<>();
        String customisations = supportMarker(destination);
        supportInputs.put(customisations, Objects.toString(existing(safe(destination, customisations)), ""));
        supportInputs.putAll(destinationWiring(destination, parser, checkCancelled));
        Map<String, String> expectedSupport = expectedSupport(destination, units, supportInputs, notes);
        for (Iterator<JavaSource> iterator = units.iterator(); iterator.hasNext();) {
            JavaSource java = iterator.next();
            String support = supportPath(java);
            if (support == null) continue;
            String expected = expectedSupport.get(support);
            support = StudioProjectLayout.resolveApplicationFile(support, StudioProjectLayout.common(destination));
            String current = existing(safe(destination, support));
            SupportStatus status = current == null ? SupportStatus.DESTINATION_MISSING
                    : expected == null ? SupportStatus.UNVERIFIED
                    : !sameJava(parser, decode(current), expected) ? SupportStatus.DESTINATION_DIFFERS
                    : sameJava(parser, decode(java.bytes()), decode(current)) ? SupportStatus.SUPPLIED : SupportStatus.ORIGINAL_DIFFERS;
            managed.add(new ManagedFile(java.relative(), support, java.bytes(), current, status));
            iterator.remove();
            classes.entrySet().removeIf(entry -> entry.getValue() == java);
        }
        managed.sort(Comparator.comparing(ManagedFile::source));
        List<BeanRequirement> beans = new ArrayList<>();
        Set<JavaSource> recommended = new LinkedHashSet<>();
        Path generated = safe(destination, "generated/src/main/java");
        if (!Files.isDirectory(generated)) throw new IOException("Generate/import the destination module before reviewing its source checkout.");
        Map<String, String> generatedInputs = new TreeMap<>();
        Map<String, CompilationUnit> generatedUnits = new LinkedHashMap<>();
        for (Path file : inventory(generated, null, checkCancelled)) {
            if (!file.toString().endsWith(".java")) continue;
            byte[] generatedBytes = read(file);
            generatedInputs.put(relative(destination, file), encode(generatedBytes));
            ParseResult<CompilationUnit> result = parser.parse(new String(generatedBytes, StandardCharsets.UTF_8));
            if (!result.isSuccessful() || result.getResult().isEmpty()) throw new IOException("Cannot inspect generated Java: " + relative(destination, file));
            CompilationUnit unit = result.getResult().get();
            generatedUnits.put(relative(destination, file), unit);
            // Factories can construct an implementation directly rather than inject it through @Resource.
            for (String reference : references(unit, unit, classes.keySet())) {
                JavaSource found = classes.get(reference);
                if (found != null && !found.wiring()) recommended.add(found);
            }
            for (FieldDeclaration field : unit.findAll(FieldDeclaration.class)) {
                Optional<AnnotationExpr> resource = field.getAnnotations().stream().filter(a -> a.getName().getIdentifier().equals("Resource")).findFirst();
                if (resource.isEmpty()) continue;
                for (VariableDeclarator variable : field.getVariables()) {
                    String type = resolve(variable.getType().asString(), unit, classes.keySet());
                    if (type.startsWith("org.ikasan.builder.")) continue;
                    String name = variable.getNameAsString();
                    if (resource.get().isNormalAnnotationExpr()) {
                        for (MemberValuePair pair : resource.get().asNormalAnnotationExpr().getPairs())
                            if (pair.getNameAsString().equals("name") && pair.getValue().isStringLiteralExpr()) name = pair.getValue().asStringLiteralExpr().asString();
                    }
                    JavaSource found = classes.get(type);
                    if (found != null && !found.wiring()) recommended.add(found);
                    List<String> evidence = new ArrayList<>();
                    for (JavaSource original : units) {
                        checkCancelled.run();
                        for (MethodDeclaration method : original.unit().findAll(MethodDeclaration.class)) {
                            Optional<AnnotationExpr> bean = method.getAnnotations().stream().filter(a -> a.getName().getIdentifier().equals("Bean")).findFirst();
                            if (bean.isEmpty()) continue;
                            String returns = resolve(method.getType().asString(), original.unit(), classes.keySet());
                            if (name.equals(method.getNameAsString()) || type.equals(returns)) {
                                evidence.add(original.relative() + ":" + method.getBegin().map(p -> p.line).orElse(1)
                                        + " — @Bean " + method.getNameAsString() + " returns " + returns);
                                // Method-local implementation types are useful even for interface-typed Resource fields.
                                for (String reference : references(method, original.unit(), classes.keySet())) {
                                    JavaSource referenced = classes.get(reference);
                                    if (referenced != null && !referenced.wiring()) recommended.add(referenced);
                                }
                            }
                        }
                    }
                    beans.add(new BeanRequirement(name, type, relative(destination, file),
                            variable.getBegin().map(p -> p.line).orElse(1), List.copyOf(evidence)));
                }
            }
        }
        Set<String> knownTypes = new HashSet<>(classes.keySet());
        generatedUnits.values().forEach(unit -> unit.getTypes().forEach(type -> knownTypes.add(
                unit.getPackageDeclaration().map(pkg -> pkg.getNameAsString() + ".").orElse("") + type.getNameAsString())));
        List<GeneratedProvider> providers = declaredProviders(generatedUnits, knownTypes);
        beans = beans.stream().map(bean -> {
            String type = resolve(bean.type(), generatedUnits.get(bean.generatedFile()), knownTypes);
            boolean supplied = provided(providers, new BeanRequirement(bean.name(), type, bean.generatedFile(), bean.line(), bean.sourceDefinitions()));
            if (!supplied && !classes.containsKey(type)) {
                String contract = type;
                List<String> compatible = classes.keySet().stream().filter(name -> concreteSourceType(name, classes)
                        && sourceAssignableTo(name, contract, classes, new HashSet<>())).toList();
                // Never choose among multiple implementations of the same injected contract.
                if (compatible.size() == 1) {
                    type = compatible.get(0); recommended.add(classes.get(type));
                }
            }
            return new BeanRequirement(bean.name(), type, bean.generatedFile(), bean.line(), bean.sourceDefinitions(), supplied);
        }).toList();
        // Conservative source closure: explicit imports, wildcard imports used in the AST, and same-package types.
        Deque<JavaSource> pending = new ArrayDeque<>(recommended);
        while (!pending.isEmpty()) {
            checkCancelled.run();
            JavaSource original = pending.removeFirst();
            for (String reference : references(original.unit(), original.unit(), classes.keySet())) {
                JavaSource dependency = classes.get(reference);
                if (dependency != null && !dependency.wiring() && recommended.add(dependency)) pending.add(dependency);
            }
        }
        List<FileChoice> choices = new ArrayList<>();
        for (JavaSource java : units) {
            if (java.unit().getTypes().stream().anyMatch(t -> t.getAnnotations().stream().anyMatch(a ->
                    Set.of("SpringBootApplication", "SpringBootConfiguration").contains(a.getName().getIdentifier())))) {
                notes.add("Original bootstrap is not copied; Studio owns application startup: " + java.relative()); continue;
            }
            String target = StudioProjectLayout.developerRoot(destination) + "src/main/java/" + (java.pkg().isEmpty() ? "" : java.pkg().replace('.', '/') + "/") + java.path().getFileName();
            String previous = existing(safe(destination, target));
            boolean referenced = recommended.contains(java);
            boolean duplicate = java.unit().getTypes().stream().anyMatch(type -> ambiguous.contains((java.pkg().isEmpty() ? "" : java.pkg() + ".") + type.getNameAsString()));
            boolean debugSubclass = java.unit().getTypes().stream().filter(TypeDeclaration::isClassOrInterfaceDeclaration)
                    .map(TypeDeclaration::asClassOrInterfaceDeclaration)
                    .flatMap(type -> type.getExtendedTypes().stream()).anyMatch(type -> resolve(type.getNameWithScope(), java.unit(), SUPPORT_CLASSES.keySet())
                            .equals(DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_PACKAGE + "." + DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_CLASS_NAME));
            boolean newImplementation = previous == null && !java.wiring() && !duplicate && !debugSubclass;
            boolean suggested = !java.wiring() && !duplicate && !debugSubclass && (referenced || newImplementation);
            choices.add(new FileChoice(java.relative(), target, java.bytes(), previous, suggested, java.wiring(),
                    java.wiring() ? "Original Spring configuration: review duplicate beans and component scanning before selecting."
                            : duplicate ? "Ambiguous class in multiple source modules; select the correct implementation explicitly."
                            : debugSubclass ? "Flow debug subclass: Studio may already generate it; compare and select explicitly if needed."
                            : referenced ? "Referenced by generated code, a bean contract or a matching source implementation."
                            : newImplementation ? "New implementation/helper source with no destination file; selected for review, necessity is not proven by static analysis."
                            : "Existing destination source; compare and select explicitly if needed."));
        }
        // Keep explicitly named @PropertySource classpath resources at their original classpath paths.
        // application*.properties remain external environment choices to avoid duplicate application resources.
        Set<String> resources = new TreeSet<>();
        for (JavaSource java : recommended) for (AnnotationExpr annotation : java.unit().findAll(AnnotationExpr.class)) {
            if (!annotation.getName().getIdentifier().equals("PropertySource")) continue;
            for (StringLiteralExpr literal : annotation.findAll(StringLiteralExpr.class)) {
                String value = literal.asString();
                if (value.startsWith("classpath:") && value.endsWith(".properties") && !value.contains("${"))
                    resources.add(value.substring("classpath:".length()).replaceFirst("^/", ""));
            }
        }
        for (PropertyFile property : properties) {
            String marker = "src/main/resources/";
            int at = property.source().indexOf(marker);
            if (at < 0) continue;
            String resource = property.source().substring(at + marker.length());
            if (!resources.contains(resource) || Path.of(resource).getFileName().toString().startsWith("application")) continue;
            String target = StudioProjectLayout.developerRoot(destination) + "src/main/resources/" + resource;
            choices.add(new FileChoice(property.source(), target, encode(property.text().getBytes(StandardCharsets.ISO_8859_1)),
                    existing(safe(destination, target)), true, false, "Named @PropertySource resource of a recommended class; original classpath path is retained."));
        }
        Path runtimeProperties = safe(destination, "generated/src/main/resources/application.properties");
        if (Files.isRegularFile(runtimeProperties, LinkOption.NOFOLLOW_LINKS))
            supportInputs.put(relative(destination, runtimeProperties), encode(read(runtimeProperties)));
        addTrustedContextFactories(source, destination, inspection, candidate, parser, choices, generatedInputs, notes);
        choices.sort(Comparator.comparing(FileChoice::destination).thenComparing(FileChoice::source));
        String originalPom = destinationPomSnapshot(destination);
        List<DependencyChoice> dependencies = dependencies(source, poms, originalPom, notes);
        notes.add("Source transfer excludes generated/build output, tests and symbolic links. Configuration import checks for matching test properties separately for local launches.");
        notes.add("Static analysis cannot prove reflection, custom factories, external library internals, inherited Maven configuration or all resource usage. Review the original wiring and runtime-import report.");
        notes.add("Properties retain placeholders. Supply real environment settings; do not invent business defaults to suppress binding failures.");
        return new Analysis(source, destination, List.copyOf(choices), List.copyOf(beans), List.copyOf(properties),
                dependencies, List.copyOf(notes), originalPom, Map.copyOf(generatedInputs), List.copyOf(managed), Map.copyOf(supportInputs),
                new SourceCheckoutIdentity.Check(inspection, candidate, recommended.stream().map(java -> java.pkg() + "." + java.path().getFileName().toString().replace(".java", "")).sorted().toList()),
                inlineWiring(units, classes.keySet(), beans, providers, checkCancelled), Map.of(), Map.of());
    }

    /** Include developer registrations even when no corresponding file exists in the checkout. */
    private static Map<String, String> destinationWiring(Path destination, JavaParser parser, Runnable checkCancelled) throws IOException {
        Path sources = safe(destination, StudioProjectLayout.developerRoot(destination) + "src/main/java");
        if (!Files.isDirectory(sources, LinkOption.NOFOLLOW_LINKS)) return Map.of();
        Map<String, String> inputs = new TreeMap<>();
        for (Path file : inventory(sources, null, checkCancelled)) {
            checkCancelled.run();
            if (!file.toString().endsWith(".java")) continue;
            byte[] content = read(file);
            ParseResult<CompilationUnit> parsed = parser.parse(new String(content, StandardCharsets.UTF_8));
            if (parsed.isSuccessful() && parsed.getResult().isPresent()
                    && parsed.getResult().get().findAll(AnnotationExpr.class).stream()
                            .map(annotation -> annotation.getName().getIdentifier())
                            .anyMatch(name -> SPRING_COMPONENTS.contains(name) || name.equals("Bean") || name.equals("Import")))
                inputs.put(relative(destination, file), encode(content));
        }
        return inputs;
    }

    /** Keep the reflected binary name without duplicating its enclosing Spring configuration. */
    private static void addTrustedContextFactories(Path source, Path destination,
            SourceCheckoutIdentity.Inspection inspection, SourceCheckoutIdentity.Candidate candidate,
            JavaParser parser, List<FileChoice> choices, Map<String, String> generatedInputs, List<String> notes) throws IOException {
        Path properties = safe(destination, "generated/src/main/resources/application.properties");
        if (!Files.isRegularFile(properties, LinkOption.NOFOLLOW_LINKS)) return;
        Matcher names = Pattern.compile("org\\.ikasan\\.studio\\.boot\\.flow\\.[A-Za-z0-9_]+\\.ComponentFactory[A-Za-z0-9_]+\\$Trusted[A-Za-z0-9_]+ContextFactory")
                .matcher(new String(read(properties), StandardCharsets.ISO_8859_1));
        Set<String> seen = new HashSet<>();
        while (names.find()) {
            String binary = names.group();
            if (!seen.add(binary)) continue;
            int dollar = binary.indexOf('$'), dot = binary.lastIndexOf('.', dollar);
            String outer = binary.substring(0, dollar), nested = binary.substring(dollar + 1);
            String outerPath = "generated/src/main/java/" + outer.replace('.', '/') + ".java";
            String destinationJava = generatedInputs.get(outerPath);
            if (destinationJava != null && parser.parse(decode(destinationJava)).getResult().stream()
                    .flatMap(u -> u.findAll(ClassOrInterfaceDeclaration.class).stream())
                    .anyMatch(t -> t.getNameAsString().equals(nested))) continue;
            String target = StudioProjectLayout.developerRoot(destination) + "src/main/java/" + binary.replace('.', '/') + ".java";
            ArrayList<Path> matches = new ArrayList<>();
            for (String owner : candidate.ownedPomDirectories()) {
                Path file = safe(source, (owner.isBlank() ? "" : owner + "/") + "src/main/java/" + outer.replace('.', '/') + ".java");
                if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && inspection.includes(candidate, file)) matches.add(file);
            }
            // Generated Maven modules are deliberately excluded from ordinary source transfer.
            // Inspect only the selected application's exact factory path for this narrow exception.
            Path generatedOriginal = safe(source, (candidate.directory().isBlank() ? "" : candidate.directory() + "/") + outerPath);
            if (Files.isRegularFile(generatedOriginal, LinkOption.NOFOLLOW_LINKS) && !matches.contains(generatedOriginal))
                matches.add(generatedOriginal);
            if (matches.size() == 1) {
                Path file = matches.get(0);
                byte[] original = read(file);
                String sourcePath = relative(source, file);
                CompilationUnit unit = parser.parse(new String(original, StandardCharsets.UTF_8)).getResult().orElse(null);
                if (unit != null) {
                    ClassOrInterfaceDeclaration helper = unit.findAll(ClassOrInterfaceDeclaration.class).stream()
                            .filter(t -> t.getNameAsString().equals(nested) && t.isPublic() && t.isStatic()
                                    && t.getParentNode().filter(n -> n instanceof TypeDeclaration<?>).isPresent()
                                    && t.getExtendedTypes().size() == 1
                                    && resolve(t.getExtendedTypes().get(0).getNameWithScope(), unit, Set.of())
                                            .equals("org.apache.activemq.jndi.ActiveMQInitialContextFactory"))
                            .findFirst().orElse(null);
                    if (helper != null && helper.getConstructors().isEmpty() && helper.getFields().isEmpty()
                            && helper.getMethods().size() == 3
                            && unit.findAll(ClassOrInterfaceDeclaration.class).stream()
                                    .filter(t -> t.getNameAsString().startsWith("Trusted") && t.getNameAsString().endsWith("ContextFactory")).count() == 1
                            && choices.stream().noneMatch(choice -> choice.source().equals(sourcePath))
                            && helper.findAll(NameExpr.class).stream().noneMatch(n -> n.getNameAsString().equals(outer.substring(dot + 1)))
                            && helper.getMethods().stream().map(MethodDeclaration::getNameAsString).collect(Collectors.toSet())
                                    .equals(Set.of("initialFactoryName", "configure", "createConnectionFactory"))) {
                        ClassOrInterfaceDeclaration copy = helper.clone();
                        String simple = binary.substring(dot + 1);
                        copy.setStatic(false); copy.setName(simple);
                        copy.findAll(SimpleName.class).stream()
                                .filter(n -> n.asString().equals(nested)).forEach(n -> n.setIdentifier(simple));
                        CompilationUnit output = new CompilationUnit(); output.setPackageDeclaration(binary.substring(0, dot));
                        Set<String> used = copy.findAll(SimpleName.class).stream()
                                .map(SimpleName::asString).collect(Collectors.toSet());
                        unit.getImports().stream().filter(i -> i.isAsterisk() || used.contains(i.getName().getIdentifier()))
                                .forEach(i -> output.addImport(i.clone()));
                        output.addType(copy);
                        String bytes = encode(output.toString().getBytes(StandardCharsets.UTF_8));
                        String previous = existing(safe(destination, target));
                        choices.add(new FileChoice(relative(source, file), target, bytes, previous, true, false,
                                "Extracted JMS trusted-package context factory. The $ in the Java class name preserves the runtime binary name; "
                                        + "only this helper is copied, not its enclosing Spring configuration.",
                                Objects.equals(bytes, previous), encode(original)));
                        continue;
                    }
                }
            }
            notes.add("Missing runtime context factory: " + binary
                    + ". Its trusted-package configuration cannot be recovered automatically; review the original JMS provider source before running.");
        }
    }

    private static String supportPath(JavaSource java) {
        for (TypeDeclaration<?> type : java.unit().getTypes()) {
            String path = SUPPORT_CLASSES.get(java.pkg() + "." + type.getNameAsString());
            if (path != null && java.path().getFileName().toString().equals(type.getNameAsString() + ".java")) return path;
        }
        return null;
    }

    private static Map<String, String> expectedSupport(Path destination, List<JavaSource> units,
                                                      Map<String, String> inputs, List<String> notes) throws IOException {
        if (units.stream().noneMatch(java -> supportPath(java) != null)) return Map.of();
        String model = existing(safe(destination, ProjectArtifactRenderer.MODEL));
        if (model == null) {
            notes.add("Studio support templates could not be verified: save/generate the destination model, then analyse again.");
            return Map.of();
        }
        inputs.put(ProjectArtifactRenderer.MODEL, model);
        try {
            Module module = ComponentIO.deserializeModuleInstanceString(decode(model), ProjectArtifactRenderer.MODEL);
            return Map.of(
                    SUPPORT_CLASSES.get(DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_PACKAGE + "." + DebugTransitionComponentTemplate.DEBUG_TRANSITION_COMPONENT_CLASS_NAME), DebugTransitionComponentTemplate.create(module),
                    SUPPORT_CLASSES.get(DeepCopyUtilTemplate.DEEP_COPY_UTIL_PACKAGE + "." + DeepCopyUtilTemplate.DEEP_COPY_UTIL_CLASS_NAME), DeepCopyUtilTemplate.create(module));
        } catch (Exception problem) {
            notes.add("Studio support templates could not be verified against the destination model and installed meta-pack. Regenerate and analyse again; inspect Studio support files separately.");
            return Map.of();
        }
    }

    /** Ignore formatting and comments for classification; comparison retains the exact original bytes. */
    private static boolean sameJava(JavaParser parser, String left, String right) {
        ParseResult<CompilationUnit> first = parser.parse(left); ParseResult<CompilationUnit> second = parser.parse(right);
        if (!first.isSuccessful() || !second.isSuccessful() || first.getResult().isEmpty() || second.getResult().isEmpty()) return false;
        PrinterConfiguration printing = new DefaultPrinterConfiguration()
                .removeOption(new DefaultConfigurationOption(
                        ConfigOption.PRINT_COMMENTS))
                .removeOption(new DefaultConfigurationOption(
                        ConfigOption.PRINT_JAVADOC))
                .addOption(new DefaultConfigurationOption(
                        ConfigOption.END_OF_LINE_CHARACTER, "\n"));
        return first.getResult().get().toString(printing).equals(second.getResult().get().toString(printing));
    }

    private static boolean concreteSourceType(String name, Map<String, JavaSource> classes) {
        JavaSource source = classes.get(name);
        if (source == null) return false;
        return source.unit().getTypes().stream().filter(type -> (source.pkg().isEmpty() ? "" : source.pkg() + ".")
                        .concat(type.getNameAsString()).equals(name))
                .filter(TypeDeclaration::isClassOrInterfaceDeclaration)
                .map(TypeDeclaration::asClassOrInterfaceDeclaration)
                .anyMatch(type -> !type.isInterface() && !type.isAbstract() && type.isPublic());
    }

    private static boolean sourceAssignableTo(String name, String contract, Map<String, JavaSource> classes, Set<String> seen) {
        if (name.equals(contract)) return true;
        if (!seen.add(name) || !classes.containsKey(name)) return false;
        JavaSource source = classes.get(name);
        for (TypeDeclaration<?> type : source.unit().getTypes()) {
            if (!((source.pkg().isEmpty() ? "" : source.pkg() + ".") + type.getNameAsString()).equals(name)
                    || !type.isClassOrInterfaceDeclaration()) continue;
            ClassOrInterfaceDeclaration declaration = type.asClassOrInterfaceDeclaration();
            for (ClassOrInterfaceType parent : Stream.concat(declaration.getImplementedTypes().stream(), declaration.getExtendedTypes().stream()).toList())
                if (sourceAssignableTo(resolve(parent.getNameWithScope(), source.unit(), classes.keySet()), contract, classes, seen)) return true;
        }
        return false;
    }

    private static Set<String> references(Node node, CompilationUnit unit, Set<String> names) {
        Set<String> result = new TreeSet<>();
        for (ClassOrInterfaceType type : node.findAll(ClassOrInterfaceType.class)) result.add(resolve(type.getNameWithScope(), unit, names));
        for (NameExpr name : node.findAll(NameExpr.class)) result.add(resolve(name.getNameAsString(), unit, names));
        // Static imports may reference local helper classes without a type expression.
        unit.getImports().stream().filter(ImportDeclaration::isStatic).forEach(i -> {
            String name = i.getNameAsString();
            while (name.contains(".")) { if (names.contains(name)) result.add(name); name = name.substring(0, name.lastIndexOf('.')); }
        });
        return result;
    }

    private static String resolve(String type, CompilationUnit unit, Set<String> names) {
        type = type.replaceAll("<.*>", "").replace("[]", "");
        if (names.contains(type) || type.contains(".") && Character.isLowerCase(type.charAt(0))) return type;
        for (ImportDeclaration imported : unit.getImports()) {
            if (imported.isStatic()) continue;
            String name = imported.getNameAsString();
            if (!imported.isAsterisk() && name.endsWith("." + type)) return name;
        }
        String local = unit.getPackageDeclaration().map(p -> p.getNameAsString() + ".").orElse("") + type;
        if (names.contains(local)) return local;
        List<String> wildcard = new ArrayList<>();
        for (ImportDeclaration imported : unit.getImports()) if (imported.isAsterisk() && !imported.isStatic()) {
            String candidate = imported.getNameAsString() + "." + type;
            if (names.contains(candidate)) wildcard.add(candidate);
        }
        return wildcard.size() == 1 ? wildcard.get(0) : type;
    }

    private static List<DependencyChoice> dependencies(Path source, List<Path> poms, String destinationPom, List<String> notes) throws Exception {
        Model target = pom(decode(destinationPom));
        Set<String> existing = new HashSet<>();
        target.getDependencies().forEach(d -> existing.add(coordinate(d)));
        Properties shared = new Properties();
        Path rootPom = safe(source, "pom.xml");
        if (poms.contains(rootPom) && Files.isRegularFile(rootPom)) shared.putAll(pom(new String(read(rootPom), StandardCharsets.UTF_8)).getProperties());
        Map<String, DependencyChoice> candidates = new TreeMap<>();
        for (Path path : poms) {
            Model model;
            try { model = pom(new String(read(path), StandardCharsets.UTF_8)); }
            catch (Exception failure) { notes.add("Cannot inspect Maven declarations: " + relative(source, path)); continue; }
            Properties values = new Properties(); values.putAll(shared); values.putAll(model.getProperties());
            for (Dependency declared : model.getDependencies()) {
                Dependency dependency = declared.clone();
                dependency.setGroupId(expand(dependency.getGroupId(), values));
                dependency.setArtifactId(expand(dependency.getArtifactId(), values));
                dependency.setVersion(expand(dependency.getVersion(), values));
                dependency.setClassifier(expand(dependency.getClassifier(), values));
                dependency.setType(expand(dependency.getType(), values));
                dependency.setScope(expand(dependency.getScope(), values));
                for (Exclusion exclusion : dependency.getExclusions()) {
                    exclusion.setGroupId(expand(exclusion.getGroupId(), values));
                    exclusion.setArtifactId(expand(exclusion.getArtifactId(), values));
                }
                String id = coordinate(dependency);
                if (existing.contains(id) || "test".equals(dependency.getScope())) continue;
                List<String> reasons = new ArrayList<>();
                if (dependency.getGroupId() == null || dependency.getGroupId().startsWith("org.ikasan")
                        || dependency.getGroupId().startsWith("org.springframework")) {
                    reasons.add("Platform dependency. Adding it may change the selected meta-pack's baseline.");
                }
                if (Objects.toString(dependency.getVersion(), "").contains("${")) {
                    reasons.add("Unresolved version expression " + dependency.getVersion() + ".");
                }
                if (id.contains("${")) reasons.add("Unresolved expression in the Maven coordinates.");
                if (dependency.getSystemPath() != null) reasons.add("System path must be available in the destination.");
                if (dependency.getExclusions().stream().anyMatch(exclusion ->
                        Objects.toString(exclusion.getGroupId(), "").contains("${")
                                || Objects.toString(exclusion.getArtifactId(), "").contains("${"))) {
                    reasons.add("Unresolved expression in a dependency exclusion.");
                }
                if (dependency.getScope() != null && !Set.of("compile", "runtime", "provided").contains(dependency.getScope())) {
                    reasons.add("Scope '" + dependency.getScope() + "' requires manual review.");
                }
                String reason = reasons.isEmpty()
                        ? "Original Maven declaration included by default; versions, exclusions, scopes and optional flags are retained. An omitted version uses destination dependency management."
                        : String.join(" ", reasons);
                DependencyChoice candidate = new DependencyChoice(id, dependency, reasons.isEmpty(),
                        relative(source, path) + ": " + reason);
                DependencyChoice previous = candidates.putIfAbsent(id, candidate);
                if (previous != null && !Objects.equals(previous.dependency().getVersion(), dependency.getVersion()))
                    candidates.put(id, new DependencyChoice(id, dependency, false, "Different source modules declare different versions; resolve manually."));
            }
            if (model.getParent() != null || !model.getProfiles().isEmpty() || !model.getRepositories().isEmpty())
                notes.add("Review parent, dependency management, repositories, profiles and plugins from " + relative(source, path) + "; these are not copied.");
        }
        return List.copyOf(candidates.values());
    }

    private static String expand(String value, Properties values) {
        if (value == null) return null;
        for (int n = 0; n < 10; n++) {
            Matcher matcher = Pattern.compile("\\$\\{([^}]+)}").matcher(value);
            String expanded = matcher.replaceAll(m -> Matcher.quoteReplacement(values.getProperty(m.group(1), m.group())));
            if (expanded.equals(value)) break;
            value = expanded;
        }
        return value;
    }
    private static String coordinate(Dependency d) { return d.getGroupId() + ":" + d.getArtifactId() + ":" + d.getType() + ":" + Objects.toString(d.getClassifier(), ""); }
    private static Model pom(String text) throws Exception { return new MavenXpp3Reader().read(new StringReader(text)); }

    /** Same bounded, encoded snapshot as Analysis.originalPom(), without parsing the entire checkout before Maven sync. */
    public static String destinationPomSnapshot(Path destination) throws IOException {
        String snapshot = existing(safe(destination, StudioProjectLayout.applicationPom(destination)));
        if (snapshot == null) throw new IOException("The destination project has no pom.xml.");
        return snapshot;
    }

    public static String pomAfter(Analysis analysis, Set<String> dependencies) throws Exception {
        return pomAfter(analysis, dependencies, Set.of());
    }

    public static String pomAfter(Analysis analysis, Set<String> dependencies, Set<String> confirmedDependencies) throws Exception {
        if (dependencies.isEmpty()) return decode(analysis.originalPom());
        Model model = pom(decode(analysis.originalPom()));
        for (String id : new TreeSet<>(dependencies)) {
            DependencyChoice choice = analysis.dependencies().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow();
            if (!choice.importable() && !confirmedDependencies.contains(id)) throw new IOException("Resolve dependency manually: " + id);
            model.addDependency(choice.dependency().clone());
        }
        StringWriter writer = new StringWriter(); new MavenXpp3Writer().write(writer, model); return writer.toString();
    }

    public record DependencyComparison(String original, String destination) { }

    /** Compare the selected declaration, including review-only dependencies, without approving an import. */
    public static DependencyComparison compareDependency(Analysis analysis, String id) throws Exception {
        return compareDependency(analysis, id, false);
    }

    public static DependencyComparison compareDependency(Analysis analysis, String id, boolean staged) throws Exception {
        DependencyChoice choice = analysis.dependencies().stream().filter(d -> d.id().equals(id)).findFirst().orElseThrow();
        Dependency target = staged ? choice.dependency() : pom(decode(analysis.originalPom())).getDependencies().stream()
                .filter(d -> coordinate(d).equals(id)).findFirst().orElse(null);
        return new DependencyComparison(dependencyXml(choice.dependency()), dependencyXml(target));
    }

    private static String dependencyXml(Dependency dependency) throws IOException {
        if (dependency == null) return "";
        Model model = new Model(); model.setModelVersion("4.0.0"); model.addDependency(dependency.clone());
        StringWriter text = new StringWriter(); new MavenXpp3Writer().write(text, model); return text.toString();
    }

    public record InlineFactoryCall(BeanRequirement bean, String location, String factoryClass, String factoryType,
                                    List<String> arguments, boolean explicitlyImported, Map<String, String> sourceInputs) { }

    public record InlineConstruction(BeanRequirement bean, String source, int line, String originalBytes, String problem) {
        String location() { return source + ":" + line; }
    }

    /** Local constructors can be reviewed before any external factory is on the classpath. */
    public record InlineWiring(List<InlineFactoryCall> factories, List<InlineConstruction> constructions) { }

    private static final Set<String> FLOW_COMPONENT_METHODS = Set.of(
            "consumer", "producer", "converter", "filter", "translator", "singleRecipientRouter", "multiRecipientRouter");

    private static InlineWiring inlineWiring(List<JavaSource> units, Set<String> knownTypes, List<BeanRequirement> beans,
                                             List<GeneratedProvider> generated, Runnable checkCancelled) {
        Map<String, List<BeanRequirement>> byFlowAndComponent = beans.stream().filter(bean -> !bean.generatedProvider())
                .collect(Collectors.groupingBy(bean -> Path.of(bean.generatedFile()).getFileName() + ":" + bean.name()));
        Map<String, JavaSource> explicitImports = new HashMap<>();
        for (JavaSource source : units) {
            for (TypeDeclaration<?> type : source.unit().getTypes()) {
                if (!ordinaryConfiguration(type)) continue;
                for (AnnotationExpr annotation : type.getAnnotations()) {
                    if (!annotation.getName().getIdentifier().equals("Import") || !annotation.isSingleMemberAnnotationExpr()) continue;
                    Expression value = annotation.asSingleMemberAnnotationExpr().getMemberValue();
                    List<Expression> imports = value.isArrayInitializerExpr()
                            ? value.asArrayInitializerExpr().getValues() : List.of(value);
                    for (Expression item : imports) {
                        if (item instanceof ClassExpr literal) {
                            explicitImports.putIfAbsent(resolve(literal.getType().asString(), source.unit(), knownTypes), source);
                        }
                    }
                }
            }
        }
        List<InlineFactoryCall> result = new ArrayList<>();
        List<InlineConstruction> constructions = new ArrayList<>();
        Map<BeanRequirement, Integer> sites = new HashMap<>();
        for (JavaSource source : units) {
            checkCancelled.run();
            for (TypeDeclaration<?> owner : source.unit().getTypes()) {
                for (MethodDeclaration method : owner.getMethods()) {
                    if (method.getAnnotations().stream().noneMatch(annotation -> annotation.getName().getIdentifier().equals("Bean"))) continue;
                    for (MethodCallExpr component : method.findAll(MethodCallExpr.class)) {
                        if (!FLOW_COMPONENT_METHODS.contains(component.getNameAsString()) || component.getArguments().size() != 2
                                || !(component.getArgument(0) instanceof StringLiteralExpr name)) continue;
                        List<MethodCallExpr> builders = component.getScope().stream()
                                .flatMap(scope -> scope.findAll(MethodCallExpr.class).stream())
                                .filter(call -> call.getNameAsString().equals("getFlowBuilder")).toList();
                        if (builders.size() != 1 || builders.get(0).getArguments().size() != 1
                                || !(builders.get(0).getArgument(0) instanceof StringLiteralExpr flow)) continue;
                        String key = "ComponentFactory" + JavaSourceNames.toClassName(flow.asString()) + ".java:"
                                + JavaSourceNames.toVariableName(name.asString());
                        List<BeanRequirement> matches = byFlowAndComponent.getOrDefault(key, List.of());
                        if (matches.size() != 1) continue;
                        BeanRequirement bean = matches.get(0);
                        sites.merge(bean, 1, Integer::sum);
                        Expression argument = component.getArgument(1);
                        if (argument instanceof MethodCallExpr create && create.getNameAsString().equals("create")) {
                            result.add(inlineFactoryCall(source, owner, method, create, bean, knownTypes, explicitImports));
                        } else if (argument instanceof ObjectCreationExpr creation) {
                            String problem = constructionProblem(source, owner, method, creation, bean, knownTypes, generated);
                            constructions.add(new InlineConstruction(bean, source.relative(),
                                    creation.getBegin().map(position -> position.line).orElse(1), source.bytes(), problem));
                        }
                    }
                }
            }
        }
        // Retain ambiguity even when the transfer phase sets the library calls aside.
        constructions.replaceAll(call -> sites.get(call.bean()) == 1 ? call : new InlineConstruction(call.bean(),
                call.source(), call.line(), call.originalBytes(), "Multiple flow steps match this bean. Select the correct construction manually."));
        return new InlineWiring(List.copyOf(result), List.copyOf(constructions));
    }

    private static String constructionProblem(JavaSource source, TypeDeclaration<?> owner, MethodDeclaration method,
                                              ObjectCreationExpr creation, BeanRequirement bean, Set<String> knownTypes,
                                              List<GeneratedProvider> generated) {
        if (Stream.concat(owner.getAnnotations().stream(), method.getAnnotations().stream()).anyMatch(annotation ->
                annotation.getName().getIdentifier().equals("Profile") || annotation.getName().getIdentifier().startsWith("Conditional")))
            return "Check the original flow's profile or condition before registering this bean.";
        if (!creation.getArguments().isEmpty() || creation.getAnonymousClassBody().isPresent()
                || creation.getScope().isPresent() || creation.getTypeArguments().isPresent()
                || creation.getType().getTypeArguments().isPresent())
            return "Preserve the original constructor arguments or custom implementation in a user-owned @Bean.";
        String type = resolve(creation.getType().getNameWithScope(), source.unit(), knownTypes);
        if (!knownTypes.contains(type) || !type.equals(bean.type()))
            return "Check that the constructed type " + type + " matches the required bean and has a unique local source file.";
        if (conflictsWithBean(generated, bean)) return "Check the existing generated provider before registering this bean.";
        return null;
    }

    private static boolean ordinaryConfiguration(TypeDeclaration<?> type) {
        return type.getAnnotations().stream().anyMatch(annotation ->
                Set.of("Configuration", "SpringBootApplication").contains(annotation.getName().getIdentifier()))
                && type.getAnnotations().stream().noneMatch(annotation -> annotation.getName().getIdentifier().equals("Profile")
                        || annotation.getName().getIdentifier().startsWith("Conditional"));
    }

    private static InlineFactoryCall inlineFactoryCall(JavaSource source, TypeDeclaration<?> owner, MethodDeclaration method,
            MethodCallExpr create, BeanRequirement bean, Set<String> knownTypes, Map<String, JavaSource> explicitImports) {
        String location = source.relative() + ":" + create.getBegin().map(position -> position.line).orElse(1);
        Map<String, String> inputs = new LinkedHashMap<>();
        inputs.put(source.relative(), source.bytes());
        List<String> arguments = create.getArguments().stream()
                .map(argument -> inlineStringArgument(argument, owner, method)).toList();
        if (create.getScope().orElse(null) instanceof NameExpr receiver && isUnshadowed(method, receiver.getNameAsString())) {
            for (FieldDeclaration field : owner.getFields()) {
                if (field.isStatic() || field.getAnnotations().stream().noneMatch(annotation ->
                        Set.of("Resource", "Autowired").contains(annotation.getName().getIdentifier()))) continue;
                for (VariableDeclarator variable : field.getVariables()) {
                    if (!variable.getNameAsString().equals(receiver.getNameAsString())
                            || !(variable.getType() instanceof ClassOrInterfaceType type)) continue;
                    String factory = resolve(type.getNameWithScope(), source.unit(), knownTypes);
                    String suffix = type.getTypeArguments().isEmpty() ? ""
                            : type.getTypeArguments().get().size() == 1
                            && Set.of("String", "java.lang.String").contains(type.getTypeArguments().get().get(0).asString())
                            ? "<java.lang.String>" : null;
                    JavaSource registration = explicitImports.get(factory);
                    if (registration != null) inputs.put(registration.relative(), registration.bytes());
                    return new InlineFactoryCall(bean, location, factory,
                            factory.contains(".") && suffix != null ? factory + suffix : null, arguments, registration != null, Map.copyOf(inputs));
                }
            }
        }
        return new InlineFactoryCall(bean, location, "", null, arguments, false, Map.copyOf(inputs));
    }

    private static String inlineStringArgument(Expression argument, TypeDeclaration<?> owner, MethodDeclaration method) {
        // Only expand literal strings and constants in the owning flow. Bound cyclic or repeated references.
        Deque<Expression> pending = new ArrayDeque<>();
        pending.push(argument);
        StringBuilder value = new StringBuilder();
        int budget = 128;
        while (!pending.isEmpty()) {
            if (--budget < 0) return null;
            Expression part = pending.pop();
            if (part instanceof StringLiteralExpr literal) {
                value.append(literal.asString());
                if (value.length() > 16_384) return null;
            } else if (part instanceof EnclosedExpr enclosed) {
                pending.push(enclosed.getInner());
            } else if (part instanceof BinaryExpr binary && binary.getOperator() == BinaryExpr.Operator.PLUS) {
                pending.push(binary.getRight());
                pending.push(binary.getLeft());
            } else if (part instanceof NameExpr name && isUnshadowed(method, name.getNameAsString())) {
                List<VariableDeclarator> fields = owner.getFields().stream().filter(field -> field.isStatic() && field.isFinal())
                        .flatMap(field -> field.getVariables().stream())
                        .filter(variable -> variable.getNameAsString().equals(name.getNameAsString())
                                && Set.of("String", "java.lang.String").contains(variable.getType().asString())).toList();
                if (fields.size() != 1 || fields.get(0).getInitializer().isEmpty()) return null;
                pending.push(fields.get(0).getInitializer().get());
            } else return null;
        }
        return value.toString();
    }

    private static boolean isUnshadowed(MethodDeclaration method, String name) {
        return method.findAll(VariableDeclarator.class).stream().noneMatch(variable -> variable.getNameAsString().equals(name))
                && method.findAll(Parameter.class).stream()
                        .noneMatch(parameter -> parameter.getNameAsString().equals(name));
    }

    private record GeneratedProvider(String name, String type, boolean directImport, boolean explicitName,
                                     String owner, String implementation, String declaration, boolean factoryImport, MethodDeclaration method) { }

    private static String factoryImplementation(MethodDeclaration method, CompilationUnit unit, Set<String> knownTypes) {
        List<ReturnStmt> returns = method.findAll(ReturnStmt.class);
        if (returns.size() != 1) return "";
        Expression expression = returns.get(0).getExpression().orElse(null);
        if (expression instanceof NameExpr name) {
            if (method.findAll(AssignExpr.class).stream().anyMatch(assign -> assign.getTarget().equals(name))) return "";
            List<VariableDeclarator> variables = method.findAll(VariableDeclarator.class).stream()
                    .filter(variable -> variable.getNameAsString().equals(name.getNameAsString())).toList();
            expression = variables.size() == 1 ? variables.get(0).getInitializer().orElse(null) : null;
        }
        return expression != null && expression.isObjectCreationExpr()
                ? resolve(expression.asObjectCreationExpr().getType().asString(), unit, knownTypes) : "";
    }

    private static List<GeneratedProvider> declaredProviders(Map<String, CompilationUnit> units, Set<String> knownTypes) {
        List<GeneratedProvider> providers = new ArrayList<>();
        for (CompilationUnit unit : units.values()) for (TypeDeclaration<?> type : unit.getTypes()) {
            // Conditional providers require review rather than an assumption that their profile is active.
            if (type.getAnnotations().stream().anyMatch(a -> (a.getName().getIdentifier().equals("Profile") || a.getName().getIdentifier().startsWith("Conditional")))) continue;
            Optional<AnnotationExpr> component = type.getAnnotations().stream().filter(a -> SPRING_COMPONENTS
                    .contains(a.getName().getIdentifier())).findFirst();
            if (component.isEmpty()) continue;
            String qualified = unit.getPackageDeclaration().map(pkg -> pkg.getNameAsString() + ".").orElse("") + type.getNameAsString();
            String simpleName = type.getNameAsString();
            String defaultName = simpleName.length() > 1 && Character.isUpperCase(simpleName.charAt(0)) && Character.isUpperCase(simpleName.charAt(1))
                    ? simpleName : Character.toLowerCase(simpleName.charAt(0)) + simpleName.substring(1);
            boolean directImport = type.isClassOrInterfaceDeclaration()
                    && type.asClassOrInterfaceDeclaration().isPublic()
                    && !type.asClassOrInterfaceDeclaration().isInterface()
                    && !type.asClassOrInterfaceDeclaration().isAbstract()
                    && !component.get().getName().getIdentifier().equals("Configuration");
            for (String name : beanNames(component.get(), defaultName)) {
                providers.add(new GeneratedProvider(name, qualified, directImport, beanNames(component.get(), "").contains(name),
                        qualified, "", "", false, null));
            }
            boolean factoryImport = type.isClassOrInterfaceDeclaration() && type.isPublic()
                    && !type.asClassOrInterfaceDeclaration().isInterface() && !type.asClassOrInterfaceDeclaration().isAbstract()
                    && type.getAnnotations().stream().noneMatch(annotation -> Set.of("Import", "ImportResource",
                            "ComponentScan", "SpringBootApplication").contains(annotation.getName().getIdentifier()))
                    && type.getMethods().stream().filter(method -> method.getAnnotations().stream()
                            .anyMatch(annotation -> annotation.getName().getIdentifier().equals("Bean")))
                            .noneMatch(method -> method.getAnnotations().stream().anyMatch(annotation ->
                                    annotation.getName().getIdentifier().equals("Profile")
                                            || annotation.getName().getIdentifier().startsWith("Conditional")));
            for (MethodDeclaration method : type.getMethods()) {
                if (method.getAnnotations().stream().anyMatch(a -> (a.getName().getIdentifier().equals("Profile") || a.getName().getIdentifier().startsWith("Conditional")))) continue;
                Optional<AnnotationExpr> bean = method.getAnnotations().stream().filter(a -> a.getName().getIdentifier().equals("Bean")).findFirst();
                if (bean.isEmpty()) continue;
                String typeName = resolve(method.getType().asString(), unit, knownTypes);
                String declaration = bean.get() + " " + method.getDeclarationAsString(false, false, true);
                String annotations = method.getAnnotations().stream()
                        .filter(annotation -> annotation.getName().getIdentifier().equals("ConfigurationProperties"))
                        .map(AnnotationExpr::toString).collect(Collectors.joining(" "));
                if (!annotations.isEmpty()) declaration += "  " + annotations;
                String implementation = factoryImport ? factoryImplementation(method, unit, knownTypes) : "";
                for (String name : beanNames(bean.get(), method.getNameAsString())) {
                    providers.add(new GeneratedProvider(name, typeName, false, false, qualified, implementation,
                            declaration, factoryImport, method));
                }
            }
        }
        return providers;
    }

    private static List<String> beanNames(AnnotationExpr annotation, String fallback) {
        List<Expression> values = new ArrayList<>();
        if (annotation.isSingleMemberAnnotationExpr()) values.add(annotation.asSingleMemberAnnotationExpr().getMemberValue());
        if (annotation.isNormalAnnotationExpr()) annotation.asNormalAnnotationExpr().getPairs().stream()
                .filter(pair -> Set.of("value", "name").contains(pair.getNameAsString())).forEach(pair -> values.add(pair.getValue()));
        if (values.isEmpty()) return List.of(fallback);
        List<String> names = new ArrayList<>();
        for (Expression value : values) {
            if (value.isStringLiteralExpr() && !value.asStringLiteralExpr().asString().isBlank()) names.add(value.asStringLiteralExpr().asString());
            else if (value.isArrayInitializerExpr()) for (Expression item : value.asArrayInitializerExpr().getValues())
                if (item.isStringLiteralExpr() && !item.asStringLiteralExpr().asString().isBlank()) names.add(item.asStringLiteralExpr().asString());
        }
        return names;
    }

    private static boolean provided(List<GeneratedProvider> providers, BeanRequirement bean) {
        List<GeneratedProvider> named = providers.stream().filter(provider -> provider.name().equals(bean.name())).toList();
        if (!named.isEmpty()) return named.size() == 1 && named.get(0).type().equals(bean.type());
        return providers.stream().filter(provider -> provider.type().equals(bean.type())).count() == 1;
    }

    private static List<GeneratedProvider> reviewedProviders(Analysis analysis, Set<String> files, Map<String, String> reviewedJava) {
        return reviewedProviders(analysis, files, reviewedJava, true);
    }

    private static List<GeneratedProvider> reviewedProviders(Analysis analysis, Set<String> files,
                                                            Map<String, String> reviewedJava, boolean requireScannedPackage) {
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        Set<String> scanned = new HashSet<>();
        for (String encoded : analysis.generatedInputs().values()) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            ParseResult<CompilationUnit> parsed = parser.parse(decode(encoded));
            if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) continue;
            CompilationUnit unit = parsed.getResult().get();
            for (TypeDeclaration<?> type : unit.getTypes()) {
                if (type.getAnnotations().stream().anyMatch(a -> a.getName().getIdentifier().equals("Profile") || a.getName().getIdentifier().startsWith("Conditional"))) continue;
                boolean explicitScan = type.getAnnotations().stream().anyMatch(a -> a.getName().getIdentifier().equals("ComponentScan"));
                for (AnnotationExpr annotation : type.getAnnotations()) {
                    String name = annotation.getName().getIdentifier();
                    if (name.equals("ComponentScan")) {
                        if (annotation.isNormalAnnotationExpr() && annotation.asNormalAnnotationExpr().getPairs().stream()
                                .anyMatch(pair -> pair.getNameAsString().equals("excludeFilters"))) continue;
                        if (annotation.isSingleMemberAnnotationExpr()) collectLiteralPackages(annotation.asSingleMemberAnnotationExpr().getMemberValue(), scanned);
                        if (annotation.isNormalAnnotationExpr()) annotation.asNormalAnnotationExpr().getPairs().stream()
                                .filter(pair -> Set.of("value", "basePackages").contains(pair.getNameAsString()))
                                .forEach(pair -> collectLiteralPackages(pair.getValue(), scanned));
                    } else if (name.equals("SpringBootApplication")) {
                        boolean customScan = annotation.isNormalAnnotationExpr() && annotation.asNormalAnnotationExpr().getPairs().stream()
                                .anyMatch(pair -> Set.of("scanBasePackages", "scanBasePackageClasses", "exclude", "excludeName").contains(pair.getNameAsString()));
                        if (!explicitScan && !customScan) unit.getPackageDeclaration().ifPresent(pkg -> scanned.add(pkg.getNameAsString()));
                        if (annotation.isNormalAnnotationExpr()) annotation.asNormalAnnotationExpr().getPairs().stream()
                                .filter(pair -> pair.getNameAsString().equals("scanBasePackages"))
                                .forEach(pair -> collectLiteralPackages(pair.getValue(), scanned));
                    }
                }
            }
        }
        Set<String> explicitlyImported = new HashSet<>();
        Map<String, String> registrationInputs = new TreeMap<>(analysis.generatedInputs());
        analysis.supportInputs().entrySet().stream().filter(entry -> entry.getKey().endsWith(".java"))
                .forEach(entry -> registrationInputs.put(entry.getKey(), entry.getValue()));
        for (FileChoice file : analysis.files()) {
            if (files.contains(file.source()) && file.destination().endsWith(".java")) {
                registrationInputs.put(file.destination(), reviewedJava.containsKey(file.source())
                        ? encode(reviewedJava.get(file.source()).getBytes(StandardCharsets.UTF_8)) : file.bytes());
            }
        }
        Map<String, CompilationUnit> userUnits = new LinkedHashMap<>();
        for (Entry<String, String> input : registrationInputs.entrySet()) {
            ParseResult<CompilationUnit> parsed = parser.parse(decode(input.getValue()));
            if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) continue;
            CompilationUnit unit = parsed.getResult().get();
            String pkg = unit.getPackageDeclaration().map(PackageDeclaration::getNameAsString).orElse("");
            if (scanned.stream().noneMatch(base -> pkg.equals(base) || pkg.startsWith(base + "."))) continue;
            if (input.getKey().startsWith("user/") || input.getKey().startsWith("jar/src/")) userUnits.put(input.getKey(), unit);
            for (TypeDeclaration<?> type : unit.getTypes()) {
                if (type.getAnnotations().stream().map(annotation -> annotation.getName().getIdentifier())
                        .noneMatch(name -> SPRING_COMPONENTS.contains(name) || name.equals("SpringBootApplication"))) continue;
                if (type.getAnnotations().stream().anyMatch(annotation -> annotation.getName().getIdentifier().equals("Profile")
                        || annotation.getName().getIdentifier().startsWith("Conditional"))) continue;
                type.getAnnotations().stream().filter(annotation -> annotation.getName().getIdentifier().equals("Import"))
                        .flatMap(annotation -> annotation.findAll(ClassExpr.class).stream())
                        .map(literal -> resolve(literal.getType().asString(), unit, Set.of())).forEach(explicitlyImported::add);
            }
        }
        for (FileChoice file : analysis.files()) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            if (!file.source().endsWith(".java") || userUnits.containsKey(file.destination())) continue;
            String text = files.contains(file.source()) ? reviewedJava.getOrDefault(file.source(), decode(file.bytes()))
                    : file.previous() == null ? null : decode(file.previous());
            if (text == null) continue;
            ParseResult<CompilationUnit> parsed = parser.parse(text);
            if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) continue;
            CompilationUnit unit = parsed.getResult().get();
            String pkg = unit.getPackageDeclaration().map(PackageDeclaration::getNameAsString).orElse("");
            if (!requireScannedPackage || scanned.stream().anyMatch(base -> pkg.equals(base) || pkg.startsWith(base + "."))) {
                userUnits.put(file.destination(), unit);
            } else {
                CompilationUnit importedUnit = unit.clone();
                importedUnit.getTypes().removeIf(type -> !explicitlyImported.contains(pkg + "." + type.getNameAsString()));
                if (!importedUnit.getTypes().isEmpty()) userUnits.put(file.destination(), importedUnit);
            }
        }
        Set<String> known = new HashSet<>();
        userUnits.values().forEach(unit -> unit.getTypes().forEach(type -> known.add(
                unit.getPackageDeclaration().map(pkg -> pkg.getNameAsString() + ".").orElse("") + type.getNameAsString())));
        return declaredProviders(userUnits, known);
    }

    private static List<ReviewAction> lostBeanWiring(Analysis analysis, Set<String> files,
                                                   List<GeneratedProvider> proposed) {
        List<FileChoice> replacements = analysis.files().stream().filter(file -> files.contains(file.source())
                && file.previous() != null && file.destination().endsWith(".java")).toList();
        if (replacements.isEmpty()) return List.of();
        List<GeneratedProvider> current = reviewedProviders(analysis, Set.of(), Map.of());
        List<ReviewAction> losses = new ArrayList<>();
        for (BeanRequirement bean : analysis.beans()) {
            if (bean.generatedProvider() || !provided(current, bean) || provided(proposed, bean)) continue;
            for (GeneratedProvider provider : current) {
                if (!provider.type().equals(bean.type())) continue;
                String suffix = "/" + provider.owner().replace('.', '/') + ".java";
                for (FileChoice file : replacements) {
                    if (file.destination().endsWith(suffix)) {
                        losses.add(new ReviewAction(ReviewKind.BEAN_LOSS, file.destination(),
                                List.of(bean.name() + " : " + bean.type(), bean.generatedFile() + ":" + bean.line())));
                    }
                }
            }
        }
        return losses.stream().distinct().toList();
    }

    private static void collectLiteralPackages(Expression value, Set<String> packages) {
        if (value.isStringLiteralExpr()) {
            String pkg = value.asStringLiteralExpr().asString();
            if (!pkg.isBlank() && !pkg.contains("${") && !pkg.contains("#{")) packages.add(pkg);
        } else if (value.isArrayInitializerExpr()) value.asArrayInitializerExpr().getValues().forEach(item -> collectLiteralPackages(item, packages));
    }

    private record FactoryMatch(BeanRequirement bean, MethodDeclaration method) { }

    private record FactoryReview(String owner, Set<String> relatedTypes, List<String> declarations,
                                 List<String> warnings, boolean conflicts, List<FactoryMatch> matches) { }

    private static List<FactoryReview> factoryReviews(Analysis analysis, List<GeneratedProvider> scanned,
                                                      List<GeneratedProvider> available) {
        List<BeanRequirement> missing = analysis.beans().stream()
                .filter(bean -> !bean.generatedProvider() && !provided(scanned, bean)).toList();
        if (missing.isEmpty()) return List.of();
        Map<String, List<GeneratedProvider>> factories = available.stream().filter(GeneratedProvider::factoryImport)
                .filter(provider -> scanned.stream().noneMatch(active -> active.owner().equals(provider.owner())))
                .collect(Collectors.groupingBy(GeneratedProvider::owner, TreeMap::new, Collectors.toList()));
        if (factories.isEmpty()) return List.of();

        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        Map<String, CompilationUnit> generated = new LinkedHashMap<>();
        analysis.generatedInputs().forEach((path, encoded) -> parser.parse(decode(encoded)).getResult()
                .ifPresent(unit -> generated.put(path, unit)));
        List<GeneratedProvider> active = new ArrayList<>(scanned);
        active.addAll(declaredProviders(generated, Set.of()));
        List<FactoryReview> reviews = new ArrayList<>();
        for (Entry<String, List<GeneratedProvider>> factory : factories.entrySet()) {
            List<GeneratedProvider> methods = factory.getValue();
            List<BeanRequirement> related = missing.stream().filter(bean -> methods.stream().anyMatch(provider ->
                    provider.type().equals(bean.type()) || provider.implementation().equals(bean.type()))).toList();
            if (related.isEmpty()) continue;
            List<String> warnings = new ArrayList<>();
            Set<String> names = available.stream().filter(provider -> provider.owner().equals(factory.getKey()))
                    .map(provider -> provider.declaration().isEmpty() && !provider.explicitName()
                            ? provider.owner() : provider.name())
                    .collect(Collectors.toCollection(TreeSet::new));
            List<String> conflicts = names.stream().filter(name -> active.stream().anyMatch(provider -> provider.name().equals(name))
                    || available.stream().anyMatch(provider -> !provider.owner().equals(factory.getKey())
                            && provider.factoryImport() && provider.name().equals(name))).toList();
            for (String conflict : conflicts) warnings.add("Bean name '" + conflict + "' conflicts with another provider. Review before registering this factory.");
            boolean ambiguous = false;
            List<FactoryMatch> matches = new ArrayList<>();
            for (BeanRequirement bean : related) {
                if (factories.entrySet().stream().anyMatch(other -> !other.getKey().equals(factory.getKey())
                        && other.getValue().stream().anyMatch(provider ->
                                provider.type().equals(bean.type()) || provider.implementation().equals(bean.type())))) {
                    warnings.add("More than one copied factory can supply " + bean.type() + ". Review which factory owns this bean.");
                    ambiguous = true;
                }
                if (provided(methods, bean) && (!hasExplicitResourceName(analysis, bean)
                        || methods.stream().anyMatch(provider -> provider.name().equals(bean.name())
                                && provider.type().equals(bean.type())))) continue;
                List<GeneratedProvider> candidates = methods.stream().filter(provider -> provider.type().equals(bean.type())
                        || provider.implementation().equals(bean.type())).toList();
                List<MethodDeclaration> matching = candidates.stream().map(GeneratedProvider::method).distinct().toList();
                boolean oneIdentity = analysis.beans().stream().filter(required -> required.type().equals(bean.type()))
                        .map(BeanRequirement::name).distinct().count() == 1
                        && analysis.beans().stream().filter(required -> required.name().equals(bean.name()))
                                .map(BeanRequirement::type).distinct().count() == 1;
                boolean aliasAvailable = Stream.concat(active.stream(), available.stream())
                        .noneMatch(provider -> provider.name().equals(bean.name())
                                && matching.stream().noneMatch(method -> method == provider.method()));
                if (matching.size() == 1 && oneIdentity && aliasAvailable
                        && candidates.stream().allMatch(provider -> provider.implementation().equals(bean.type()))) {
                    matches.add(new FactoryMatch(bean, matching.get(0)));
                }
                String declarations = candidates.stream().map(provider -> provider.name() + " : " + provider.type())
                        .distinct().collect(Collectors.joining(", "));
                warnings.add("Generated injection requests " + bean.name() + " : " + bean.type()
                        + "; factory declares " + declarations + ". Review the bean name and declared return type.");
            }
            Set<String> relatedTypes = related.stream().map(BeanRequirement::type).collect(Collectors.toSet());
            reviews.add(new FactoryReview(factory.getKey(), relatedTypes,
                    methods.stream().map(GeneratedProvider::declaration).distinct().toList(),
                    List.copyOf(warnings), ambiguous || !conflicts.isEmpty(), List.copyOf(matches)));
        }
        return reviews;
    }

    /** Only concrete decisions for the live UI; the complete audit remains in report(). */
    public static List<ReviewAction> reviewActions(Analysis analysis, Set<String> files, Set<String> dependencies) {
        return reviewActions(analysis, files, dependencies, Map.of());
    }

    /** AST inspection belongs on a worker thread, including when reviewing staged diff contents. */
    public static List<ReviewAction> reviewActions(Analysis analysis, Set<String> files, Set<String> dependencies,
                                                  Map<String, String> reviewedJava) {
        return reviewActions(analysis, files, dependencies, reviewedJava, false);
    }

    private static List<ReviewAction> reviewActions(Analysis analysis, Set<String> files, Set<String> dependencies,
                                                   Map<String, String> reviewedJava, boolean finalReview) {
        List<GeneratedProvider> userProviders = reviewedProviders(analysis, files, reviewedJava);
        List<GeneratedProvider> availableProviders = reviewedProviders(analysis, files, reviewedJava, false);
        Set<String> scanWarnings = new HashSet<>();
        List<ReviewAction> actions = new ArrayList<>(lostBeanWiring(analysis, files, userProviders));
        for (BeanRequirement bean : analysis.beans()) if (!bean.generatedProvider() && !provided(userProviders, bean)) {
            List<String> evidence = new ArrayList<>();
            evidence.add(bean.generatedFile() + ":" + bean.line()); evidence.addAll(bean.sourceDefinitions());
            for (InlineConstruction call : analysis.inlineWiring().constructions()) {
                if (!call.bean().equals(bean)) continue;
                String problem = constructorBlocker(analysis, call, files, reviewedJava, availableProviders);
                evidence.add(call.location() + " — " + (problem != null ? problem :
                        "The flow constructs new " + bean.type() + "() directly. Register it as @Bean(\"" + bean.name()
                                + "\") in a scanned user configuration."));
            }
            // The final page has a more specific finding for each unresolved inline call.
            if (!finalReview || analysis.inlineFactoryCalls().stream().noneMatch(call -> call.bean().equals(bean))) {
                actions.add(new ReviewAction(ReviewKind.BEAN, bean.name() + " : " + bean.type(), List.copyOf(evidence)));
            }
            if (provided(availableProviders, bean) && scanWarnings.add(bean.type())) {
                actions.add(new ReviewAction(ReviewKind.SCAN,
                        UNSCANNED_PROVIDER + bean.type(),
                        List.of("Copying this source is not sufficient to register the bean. Add a user-owned @Configuration in a scanned package with @Import for the copied component or its configuration, then rebuild.",
                                bean.generatedFile() + ":" + bean.line())));
            }
        }
        for (FactoryReview factory : factoryReviews(analysis, userProviders, availableProviders)) {
            String sourceSuffix = "/" + factory.owner().replace('.', '/') + ".java";
            List<String> locations = analysis.files().stream().map(FileChoice::source)
                    .filter(path -> path.endsWith(sourceSuffix)).toList();
            List<String> declarations = new ArrayList<>(locations);
            declarations.addAll(factory.declarations());
            actions.add(new ReviewAction(ReviewKind.SCAN, UNSCANNED_PROVIDER + factory.owner(), List.copyOf(declarations)));
            if (!factory.warnings().isEmpty()) {
                List<String> warnings = new ArrayList<>(locations);
                warnings.addAll(factory.warnings());
                actions.add(new ReviewAction(ReviewKind.SCAN, "Review Spring factory wiring: " + factory.owner(), List.copyOf(warnings)));
            }
        }
        for (InlineFactoryCall call : analysis.inlineFactoryCalls()) {
            if (provided(userProviders, call.bean())) continue;
            String blocker = inlineFactoryBlocker(analysis, call, userProviders, availableProviders);
            if (finalReview && blocker == null) {
                blocker = "No adapter selected. Register the result of " + call.factoryClass()
                        + ".create() in a scanned user configuration using the arguments at this call site.";
            }
            if (blocker != null) actions.add(new ReviewAction(ReviewKind.SCAN,
                    "Review inline factory call for " + call.bean().name(), List.of(call.location(),
                    "Expected bean " + call.bean().name() + " of type " + call.bean().type()
                            + " at " + call.bean().generatedFile() + ":" + call.bean().line(), blocker)));
        }
        Set<String> referencedPaths = new HashSet<>();
        analysis.identity().matchedImplementations().forEach(type -> referencedPaths.add(StudioProjectLayout.developerRoot(analysis.destinationRoot()) + "src/main/java/" + type.replace('.', '/') + ".java"));
        for (FileChoice file : analysis.files()) {
            // A reviewed merge or signature change can intentionally differ from the checkout.
            if (finalReview && file.previous() != null) continue;
            if (file.wiring() && files.contains(file.source()))
                actions.add(new ReviewAction(ReviewKind.WIRING, file.destination(), List.of()));
            else if (!files.contains(file.source()) && file.recommended() && !file.source().endsWith(".java")
                    && !Objects.equals(file.bytes(), file.previous()))
                actions.add(new ReviewAction(ReviewKind.RESOURCE, file.destination(), List.of()));
            else if (!files.contains(file.source()) && (referencedPaths.contains(file.destination()) || !file.originalBytes().equals(file.bytes()))
                    && !Objects.equals(file.bytes(), file.previous()))
                actions.add(new ReviewAction(ReviewKind.SOURCE, file.destination(), List.of()));
        }
        for (DependencyChoice dependency : analysis.dependencies()) {
            if (dependencies.contains(dependency.id())) continue;
            String group = Objects.toString(dependency.dependency().getGroupId(), "");
            if (group.startsWith("org.ikasan") || group.startsWith("org.springframework")) continue;
            actions.add(new ReviewAction(ReviewKind.DEPENDENCY, dependency.id(),
                    dependency.importable() ? List.of() : List.of(dependency.reason())));
        }
        for (ManagedFile support : analysis.managedFiles()) {
            if (support.status() == SupportStatus.UNVERIFIED || support.status() == SupportStatus.DESTINATION_MISSING)
                actions.add(new ReviewAction(ReviewKind.SUPPORT_REPAIR, support.destination(), List.of()));
            else if (!files.contains(support.source()) && support.status() == SupportStatus.ORIGINAL_DIFFERS)
                actions.add(new ReviewAction(ReviewKind.SUPPORT_COMPARE, support.destination(), List.of()));
        }
        for (String note : analysis.notes()) if (note.startsWith("Cannot parse source;") || note.startsWith("Ambiguous class in multiple source modules;")
                || note.startsWith("Cannot inspect Maven declarations:") || note.startsWith("Missing runtime context factory:"))
            actions.add(new ReviewAction(ReviewKind.SCAN, note, List.of()));
        return List.copyOf(actions);
    }

    /** Compare against the actual pending Java and registration, including approved signature edits. */
    public static List<ReviewAction> reviewTransfer(Analysis analysis, Set<String> files, Set<String> dependencies,
                                                    Map<String, String> merges, SpringRegistration registration) {
        if (registration == null) return reviewActions(analysis, files, dependencies, merges);
        Map<String, String> outputs = new HashMap<>(merges);
        for (FactoryAdaptation adaptation : registration.adaptations()) {
            outputs.put(adaptation.source(), adaptation.javaSource());
        }
        return reviewActions(withRegistration(analysis, registration), files, dependencies, outputs);
    }

    public static String report(Analysis analysis, Set<String> files, Set<String> dependencies) {
        return report(analysis, files, dependencies, null, Map.of());
    }

    private static String report(Analysis analysis, Set<String> files, Set<String> dependencies,
                                 SpringRegistration registration, Map<String, String> merges) {
        StringBuilder text = new StringBuilder("# Source transfer report\n\n");
        text.append("This report records the selected changes. The final import review lists issues after the dependency check.\n\n");
        text.append("Original checkout: ").append(analysis.sourceRoot()).append("\n\n");
        text.append("## Module identity\n\nImported module: ").append(analysis.identity().expected())
                .append("\nSource module names: ").append(analysis.identity().names()).append("\nStatus: ").append(analysis.identity().status()).append('\n');
        if (analysis.identity().candidate() != null) {
            text.append("Selected source module: ").append(analysis.identity().candidate().directory()).append('\n');
            analysis.identity().candidate().declarations().forEach(d -> text.append("- ").append(d.file()).append(": module.name = ").append(d.value()).append('\n'));
        }
        text.append("Referenced implementations matched: ").append(analysis.identity().matchedImplementations().size()).append("\n\n");
        text.append("## Selected files\n\n");
        analysis.files().stream().filter(f -> files.contains(f.source())).forEach(f -> text.append("- ").append(f.source()).append(" → ").append(f.destination()).append(f.wiring() ? " — REVIEW ORIGINAL SPRING WIRING" : "").append('\n'));
        text.append("\n## Studio support files\n\n");
        text.append("Studio supplies these exact support classes for the destination meta-pack. Differing originals may contain version changes or customisations. Explicit copies are retained as developer customisations during regeneration.\n");
        analysis.managedFiles().forEach(file -> text.append("- ").append(file.source()).append(" → ").append(file.destination())
                .append(" — ").append(supportDescription(file.status())).append(files.contains(file.source()) ? " — CUSTOMISATION SELECTED" : " — unchanged").append('\n'));
        text.append("\n## Generated bean contracts\n\n");
        for (BeanRequirement bean : analysis.beans()) {
            text.append("- Bean `").append(bean.name()).append("` of type `").append(bean.type()).append("`: ")
                    .append(bean.generatedFile()).append(':').append(bean.line()).append('\n');
            List<InlineConstruction> constructions = analysis.inlineWiring().constructions().stream()
                    .filter(call -> call.bean().equals(bean)).toList();
            if (bean.sourceDefinitions().isEmpty() && constructions.isEmpty())
                text.append("  No matching original @Bean method was identified. Check stereotypes, aliases and external libraries.\n");
            constructions.forEach(call -> text.append("  Original constructor call at ").append(call.location()).append('\n'));
            bean.sourceDefinitions().forEach(d -> text.append("  Original definition candidate: ").append(d).append('\n'));
        }
        text.append("\n## Selected dependency declarations\n\n"); dependencies.stream().sorted().forEach(d -> text.append("- ").append(d).append('\n'));
        text.append("\n## Other source and dependencies to review\n\n");
        analysis.files().stream().filter(f -> f.recommended() && !files.contains(f.source())).forEach(f ->
                text.append("- Recommended source not transferred: ").append(f.source()).append('\n'));
        analysis.dependencies().forEach(d -> text.append("- ").append(dependencies.contains(d.id()) ? "[selected] " : "[not transferred] ")
                .append(d.id()).append(" version ").append(Objects.toString(d.dependency().getVersion(), "inherited/managed"))
                .append(" — ").append(d.reason()).append('\n'));
        text.append("\n## Discovered properties (no values)\n\n");
        analysis.properties().forEach(p -> text.append("- ").append(p.source()).append('\n'));
        text.append("\n## Checks at transfer time\n\n");
        analysis.notes().forEach(n -> text.append("- ").append(n).append('\n'));
        reviewTransfer(analysis, files, dependencies, merges, registration).stream().filter(action -> action.kind() == ReviewKind.SCAN)
                .filter(action -> requiresReviewAfterRegistration(registration, action))
                .forEach(action -> { text.append("- ").append(action.subject()).append('\n');
                    action.evidence().forEach(item -> text.append("  ").append(item).append('\n')); });
        text.append("- Put new Spring wiring in developer sources in a package scanned by the generated Application. Match generated @Resource bean names or provide explicit aliases/qualifiers. Do not blindly scan the original configuration; avoid duplicate beans and circular dependencies.\n")
                .append("- Verify configuration prefixes at the original factory call sites and check the published factory API. Properties are reviewed separately.\n")
                .append("- Restore non-properties resources, service-provider registrations and any reflection-only classes manually. Source recommendation is conservative.\n")
                .append("- Compile, package and run with the selected environment and matching JDK. Record bean/binding failures separately from unavailable infrastructure. Compilation or idle process existence does not prove delivery.\n")
                .append("- Before claiming a working flow, verify first delivery, continued idle readiness, and later delivery in the same application without restarting it.\n");
        return text.toString();
    }

    private static String supportDescription(SupportStatus status) {
        return switch (status) {
            case SUPPLIED -> "Supplied by Studio; matches the destination template and original implementation.";
            case ORIGINAL_DIFFERS -> "Supplied by Studio; original differs. Compare for version changes or customisations.";
            case DESTINATION_DIFFERS -> "Destination differs from its template. Review local edits before regenerating.";
            case DESTINATION_MISSING -> "Destination support is missing. Generate the project and analyse again.";
            case UNVERIFIED -> "Destination template could not be verified. Review the saved model and meta-pack, then analyse again.";
        };
    }

    public record FactoryAdaptation(String source, String destination, String originalJavaSource, String javaSource,
                                    List<String> changes) { }

    public record SpringRegistration(String destination, String javaSource, List<String> components,
                                     List<String> factoryDetails, List<FactoryAdaptation> adaptations,
                                     Map<String, String> inlineSourceInputs, List<String> constructedBeans) {
        public SpringRegistration(String destination, String javaSource, List<String> components,
                                  List<String> factoryDetails, List<FactoryAdaptation> adaptations,
                                  Map<String, String> inlineSourceInputs) {
            this(destination, javaSource, components, factoryDetails, adaptations, inlineSourceInputs, List.of());
        }

        public SpringRegistration(String destination, String javaSource, List<String> components) {
            this(destination, javaSource, components, List.of(), List.of(), Map.of());
        }

        public SpringRegistration withoutAdaptations() {
            return new SpringRegistration(destination, javaSource, components, factoryDetails, List.of(), inlineSourceInputs, constructedBeans);
        }

        public boolean matchesApproval(SpringRegistration approved) {
            return approved != null && (equals(approved) || withoutAdaptations().equals(approved));
        }
    }

    private static boolean conflictsWithBean(List<GeneratedProvider> providers, BeanRequirement bean) {
        return providers.stream().anyMatch(provider -> provider.name().equals(bean.name())
                || provider.type().equals(bean.type()) || provider.implementation().equals(bean.type()));
    }

    /** Inspect the selected version, including staged edits or a retained destination copy. */
    private static String constructorBlocker(Analysis analysis, InlineConstruction call, Set<String> files,
                                             Map<String, String> reviewedJava, List<GeneratedProvider> available) {
        if (call.problem() != null) return call.problem();
        BeanRequirement bean = call.bean();
        if (analysis.beans().stream().filter(other -> other.name().equals(bean.name()) || other.type().equals(bean.type())).count() != 1
                || conflictsWithBean(available, bean))
            return "Check for another use of this class or bean name before registering the original constructor.";
        String target = StudioProjectLayout.developerRoot(analysis.destinationRoot()) + "src/main/java/" + bean.type().replace('.', '/') + ".java";
        List<FileChoice> copies = analysis.files().stream().filter(file -> file.destination().equals(target)).toList();
        if (copies.size() != 1) return "Check the source of " + target + " before registering this bean.";
        FileChoice file = copies.get(0);
        boolean selected = files.contains(file.source());
        if (!selected && file.previous() == null) return "Include " + file.source() + " before registering this bean.";
        String text = selected ? reviewedJava.getOrDefault(file.source(), decode(file.bytes())) : decode(file.previous());
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        ParseResult<CompilationUnit> parsed = parser.parse(text);
        if (!parsed.isSuccessful()) return "Check the Java declaration in " + target + ".";
        ClassOrInterfaceDeclaration type = parsed.getResult().flatMap(unit -> unit.getClassByName(
                bean.type().substring(bean.type().lastIndexOf('.') + 1))).orElse(null);
        if (type == null || type.getFullyQualifiedName().filter(bean.type()::equals).isEmpty()
                || !type.isPublic() || type.isAbstract() || !type.getTypeParameters().isEmpty()
                || type.getAnnotations().stream().anyMatch(annotation ->
                        !Set.of("SuppressWarnings", "Deprecated").contains(annotation.getName().getIdentifier())))
            return "Check the type, visibility and Spring annotations in " + target + " before registering this bean.";
        if (!type.getConstructors().isEmpty() && type.getConstructors().stream().noneMatch(constructor ->
                constructor.isPublic() && constructor.getParameters().isEmpty() && constructor.getThrownExceptions().isEmpty()))
            return "Check that " + target + " has a public no-argument constructor without declared exceptions.";
        return null;
    }

    private static String inlineFactoryBlocker(Analysis analysis, InlineFactoryCall call,
            List<GeneratedProvider> scanned, List<GeneratedProvider> available) {
        if (analysis.inlineFactoryCalls().stream().filter(other -> other.bean().equals(call.bean())).count() != 1
                || analysis.inlineWiring().constructions().stream().anyMatch(other -> other.bean().equals(call.bean()))
                || analysis.beans().stream().filter(bean -> bean.name().equals(call.bean().name())).count() != 1)
            return "More than one factory call or generated field can own this bean. Review the wiring manually.";
        if (call.factoryType() == null) return call.factoryClass().isEmpty()
                ? "Identify the injected factory field used by create(). Studio needs an unshadowed @Resource or @Autowired field."
                : "Check the import and generic type of " + call.factoryClass() + ". Studio supports a concrete class with no type argument or one String argument.";
        if (call.arguments().size() != 2) return "Found " + call.arguments().size()
                + " arguments to " + call.factoryClass() + ".create(). Verify the overload and supply the bean manually. Studio supports create(String, String).";
        if (call.arguments().stream().anyMatch(Objects::isNull))
            return "Could not resolve both factory arguments to string literals. Check argument "
                    + (call.arguments().get(0) == null ? (call.arguments().get(1) == null ? "1 and 2" : "1") : "2")
                    + " of " + call.factoryClass() + ".create() in the original flow. Supply the original value in a user-owned @Bean.";
        if (conflictsWithBean(scanned, call.bean()) || conflictsWithBean(available, call.bean()))
            return "Another candidate supplies this bean name or type. Review the existing Spring wiring.";
        // A copied stereotype proves registration eligibility, never the public create() contract.
        if (analysis.libraryProblems().containsKey(call.bean())) return analysis.libraryProblems().get(call.bean());
        boolean verified = analysis.resolvedLibraryFactories().containsKey(call.bean());
        Path copied = analysis.copiedFactorySource(call);
        if (copied != null && !verified)
            return "Verify that " + call.factoryClass() + ".create(String, String) returns " + call.bean().type()
                    + " on the generated flow's classpath.";
        if (scanned.stream().anyMatch(provider -> provider.type().equals(call.factoryClass()))
                || available.stream().anyMatch(provider -> provider.directImport() && provider.type().equals(call.factoryClass()))
                || call.explicitlyImported()) return null;
        if (copied != null)
            return "The factory method matches, but no Spring registration was verified for "
                    + relative(analysis.destinationRoot(), copied) + ". Check the original registration before providing this factory as a bean.";
        if (verified) return null;
        return "Could not verify how Spring registers " + call.factoryClass()
                + ". Review the original component scan or library configuration and register the factory before exposing its result.";
    }

    private record SignatureEdit(int start, int end, String before, String after) { }

    private static FactoryAdaptation adaptFactory(Analysis analysis, Set<String> files, Map<String, String> reviewedJava,
                                                   FactoryReview factory) {
        if (factory.matches().isEmpty()) return null;
        String suffix = "/" + factory.owner().replace('.', '/') + ".java";
        List<FileChoice> copies = analysis.files().stream().filter(file -> files.contains(file.source())
                && file.destination().endsWith(suffix) && (file.previous() == null || file.previous().equals(file.bytes()))
                && !reviewedJava.containsKey(file.source())).toList();
        if (copies.size() != 1) return null;
        FileChoice file = copies.get(0);
        String source = decode(file.bytes());
        List<SignatureEdit> edits = new ArrayList<>();
        List<String> changes = new ArrayList<>();
        for (FactoryMatch match : factory.matches().stream().distinct().toList()) {
            MethodDeclaration method = match.method();
            if (!method.isPublic() || method.getAnnotations().stream().anyMatch(annotation ->
                    annotation.getName().getIdentifier().equals("Override"))) continue;
            AnnotationExpr bean = method.getAnnotations().stream().filter(annotation ->
                    annotation.getName().getIdentifier().equals("Bean")).findFirst().orElseThrow();
            AnnotationExpr updated = beanAlias(bean, method.getNameAsString(), match.bean().name());
            if (updated == null) continue;
            SignatureEdit annotation = editSignature(source, bean, updated.toString());
            SignatureEdit returnType = editSignature(source, method.getType(), match.bean().type());
            if (annotation == null || returnType == null) continue;
            List<SignatureEdit> changed = Stream.of(annotation, returnType)
                    .filter(edit -> !edit.before().equals(edit.after())).toList();
            if (changed.isEmpty()) continue;
            edits.addAll(changed);
            changes.add(method.getDeclarationAsString(false, false, true));
            for (SignatureEdit edit : changed) {
                changes.add("- " + edit.before());
                changes.add("+ " + edit.after());
            }
        }
        if (edits.isEmpty()) return null;
        StringBuilder updated = new StringBuilder(source);
        int boundary = source.length();
        for (SignatureEdit edit : edits.stream().distinct().sorted(Comparator.comparingInt(SignatureEdit::start).reversed()).toList()) {
            if (edit.end() > boundary) return null;
            updated.replace(edit.start(), edit.end(), edit.after());
            boundary = edit.start();
        }
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        String output = updated.toString();
        if (output.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES || !parser.parse(output).isSuccessful()) return null;
        return new FactoryAdaptation(file.source(), file.destination(), source, output, List.copyOf(changes));
    }

    private static AnnotationExpr beanAlias(AnnotationExpr original, String methodName, String alias) {
        List<String> names = beanNames(original, methodName);
        if (names.contains(alias)) return original;
        AnnotationExpr annotation = original.clone();
        if (annotation.isSingleMemberAnnotationExpr()) {
            ArrayInitializerExpr aliases = literalBeanNamesWithAlias(annotation.asSingleMemberAnnotationExpr().getMemberValue(), alias);
            if (aliases == null) return null;
            return annotation.asSingleMemberAnnotationExpr().setMemberValue(aliases);
        }
        if (annotation.isNormalAnnotationExpr()) {
            List<MemberValuePair> pairs = annotation.asNormalAnnotationExpr().getPairs().stream()
                    .filter(pair -> Set.of("name", "value").contains(pair.getNameAsString())).toList();
            if (pairs.size() > 1) return null;
            if (!pairs.isEmpty()) {
                MemberValuePair pair = pairs.get(0);
                ArrayInitializerExpr aliases = literalBeanNamesWithAlias(pair.getValue(), alias);
                if (aliases == null) return null;
                pair.setValue(aliases);
                return annotation;
            }
        }
        ArrayInitializerExpr aliases = new ArrayInitializerExpr();
        aliases.getValues().add(new StringLiteralExpr(methodName));
        aliases.getValues().add(new StringLiteralExpr(alias));
        if (annotation.isNormalAnnotationExpr()) return annotation.asNormalAnnotationExpr().addPair("name", aliases);
        return new SingleMemberAnnotationExpr(annotation.getName(), aliases);
    }

    private static ArrayInitializerExpr literalBeanNamesWithAlias(Expression names, String alias) {
        List<Expression> values = names.isArrayInitializerExpr() ? names.asArrayInitializerExpr().getValues() : List.of(names);
        if (values.isEmpty() || values.stream().anyMatch(value ->
                !value.isStringLiteralExpr() || value.asStringLiteralExpr().asString().isBlank())) return null;
        ArrayInitializerExpr aliases = new ArrayInitializerExpr();
        values.forEach(value -> aliases.getValues().add(value.clone()));
        aliases.getValues().add(new StringLiteralExpr(alias));
        return aliases;
    }

    private static SignatureEdit editSignature(String source, Node node, String replacement) {
        if (node.getRange().isEmpty() || node.getTokenRange().isEmpty()) return null;
        String before = node.getTokenRange().orElseThrow().toString();
        Position position = node.getRange().orElseThrow().begin;
        Matcher newline = Pattern.compile("\r\n|\r|\n").matcher(source);
        int start = 0;
        for (int line = 1; line < position.line; line++) {
            if (!newline.find()) return null;
            start = newline.end();
        }
        start += position.column - 1;
        return source.startsWith(before, start) ? new SignatureEdit(start, start + before.length(), before, replacement) : null;
    }

    private static boolean hasExplicitResourceName(Analysis analysis, BeanRequirement bean) {
        String generated = analysis.generatedInputs().get(bean.generatedFile());
        if (generated == null) return false;
        ParseResult<CompilationUnit> parsed = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE))
                .parse(decode(generated));
        return parsed.getResult().isPresent() && parsed.getResult().get()
                .findAll(AnnotationExpr.class).stream()
                .filter(annotation -> annotation.getName().getIdentifier().equals("Resource") && annotation.isNormalAnnotationExpr())
                .flatMap(annotation -> annotation.asNormalAnnotationExpr().getPairs().stream())
                .anyMatch(pair -> pair.getNameAsString().equals("name") && pair.getValue().isStringLiteralExpr()
                        && pair.getValue().asStringLiteralExpr().asString().equals(bean.name()));
    }

    public static boolean requiresReviewAfterRegistration(SpringRegistration registration, ReviewAction action) {
        return registration == null || action.kind() != ReviewKind.SCAN
                || registration.components().stream().noneMatch(type -> action.subject().equals(UNSCANNED_PROVIDER + type));
    }

    /** Evaluate the destination as it will look after the final, create-only registration.
     * The transfer already committed the selected files, including merges and local adaptations. */
    public static List<ReviewAction> remainingActions(Analysis saved, SpringRegistration proposed) {
        return reviewActions(withRegistration(saved, proposed), Set.of(), Set.of(), Map.of(), true);
    }

    private static Analysis withRegistration(Analysis saved, SpringRegistration proposed) {
        if (proposed == null) return saved;
        Map<String, String> inputs = new TreeMap<>(saved.supportInputs());
        inputs.put(proposed.destination(), encode(proposed.javaSource().getBytes(StandardCharsets.UTF_8)));
        return new Analysis(saved.sourceRoot(), saved.destinationRoot(), saved.files(), saved.beans(),
                saved.properties(), saved.dependencies(), saved.notes(), saved.originalPom(), saved.generatedInputs(),
                saved.managedFiles(), Map.copyOf(inputs), saved.identity(), saved.inlineWiring(),
                saved.resolvedLibraryFactories(), saved.libraryProblems());
    }

    /** A follow-up must never reinstate a local component the developer declined during the transfer. */
    public static SpringRegistration previewInlineRegistration(Analysis analysis) throws IOException {
        if (analysis.inlineFactoryCalls().isEmpty()) return null;
        return previewSpringRegistration(analysis, Set.of(), Map.of(), true);
    }

    /** Register selected providers and constructions evidenced by the original flow. */
    public static SpringRegistration previewSpringRegistration(Analysis analysis, Set<String> files,
                                                               Map<String, String> reviewedJava) throws IOException {
        return previewSpringRegistration(analysis, files, reviewedJava, false);
    }

    private static SpringRegistration previewSpringRegistration(Analysis analysis, Set<String> files,
                                                                Map<String, String> reviewedJava, boolean inlineOnly) throws IOException {
        List<GeneratedProvider> scanned = reviewedProviders(analysis, files, reviewedJava);
        List<GeneratedProvider> available = reviewedProviders(analysis, files, reviewedJava, false);
        Set<String> components = new TreeSet<>();
        Set<String> factoryTypes = new HashSet<>();
        List<String> factoryDetails = new ArrayList<>();
        List<FactoryAdaptation> adaptations = new ArrayList<>();
        for (FactoryReview factory : factoryReviews(analysis, scanned, available)) {
            factoryTypes.addAll(factory.relatedTypes());
            if (inlineOnly || factory.conflicts()) continue;
            components.add(factory.owner());
            factoryDetails.add(factory.owner());
            factoryDetails.addAll(factory.declarations());
            factoryDetails.addAll(factory.warnings());
            FactoryAdaptation adaptation = adaptFactory(analysis, files, reviewedJava, factory);
            if (adaptation != null) adaptations.add(adaptation);
        }
        for (BeanRequirement bean : inlineOnly ? List.<BeanRequirement>of() : analysis.beans()) {
            if (factoryTypes.contains(bean.type()) || bean.generatedProvider() || provided(scanned, bean) || !provided(available, bean)) continue;
            // Distinct bean identities of the same class may represent different configured instances.
            // Do not collapse them into one imported singleton.
            if (analysis.beans().stream().filter(required -> !required.generatedProvider() && required.type().equals(bean.type()))
                    .map(BeanRequirement::name).distinct().count() > 1) continue;
            if (available.stream().noneMatch(provider -> provider.directImport() && provider.type().equals(bean.type()))) continue;
            // @Resource(name=...) does not fall back to lookup by type. For an unnamed
            // stereotype Spring's import name is the fully qualified class name, not its scan default.
            if (hasExplicitResourceName(analysis, bean) && available.stream().noneMatch(provider ->
                    provider.directImport() && provider.type().equals(bean.type())
                            && (provider.explicitName() ? provider.name() : provider.type()).equals(bean.name()))) continue;
            components.add(bean.type());
        }
        List<InlineFactoryCall> inline = analysis.inlineFactoryCalls().stream()
                .filter(call -> !provided(scanned, call.bean()) && !factoryTypes.contains(call.bean().type()))
                .filter(call -> inlineFactoryBlocker(analysis, call, scanned, available) == null).toList();
        Map<String, String> inlineInputs = new LinkedHashMap<>();
        StringBuilder inlineBeans = new StringBuilder();
        List<String> constructedBeans = new ArrayList<>();
        if (!inlineOnly) for (InlineConstruction call : analysis.inlineWiring().constructions()) {
            BeanRequirement bean = call.bean();
            if (conflictsWithBean(scanned, bean) || factoryTypes.contains(bean.type())
                    || constructorBlocker(analysis, call, files, reviewedJava, available) != null) continue;
            inlineInputs.put(call.source(), call.originalBytes());
            String signature = "@org.springframework.context.annotation.Bean(" + new StringLiteralExpr().setString(bean.name()) + ")";
            String expression = "new " + bean.type() + "()";
            constructedBeans.add(bean.name() + " = " + expression);
            factoryDetails.add(call.location() + " — " + signature + " " + bean.type() + " via " + expression);
            inlineBeans.append("\n    ").append(signature).append("\n    public ").append(bean.type())
                    .append(" studioImportedComponent").append(constructedBeans.size()).append("() {\n        return ")
                    .append(expression).append(";\n    }\n");
        }
        int adapterNumber = 0;
        for (InlineFactoryCall call : inline) {
            String existingBean = analysis.resolvedLibraryFactories().getOrDefault(call.bean(), "");
            if (existingBean.isEmpty() && scanned.stream().noneMatch(provider -> provider.type().equals(call.factoryClass()))) {
                components.add(call.factoryClass());
            }
            inlineInputs.putAll(call.sourceInputs());
            String arguments = call.arguments().stream().map(argument -> new StringLiteralExpr().setString(argument).toString())
                    .collect(Collectors.joining(", "));
            String name = new StringLiteralExpr().setString(call.bean().name()).toString();
            String signature = "@org.springframework.context.annotation.Bean(" + name + ")";
            factoryDetails.add(call.location() + " — " + signature + " " + call.bean().type()
                    + " via " + call.factoryClass() + ".create(" + arguments + ")");
            inlineBeans.append("\n    ").append(signature).append("\n    public ").append(call.bean().type())
                    .append(" studioImportedFactoryBean").append(++adapterNumber).append("(");
            if (!existingBean.isEmpty()) {
                inlineBeans.append("@org.springframework.beans.factory.annotation.Qualifier(")
                        .append(new StringLiteralExpr().setString(existingBean)).append(") ");
            }
            inlineBeans.append(call.factoryType()).append(" factory) {\n        return factory.create(").append(arguments)
                    .append(");\n    }\n");
        }
        if (components.isEmpty() && inlineBeans.isEmpty()) return null;
        // The released Studio applications explicitly scan this namespace. Keep the new configuration
        // under user/ and import only reviewed component classes, rather than scanning the original application.
        String pkg = "org.ikasan.studio.boot.imported";
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        boolean discovered = false;
        for (String encoded : analysis.generatedInputs().values()) {
            ParseResult<CompilationUnit> parsed = parser.parse(decode(encoded));
            if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) continue;
            CompilationUnit unit = parsed.getResult().get();
            for (AnnotationExpr annotation : unit.findAll(AnnotationExpr.class)) {
                Set<String> packages = new HashSet<>();
                if (annotation.getName().getIdentifier().equals("ComponentScan")) {
                    if (annotation.getParentNode().orElse(null) instanceof TypeDeclaration<?> owner
                            && owner.getAnnotations().stream().anyMatch(value -> value.getName().getIdentifier().equals("Profile")
                                    || value.getName().getIdentifier().startsWith("Conditional"))) continue;
                    if (annotation.isNormalAnnotationExpr() && annotation.asNormalAnnotationExpr().getPairs().stream()
                            .anyMatch(pair -> !Set.of("value", "basePackages").contains(pair.getNameAsString()))) continue;
                    if (annotation.isSingleMemberAnnotationExpr()) collectLiteralPackages(annotation.asSingleMemberAnnotationExpr().getMemberValue(), packages);
                    if (annotation.isNormalAnnotationExpr()) annotation.asNormalAnnotationExpr().getPairs().stream()
                            .filter(pair -> Set.of("value", "basePackages").contains(pair.getNameAsString()))
                            .forEach(pair -> collectLiteralPackages(pair.getValue(), packages));
                }
                if (packages.stream().anyMatch(base -> pkg.equals(base) || pkg.startsWith(base + "."))) discovered = true;
            }
        }
        if (!discovered) return null; // Custom startup/scanning needs explicit developer wiring.
        Set<String> reserved = new HashSet<>();
        analysis.files().stream().filter(file -> files.contains(file.source())).map(FileChoice::destination).forEach(reserved::add);
        String className = null, destination = null;
        for (int number = 1; number <= 1000; number++) {
            String candidate = "ImportedSourceComponents" + (number == 1 ? "" : number);
            String path = StudioProjectLayout.developerRoot(analysis.destinationRoot()) + "src/main/java/" + pkg.replace('.', '/') + "/" + candidate + ".java";
            if (!reserved.contains(path) && !Files.exists(safe(analysis.destinationRoot(), path), LinkOption.NOFOLLOW_LINKS)) {
                className = candidate; destination = path; break;
            }
        }
        if (className == null) throw new IOException("No unused Spring registration filename is available.");
        String imports = components.isEmpty() ? "" : "@org.springframework.context.annotation.Import({\n"
                + components.stream().map(type -> "        " + type + ".class").collect(Collectors.joining(",\n")) + "\n})\n";
        String text = "package " + pkg + ";\n\n"
                + "/** User-owned registration for reviewed Spring wiring. Preserved during Studio regeneration. */\n"
                + "@org.springframework.context.annotation.Configuration\n" + imports
                + "public class " + className + " {\n" + inlineBeans + "}\n";
        return new SpringRegistration(destination, text, List.copyOf(components), List.copyOf(factoryDetails),
                List.copyOf(adaptations), Map.copyOf(inlineInputs), List.copyOf(constructedBeans));
    }

    public static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting) throws Exception {
        return apply(analysis, files, dependencies, replaceExisting, false);
    }

    public static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting,
                             boolean acceptIdentity) throws Exception {
        return apply(analysis, files, dependencies, replaceExisting, acceptIdentity, Map.of());
    }

    /** Reviewed Java text is staged separately; original bytes remain the stale-source guard. */
    public static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting,
                             boolean acceptIdentity, Map<String, String> reviewedJava) throws Exception {
        return apply(analysis, files, dependencies, replaceExisting, acceptIdentity, reviewedJava, null);
    }

    public static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting,
                             boolean acceptIdentity, Map<String, String> reviewedJava, SpringRegistration registration) throws Exception {
        return apply(analysis, files, dependencies, replaceExisting, acceptIdentity, reviewedJava, registration, null);
    }

    public static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting,
                             boolean acceptIdentity, Map<String, String> reviewedJava, SpringRegistration registration,
                             SourceBuilderSettingsRecovery.Plan builderSettings) throws Exception {
        return apply(analysis, files, dependencies, replaceExisting, acceptIdentity, reviewedJava, registration, builderSettings, Set.of());
    }

    public static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting,
                             boolean acceptIdentity, Map<String, String> reviewedJava, SpringRegistration registration,
                             SourceBuilderSettingsRecovery.Plan builderSettings, Set<String> confirmedDependencies) throws Exception {
        return apply(analysis, files, dependencies, replaceExisting, acceptIdentity, reviewedJava, registration,
                builderSettings, confirmedDependencies, null);
    }

    /** The second transaction can only create a registration and its review. Never replay selected copies or POM edits. */
    public static Path finishReview(Analysis analysis, boolean acceptIdentity, SpringRegistration registration,
                                    String finalReview) throws Exception {
        return apply(analysis, Set.of(), Set.of(), false, acceptIdentity, Map.of(), registration, null, Set.of(),
                Objects.requireNonNull(finalReview));
    }

    private static Path apply(Analysis analysis, Set<String> files, Set<String> dependencies, boolean replaceExisting,
                             boolean acceptIdentity, Map<String, String> reviewedJava, SpringRegistration registration,
                             SourceBuilderSettingsRecovery.Plan builderSettings, Set<String> confirmedDependencies,
                             String finalReview) throws Exception {
        if (finalReview != null && !Objects.equals(existing(safe(analysis.destinationRoot(), StudioProjectLayout.applicationPom(analysis.destinationRoot()))), analysis.originalPom()))
            throw new IOException("pom.xml changed since Maven review. Retry the dependency check.");
        if (builderSettings != null && !builderSettings.equals(SourceBuilderSettingsRecovery.preview(analysis)))
            throw new IOException("Builder settings or source changed since review. Analyse and review again.");
        if (registration != null) {
            SpringRegistration current = finalReview == null ? previewSpringRegistration(analysis, files, reviewedJava)
                    : previewInlineRegistration(analysis);
            if (current == null || !current.matchesApproval(registration))
                throw new IOException("Spring registration review changed. Review it again before importing.");
        }
        if (registration != null) {
            for (FileChoice file : analysis.files()) {
                if (files.contains(file.source()) || !file.destination().endsWith(".java")) continue;
                if (!Objects.equals(existing(safe(analysis.destinationRoot(), file.destination())), file.previous()))
                    throw new IOException("Destination component changed since Spring registration review: " + file.destination());
            }
        }
        for (Entry<String,String> entry : reviewedJava.entrySet()) {
            if (!files.contains(entry.getKey()) || !entry.getKey().endsWith(".java")
                    || importableFiles(analysis).stream().noneMatch(file -> file.source().equals(entry.getKey())))
                throw new IOException("Staged merges must belong to selected Java source files.");
            if (entry.getValue().getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
                throw new IOException("Staged Java file exceeds 2 MiB: " + entry.getKey());
        }
        if (!analysis.sourceRoot().equals(analysis.identity().inspection().sourceRoot())
                || !analysis.destinationRoot().equals(analysis.identity().inspection().destinationRoot()))
            throw new IOException("Module identity review does not belong to this source/destination checkout.");
        SourceCheckoutIdentity.verify(analysis.identity());
        if (analysis.identity().requiresApproval() && !acceptIdentity)
            throw new IOException("Source module identity is mismatched or unverified. Explicitly approve this checkout before importing.");
        Map<String, String> generatedNow = new TreeMap<>();
        for (Path file : inventory(safe(analysis.destinationRoot(), "generated/src/main/java"), null, () -> { }))
            if (file.toString().endsWith(".java")) generatedNow.put(relative(analysis.destinationRoot(), file), encode(read(file)));
        if (!generatedNow.equals(analysis.generatedInputs())) throw new IOException("Generated code changed since review. Analyse again.");
        if (registration != null) {
            JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
            for (String path : destinationWiring(analysis.destinationRoot(), parser, () -> { }).keySet()) {
                if (!analysis.supportInputs().containsKey(path))
                    throw new IOException("Destination Spring wiring changed since review. Analyse again: " + path);
            }
        }
        for (Entry<String,String> input : analysis.supportInputs().entrySet())
            if (!Objects.equals(input.getKey().equals(supportMarker(analysis.destinationRoot()))
                    ? Objects.toString(existing(safe(analysis.destinationRoot(), input.getKey())), "")
                    : existing(safe(analysis.destinationRoot(), input.getKey())), input.getValue()))
                throw new IOException(input.getKey().endsWith(".java")
                        ? "Destination Spring wiring changed since review. Analyse again: " + input.getKey()
                        : "Destination model changed since support review. Analyse again.");
        for (ManagedFile support : analysis.managedFiles()) {
            if (!Objects.equals(existing(safe(analysis.sourceRoot(), support.source())), support.bytes())
                    || !Objects.equals(existing(safe(analysis.destinationRoot(), support.destination())), support.current()))
                throw new IOException("Studio support file changed since review. Analyse again: " + support.source());
        }
        Map<String, String> javaOutputs = new LinkedHashMap<>(reviewedJava);
        if (registration != null) {
            for (Entry<String, String> input : registration.inlineSourceInputs().entrySet()) {
                if (!Objects.equals(existing(safe(analysis.sourceRoot(), input.getKey())), input.getValue()))
                    throw new IOException("Original factory call or registration changed since review: " + input.getKey());
            }
            for (FactoryAdaptation adaptation : registration.adaptations()) {
                javaOutputs.put(adaptation.source(), adaptation.javaSource());
            }
        }
        Map<Path, String> originals = new LinkedHashMap<>(), writes = new LinkedHashMap<>();
        if (analysis.files().stream().anyMatch(file -> files.contains(file.source())
                && file.previous() != null && file.destination().endsWith(".java"))) {
            List<ReviewAction> losses = lostBeanWiring(analysis, files, reviewedProviders(analysis, files, javaOutputs));
            if (!losses.isEmpty()) {
                ReviewAction first = losses.get(0);
                throw new IOException("Replacing " + first.subject() + " would remove required Spring wiring for "
                        + first.evidence().get(0) + ". Click Revert on that row to keep the destination file, or open Compare "
                        + "and keep the required bean name and return type in the merged source.");
            }
        }
        for (String source : files) {
            FileChoice file = importableFiles(analysis).stream().filter(f -> f.source().equals(source)).findFirst().orElseThrow();
            if (!Objects.equals(existing(safe(analysis.sourceRoot(), source)), file.originalBytes())) throw new IOException("Original source changed since review: " + source);
            Path target = safe(analysis.destinationRoot(), file.destination());
            String output = javaOutputs.containsKey(source) ? encode(javaOutputs.get(source).getBytes(StandardCharsets.UTF_8)) : file.bytes();
            if (writes.putIfAbsent(target, output) != null) throw new IOException("Multiple sources target " + file.destination());
            if (!Objects.equals(file.previous(), existing(target))) throw new IOException("Destination changed since review: " + file.destination());
            if (file.previous() != null && !file.previous().equals(output) && !replaceExisting) throw new IOException("Approve replacement before importing " + file.destination());
            originals.put(target, file.previous());
        }
        if (registration != null) {
            Path target = safe(analysis.destinationRoot(), registration.destination());
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS) || writes.containsKey(target))
                throw new IOException("Spring registration destination changed. Review it again before importing.");
            originals.put(target, null);
            writes.put(target, encode(registration.javaSource().getBytes(StandardCharsets.UTF_8)));
        }
        List<ManagedFile> customSupport = analysis.managedFiles().stream().filter(file -> files.contains(file.source())
                && !Objects.equals(writes.get(analysis.destinationRoot().resolve(file.destination())), file.current())).toList();
        if (!customSupport.isEmpty()) {
            Path marker = safe(analysis.destinationRoot(), supportMarker(analysis.destinationRoot()));
            String previous = existing(marker);
            if (!Objects.equals(Objects.toString(previous, ""), analysis.supportInputs().get(supportMarker(analysis.destinationRoot()))))
                throw new IOException("Support customisations changed since review. Analyse again.");
            Set<String> preserved = supportCustomisations(previous);
            customSupport.forEach(file -> preserved.add(file.destination()));
            originals.put(marker, previous);
            writes.put(marker, encode(("# Explicitly customised support files; retained during regeneration.\n"
                    + String.join("\n", preserved) + "\n").getBytes(StandardCharsets.UTF_8)));
        }
        if (!dependencies.isEmpty()) {
            Path target = safe(analysis.destinationRoot(), StudioProjectLayout.applicationPom(analysis.destinationRoot()));
            if (!Objects.equals(existing(target), analysis.originalPom())) throw new IOException("pom.xml changed since review. Analyse again.");
            originals.put(target, analysis.originalPom()); writes.put(target, encode(pomAfter(analysis, dependencies, confirmedDependencies).getBytes(StandardCharsets.UTF_8)));
        }
        if (builderSettings != null) {
            for (Entry<String,String> output : builderSettings.outputs().entrySet()) {
                Path target = safe(analysis.destinationRoot(), output.getKey());
                if (writes.containsKey(target)) throw new IOException("Conflicting builder recovery output: " + output.getKey());
                originals.put(target, encode(builderSettings.destinationInputs().get(output.getKey()).getBytes(StandardCharsets.UTF_8)));
                writes.put(target, encode(output.getValue().getBytes(StandardCharsets.UTF_8)));
            }
            Path backup = safe(analysis.destinationRoot(), StudioProjectLayout.developerRoot(analysis.destinationRoot()) + "import-reviews/model-before-builder-recovery-" + UUID.randomUUID() + ".json");
            originals.put(backup, null);
            writes.put(backup, encode(builderSettings.destinationInputs().get(ProjectArtifactRenderer.MODEL).getBytes(StandardCharsets.UTF_8)));
        }
        Path report = safe(analysis.destinationRoot(), StudioProjectLayout.developerRoot(analysis.destinationRoot()) + "import-reviews/" + UUID.randomUUID() + ".md");
        originals.put(report, null); writes.put(report, encode(((finalReview == null
                ? report(analysis, files, dependencies, registration, reviewedJava) : finalReview)
                + (analysis.identity().requiresApproval() && acceptIdentity ? "\nDeveloper explicitly approved the mismatched/unverified checkout identity.\n" : "")
                + (confirmedDependencies.isEmpty() ? "" : "\nDependencies explicitly approved despite manual review: "
                        + new TreeSet<>(confirmedDependencies) + "\n")
                + (reviewedJava.isEmpty() ? "" : "\nStaged Java merges applied: " + new TreeSet<>(reviewedJava.keySet()) + "\n")
                + (builderSettings == null ? "" : "\n## Reviewed builder settings\n\n" + builderSettings.settings() + "\n")
                + (registration == null ? "" : "\n## Reviewed Spring registration\n\nCreated " + registration.destination()
                        + "\nRegistered components: " + registration.components() + "\n"
                        + String.join("\n", registration.factoryDetails()) + "\n"
                        + registration.adaptations().stream()
                                .map(adaptation -> "\nAdapted factory: " + adaptation.destination() + "\n"
                                        + String.join("\n", adaptation.changes()) + "\n")
                                .collect(Collectors.joining())))
                .getBytes(StandardCharsets.UTF_8)));
        List<Path> applied = new ArrayList<>();
        try {
            for (Entry<Path,String> entry : writes.entrySet()) {
                Path path = entry.getKey(); safe(analysis.destinationRoot(), relative(analysis.destinationRoot(), path));
                if (!Objects.equals(existing(path), originals.get(path))) throw new IOException("Destination changed during import: " + path.getFileName());
                if (Objects.equals(entry.getValue(), originals.get(path))) continue;
                Files.createDirectories(path.getParent());
                try (OutputStream output = Files.newOutputStream(path, LinkOption.NOFOLLOW_LINKS,
                        originals.get(path) == null ? StandardOpenOption.CREATE_NEW : StandardOpenOption.TRUNCATE_EXISTING)) {
                    applied.add(path); output.write(Base64.getDecoder().decode(entry.getValue()));
                }
            }
        } catch (IOException | RuntimeException failure) {
            Collections.reverse(applied);
            for (Path path : applied) try {
                safe(analysis.destinationRoot(), relative(analysis.destinationRoot(), path));
                if (originals.get(path) == null) Files.deleteIfExists(path);
                else Files.write(path, Base64.getDecoder().decode(originals.get(path)), LinkOption.NOFOLLOW_LINKS, StandardOpenOption.TRUNCATE_EXISTING);
            } catch (Exception rollback) { failure.addSuppressed(rollback); }
            throw failure;
        }
        return report;
    }

    // JDK file-visitor nullability contracts; keep the core free of IDE annotation dependencies.
    @SuppressWarnings("NullableProblems")
    static List<Path> inventory(Path root, Path excluded, Runnable checkCancelled) throws IOException {
        List<Path> paths = new ArrayList<>();
        Files.walkFileTree(root, new SimpleFileVisitor<>() {
            private int visited;
            @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                checkCancelled.run();
                if (++visited > LIMIT) throw new IOException("Source scan exceeds 10,000 entries; select a narrower module directory.");
                String relativeDirectory = relative(root, dir);
                boolean testSources = relativeDirectory.equals("src/test") || relativeDirectory.endsWith("/src/test");
                // Local launch copies must never reappear as module defaults on a later migration.
                if (dir.endsWith(EnvironmentProperties.LOCAL_IMPORTS)) return FileVisitResult.SKIP_SUBTREE;
                if (!dir.equals(root) && (testSources || SKIP.contains(dir.getFileName().toString()) || dir.equals(excluded))) return FileVisitResult.SKIP_SUBTREE;
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                checkCancelled.run();
                if (++visited > LIMIT) throw new IOException("Source scan exceeds 10,000 entries; select a narrower module directory.");
                if (attrs.isRegularFile() && !Files.isSymbolicLink(file)) paths.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        paths.sort(Comparator.naturalOrder()); return paths;
    }
    static String relative(Path root, Path file) { return root.relativize(file).toString().replace('\\', '/'); }
    static byte[] read(Path file) throws IOException {
        if (Files.size(file) > MAX_BYTES) throw new IOException("Source file exceeds 2 MiB: " + file.getFileName());
        return Files.readAllBytes(file);
    }
    private static String existing(Path file) throws IOException { return Files.exists(file, LinkOption.NOFOLLOW_LINKS) ? encode(read(file)) : null; }
    private static String encode(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }
    private static String decode(String bytes) { return new String(Base64.getDecoder().decode(bytes), StandardCharsets.UTF_8); }
    static Path safe(Path root, String relative) throws IOException {
        Path base = root.toAbsolutePath().normalize(), path = base.resolve(relative).normalize();
        if (!path.startsWith(base) || Path.of(relative).isAbsolute()) throw new IOException("Import path escapes its project.");
        for (Path part = path; part != null && part.startsWith(base); part = part.getParent())
            if (Files.isSymbolicLink(part)) throw new IOException("Source import does not follow symbolic links: " + part);
        return path;
    }
}
