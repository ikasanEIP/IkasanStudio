package org.ikasan.studio.cli;

import com.fasterxml.jackson.core.JsonParser.Feature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.PrintStream;
import java.nio.file.*;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map.Entry;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.OfflinePackBundle;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.migration.*;
import org.ikasan.studio.core.migration.MigrationWorkspace.Change;
import org.ikasan.studio.core.migration.ModelMigration.Plan;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.ikasan.studio.core.project.ExistingModuleAdoption;
import org.ikasan.studio.core.project.StudioProjectLayout;

/** Standalone entry point sharing the IDE's migration renderer and recovery transaction. */
public final class StudioMigrationCli {
    public record Preview(int formatVersion, String project, String targetVersion, String report,
                          List<MigrationWorkspace.Change> changes, Map<String,String> userHashes, boolean updateUserImports) {}
    public static void main(String[] args) { System.exit(run(args, System.out, System.err)); }
    static int run(String[] args, PrintStream out, PrintStream err) {
        try {
            if (args.length == 0 || args[0].equals("--help")) {
                out.println("""
                        Studio migration CLI (Java 17+)
                        inspect-adoption --project PATH [--metadata MODULE.json]
                        validate --project PATH
                        render --project PATH --output NEW_DIRECTORY
                        preview --project PATH --to V4.1.6 --plan NEW_FILE.json [--update-user-imports true]
                        apply --plan FILE.json
                        Close the project in IntelliJ and stop the module before apply.
                        Preview is read-only for the project. Apply uses the saved preview,
                        rejects stale files and writes a recovery snapshot. User code stays unchanged
                        unless import updates are explicitly selected and reviewed.
                        Exported pack checksums/revisions are verified before commands run.
                        Inspect-adoption prints local Java and optional runtime evidence as JSON without changing the project.
                        Validate checks model/pack structure; render writes a fresh preview outside the project.
                        Exported custom packs support validate and render. Runtime migrations support V3.3.9 ↔ V4.1.6 and V5.1.0 → V5.2.1.
                        It does not change IDE SDK settings or run application tests.
                        """);
                return 0;
            }
            OfflinePackBundle.verifyIfPresent(OfflinePackDirectoryProvider.toolsHome());
            Map<String,String> options = options(args);
            ObjectMapper json = strictJson();
            switch (args[0]) {
                case "inspect-adoption" -> {
                    String input = options.remove("--metadata");
                    requireKeys(options, Set.of("--project"));
                    Path root = Path.of(options.get("--project")).toRealPath();
                    String metadata = null;
                    if (input != null) {
                        Path file = Path.of(input);
                        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 8L * 1024 * 1024)
                            throw new IllegalArgumentException("Supply a regular module metadata file up to 8 MiB.");
                        metadata = Files.readString(file);
                    }
                    out.println(json.writerWithDefaultPrettyPrinter().writeValueAsString(
                            ExistingModuleAdoption.discover(root, metadata, () -> { })));
                    return 0;
                }
                case "validate", "render" -> {
                    boolean render = args[0].equals("render");
                    requireKeys(options, render ? Set.of("--project", "--output") : Set.of("--project"));
                    Path root = Path.of(options.get("--project")).toRealPath();
                    Module module = ComponentIO.validatePersistedModuleJson(
                            Files.readString(StudioProjectLayout.applicationRoot(root).resolve(MigrationArtifacts.MODEL)), "offline project model", false);
                    MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(module.getVersion());
                    if (render) {
                        Path requested = Path.of(options.get("--output")).toAbsolutePath().normalize();
                        if (requested.getParent() == null) throw new IllegalArgumentException("Choose a new render directory");
                        Path output = requested.getParent().toRealPath().resolve(requested.getFileName());
                        if (output.startsWith(root)) throw new IllegalArgumentException("Render output must be outside the source project");
                        Map<String,String> artifacts = ProjectArtifactRenderer.render(root, module);
                        writeRender(output, artifacts);
                        out.println("Rendered preview: " + output);
                    }
                    out.println("Validated model and pack " + pack.id() + " (" + pack.packVersion() + "). Runtime behaviour is not verified.");
                    return 0;
                }
                case "preview" -> {
                    String importsOption = options.remove("--update-user-imports");
                    if (importsOption != null && !Set.of("true", "false").contains(importsOption))
                        throw new IllegalArgumentException("--update-user-imports requires true or false");
                    boolean updateImports = "true".equals(importsOption);
                    requireKeys(options, Set.of("--project", "--to", "--plan"));
                    Path root = Path.of(options.get("--project")).toRealPath();
                    String source = Files.readString(StudioProjectLayout.applicationRoot(root).resolve(MigrationArtifacts.MODEL));
                    String pom = Files.readString(root.resolve(StudioProjectLayout.applicationPath(root, "pom.xml")));
                    Plan plan = ModelMigration.analyse(source, options.get("--to"));
                    out.println(plan.report());
                    if (!plan.canApply()) return 2;
                    ArrayList<Change> changes = new ArrayList<>(MigrationWorkspace.prepare(root, MigrationArtifacts.render(root, plan, pom)));
                    List<Change> importChanges = updateImports ? UserImportMigration.prepare(root, plan) : List.of();
                    changes.addAll(importChanges);
                    String report = updateImports ? UserImportMigration.report(plan.report(), importChanges) : plan.report();
                    if (updateImports) out.println(report);
                    // Detect source/POM edits during rendering as well as after the preview.
                    requireOriginal(changes, StudioProjectLayout.applicationPath(root, MigrationArtifacts.MODEL), source);
                    requireOriginal(changes, StudioProjectLayout.applicationPath(root, "pom.xml"), pom);
                    Preview preview = new Preview(1, root.toString(), plan.targetVersion(), report, changes, userHashes(root), updateImports);
                    Path file = Path.of(options.get("--plan")).toAbsolutePath().normalize();
                    if (file.startsWith(StudioProjectLayout.applicationRoot(root).resolve("generated")) || file.startsWith(root.resolve(StudioProjectLayout.applicationPath(root, "user/"))))
                        throw new IllegalArgumentException("Store the preview outside generated/ and user/.");
                    Path diff = file.resolveSibling(file.getFileName() + ".diff");
                    if (Files.exists(file) || Files.exists(diff)) throw new IllegalArgumentException("Choose a fresh preview filename.");
                    Files.writeString(diff, readableDiff(changes), StandardOpenOption.CREATE_NEW);
                    Files.writeString(file, json.writerWithDefaultPrettyPrinter().writeValueAsString(preview), StandardOpenOption.CREATE_NEW);
                    out.println("Preview saved: " + file + "\nReview file changes: " + diff);
                    for (Change change : changes) if (!Objects.equals(change.before(), change.after())) out.println("CHANGE " + change.path());
                    return 0;
                }
                case "apply" -> {
                    requireKeys(options, Set.of("--plan"));
                    Preview preview = json.readValue(Files.readString(Path.of(options.get("--plan"))), Preview.class);
                    if (preview.formatVersion() != 1) throw new IllegalArgumentException("Unsupported preview format.");
                    Path root = Path.of(preview.project()).toRealPath();
                    if (!userHashes(root).equals(preview.userHashes())) throw new IllegalStateException("Developer files changed after preview; preview again.");
                    Plan plan = ModelMigration.analyse(Files.readString(StudioProjectLayout.applicationRoot(root).resolve(MigrationArtifacts.MODEL)), preview.targetVersion());
                    if (!plan.canApply()) throw new IllegalStateException(plan.report());
                    ArrayList<Change> current = new ArrayList<>(MigrationWorkspace.prepare(root, MigrationArtifacts.render(root, plan, Files.readString(root.resolve(StudioProjectLayout.applicationPath(root, "pom.xml"))))));
                    List<Change> importChanges = preview.updateUserImports() ? UserImportMigration.prepare(root, plan) : List.of();
                    current.addAll(importChanges);
                    if (!sameChanges(current, preview.changes())) throw new IllegalStateException("Project or renderer changed after preview; preview again.");
                    // Commit enforces permitted paths, rejects symlinks/concurrent edits and rolls back write failures.
                    Path recovery = MigrationWorkspace.commit(root, preview.changes(), preview.updateUserImports() ? UserImportMigration.report(plan.report(), importChanges) : plan.report());
                    out.println("Migration applied. Recovery snapshot: " + recovery);
                    out.println("Select the target JDK for Maven/IntelliJ, reimport, then run after-upgrade verification.");
                    return 0;
                }
                default -> throw new IllegalArgumentException("Unknown command: " + args[0]);
            }
        } catch (Exception failure) {
            err.println("Studio CLI failed: " + failure.getMessage());
            return 1;
        }
    }
    private static void writeRender(Path output, Map<String, String> artifacts) throws Exception {
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(output.toString());
        if (output.getParent() == null) throw new IllegalArgumentException("Choose a new render directory");
        Path staging = Files.createTempDirectory(output.getParent(), ".studio-render-");
        try {
            for (Entry<String,String> artifact : artifacts.entrySet()) {
                Path target = staging.resolve(artifact.getKey()).normalize();
                if (!target.startsWith(staging) || target.equals(staging)) throw new IllegalArgumentException("Unsafe rendered path: " + artifact.getKey());
                Files.createDirectories(target.getParent());
                Files.writeString(target, artifact.getValue(), StandardOpenOption.CREATE_NEW);
            }
            Files.move(staging, output);
        } finally {
            if (Files.exists(staging)) try (Stream<Path> files = Files.walk(staging)) {
                for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }

    private static ObjectMapper strictJson() {
        return StudioJson.newObjectMapper()
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(Feature.STRICT_DUPLICATE_DETECTION);
    }
    private static boolean sameChanges(List<MigrationWorkspace.Change> current, List<MigrationWorkspace.Change> preview) throws Exception {
        if (current.size()!=preview.size()) return false;
        ObjectMapper json = strictJson();
        for (int i=0;i<current.size();i++) {
            Change a=current.get(i); Change b=preview.get(i);
            if (!a.path().equals(b.path()) || !Objects.equals(a.before(),b.before())) return false;
            if (Objects.equals(a.after(),b.after())) continue;
            // Map.of iteration order varies between JVMs. Compare rendered JSON values,
            // while preserving byte-exact stale-file guards and applying the reviewed bytes.
            if (!a.path().endsWith(".json") || a.after()==null || b.after()==null ||
                    !json.readTree(a.afterText()).equals(json.readTree(b.afterText()))) return false;
        }
        return true;
    }
    private static String readableDiff(List<MigrationWorkspace.Change> changes) throws Exception {
        StringBuilder result = new StringBuilder();
        for (Change change : changes) {
            if (Objects.equals(change.before(), change.after())) continue;
            String before = change.beforeText(), after = change.afterText();
            if (change.path().equals(MigrationArtifacts.MODEL)) {
                ObjectMapper json = strictJson();
                before = json.writerWithDefaultPrettyPrinter().writeValueAsString(json.readTree(before));
                after = json.writerWithDefaultPrettyPrinter().writeValueAsString(json.readTree(after));
            }
            List<String> a = before.lines().toList(); List<String> b = after.lines().toList();
            int prefix=0, suffix=0;
            while (prefix<Math.min(a.size(),b.size()) && a.get(prefix).equals(b.get(prefix))) prefix++;
            while (suffix<Math.min(a.size(),b.size())-prefix && a.get(a.size()-1-suffix).equals(b.get(b.size()-1-suffix))) suffix++;
            int start=Math.max(0,prefix-3), endA=Math.min(a.size(),a.size()-suffix+3), endB=Math.min(b.size(),b.size()-suffix+3);
            result.append("--- a/").append(change.path()).append("\n+++ b/").append(change.path())
                    .append("\n@@ -").append(start+1).append(',').append(endA-start)
                    .append(" +").append(start+1).append(',').append(endB-start).append(" @@\n");
            for (int i=start;i<prefix;i++) result.append(' ').append(a.get(i)).append('\n');
            for (int i=prefix;i<a.size()-suffix;i++) result.append('-').append(a.get(i)).append('\n');
            for (int i=prefix;i<b.size()-suffix;i++) result.append('+').append(b.get(i)).append('\n');
            for (int i=a.size()-suffix;i<endA;i++) result.append(' ').append(a.get(i)).append('\n');
        }
        return result.toString();
    }
    private static Map<String,String> options(String[] args) {
        LinkedHashMap<String,String> result = new LinkedHashMap<>();
        for (int i=1; i<args.length; i+=2) {
            if (i+1>=args.length || !args[i].startsWith("--") || result.putIfAbsent(args[i], args[i+1])!=null)
                throw new IllegalArgumentException("Expected unique --option VALUE pairs.");
        }
        return result;
    }
    private static void requireKeys(Map<String,String> options, Set<String> keys) {
        if (!options.keySet().equals(keys)) throw new IllegalArgumentException("Required options: " + keys);
    }
    private static void requireOriginal(List<MigrationWorkspace.Change> changes, String path, String expected) {
        if (!changes.stream().filter(c -> c.path().equals(path)).findFirst().orElseThrow().beforeText().equals(expected))
            throw new IllegalStateException("Project changed during preview: " + path);
    }
    private static Map<String,String> userHashes(Path root) throws Exception {
        TreeMap<String,String> hashes = new TreeMap<>();
        Path user = root.resolve(StudioProjectLayout.applicationPath(root, "user/"));
        if (!Files.isDirectory(user)) throw new IllegalArgumentException("Expected a Studio project with user/.");
        try (Stream<Path> paths = Files.walk(user)) {
            for (Path p : paths.toList()) {
                if (user.relativize(p).startsWith("target")) continue;
                if (Files.isSymbolicLink(p)) throw new IllegalArgumentException("Developer files must not be symlinks: " + p);
                if (Files.isRegularFile(p)) hashes.put(root.relativize(p).toString(),
                        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p))));
            }
        }
        return hashes;
    }
}
