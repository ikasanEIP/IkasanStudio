package org.ikasan.studio.core.project;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParseResult;
import com.github.javaparser.ast.CompilationUnit;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.stream.Stream;
import javax.lang.model.SourceVersion;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.apache.maven.model.io.xpp3.MavenXpp3Writer;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generator.*;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;

/** Validated, offline setup of a simple Maven Java project. Never fetches or invokes an archetype. */
public final class MavenProjectBootstrap {
    private static final Set<String> RESERVED = Set.of("jar", "generated", "user", "user-flow-tests", "bin", "distribution");
    private static final Set<String> STANDARD_PLUGINS = Set.of("maven-compiler-plugin", "maven-surefire-plugin", "maven-resources-plugin");
    private static final String INTELLIJ_STARTER_MAIN = """
            public class Main {
                static void main() {
                    IO.println(String.format("Hello and welcome!"));
                    for (int i = 1; i <= 5; i++) {
                        IO.println("i = " + i);
                    }
                }
            }
            """;
    private static final String INTELLIJ_LEGACY_STARTER_MAIN = """
            public class Main {
                public static void main(String[] args) {
                    System.out.printf("Hello and welcome!");
                    for (int i = 1; i <= 5; i++) {
                        System.out.println("i = " + i);
                    }
                }
            }
            """;
    private MavenProjectBootstrap() { }
    public record Eligibility(boolean eligible, String detail, String artifactId, String packageName) { }
    public record Options(String pack, String packageName, int port, DistributionSettings distribution) {
        public Options(String pack, String packageName, int port) { this(pack, packageName, port, null); }
    }
    public record Change(String path, String before, String after) {
        public String action() { return before == null ? "CREATE" : after == null ? "MOVE SOURCE" : "UPDATE"; }
    }
    public record Plan(Options options, String packRevision, String modelJson, List<Change> changes, List<String> sources) {
        public Plan { changes = List.copyOf(changes); sources = List.copyOf(sources); }
    }

    public static boolean isStudioProject(Path root) {
        return StudioProjectLayout.common(root) || StudioProjectLayout.missingConfiguration(root)
                || Files.exists(root.resolve(StudioProjectLayout.LEGACY_MARKER))
                || Files.exists(root.resolve("jar/generated/src/main/model/model.json"))
                || Files.exists(root.resolve("generated/src/main/model/model.json"))
                || (Files.exists(root.resolve("generated/pom.xml")) && Files.exists(root.resolve("user/pom.xml")));
    }

