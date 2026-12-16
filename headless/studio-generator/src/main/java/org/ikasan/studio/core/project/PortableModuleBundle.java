package org.ikasan.studio.core.project;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.maven.model.Dependency;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.MetaPackRevisionLock;
import org.ikasan.studio.core.metapack.loading.MetaPackArchive;
import org.ikasan.studio.core.metapack.loading.MetaPackStore;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.migration.MigrationWorkspace;
import org.ikasan.studio.core.migration.MigrationWorkspace.Change;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.Stream;
import java.util.zip.*;

/** Portable, bounded, resource-only transport; never extracts archive entries directly to disk. */
public final class PortableModuleBundle {
    public static final String EXTENSION = ".ikasan.zip";
    private static final int MAX_FILES = 5000;
    private static final int MAX_BYTES = 64 * 1024 * 1024;
    private static final int MAX_ENTRY = 16 * 1024 * 1024;
    private static final String MODEL = "model.json";
    private static final String MANIFEST = "manifest.json";
    private static final String APPLICATION_POM = "application-pom.xml";
    private static final String GENERATED_POM = "generated-pom.xml";
    private static final String OUTER_POM = "workspace-pom.xml";
    private PortableModuleBundle() { }

    public record Identity(String name, String applicationPackage, String http, String h2, String h2Web) {
        public static Identity of(Module module) {
            return new Identity(module.getIdentity(), module.getApplicationPackageName(), module.getPort(),
                    module.getH2PortNumber(), module.getH2WebPortNumber());
        }
    }

    public static final class MissingRetainedRevisionException extends IOException {
        private final String pack;
        private final String requiredRevision;
        private final String installedRevision;

        private MissingRetainedRevisionException(String pack, String requiredRevision, String installedRevision) {
            super("Bundle requires " + pack + " revision " + requiredRevision + ", but the active revision is "
                    + installedRevision + ". The required revision was not found in Manage Meta-Packs history.");
            this.pack = pack;
            this.requiredRevision = requiredRevision;
            this.installedRevision = installedRevision;
        }

        public String pack() { return pack; }
        public String requiredRevision() { return requiredRevision; }
        public String installedRevision() { return installedRevision; }
    }

    public record RevisionUpgrade(String previous, String installed, List<String> changedGeneratedFiles) {
        public RevisionUpgrade { changedGeneratedFiles = List.copyOf(changedGeneratedFiles); }
    }

    public static final class Bundle {
        private final Map<String, byte[]> files;
        private final String modelJson;
        private final Module module;
        private final boolean canChangePackage;
        private final RevisionUpgrade upgrade;
        private Bundle(Map<String, byte[]> files, String modelJson, Module module, RevisionUpgrade upgrade) {
            this.files = Map.copyOf(files); this.modelJson = modelJson; this.module = module;
            this.canChangePackage = calculatePackageChange();
            this.upgrade = upgrade;
        }
        public RevisionUpgrade upgrade() { return upgrade; }
        public Identity identity() { return Identity.of(module); }
        public String pack() { return module.getVersion(); }
        public int flowCount() { return module.getFlows().size(); }
        public List<String> userFiles() { return files.keySet().stream().filter(PortableModuleBundle::userPath).filter(path -> !starterArchetypeMetadata(path)).sorted().toList(); }
        /** Implicit component references and Spring scanning depend on the source application namespace. */
        public boolean canChangePackage() { return canChangePackage; }
        private boolean calculatePackageChange() {
            String old = module.getApplicationPackageName();
            return userFiles().stream().filter(path -> path.contains("/src/"))
                    .noneMatch(path -> text(files.get(path)).contains(old))
                    && module.getFlows().stream().flatMap(flow -> flow.getFlowElementsNoExternalEndPoints().stream())
                    .noneMatch(component -> !component.getUserSuppliedClassProperties().isEmpty()
                            || component instanceof org.ikasan.studio.core.model.ikasan.instance.FlowUserImplementedElement);
        }
    }

    public record Plan(Module module, List<Change> changes, String report, String blankModel) {
        public Plan { changes = List.copyOf(changes); }
    }