    public static Eligibility inspect(Path root) {
        try {
            if (isStudioProject(root)) return new Eligibility(false, "This is already a Studio project.", "", "");
            for (String path : RESERVED) if (Files.exists(root.resolve(path), LinkOption.NOFOLLOW_LINKS))
                return new Eligibility(false, "Setup will not replace the existing " + path + "/ directory. Use a fresh Maven project.", "", "");
            for (String name : List.of("application.properties", "application.yml", "application.yaml", "studio-harness.properties", "studio-flow-test-wiring.json"))
                if (Files.exists(root.resolve("src/main/resources").resolve(name)))
                    return new Eligibility(false, "Existing runtime application configuration needs a separate import review. Start with a fresh Maven project.", "", "");
            Model model = parse(readPom(root));
            if (!"jar".equals(model.getPackaging()) || !model.getModules().isEmpty() || !model.getProfiles().isEmpty())
                return new Eligibility(false, "Initial setup supports a single-module Maven JAR project without custom profiles.", "", "");
            if (model.getBuild() != null) {
                if (model.getBuild().getSourceDirectory() != null || model.getBuild().getTestSourceDirectory() != null
                        || model.getBuild().getDirectory() != null || !model.getBuild().getResources().isEmpty()
                        || !model.getBuild().getTestResources().isEmpty() || !model.getBuild().getExtensions().isEmpty())
                    return new Eligibility(false, "Custom source, resource, output or build-extension layouts need manual conversion.", "", "");
                for (Plugin plugin : model.getBuild().getPlugins()) {
                    if (!"org.apache.maven.plugins".equals(plugin.getGroupId()) || !STANDARD_PLUGINS.contains(plugin.getArtifactId()))
                        return new Eligibility(false, "Custom active build plugins need manual conversion: " + plugin.getArtifactId(), "", "");
                    if (plugin.getExecutions().stream().anyMatch(execution -> execution.getPhase() != null))
                        return new Eligibility(false, "Custom plugin lifecycle executions need manual conversion.", "", "");
                }
            }
            String group = coordinate(IkasanPomModel.groupId(model), model);
            coordinate(IkasanPomModel.version(model), model);
            String artifact = coordinate(model.getArtifactId(), model);
            if (!artifact.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*")) throw new IOException("Use a normal Maven artifactId before setup.");
            String suggested = SourceVersion.isName(group) ? group : "com.example";
            return new Eligibility(true, "Sources and tests will be preserved under jar/.", artifact, suggested);
        } catch (Exception failure) {
            return new Eligibility(false, "Open a simple Maven project with a valid pom.xml. " + Objects.toString(failure.getMessage(), ""), "", "");
        }
    }

    public static Plan prepare(Path root, Options options) throws Exception {
        Eligibility eligibility = inspect(root);
        if (!eligibility.eligible()) throw new IOException(eligibility.detail());
        if (!SourceVersion.isName(options.packageName())) throw new IOException("Enter a valid Java package name.");
        if (options.port() < 1 || options.port() > 65533) throw new IOException("Choose an HTTP port from 1 to 65533, leaving room for both H2 ports.");
        MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(options.pack());
        Module module = new Module(options.pack());
        module.setName(eligibility.artifactId());
        module.setApplicationPackageName(options.packageName());
        module.setPort(Integer.toString(options.port()));
        module.setH2DbPortNumber(Integer.toString(options.port() + 1));
        module.setH2WebPortNumber(Integer.toString(options.port() + 2));
        module.defaultUnsetMandatoryProperties();
        module.setPropertyValue("flowStartupType", "AUTOMATIC");
        Module normalised = ComponentIO.validatePersistedModuleJson(ModelTemplate.create(module), "initial project setup", false);
        return prepare(root, options, normalised, pack);
    }

    private static Plan prepare(Path root, Options options, Module module, MetaPackManifest pack) throws Exception {
        String originalPom = readPom(root);
        Model outer = parse(originalPom);
        String group = coordinate(IkasanPomModel.groupId(outer), outer);
        String version = coordinate(IkasanPomModel.version(outer), outer);
        String artifact = outer.getArtifactId();
        List<Dependency> originalDependencies = new ArrayList<>(outer.getDependencies());
        outer.setDependencies(new ArrayList<>());
        outer.setPackaging("pom");
        outer.setModules(new ArrayList<>(List.of("jar", "distribution")));
        new IkasanPomModel(outer).applyBuildContract(pack);
        alignCompilerConfiguration(outer, pack.javaVersion());
        ApplicationLayout layout = new ApplicationLayout(artifact);
        Model application = child(group, artifact, version, artifact + "-jar", "jar");
        application.setDependencies(originalDependencies);
        layout.configure(application);
        Model distribution = child(group, artifact, version, artifact + "-distribution", "pom");
        Map<String,String> output = new LinkedHashMap<>();
        output.put("pom.xml", xml(outer));
        output.put("distribution/pom.xml", xml(distribution));
        output.put(StudioProjectLayout.COMMON, layout.marker());
        output.put(layout.defaults(), "# Application settings shared across environments. Keep credentials out of this file.\n");
        if (!Files.exists(root.resolve("src/test/resources/" + artifact + "-override.properties")))
            output.put(layout.testOverrides(), ApplicationLayout.INITIAL_TEST_OVERRIDES);
        Map<String,String> rendered = ProjectArtifactRenderer.render(module, xml(application));
        rendered.forEach((path, text) -> output.put(StudioProjectLayout.resolveApplicationFile(path, true),
                path.equals(EnvironmentProperties.APPLICATION_CONFIGURATION) ? layout.properties(text) : text));
        output.put(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES,
                EnvironmentProperties.initialLocalExecutionOverrides(options.pack()));
        output.put("generated/IKASAN_STUDIO.md", StudioProjectLayout.guidance(AiProjectContractGenerator.studioGuide(options.pack())));
        if (!Files.exists(root.resolve("AGENTS.md"))) output.put("AGENTS.md", StudioProjectLayout.guidance(AiProjectContractGenerator.agentsGuide(false)));
        if (!Files.exists(root.resolve(LocalTestEnvironmentTemplate.FILE_NAME))) output.put(LocalTestEnvironmentTemplate.FILE_NAME, LocalTestEnvironmentTemplate.content());
        for (Map.Entry<String,String> entry : AiProjectContractGenerator.bootstrapFiles().entrySet())
            if (!Files.exists(root.resolve(entry.getKey()))) output.put(entry.getKey(), StudioProjectLayout.guidance(entry.getValue()));
        for (Map.Entry<String,String> entry : StudioAiSkillTemplates.files(false).entrySet())
            if (!Files.exists(root.resolve(entry.getKey()))) output.put(entry.getKey(), StudioProjectLayout.guidance(entry.getValue()));
        // Reuse deployment generation in an isolated preview; the user's project stays untouched.
        Path staging = Files.createTempDirectory("studio-bootstrap-preview-");
        try {
            for (Map.Entry<String,String> entry : output.entrySet()) {
                Path target = staging.resolve(entry.getKey()); Files.createDirectories(target.getParent()); Files.writeString(target, entry.getValue());
            }
            for (DistributionScaffolding.FileChange change : DistributionScaffolding.prepare(staging, pack, options.distribution()))
                output.put(change.path(), change.content());
        } finally { removeTree(staging); }
        Map<String,String> existingSources = sourceInventory(root);
        List<Change> changes = new ArrayList<>();
        for (Map.Entry<String,String> entry : output.entrySet()) {
            String before = bytes(root, entry.getKey());
            if (before != null && !entry.getKey().equals("pom.xml")) throw new IOException("Setup will not replace existing file: " + entry.getKey());
            changes.add(new Change(entry.getKey(), before, encode(entry.getValue().getBytes(StandardCharsets.UTF_8))));
        }
        for (Map.Entry<String,String> entry : existingSources.entrySet()) {
            String relative = entry.getKey();
            if (relative.startsWith("src/main/java/org/ikasan/studio/boot/")) throw new IOException("Existing sources use Studio's reserved boot package.");
            if (!isIntelliJStarterMain(relative, entry.getValue())) {
                changes.add(new Change("jar/" + relative, null, entry.getValue()));
            }
            changes.add(new Change(relative, entry.getValue(), null));
        }
        String ignore = bytes(root, ".gitignore");
        String text = ignore == null ? "" : new String(Base64.getDecoder().decode(ignore), StandardCharsets.UTF_8);
        String addition = "\n# Ikasan Studio local data\n/temporary-files/\n/jar/persistence/\n/config/local/\n\n"
                + StudioProjectLayout.GIT_IGNORE;
        changes.add(new Change(".gitignore", ignore, encode((text + addition).getBytes(StandardCharsets.UTF_8))));
        // Publish the Maven reactor only after its sources and build files are complete.
        Change parentPom = changes.stream().filter(change -> change.path().equals("pom.xml")).findFirst().orElseThrow();
        Change savedModel = changes.stream().filter(change -> change.path().equals("generated/src/main/model/model.json")).findFirst().orElseThrow();
        changes.remove(parentPom); changes.remove(savedModel);
        changes.add(savedModel); changes.add(parentPom);
        // Marker is last: project detection cannot observe a half-initialised project.
        Change configuration = changes.stream().filter(change -> change.path().equals(StudioProjectLayout.COMMON)).findFirst().orElseThrow();
        changes.remove(configuration);
        changes.add(configuration);
        String model = output.get("generated/src/main/model/model.json");
        ComponentIO.validatePersistedModuleJson(model, "project setup preview", false);
        return new Plan(options, pack.packVersion(), model, changes, new ArrayList<>(existingSources.keySet()));
    }

    public static Path apply(Path root, Plan prepared, Runnable checkCancelled) throws Exception {
        root = root.toAbsolutePath().normalize();
        Eligibility eligibility = inspect(root);
        if (!eligibility.eligible()) throw new IOException(eligibility.detail());
        MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(prepared.options().pack());
        if (!Objects.equals(pack.packVersion(), prepared.packRevision())) throw new IOException("The selected meta-pack changed; run setup again.");
        Module module = ComponentIO.validatePersistedModuleJson(prepared.modelJson(), "prepared project setup", false);
        if (!module.getMetaVersion().equals(prepared.options().pack()) || !module.getFlows().isEmpty()
                || !module.getApplicationPackageName().equals(prepared.options().packageName())
                || !module.getPort().equals(Integer.toString(prepared.options().port())))
            throw new IOException("The prepared setup model does not match its options; run setup again.");
        Plan current = prepare(root, prepared.options(), module, pack);
        if (!current.equals(prepared)) throw new IOException("Project files changed during setup preparation; run setup again. No files were changed.");
        return commit(root, prepared, true, checkCancelled);
    }

    /** The caller has revalidated the entire reviewed plan. Adoption never moves existing sources. */
    static Path commit(Path root, Plan prepared, boolean setup, Runnable checkCancelled) throws Exception {
        for (Change change : prepared.changes()) verify(root, change);
        checkCancelled.run();
        Path backup = safe(root, ".ikasan-studio/setup/" + UUID.randomUUID());
        Files.createDirectories(backup);
        if (Files.getFileAttributeView(backup, PosixFileAttributeView.class) != null)
            Files.setPosixFilePermissions(backup, PosixFilePermissions.fromString("rwx------"));
        Files.writeString(backup.resolve("plan.json"), StudioJson.newObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(prepared), StandardOpenOption.CREATE_NEW);
        for (Change change : prepared.changes()) if (change.before() != null) {
            Path target = backup.resolve("original").resolve(change.path());
            verify(root, change);
            Files.createDirectories(target.getParent());
            Files.copy(safe(root, change.path()), target, StandardCopyOption.COPY_ATTRIBUTES);
            if (!encode(Files.readAllBytes(target)).equals(change.before())) throw new IOException("A source changed while its backup was being saved.");
        }
        List<Change> written = new ArrayList<>();
        try {
            for (Change change : prepared.changes()) {
                checkCancelled.run(); verify(root, change);
                if (setup && change.path().equals(StudioProjectLayout.COMMON) && !sourceInventory(root).isEmpty())
                    throw new IOException("New source files appeared during setup; setup was cancelled.");
                Path target = safe(root, change.path());
                if (change.path().startsWith("jar/src/") && prepared.sources().contains(change.path().substring(4))) {
                    Files.createDirectories(target.getParent());
                    Files.copy(safe(root, change.path().substring("jar/".length())), target, StandardCopyOption.COPY_ATTRIBUTES);
                } else write(target, change.after(), change.before() != null);
                written.add(change);
            }
            if (setup) {
                Files.createDirectories(safe(root, "jar/src/main/java"));
                removeEmpty(root.resolve("src"));
            }
            return backup;
        } catch (Exception failure) {
            IOException result = new IOException("Project setup did not complete. Original files are backed up in " + backup, failure);
            for (int i = written.size() - 1; i >= 0; i--) {
                Change change = written.get(i);
                try {
                    if (!Objects.equals(bytes(root, change.path()), change.after())) throw new IOException("A file changed during rollback: " + change.path());
                    if (change.before() == null) write(safe(root, change.path()), null, false);
                    else {
                        Path target = safe(root, change.path()); Files.createDirectories(target.getParent());
                        Files.copy(backup.resolve("original").resolve(change.path()), target,
                                StandardCopyOption.COPY_ATTRIBUTES, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (Exception rollback) { result.addSuppressed(rollback); }
            }
            List<String> cleanupDirectories = new ArrayList<>();
            if (setup) cleanupDirectories.addAll(RESERVED);
            else if (prepared.changes().stream().anyMatch(change -> change.path().equals(StudioProjectLayout.COMMON)))
                cleanupDirectories.add("generated");
            for (String directory : cleanupDirectories) try { removeEmpty(root.resolve(directory)); }
            catch (IOException cleanup) { result.addSuppressed(cleanup); }
            throw result;
        }
    }

    private static boolean isIntelliJStarterMain(String path, String encoded) {
        if (!path.startsWith("src/main/java/") || !path.endsWith("/Main.java")) return false;
        String source = new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
        // IntelliJ renders these generated TIP comments as in-editor shortcuts.
        source = source.replaceAll("(?m)^[ \t]*//TIP (?:To <b>Run</b> code|Press <shortcut actionId=)[^\r\n]*", "");
        JavaParser parser = new JavaParser();
        ParseResult<CompilationUnit> parsed = parser.parse(source);
        if (!parsed.isSuccessful() || parsed.getResult().isEmpty()) return false;
        CompilationUnit unit = parsed.getResult().get();
        if (!unit.getImports().isEmpty() || !unit.getAllContainedComments().isEmpty() || unit.getModule().isPresent()) return false;
        return Stream.of(INTELLIJ_STARTER_MAIN, INTELLIJ_LEGACY_STARTER_MAIN)
                .map(parser::parse).flatMap(result -> result.getResult().stream())
                .anyMatch(sample -> sample.getTypes().equals(unit.getTypes()));
    }

    private static void verify(Path root, Change change) throws IOException {
        if (!Objects.equals(bytes(root, change.path()), change.before())) throw new IOException("Project changed during setup: " + change.path());
    }
    private static Map<String,String> sourceInventory(Path root) throws IOException {
        Map<String,String> files = new TreeMap<>(); Path source = safe(root, "src");
        if (!Files.exists(source)) return files;
        long total = 0;
        try (Stream<Path> paths = Files.walk(source)) {
            for (Path path : paths.sorted().toList()) {
                if (Files.isSymbolicLink(path)) throw new IOException("Setup does not follow source symbolic links: " + path);
                if (Files.isRegularFile(path)) {
                    total += Files.size(path);
                    if (files.size() >= 5000 || total > 64L * 1024 * 1024) throw new IOException("This source tree is too large for initial setup; use a fresh Maven project.");
                    files.put(root.relativize(path).toString().replace('\\', '/'), encode(Files.readAllBytes(path)));
                }
            }
        }
        return files;
    }
    private static String coordinate(String value, Model model) throws IOException {
        if (value == null) throw new IOException("The POM must declare or inherit Maven coordinates.");
        if (value.startsWith("${") && value.endsWith("}")) value = model.getProperties().getProperty(value.substring(2, value.length() - 1), value);
        if (value.isBlank() || value.contains("${")) throw new IOException("Unresolved Maven coordinates need manual setup.");
        return value;
    }
    private static Model child(String group, String parentId, String version, String artifact, String packaging) {
        Model model = new Model(); model.setModelVersion("4.0.0"); model.setArtifactId(artifact); model.setPackaging(packaging);
        Parent parent = new Parent(); parent.setGroupId(group); parent.setArtifactId(parentId); parent.setVersion(version); model.setParent(parent);
        return model;
    }
    private static void alignCompilerConfiguration(Model model, String java) {
        if (model.getBuild() == null) return;
        List<Plugin> plugins = new ArrayList<>(model.getBuild().getPlugins());
        if (model.getBuild().getPluginManagement() != null) plugins.addAll(model.getBuild().getPluginManagement().getPlugins());
        for (Plugin plugin : plugins) if ("maven-compiler-plugin".equals(plugin.getArtifactId()) && plugin.getConfiguration() instanceof Xpp3Dom config)
            for (String key : List.of("source", "target", "release")) if (config.getChild(key) != null) config.getChild(key).setValue(java);
    }
    static String xml(Model model) throws IOException { StringWriter out = new StringWriter(); new MavenXpp3Writer().write(out, model); return out.toString(); }
    static Model parse(String text) throws Exception { return new MavenXpp3Reader().read(new StringReader(text)); }
    private static String readPom(Path root) throws IOException { return new String(Base64.getDecoder().decode(Objects.requireNonNull(bytes(root, "pom.xml"), "Missing pom.xml")), StandardCharsets.UTF_8); }
    static String encode(byte[] bytes) { return Base64.getEncoder().encodeToString(bytes); }
    static String bytes(Path root, String path) throws IOException {
        Path file = safe(root, path);
        if (!Files.exists(file)) return null;
        if (!Files.isRegularFile(file) || Files.size(file) > 64L * 1024 * 1024) throw new IOException("Expected a regular project file: " + path);
        return encode(Files.readAllBytes(file));
    }
    static Path safe(Path root, String relative) throws IOException {
        Path base = root.toAbsolutePath().normalize(), target = base.resolve(relative).normalize();
        if (Path.of(relative).isAbsolute() || !target.startsWith(base)) throw new IOException("Setup path escapes the project: " + relative);
        for (Path part = target; part != null && part.startsWith(base); part = part.getParent()) if (Files.isSymbolicLink(part)) throw new IOException("Setup does not follow symbolic links: " + part);
        return target;
    }
    private static void write(Path path, String encoded, boolean replace) throws IOException {
        if (encoded == null) { Files.deleteIfExists(path); return; }
        Files.createDirectories(path.getParent()); Path temp = Files.createTempFile(path.getParent(), ".studio-setup-", ".tmp");
        try {
            Files.write(temp, Base64.getDecoder().decode(encoded));
            if (Files.getFileAttributeView(temp, PosixFileAttributeView.class) != null)
                Files.setPosixFilePermissions(temp, replace ? Files.getPosixFilePermissions(path)
                        : PosixFilePermissions.fromString("rw-r--r--"));
            if (!replace) Files.move(temp, path);
            else {
                try { Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
                catch (AtomicMoveNotSupportedException unsupported) { Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING); }
            }
        } finally { Files.deleteIfExists(temp); }
    }
    private static void removeEmpty(Path root) throws IOException {
        if (!Files.isDirectory(root) || Files.isSymbolicLink(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path directory : paths.filter(path -> Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)).sorted(Comparator.reverseOrder()).toList())
                try { Files.delete(directory); } catch (DirectoryNotEmptyException retained) { /* Preserve developer files. */ }
        }
    }
    static void removeTree(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) { for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path); }
    }
}