    public static Path export(Path workspace, Module module, Path parent, Runnable checkCancelled) throws Exception {
        Path app = StudioProjectLayout.applicationRoot(workspace);
        Map<String, byte[]> entries = new LinkedHashMap<>();
        String modelJson = ModelTemplate.create(module);
        JsonNode documents = StudioJson.newObjectMapper().readTree(modelJson);
        com.fasterxml.jackson.databind.node.ObjectNode manifest = StudioJson.newObjectMapper().createObjectNode();
        manifest.put("formatVersion", 1);
        manifest.put("moduleName", module.getIdentity());
        manifest.put("metaPack", module.getVersion());
        manifest.put("flowCount", module.getFlows().size());
        if (documents.path("studio").has("metaPackRevision"))
            manifest.set("metaPackRevision", documents.path("studio").get("metaPackRevision"));
        entries.put(MANIFEST, StudioJson.newObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest));
        entries.put(MODEL, modelJson.getBytes(StandardCharsets.UTF_8));
        // Keep the v1 archive names so flat, nested and single-JAR projects can exchange sources.
        ApplicationLayout layout = StudioProjectLayout.common(app) ? ApplicationLayout.read(app) : null;
        FlowOwnership ownership = FlowOwnership.read(app);
        if (ownership != null && !ownership.original().isEmpty())
            throw new IOException("Transfer the remaining original flows to Studio before exporting this module.");
        entries.put(APPLICATION_POM, read(app, StudioProjectLayout.applicationPom(app)));
        entries.put(GENERATED_POM, read(app, StudioProjectLayout.executablePom(app)));
        if (layout != null || !app.equals(workspace)) entries.put(OUTER_POM, read(workspace, "pom.xml"));
        for (String directory : List.of("user", "user-flow-tests")) {
            String physical = layout != null && directory.equals("user") ? "jar" : directory;
            Path root = safe(app, physical);
            if (!Files.exists(root)) continue;
            entries.put(directory + "/pom.xml", read(app, physical + "/pom.xml"));
            Path sources = safe(app, physical + "/src");
            if (!Files.exists(sources)) continue;
            try (Stream<Path> paths = Files.walk(sources)) {
                for (Path path : paths.sorted().toList()) {
                    checkCancelled.run();
                    String relative = app.relativize(path).toString().replace('\\', '/');
                    safe(app, relative);
                    if (Files.isDirectory(path)) continue;
                    if (!Files.isRegularFile(path)) throw new IOException("Not a regular source file: " + relative);
                    if (layout != null && relative.equals(layout.testOverrides())) continue;
                    String logical = directory + relative.substring(physical.length());
                    if (starterArchetypeMetadata(logical)) continue;
                    entries.put(logical, read(app, relative));
                    limits(entries);
                }
            }
        }
        limits(entries);
        if (!entries.containsKey("user/pom.xml")) throw new IOException("No Studio user Maven module was found.");
        String name = module.getIdentity().replaceAll("[^A-Za-z0-9._-]", "_");
        Path target = parent.resolve((name.isBlank() ? "module" : name) + EXTENSION);
        Path temporary = Files.createTempFile(parent, ".ikasan-module-", ".tmp");
        try {
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary))) {
                for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                    checkCancelled.run();
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            checkCancelled.run();
            Files.move(temporary, target);
            return target;
        } finally { Files.deleteIfExists(temporary); }
    }

    public static Bundle readBundle(Path archive) throws Exception {
        return readBundle(archive, null);
    }

    public static Bundle readBundle(Path archive, Path packDirectory) throws Exception {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        Set<String> names = new HashSet<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String path = entry.getName();
                if (entry.isDirectory() || disallowed(path) || !names.add(path.toLowerCase(Locale.ROOT))
                        || names.size() > MAX_FILES) throw new IOException("Unsupported or duplicate bundle entry: " + path);
                byte[] bytes = zip.readNBytes(MAX_ENTRY + 1);
                total += bytes.length;
                if (bytes.length > MAX_ENTRY || total > MAX_BYTES) throw new IOException("Module bundle exceeds size limits.");
                entries.put(path, bytes);
            }
        }
        for (String required : List.of(MANIFEST, MODEL, APPLICATION_POM, GENERATED_POM, "user/pom.xml"))
            if (!entries.containsKey(required)) throw new IOException("Missing bundle entry: " + required);
        JsonNode manifest = StudioJson.newObjectMapper().readTree(entries.get(MANIFEST));
        if (manifest.path("formatVersion").asInt(-1) != 1) throw new IOException("Unsupported module bundle format.");
        if (entries.keySet().stream().anyMatch(path -> path.startsWith("user-flow-tests/src/"))
                && !entries.containsKey("user-flow-tests/pom.xml")) throw new IOException("Missing flow-test Maven POM.");
        String json = text(entries.get(MODEL));
        JsonNode studio = StudioJson.newObjectMapper().readTree(json).path("studio");
        if (!manifest.path("metaPackRevision").equals(studio.path("metaPackRevision")))
            throw new IOException("Bundle manifest does not match the model.");
        if (packDirectory != null && studio.path("metaPack").isTextual() && studio.path("metaPackRevision").isTextual()) {
            String pack = studio.path("metaPack").asText();
            String previous = studio.path("metaPackRevision").asText();
            if (!manifest.path("metaPack").asText().equals(pack))
                throw new IOException("Bundle manifest does not match the model.");
            MetaPackManifest active = ComponentLibrary.getMetaPackManifest(pack);
            if (active.packVersion() != null && !previous.equals(active.packVersion())) {
                MetaPackArchive retained = MetaPackStore.retainedRevision(packDirectory, pack, previous);
                if (retained != null) return reviewUpgrade(entries, json, manifest, active, retained);
                throw new MissingRetainedRevisionException(pack, previous, active.packVersion());
            }
        }
        return new Bundle(entries, json, validateBundleModel(json, manifest), null);
    }

    private static Module validateBundleModel(String json, JsonNode manifest) throws Exception {
        Module module = ComponentIO.validatePersistedModuleJson(json, "portable module", false);
        if (!module.isInitialised() || !manifest.path("moduleName").asText().equals(module.getIdentity())
                || !manifest.path("metaPack").asText().equals(module.getVersion())
                || manifest.path("flowCount").asInt(-1) != module.getFlows().size())
            throw new IOException("Bundle manifest does not match the model.");
        return module;
    }

    private static Bundle reviewUpgrade(Map<String, byte[]> entries, String json, JsonNode manifest,
                                        MetaPackManifest active, MetaPackArchive retained) throws Exception {
        String pom = text(entries.get(APPLICATION_POM));
        Map<String, String> before = ComponentLibrary.inspectRevision(retained, () -> {
            MetaPackManifest original = ComponentLibrary.getMetaPackManifest(retained.id());
            if (!Objects.equals(original.ikasanVersion(), active.ikasanVersion())
                    || !Objects.equals(original.javaVersion(), active.javaVersion()))
                throw new IOException("Bundle revision upgrades require the same Ikasan runtime and Java version.");
            return ProjectArtifactRenderer.render(validateBundleModel(json, manifest), pom);
        });
        MetaPackRevisionLock.Plan revision = MetaPackRevisionLock.preview(json);
        Module upgraded = validateBundleModel(revision.targetJson(), manifest);
        Map<String, String> after = ProjectArtifactRenderer.render(upgraded, pom);
        List<String> changed = Stream.concat(before.keySet().stream(), after.keySet().stream())
                .distinct().filter(path -> !Objects.equals(before.get(path), after.get(path))).sorted().toList();
        return new Bundle(entries, revision.targetJson(), upgraded,
                new RevisionUpgrade(revision.previousRevision(), revision.availableRevision(), changed));
    }

    public static Plan prepare(Path workspace, Bundle bundle, Identity identity) throws Exception {
        Path app = StudioProjectLayout.applicationRoot(workspace);
        String blankJson = text(read(app, ProjectArtifactRenderer.MODEL));
        Module blank = ComponentIO.validatePersistedModuleJson(blankJson, "destination model", false);
        if (!blank.getFlows().isEmpty()) throw new IOException("Import requires a blank Studio project with no flows.");
        if (!blank.getVersion().equals(bundle.pack())) throw new IOException("Set up the destination with meta-pack " + bundle.pack() + " before importing.");
        validateIdentity(identity);
        if (!bundle.identity().applicationPackage().equals(identity.applicationPackage()) && !bundle.canChangePackage())
            throw new IOException("Imported implementations depend on the original application package. Retain it and refactor separately after import.");
        Module module = ComponentIO.validatePersistedModuleJson(bundle.modelJson, "portable module", false);
        module.setName(identity.name());
        module.setApplicationPackageName(identity.applicationPackage());
        module.setPort(identity.http());
        module.setH2DbPortNumber(identity.h2());
        module.setH2WebPortNumber(identity.h2Web());
        boolean common = StudioProjectLayout.common(app);
        byte[] originalAppPom = read(app, StudioProjectLayout.applicationPom(app));
        byte[] originalUserPom = common ? originalAppPom : read(app, "user/pom.xml");
        Model destination = parse(text(originalAppPom));
        Model source = parse(text(bundle.files.get(APPLICATION_POM)));
        Model sourceUser = parse(text(bundle.files.get("user/pom.xml")));
        Model sourceGenerated = parse(text(bundle.files.get(GENERATED_POM)));
        byte[] originalGeneratedPom = common ? originalAppPom : read(app, "generated/pom.xml");
        Model destGenerated = common ? destination : parse(text(originalGeneratedPom));
        Model destUser = common ? destination : parse(text(originalUserPom));
        // Preserve destination reactor coordinates; transport dependency/property declarations, not
        // the source's parent linkage or workspace/module identities.
        if (bundle.files.containsKey(OUTER_POM)) inherit(source, parse(text(bundle.files.get(OUTER_POM))));
        for (Model model : List.of(source, sourceUser, sourceGenerated)) {
            rebaseDependencyCoordinates(model, source, destination);
            if (model != sourceGenerated) rebaseDependencyCoordinates(model, sourceUser, destUser);
            rebaseDependencyCoordinates(model, sourceGenerated, destGenerated);
        }
        copyDeclarations(destination, source);
        copyDeclarations(destUser, sourceUser);
        // The generated child links to the destination user child, not Project A's artifact.
        sourceGenerated.getDependencies().removeIf(dep -> sameCoordinate(dep, sourceUser));
        copyDeclarations(destGenerated, sourceGenerated);
        Map<String, byte[]> files = new LinkedHashMap<>();
        List<Change> changes = new ArrayList<>();
        if (!common) {
            files.put("user/pom.xml", xml(destUser));
            files.put("generated/pom.xml", xml(destGenerated));
        }
        if (bundle.files.containsKey("user-flow-tests/pom.xml")) {
            Model tests = parse(text(bundle.files.get("user-flow-tests/pom.xml")));
            byte[] rootPom = common ? read(workspace, "pom.xml") : originalAppPom;
            Model reactor = common ? parse(text(rootPom)) : destination;
            Parent parent = new Parent();
            parent.setGroupId(IkasanPomModel.groupId(reactor));
            parent.setArtifactId(reactor.getArtifactId());
            parent.setVersion(IkasanPomModel.version(reactor));
            tests.setParent(parent);
            tests.setGroupId(null);
            tests.setVersion(null);
            tests.setArtifactId("user-flow-tests");
            tests.setProfiles(new ArrayList<>());
            tests.setRepositories(new ArrayList<>());
            tests.setPluginRepositories(new ArrayList<>());
            // Flow test module relies on the standard Studio surefire runner. Do not import
            // arbitrary build extensions or additional plugin executions from another project.
            org.apache.maven.model.Build build = new org.apache.maven.model.Build();
            org.apache.maven.model.Plugin surefire = new org.apache.maven.model.Plugin();
            surefire.setGroupId("org.apache.maven.plugins");
            surefire.setArtifactId("maven-surefire-plugin");
            surefire.setVersion("3.2.5");
            Dependency junit4 = new Dependency();
            junit4.setGroupId("org.apache.maven.surefire");
            junit4.setArtifactId("surefire-junit4");
            junit4.setVersion("3.2.5");
            surefire.addDependency(junit4);
            build.addPlugin(surefire);
            tests.setBuild(build);
            if (common) ApplicationLayout.configureFlowTests(tests);
            rebaseDependencyCoordinates(tests, source, destination);
            rebaseDependencyCoordinates(tests, sourceUser, destUser);
            rebaseDependencyCoordinates(tests, sourceGenerated, destGenerated);
            files.put("user-flow-tests/pom.xml", xml(tests));
            if (!reactor.getModules().contains("user-flow-tests")) reactor.addModule("user-flow-tests");
            if (common) {
                Change rootChange = MigrationWorkspace.prepareModuleImportChange(workspace, "pom.xml", xml(reactor));
                if (!Objects.equals(rootChange.before(), Base64.getEncoder().encodeToString(rootPom)))
                    throw new IOException("Root POM changed during preview.");
                changes.add(rootChange);
            }
        }
        for (String path : bundle.userFiles()) {
            if (!path.contains("/src/")) continue;
            byte[] content = bundle.files.get(path);
            String physical = StudioProjectLayout.resolveApplicationFile(path, common);
            Path target = safe(app, physical);
            if (Files.exists(target) && !Arrays.equals(read(app, physical), content))
                throw new IOException("Import will not overwrite existing user file: " + path
                        + ". Compare it with the bundle and resolve the conflict, or choose a clean destination, then retry. No files were imported.");
            files.put(path, content);
        }
        // Project B can have ordinary Maven starter files. Preserve unrelated files, but never write
        // a conflicting source or import over an existing flow-test module.
        if (Files.exists(safe(app, "user-flow-tests/pom.xml")))
            throw new IOException("Destination already has a flow-test module; use a blank project.");
        Map<String, String> rendered = ProjectArtifactRenderer.render(module, text(xml(destination)));
        if (common) {
            ApplicationLayout layout = ApplicationLayout.read(app);
            rendered.computeIfPresent(EnvironmentProperties.APPLICATION_CONFIGURATION, (key, text) -> layout.properties(text));
            rendered.computeIfPresent("generated/IKASAN_STUDIO.md", (key, text) -> StudioProjectLayout.guidance(text));
        }
        rendered.forEach((path, value) -> files.put(path, value.getBytes(StandardCharsets.UTF_8)));
        if (!app.equals(workspace)) files.put("generated/IKASAN_STUDIO.md",
                org.ikasan.studio.core.generator.AiProjectContractGenerator.studioGuide(module.getMetaVersion(), true).getBytes(StandardCharsets.UTF_8));
        for (Map.Entry<String, byte[]> file : files.entrySet()) {
            String path = StudioProjectLayout.applicationPath(workspace, file.getKey());
            Change change = MigrationWorkspace.prepareModuleImportChange(workspace, path, file.getValue());
            if (file.getKey().equals("pom.xml") && !Objects.equals(change.before(), Base64.getEncoder().encodeToString(originalAppPom))
                    || file.getKey().equals("user/pom.xml") && !Objects.equals(change.before(), Base64.getEncoder().encodeToString(originalUserPom))
                    || file.getKey().equals("generated/pom.xml") && !Objects.equals(change.before(), Base64.getEncoder().encodeToString(originalGeneratedPom)))
                throw new IOException("Destination Maven declarations changed while preparing preview.");
            if (file.getKey().equals("user-flow-tests/pom.xml") && change.before() != null)
                throw new IOException("Destination flow-test module appeared while preparing preview.");
            if (file.getKey().equals(ProjectArtifactRenderer.MODEL) && !change.beforeText().equals(blankJson))
                throw new IOException("Destination model changed while preparing preview.");
            if (file.getKey().contains("/src/") && userPath(file.getKey()) && change.before() != null
                    && !Arrays.equals(Base64.getDecoder().decode(change.before()), file.getValue()))
                throw new IOException("Destination user source changed while preparing preview: " + path);
            changes.add(change);
        }
        String report = "Import " + bundle.identity().name() + " as " + identity.name() + "\n"
                + "Meta-pack: " + bundle.pack()
                + (bundle.upgrade() == null ? "" : "\nRevision upgrade: " + bundle.upgrade().previous()
                        + " → " + bundle.upgrade().installed()
                        + "\nGenerated files that differ between revisions:\n"
                        + String.join("\n", bundle.upgrade().changedGeneratedFiles()) + "\n")
                + "\nFlows: " + bundle.flowCount()
                + "\nApplication package: " + identity.applicationPackage()
                + "\nHTTP / H2 ports: " + identity.http() + " / " + identity.h2() + " / " + identity.h2Web()
                + "\nUser Java packages are retained. Existing unrelated starter files are preserved."
                + (bundle.files.keySet().stream().anyMatch(PortableModuleBundle::starterArchetypeMetadata)
                        ? "\nProject-creation Maven archetype metadata and template resources from this older bundle are ignored; destination metadata is preserved." : "")
                + "\nReview references to the original module name, environment settings and test expectations."
                + "\n\nImported Maven dependencies (application and user):\n"
                + String.join("\n", Stream.concat(source.getDependencies().stream(), sourceUser.getDependencies().stream())
                        .map(d -> d.getManagementKey() + ":" + Objects.toString(d.getVersion(), "managed")).distinct().sorted().toList())
                + "\n\nFiles to write:\n"
                + String.join("\n", changes.stream().map(Change::path).sorted().toList());
        return new Plan(module, changes, report, blankJson);
    }

    public static Path apply(Path workspace, Plan plan) throws IOException {
        return MigrationWorkspace.commitModuleImport(workspace, plan.changes(), plan.report());
    }

    private static void validateIdentity(Identity identity) throws IOException {
        if (identity.name() == null || identity.name().isBlank()
                || !identity.applicationPackage().matches("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*"))
            throw new IOException("Provide a module name and valid Java package.");
        Set<Integer> ports = new HashSet<>();
        for (String port : List.of(identity.http(), identity.h2(), identity.h2Web())) {
            try {
                int number = Integer.parseInt(port);
                if (number < 1 || number > 65535 || !ports.add(number)) throw new NumberFormatException();
            } catch (NumberFormatException failure) { throw new IOException("Provide three distinct ports between 1 and 65535."); }
        }
    }

    private static void rebaseDependencyCoordinates(Model model, Model source, Model target) {
        List<Dependency> dependencies = new ArrayList<>(model.getDependencies());
        if (model.getDependencyManagement() != null) dependencies.addAll(model.getDependencyManagement().getDependencies());
        for (Dependency dep : dependencies) if (sameCoordinate(dep, source)) {
            dep.setGroupId(IkasanPomModel.groupId(target));
            dep.setArtifactId(target.getArtifactId());
            dep.setVersion(IkasanPomModel.version(target));
        }
    }
    private static boolean sameCoordinate(Dependency dependency, Model model) {
        return Objects.equals(dependency.getGroupId(), IkasanPomModel.groupId(model))
                && Objects.equals(dependency.getArtifactId(), model.getArtifactId());
    }
    private static Model parse(String xml) throws Exception { return new MavenXpp3Reader().read(new StringReader(xml)); }
    private static byte[] xml(Model model) { return new IkasanPomModel(model).getModelAsString().getBytes(StandardCharsets.UTF_8); }
    private static void inherit(Model child, Model parent) {
        parent.getProperties().forEach((key, value) -> child.getProperties().putIfAbsent(key, value));
        if (parent.getDependencyManagement() != null) {
            if (child.getDependencyManagement() == null) child.setDependencyManagement(parent.getDependencyManagement().clone());
            else for (Dependency dep : parent.getDependencyManagement().getDependencies())
                if (child.getDependencyManagement().getDependencies().stream().noneMatch(d -> d.getManagementKey().equals(dep.getManagementKey())))
                    child.getDependencyManagement().addDependency(dep.clone());
        }
        for (Dependency dep : parent.getDependencies()) if (child.getDependencies().stream().noneMatch(d -> d.getManagementKey().equals(dep.getManagementKey()))) child.addDependency(dep.clone());
    }
    private static void copyDeclarations(Model destination, Model source) {
        source.getProperties().forEach((key, value) -> {
            // Deployment coordinates identify Project B and must never be inherited from A.
            if (!key.toString().startsWith("studio.application.")) destination.getProperties().put(key, value);
        });
        for (Dependency dep : source.getDependencies()) {
            destination.getDependencies().removeIf(current -> current.getManagementKey().equals(dep.getManagementKey()));
            destination.addDependency(dep.clone());
        }
        if (source.getDependencyManagement() != null) {
            if (destination.getDependencyManagement() == null) destination.setDependencyManagement(source.getDependencyManagement().clone());
            else for (Dependency dep : source.getDependencyManagement().getDependencies()) {
                destination.getDependencyManagement().getDependencies().removeIf(current -> current.getManagementKey().equals(dep.getManagementKey()));
                destination.getDependencyManagement().addDependency(dep.clone());
            }
        }
        // Repository URLs, build plugins and profiles are deliberately not transported into the target build.
    }

    /** Project-creation descriptors are not integration resources. Keep Project B's own copy.
     * Only the standard Maven descriptor paths and their reserved archetype template tree are excluded;
     * all other resources retain collision protection.
     * Older bundles may contain them, so the reader still accepts their entries. */
    private static boolean starterArchetypeMetadata(String path) {
        return path.equals("user/src/main/resources/META-INF/maven/archetype.xml")
                || path.equals("user/src/main/resources/META-INF/maven/archetype-metadata.xml")
                || path.startsWith("user/src/main/resources/archetype-resources/");
    }

    private static boolean userPath(String path) {
        return path.equals("user/pom.xml") || path.equals("user-flow-tests/pom.xml")
                || path.startsWith("user/src/") || path.startsWith("user-flow-tests/src/");
    }
    private static boolean disallowed(String path) {
        if (!(path.equals(MODEL) || path.equals(MANIFEST) || path.equals(APPLICATION_POM) || path.equals(OUTER_POM) || path.equals(GENERATED_POM) || userPath(path))) return true;
        // Portable path grammar: no traversal, alternate streams, absolute paths, device names or
        // Windows-insensitive aliases. Do not interpret ZIP entry names as system paths.
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.endsWith(".") || part.endsWith(" ")
                    || part.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])($|\\..*)")
                    || part.matches(".*[\\\\:<>|\"?*\\p{Cntrl}].*")) return true;
        }
        return false;
    }
    private static Path safe(Path root, String relative) throws IOException {
        Path base = root.toAbsolutePath().normalize();
        Path target = base.resolve(relative).normalize();
        if (!target.startsWith(base)) throw new IOException("Invalid source path: " + relative);
        for (Path path = target; path != null && path.startsWith(base); path = path.getParent())
            if (Files.isSymbolicLink(path)) throw new IOException("Module bundles do not follow symbolic links: " + relative);
        return target;
    }
    private static byte[] read(Path root, String relative) throws IOException {
        Path path = safe(root, relative);
        if (Files.size(path) > MAX_ENTRY) throw new IOException("Module file is too large: " + relative);
        try (InputStream input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_ENTRY + 1);
            if (bytes.length > MAX_ENTRY) throw new IOException("Module file is too large: " + relative);
            return bytes;
        }
    }
    private static String text(byte[] bytes) { return new String(bytes, StandardCharsets.UTF_8); }
    private static void limits(Map<String, byte[]> entries) throws IOException {
        if (entries.size() > MAX_FILES || entries.values().stream().mapToLong(bytes -> bytes.length).sum() > MAX_BYTES)
            throw new IOException("Module bundle exceeds size limits.");
        Set<String> names = new HashSet<>();
        for (String path : entries.keySet()) if (disallowed(path) || !names.add(path.toLowerCase(Locale.ROOT)))
            throw new IOException("Unsupported or duplicate source path: " + path);
    }
}
