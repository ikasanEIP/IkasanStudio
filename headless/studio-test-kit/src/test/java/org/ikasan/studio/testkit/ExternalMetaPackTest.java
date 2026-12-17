package org.ikasan.studio.testkit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.*;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.jar.*;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import org.ikasan.studio.core.BuildContext;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.*;
import org.ikasan.studio.core.metapack.loading.MetaPackArchive;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.PackIdConflictException;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.Status;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Candidate;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElementFactory;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.migration.ModelMigration;
import org.ikasan.studio.core.migration.ModelMigration.Plan;
import org.ikasan.studio.core.migration.MigrationArtifacts;
import org.ikasan.studio.core.migration.MigrationWorkspace;
import org.ikasan.studio.core.persistence.json.IkasanModelDocuments;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ExternalMetaPackTest {
    @TempDir Path temporary;

    @Test
    void acceptanceRejectsPathsOutsideTheEvidenceDirectoryBeforeReadingTheRequest() {
        assertThrows(IllegalArgumentException.class, () ->
                AcceptanceWorkspace.main(new String[]{"../request.json", "workspace"}));
        assertThrows(IllegalArgumentException.class, () ->
                AcceptanceWorkspace.main(new String[]{"request.json", temporary.resolve("workspace").toString()}));
    }

    @Test
    void acceptanceUsesTheRequestedArchiveAndPreservesExistingWorkspacesAndRevisionLocks() throws Exception {
        Path pack = customPack("AcceptancePack", false);
        Path root = temporary.resolve("new workspace");
        AcceptanceWorkspace.Request request = new AcceptanceWorkspace.Request(pack.toString(), null, null,
                "orders", "org.example", "test-app", "1.2.3", null, null);
        AcceptanceWorkspace.generate(request, root);
        assertTrue(Files.readString(root.resolve("pom.xml")).contains(
                "<studio.distribution.profile>IKASAN_SHELL</studio.distribution.profile>"));
        assertTrue(Files.exists(root.resolve("distribution/distribution.xml")));
        assertTrue(Files.exists(root.resolve("jar/pom.xml")));
        assertTrue(Files.exists(root.resolve("generated/src/main/java/org/ikasan/studio/boot/Application.java")));
        Path model = root.resolve("generated/src/main/model/model.json");
        String original = Files.readString(model);
        assertTrue(original.contains("AcceptancePack"));
        assertTrue(original.contains("ReceiptProducer"));
        assertThrows(FileAlreadyExistsException.class, () -> AcceptanceWorkspace.generate(request, root));

        Path second = temporary.resolve("from model");
        AcceptanceWorkspace.generate(new AcceptanceWorkspace.Request(pack.toString(), model.toString(),
                "IKASAN_SHELL_CONFIG_SERVICE", "orders", "org.example", "other", "1", false, false), second);
        assertTrue(Files.readString(second.resolve("pom.xml")).contains("IKASAN_SHELL_CONFIG_SERVICE"));
        assertTrue(Files.readString(second.resolve("generated/src/main/model/model.json")).contains("ReceiptProducer"));
        Path changed = customPack("AcceptancePack", false, "0.2.0");
        Path stale = temporary.resolve("stale");
        AcceptanceWorkspace.Request staleRequest = new AcceptanceWorkspace.Request(changed.toString(), model.toString(),
                null, "orders", "org.example", "other", "1", null, null);
        assertThrows(StudioBuildException.class, () -> AcceptanceWorkspace.generate(staleRequest, stale));
        assertFalse(Files.exists(stale));
        assertEquals(original, Files.readString(model));
        assertFalse(ComponentLibrary.getMetapackList().contains("AcceptancePack"));
    }

    @Test
    void packagedJarRejectsMissingOrAmbiguousArtifacts() throws Exception {
        assertThrows(IOException.class, () -> MetaPackTestKit.packagedJar(temporary));
        Path binary = Files.createFile(temporary.resolve("demo-1.2.3.jar"));
        assertEquals(binary, MetaPackTestKit.packagedJar(temporary));
        Files.createFile(temporary.resolve("demo-1.2.4-SNAPSHOT.jar"));
        assertThrows(IOException.class, () -> MetaPackTestKit.packagedJar(temporary));
    }

    @Test
    void validatesInstallsAndDiscoversPackOnlyInNextSession() throws Exception {
        Path source = customPack("AcmePack", false);
        Path installed = temporary.resolve("installed");
        assertNull(MetaPackResources.resource("studio/metapack/AcmePack/metapack.json"));
        MetaPackInstaller.Installation result = MetaPackInstaller.installWithResult(source, installed, () -> { }, null);
        assertEquals(Status.INSTALLED, result.status());
        MetaPackManifest manifest = result.manifest();
        assertEquals("AcmePack", manifest.id());
        assertTrue(Files.exists(installed.resolve("AcmePack.jar")));
        assertFalse(ComponentLibrary.getMetapackList().contains("AcmePack"));
        Path current = installed.resolve("AcmePack.jar");
        Files.setLastModifiedTime(current, FileTime.fromMillis(1_000_000_000_000L));
        long modified = Files.getLastModifiedTime(current).toMillis();
        Path copy = Files.copy(source, temporary.resolve("renamed.jar"));
        assertEquals(Status.ALREADY_INSTALLED, MetaPackInstaller.installWithResult(copy, installed, () -> { }, null).status());
        assertEquals(manifest, MetaPackInstaller.install(source, installed, () -> { }));
        Path newer = customPack("AcmePack", false, "1.0.1");
        PackIdConflictException conflict = assertThrows(PackIdConflictException.class,
                () -> MetaPackInstaller.install(newer, installed, () -> { }));
        assertEquals(PackIdConflictException.Kind.INSTALLED_EXTERNAL, conflict.kind());
        assertEquals("AcmePack", conflict.packId());
        inFreshSession(installed, "AcmePack", false);
        assertEquals("ALREADY_INSTALLED", freshCall(installed, "installStatus", new Class<?>[]{Path.class, Path.class}, source, installed));
        assertEquals("ACTIVE_EXTERNAL", freshCall(installed, "installConflict", new Class<?>[]{Path.class, Path.class}, newer, installed));
        assertEquals(modified, Files.getLastModifiedTime(current).toMillis());
        assertFalse(Files.exists(installed.resolve(".pending")));
        assertFalse(Files.exists(installed.resolve(".history")));
        assertArrayEquals(Files.readAllBytes(source), Files.readAllBytes(installed.resolve("AcmePack.jar")));
    }

    @Test
    void rejectsInvalidTemplatesAndConflictingBundledIdsWithoutPublishingFiles() throws Exception {
        Path installed = temporary.resolve("installed");
        assertThrows(Exception.class, () -> MetaPackInstaller.install(customPack("BrokenPack", true), installed, () -> { }));
        PackIdConflictException conflict = assertThrows(PackIdConflictException.class,
                () -> MetaPackInstaller.install(customPack("V4.1.6", false), installed, () -> { }));
        assertEquals(PackIdConflictException.Kind.BUNDLED, conflict.kind());
        assertEquals("V4.1.6", conflict.packId());
        try (Stream<Path> files = Files.list(installed)) { assertEquals(List.of(".management.lock"), files.map(p -> p.getFileName().toString()).toList()); }
    }

    @Test
    void cancellationLeavesNoPendingInstallation() throws Exception {
        Path source = customPack("CancelledPack", false);
        Path installed = temporary.resolve("installed");
        assertThrows(IllegalStateException.class, () -> MetaPackInstaller.install(source, installed,
                () -> { throw new IllegalStateException("cancelled"); }));
        try (Stream<Path> files = Files.list(installed)) { assertEquals(List.of(".management.lock"), files.map(p -> p.getFileName().toString()).toList()); }
    }

    @Test
    void duplicateInstalledIdsAreRejectedInsteadOfDependingOnFileOrder() throws Exception {
        Path installed = Files.createDirectory(temporary.resolve("duplicates"));
        Path source = customPack("DuplicatePack", false);
        Files.copy(source, installed.resolve("first.jar"));
        Files.copy(source, installed.resolve("second.jar"));
        inFreshSession(installed, "DuplicatePack", true);
    }

    @Test
    void inspectionCannotLeakResourcesToOtherThreadsOrAfterFailure() throws Exception {
        MetaPackArchive archive = MetaPackArchive.open(customPack("ScopedPack", false));
        assertThrows(IOException.class, () -> MetaPackResources.inspect(archive, () -> {
            assertNotNull(MetaPackResources.resource("studio/metapack/ScopedPack/metapack.json"));
            assertNull(CompletableFuture.supplyAsync(() ->
                    MetaPackResources.resource("studio/metapack/ScopedPack/metapack.json")).get());
            throw new IOException("inspection failure");
        }));
        assertNull(MetaPackResources.resource("studio/metapack/ScopedPack/metapack.json"));
    }

    @Test
    void updatesActivateOnRestartRetainPreviousJarAndCanRollBack() throws Exception {
        Path directory = temporary.resolve("managed");
        Path original = customPack("ManagedPack", false);
        MetaPackInstaller.install(original, directory, () -> { });
        Path current = directory.resolve("ManagedPack.jar");
        String lockedModel = (String) freshCall(directory, "model", new Class<?>[]{String.class}, "ManagedPack");
        byte[] before = Files.readAllBytes(current);
        Path update = customPack("ManagedPack", false, "0.2.0");
        Candidate reviewed = MetaPackStore.review(update);
        Entry entry = MetaPackStore.list(directory).get(0);
        MetaPackStore.stageUpdate(update, current, directory, () -> { }, reviewed, entry.sha256());
        assertArrayEquals(before, Files.readAllBytes(current), "Scheduling must preserve the current session's archive");
        assertEquals("update", MetaPackStore.list(directory).get(0).pending());
        byte[] plan = Files.readAllBytes(directory.resolve(".pending/ManagedPack.json"));
        MetaPackStore.stageUpdate(update, current, directory, () -> { }, reviewed, entry.sha256());
        assertEquals(Status.ALREADY_STAGED, MetaPackInstaller.installWithResult(update, directory, () -> { }, reviewed).status());
        assertThrows(IOException.class, () -> MetaPackInstaller.install(original, directory, () -> { }));
        assertArrayEquals(plan, Files.readAllBytes(directory.resolve(".pending/ManagedPack.json")));
        assertEquals("0.2.0", freshCall(directory, "revision", new Class<?>[]{String.class}, "ManagedPack"));
        assertEquals("0.2.0", MetaPackStore.manifest(current).packVersion());
        assertTrue((Boolean) freshCall(directory, "rejectsLockedModel", new Class<?>[]{String.class}, lockedModel));
        List<Path> history = MetaPackStore.history(directory, "ManagedPack");
        assertEquals(1, history.size());
        assertArrayEquals(before, Files.readAllBytes(history.get(0)));
        MetaPackStore.stageUpdate(history.get(0), current, directory, () -> { });
        assertEquals("0.1.0-SNAPSHOT", freshCall(directory, "revision", new Class<?>[]{String.class}, "ManagedPack"));
        assertFalse((Boolean) freshCall(directory, "rejectsLockedModel", new Class<?>[]{String.class}, lockedModel));
    }

    @Test
    void removalIsCancellableAndRetainedBackupCanBeInstalledAgain() throws Exception {
        Path directory = temporary.resolve("removal");
        MetaPackInstaller.install(customPack("RemovablePack", false), directory, () -> { });
        Path current = directory.resolve("RemovablePack.jar");
        MetaPackStore.stageRemoval(current, directory);
        assertTrue(Files.exists(current));
        assertThrows(IOException.class, () -> MetaPackInstaller.install(current, directory, () -> { }));
        assertEquals("remove", MetaPackStore.list(directory).get(0).pending());
        MetaPackStore.cancel(directory, "RemovablePack");
        assertNull(MetaPackStore.list(directory).get(0).pending());
        MetaPackStore.stageRemoval(current, directory);
        freshCall(directory, "activate", new Class<?>[0]);
        assertFalse(Files.exists(current));
        Entry entry = MetaPackStore.list(directory).get(0);
        assertEquals("removed", entry.pending());
        Path backup = MetaPackStore.history(directory, "RemovablePack").get(0);
        MetaPackInstaller.install(backup, directory, () -> { });
        inFreshSession(directory, "RemovablePack", false);
    }

    @Test
    void changedPendingArtifactsAndStaleReviewsLeaveInstalledPackUntouched() throws Exception {
        Path directory = temporary.resolve("tampering");
        MetaPackInstaller.install(customPack("IntegrityPack", false), directory, () -> { });
        Path current = directory.resolve("IntegrityPack.jar");
        Path update = customPack("IntegrityPack", false, "0.2.0");
        Candidate review = MetaPackStore.review(update);
        Files.writeString(update, "changed", StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> MetaPackStore.stageUpdate(update, current, directory, () -> { }, review, null));
        Path replacement = customPack("IntegrityPack", false, "0.2.0");
        MetaPackStore.stageUpdate(replacement, current, directory, () -> { });
        byte[] original = Files.readAllBytes(current);
        Files.writeString(directory.resolve(".pending/IntegrityPack.jar"), "changed", StandardOpenOption.APPEND);
        assertThrows(IOException.class, () -> MetaPackInstaller.install(replacement, directory, () -> { }));
        assertThrows(IOException.class, () -> MetaPackStore.stageUpdate(replacement, current, directory, () -> { }));
        Map<?,?> problems = (Map<?, ?>) freshCall(directory, "activate", new Class<?>[0]);
        assertFalse(problems.isEmpty());
        assertArrayEquals(original, Files.readAllBytes(current));
        assertTrue(Files.exists(directory.resolve(".pending/IntegrityPack.json")));
        MetaPackStore.cancel(directory, "IntegrityPack");
        assertThrows(IOException.class, () -> MetaPackStore.stageRemoval(current, directory, "stale hash"));
    }

    @Test
    void updatesRequireNewRevisionAndSameRuntimeAndCancellationCleansStaging() throws Exception {
        Path directory = temporary.resolve("contracts");
        Path initial = customPack("ContractPack", false);
        MetaPackInstaller.install(initial, directory, () -> { });
        Path current = directory.resolve("ContractPack.jar");
        Candidate reviewed = MetaPackStore.review(initial);
        assertEquals(reviewed.manifest(), MetaPackStore.stageUpdate(initial, current, directory, () -> { }, reviewed, reviewed.sha256()));
        assertFalse(Files.exists(directory.resolve(".pending")));
        assertThrows(IOException.class, () -> MetaPackStore.stageUpdate(initial, current, directory, () -> { }, reviewed, "stale"));
        assertThrows(IOException.class, () -> MetaPackInstaller.install(initial, directory, () -> { },
                new Candidate(reviewed.manifest(), "stale")));
        byte[] installed = Files.readAllBytes(current);
        Files.writeString(initial, "changed", StandardOpenOption.APPEND);
        assertThrows(MetaPackStore.RevisionConflictException.class, () -> MetaPackInstaller.install(initial, directory, () -> { }));
        MetaPackStore.RevisionConflictException conflict = assertThrows(MetaPackStore.RevisionConflictException.class,
                () -> MetaPackStore.stageUpdate(initial, current, directory, () -> { }));
        assertEquals(MetaPackStore.RevisionConflictException.Kind.CURRENT, conflict.kind());
        assertEquals("ContractPack", conflict.packId());
        assertEquals("0.1.0-SNAPSHOT", conflict.revision());
        assertArrayEquals(installed, Files.readAllBytes(current));
        Path update = customPack("ContractPack", false, "0.2.0");
        assertThrows(IllegalStateException.class, () -> MetaPackStore.stageUpdate(update, current, directory,
                () -> { throw new IllegalStateException("cancelled"); }));
        assertNull(MetaPackStore.list(directory).get(0).pending());
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(2, files.count(), "Only the current JAR and management lock remain");
        }
    }

    @Test
    void previouslyPublishedRevisionCannotBeReplacedWithDifferentBytes() throws Exception {
        Path directory = temporary.resolve("immutable");
        Path original = customPack("ImmutablePack", false);
        MetaPackInstaller.install(original, directory, () -> { });
        Path current = directory.resolve("ImmutablePack.jar");
        MetaPackStore.stageUpdate(customPack("ImmutablePack", false, "0.2.0"), current, directory, () -> { });
        freshCall(directory, "activate", new Class<?>[0]);
        Files.writeString(original, "changed", StandardOpenOption.APPEND);
        MetaPackStore.RevisionConflictException conflict = assertThrows(MetaPackStore.RevisionConflictException.class,
                () -> MetaPackStore.stageUpdate(original, current, directory, () -> { }));
        assertEquals(MetaPackStore.RevisionConflictException.Kind.HISTORY, conflict.kind());
        assertEquals("0.1.0-SNAPSHOT", conflict.revision());
        MetaPackStore.stageRemoval(current, directory);
        freshCall(directory, "activate", new Class<?>[0]);
        assertThrows(IOException.class, () -> MetaPackInstaller.install(original, directory, () -> { }));
    }

    @Test
    void deletingRetainedJarPreservesTheActivePackAndRevisionIdentity() throws Exception {
        Path directory = temporary.resolve("delete-history");
        String id = "HistoryPack";
        Path original = customPack(id, false);
        MetaPackInstaller.install(original, directory, () -> { });
        Path current = directory.resolve(id + ".jar");
        MetaPackStore.stageUpdate(customPack(id, false, "0.2.0"), current, directory, () -> { });
        freshCall(directory, "activate", new Class<?>[0]);
        MetaPackStore.RetainedRevision retained = MetaPackStore.retainedRevisions(directory, id).get(0);
        assertEquals("0.1.0-SNAPSHOT", retained.revision());
        assertThrows(IOException.class, () -> MetaPackStore.removeRetainedRevision(directory, id, retained, retained.revision()));
        MetaPackStore.stageRemoval(current, directory);
        assertThrows(IOException.class, () -> MetaPackStore.removeRetainedRevision(directory, id, retained, "0.2.0"));
        MetaPackStore.cancel(directory, id);
        byte[] active = Files.readAllBytes(current);
        MetaPackStore.removeRetainedRevision(directory, id, retained, "0.2.0");
        assertTrue(MetaPackStore.retainedRevisions(directory, id).isEmpty());
        assertNull(MetaPackStore.retainedRevision(directory, id, retained.revision()));
        assertArrayEquals(active, Files.readAllBytes(current));
        assertThrows(IOException.class, () -> MetaPackStore.removeRetainedRevision(directory, id, retained, "0.2.0"));

        Path changed = temporary.resolve("changed.jar");
        Files.copy(original, changed);
        Files.writeString(changed, "changed", StandardOpenOption.APPEND);
        assertThrows(MetaPackStore.RevisionConflictException.class,
                () -> MetaPackStore.stageUpdate(changed, current, directory, () -> { }));
        MetaPackStore.stageUpdate(original, current, directory, () -> { });
        assertEquals(retained.revision(), freshCall(directory, "revision", new Class<?>[]{String.class}, id));
    }

    @Test
    void malformedPendingOperationCanBeCancelledWithoutTouchingTheCurrentJar() throws Exception {
        Path directory = temporary.resolve("invalid-plan");
        MetaPackInstaller.install(customPack("RecoverablePack", false), directory, () -> { });
        Path current = directory.resolve("RecoverablePack.jar");
        byte[] original = Files.readAllBytes(current);
        MetaPackStore.stageUpdate(customPack("RecoverablePack", false, "0.2.0"), current, directory, () -> { });
        Files.writeString(directory.resolve(".pending/RecoverablePack.json"), "{}");
        assertFalse(((Map<?, ?>) freshCall(directory, "activate", new Class<?>[0])).isEmpty());
        Entry entry = MetaPackStore.list(directory).get(0);
        assertEquals("RecoverablePack", entry.id());
        assertEquals("invalid", entry.pending());
        MetaPackStore.cancel(directory, entry.id());
        assertNull(MetaPackStore.list(directory).get(0).pending());
        assertArrayEquals(original, Files.readAllBytes(current));
    }

    @Test
    void interruptedActivationCleanupIsIdempotentAndOtherManagersCannotMutateTheStore() throws Exception {
        Path directory = temporary.resolve("interrupted");
        Path original = customPack("InterruptedPack", false);
        MetaPackInstaller.install(original, directory, () -> { });
        Path current = directory.resolve("InterruptedPack.jar");
        try (FileChannel channel = FileChannel.open(directory.resolve(".management.lock"), StandardOpenOption.WRITE);
             FileLock lock = channel.lock()) {
            assertTrue(lock.isValid());
            assertThrows(IOException.class, () -> MetaPackStore.stageRemoval(current, directory));
        }
        MetaPackStore.stageUpdate(customPack("InterruptedPack", false, "0.2.0"), current, directory, () -> { });
        Path pending = directory.resolve(".pending/InterruptedPack.json");
        JsonNode plan = new ObjectMapper().readTree(Files.readString(pending));
        Path history = directory.resolve(".history/InterruptedPack");
        Files.createDirectories(history);
        Files.copy(current, history.resolve(plan.path("expectedSha256").asText() + ".jar"));
        Files.move(directory.resolve(".pending/InterruptedPack.jar"), current, StandardCopyOption.REPLACE_EXISTING);
        // Model a crash after replacement but before deleting the operation record.
        assertTrue(((Map<?, ?>) freshCall(directory, "activate", new Class<?>[0])).isEmpty());
        assertFalse(Files.exists(pending));
        assertEquals("0.2.0", MetaPackStore.manifest(current).packVersion());
        assertTrue(((Map<?, ?>) freshCall(directory, "activate", new Class<?>[0])).isEmpty());
        assertEquals(1, MetaPackStore.history(directory, "InterruptedPack").size());
    }

    @Test
    void previewsAndAppliesSameRuntimePackChangeWithoutLosingModelOrUserFiles() throws Exception {
        Path directory = temporary.resolve("pack-switch");
        MetaPackInstaller.install(customPack("CustomV5", false, "1.2.3", "V5.1.0", Variant.COMPLETE), directory, () -> { });
        MetaPackInstaller.install(customPack("MissingProducerV5", false, "1.0.0", "V5.1.0", Variant.WITHOUT_PRODUCER), directory, () -> { });
        MetaPackInstaller.install(customPack("ChangedContractV5", false, "1.0.0", "V5.1.0", Variant.CHANGED_VALIDATION), directory, () -> { });
        Path workspace = Files.createDirectory(temporary.resolve("workspace"));
        freshCall(directory, "verifyPackChange", new Class<?>[]{Path.class}, workspace);
    }

    @Test
    void packagedMarkdownIsValidatedAndReadFromTheInstalledPackOnly() throws Exception {
        Path directory = temporary.resolve("documentation");
        Path source = customPack("DocumentedV5", false, "1.0.0", "V5.1.0", Variant.DOCUMENTED);
        assertEquals(7, MetaPackInstaller.install(source, directory, () -> { }).generatorApiVersion());
        assertEquals("# Public documentation\n\nA synthetic example.\n", freshCall(directory, "readDocumentation", new Class<?>[]{String.class}, "DocumentedV5"));
        for (Variant variant : List.of(Variant.MISSING_DOCUMENT, Variant.INVALID_DOCUMENT_PATH, Variant.OLD_DOCUMENT_API)) {
            String id = "Rejected" + variant.name();
            Exception failure = assertThrows(Exception.class,
                    () -> MetaPackInstaller.install(customPack(id, false, "1.0.0", "V5.1.0", variant), directory, () -> { }));
            assertTrue(failure.getMessage().contains("documentation"), failure.getMessage());
            assertFalse(Files.exists(directory.resolve(id + ".jar")));
        }
    }

    private Path customPack(String id, boolean broken) throws Exception {
        return customPack(id, broken, "0.1.0-SNAPSHOT");
    }

    private Path customPack(String id, boolean broken, String revision) throws Exception {
        return customPack(id, broken, revision, "V4.1.6", Variant.COMPLETE);
    }

    private enum Variant { COMPLETE, WITHOUT_PRODUCER, CHANGED_VALIDATION, DOCUMENTED, MISSING_DOCUMENT, INVALID_DOCUMENT_PATH, OLD_DOCUMENT_API }

    private Path customPack(String id, boolean broken, String revision, String baseline, Variant variant) throws Exception {
        Path output = temporary.resolve(id + "-" + revision + "-source.jar");
        URL resource = getClass().getClassLoader().getResource("studio/metapack/" + baseline + "/metapack.json");
        JarURLConnection connection = (JarURLConnection) Objects.requireNonNull(resource).openConnection();
        connection.setUseCaches(false);
        try (JarFile input = connection.getJarFile(); JarOutputStream jar = new JarOutputStream(Files.newOutputStream(output))) {
            for (JarEntry entry : Collections.list(input.entries())) {
                if (entry.isDirectory() || !entry.getName().startsWith("studio/metapack/" + baseline + "/")) continue;
                if (variant == Variant.WITHOUT_PRODUCER && entry.getName().contains("/Producer/components/DevNullProducer/")) continue;
                String name = entry.getName().replace(baseline, id);
                jar.putNextEntry(new JarEntry(name)); // Deliberately omit all directory entries.
                byte[] bytes;
                try (InputStream stream = input.getInputStream(entry)) { bytes = stream.readAllBytes(); }
                if (name.endsWith(".json")) bytes = new String(bytes, StandardCharsets.UTF_8)
                        .replace("\"" + baseline + "\"", "\"" + id + "\"").getBytes(StandardCharsets.UTF_8);
                if (name.endsWith("/metapack.json")) {
                    ObjectMapper mapper = new ObjectMapper();
                    ObjectNode manifest = (ObjectNode) mapper.readTree(bytes);
                    manifest.put("packVersion", revision);
                    if ("V5.1.0".equals(baseline)) manifest.remove("distribution");
                    if ("V5.1.0".equals(baseline)) manifest.put("generatorApiVersion",
                            variant == Variant.DOCUMENTED || variant == Variant.MISSING_DOCUMENT || variant == Variant.INVALID_DOCUMENT_PATH ? 7 : 6);
                    bytes = mapper.writeValueAsBytes(manifest);
                }
                // Keep the API 6 fixture genuinely legacy even when the source baseline is API 7.
                if ("V5.1.0".equals(baseline) && name.endsWith("/component-meta_en_GB.json")
                        && variant != Variant.DOCUMENTED && variant != Variant.MISSING_DOCUMENT
                        && variant != Variant.INVALID_DOCUMENT_PATH) {
                    ObjectMapper mapper = new ObjectMapper();
                    ObjectNode descriptor = (ObjectNode) mapper.readTree(bytes);
                    descriptor.remove("documentation");
                    bytes = mapper.writeValueAsBytes(descriptor);
                }
                if ("V5.1.0".equals(baseline) && name.endsWith("/DevNullProducer/component-meta_en_GB.json")) {
                    ObjectMapper mapper = new ObjectMapper();
                    ObjectNode descriptor = (ObjectNode) mapper.readTree(bytes);
                    descriptor.put("paletteGroup", "Example");
                    if (variant == Variant.DOCUMENTED || variant == Variant.MISSING_DOCUMENT || variant == Variant.OLD_DOCUMENT_API)
                        descriptor.put("documentation", "docs/Readme.md");
                    else if (variant == Variant.INVALID_DOCUMENT_PATH) descriptor.put("documentation", "../Readme.md");
                    bytes = mapper.writeValueAsBytes(descriptor);
                }
                if (variant == Variant.CHANGED_VALIDATION && name.endsWith("/EventGeneratingConsumer/component-meta_en_GB.json")) {
                    ObjectMapper mapper = new ObjectMapper();
                    ObjectNode descriptor = (ObjectNode) mapper.readTree(bytes);
                    ((ObjectNode) descriptor.path("allowableProperties").path("endpointEventProvider"))
                            .put("validation", "^[A-Z][A-Za-z]*$");
                    bytes = mapper.writeValueAsBytes(descriptor);
                }
                if (broken && name.endsWith("applicationTemplate_en.ftl")) bytes = "<#if".getBytes(StandardCharsets.UTF_8);
                jar.write(bytes);
                jar.closeEntry();
            }
            if (variant == Variant.DOCUMENTED || variant == Variant.OLD_DOCUMENT_API) {
                jar.putNextEntry(new JarEntry("studio/metapack/" + id + "/library/Producer/components/DevNullProducer/docs/Readme.md"));
                jar.write("# Public documentation\n\nA synthetic example.\n".getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        return output;
    }

    private void inFreshSession(Path installed, String id, boolean rejected) throws Exception {
        freshCall(installed, "verify", new Class<?>[]{String.class, boolean.class}, id, rejected);
    }

    private Object freshCall(Path installed, String method, Class<?>[] parameters, Object... args) throws Exception {
        Path configuration = Files.createTempDirectory(temporary, "session");
        Path services = Files.createDirectories(configuration.resolve("META-INF/services"));
        Files.writeString(services.resolve(MetaPackDirectoryProvider.class.getName()), DirectoryProvider.class.getName());
        Files.writeString(configuration.resolve("installed-packs-location.txt"), installed.toString());
        ArrayList<URL> urls = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(Path.of(entry).toUri().toURL());
        }
        urls.add(configuration.toUri().toURL());
        try (URLClassLoader session = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            Thread thread = Thread.currentThread();
            ClassLoader original = thread.getContextClassLoader();
            try {
                // FreeMarker's Java static models resolve against the context classloader.
                thread.setContextClassLoader(session);
                return Class.forName(RestartProbe.class.getName(), true, session).getMethod(method, parameters).invoke(null, args);
            } catch (InvocationTargetException e) { throw new AssertionError(e.getCause()); }
            finally { thread.setContextClassLoader(original); }
        }
    }

    public static class DirectoryProvider implements MetaPackDirectoryProvider {
        @Override public Path directory() {
            try (InputStream input = getClass().getResourceAsStream("/installed-packs-location.txt")) {
                return Path.of(new String(Objects.requireNonNull(input).readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException e) { throw new UncheckedIOException(e); }
        }
    }

    public static class RestartProbe {
        @SuppressWarnings("unused")
        public static String readDocumentation(String id) throws Exception {
            ComponentMeta component = ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Dev Null Producer");
            assertEquals("docs/Readme.md", component.getDocumentation());
            ComponentDocumentation.Document document = ComponentDocumentation.load(id, component);
            assertThrows(IOException.class, () -> document.resolveRelative("../another.md"));
            assertThrows(IOException.class, () -> document.resolveRelative("https://example.invalid/doc.md"));
            assertThrows(IOException.class, () -> ComponentDocumentation.load("V5.1.0", component));
            String catalogue = org.ikasan.studio.core.generator.AiProjectContractGenerator.componentCatalogue(id, List.of("Dev Null Producer"));
            assertEquals(document.markdown(), new ObjectMapper().readTree(catalogue).path("components").get(0)
                    .path("bundledDocumentation").path("markdown").asText());
            return document.markdown();
        }
        @SuppressWarnings("unused")
        public static String installStatus(Path source, Path installed) throws Exception {
            return MetaPackInstaller.installWithResult(source, installed, () -> { }, null).status().name();
        }

        @SuppressWarnings("unused")
        public static String installConflict(Path source, Path installed) {
            PackIdConflictException conflict = assertThrows(PackIdConflictException.class,
                    () -> MetaPackInstaller.install(source, installed, () -> { }));
            return conflict.kind().name();
        }

        @SuppressWarnings("unused")
        public static Map<String, String> activate() { return MetaPackResources.installationProblems(); }
        @SuppressWarnings("unused")
        public static String revision(String id) throws Exception { return ComponentLibrary.getMetaPackManifest(id).packVersion(); }
        @SuppressWarnings("unused")
        public static String model(String id) throws Exception {
            Module module = Module.moduleBuilder().version(id).name("Example").applicationPackageName("org.example")
                    .port("8080").h2PortNumber("8092").h2WebPortNumber("8093").flows(List.of()).build();
            return MetaPackTestKit.render(module).get("model.json");
        }
        @SuppressWarnings("unused")
        public static boolean rejectsLockedModel(String source) {
            try { MetaPackTestKit.readModel(source, "revision lock test"); return false; }
            catch (StudioBuildException failure) {
                assertTrue(failure.getMessage().contains("locked to revision")); return true;
            }
        }
        @SuppressWarnings("unused")
        public static void verifyPackChange(Path workspace) throws Exception {
            List<String> targets = ModelMigration.compatiblePackTargets("V5.1.0", false);
            assertEquals(List.of("ChangedContractV5", "CustomV5", "MissingProducerV5"), targets);
            String id = "V5.1.0";
            Flow flow = Flow.flowBuilder().metapackVersion(id).name("Example Flow").build();
            flow.setConsumer(FlowElementFactory.createFlowElement(id,
                    ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Event Generating Consumer"), flow, flow.getFlowRoute(), "Input"));
            flow.getFlowRoute().getFlowElements().add(FlowElementFactory.createFlowElement(id,
                    ComponentLibrary.getIkasanComponentByKeyMandatory(id, "Dev Null Producer"), flow, flow.getFlowRoute(), "Output"));
            Module module = Module.moduleBuilder().version(id).name("Example").applicationPackageName("org.example")
                    .port("8080").h2PortNumber("8092").h2WebPortNumber("8093").flows(List.of(flow)).build();
            String source = ModelTemplate.create(module);
            ObjectMapper json = new ObjectMapper();
            Plan forward = ModelMigration.analysePackChange(source, "CustomV5");
            assertTrue(forward.canApply(), forward.report());
            assertTrue(forward.packChange());
            assertEquals(source, forward.sourceJson());
            assertEquals("CustomV5", json.readTree(forward.targetJson()).path("studio").path("metaPack").asText());
            assertEquals("1.2.3", json.readTree(forward.targetJson()).path("studio").path("metaPackRevision").asText());
            assertEquals("5.1.0", json.readTree(forward.targetJson()).path("module").path("ikasanVersion").asText());
            Plan back = ModelMigration.analysePackChange(forward.targetJson(), id);
            assertTrue(back.canApply(), back.report());
            assertEquals(IkasanModelDocuments.toLegacy(json.readTree(source)).path("flows"),
                    IkasanModelDocuments.toLegacy(json.readTree(back.targetJson())).path("flows"));
            assertFalse(ModelMigration.analysePackChange(source, "V4.1.6").canApply());
            assertFalse(ModelMigration.analysePackChange(source, id).canApply());
            Plan missing = ModelMigration.analysePackChange(source, "MissingProducerV5");
            assertFalse(missing.canApply());
            assertTrue(missing.report().contains("Dev Null Producer"), missing.report());
            Plan changed = ModelMigration.analysePackChange(source, "ChangedContractV5");
            assertFalse(changed.canApply());
            assertTrue(changed.report().contains("endpointEventProvider"), changed.report());
            assertFalse(ModelMigration.analyse(source, "CustomV5").canApply()); // runtime migration is still restricted
            String pom = "<project><modelVersion>4.0.0</modelVersion><groupId>example</groupId><artifactId>demo</artifactId><version>1</version><properties><team.setting>keep</team.setting></properties></project>";
            verifyPackChangeWorkspace(workspace, forward, pom, source, false);
            Path nested = Files.createDirectory(workspace.resolve("nested"));
            Files.createDirectories(nested.resolve("jar/generated"));
            Files.createDirectories(nested.resolve("jar/user"));
            Files.createDirectories(nested.resolve("distribution"));
            Files.writeString(nested.resolve("jar/.ikasan-studio-application"), "");
            Files.writeString(nested.resolve("pom.xml"), pom);
            Files.writeString(nested.resolve("jar/generated/pom.xml"), pom);
            Files.writeString(nested.resolve("jar/user/pom.xml"), pom);
            Files.writeString(nested.resolve("distribution/pom.xml"), pom);
            verifyPackChangeWorkspace(nested, forward, pom, source, true);
        }

        private static void verifyPackChangeWorkspace(Path workspace, Plan forward, String pom, String source, boolean nested) throws Exception {
            ObjectMapper json = new ObjectMapper();
            String prefix = nested ? "jar/" : "";
            Map<String,String> artifacts = MigrationArtifacts.render(workspace, forward, pom);
            assertTrue(artifacts.get(prefix + "pom.xml").contains("<version.ikasan>5.1.0</version.ikasan>"));
            assertTrue(artifacts.get(prefix + "pom.xml").contains("<team.setting>keep</team.setting>"));
            assertTrue(artifacts.keySet().stream().noneMatch(path -> path.startsWith(prefix + "user/")));
            Path model = workspace.resolve(prefix + MigrationArtifacts.MODEL);
            Files.createDirectories(model.getParent());
            Files.writeString(model, source);
            Files.writeString(workspace.resolve(prefix + "pom.xml"), pom);
            Path user = workspace.resolve(prefix + "user/src/main/java/org/example/Keep.java");
            Files.createDirectories(user.getParent());
            Files.writeString(user, "package org.example; class Keep {}\n");
            List<MigrationWorkspace.Change> changes = MigrationWorkspace.prepare(workspace, artifacts);
            MigrationWorkspace.commit(workspace, changes, forward.report(), MigrationWorkspace.newSnapshotId());
            assertEquals("CustomV5", json.readTree(Files.readString(model)).path("studio").path("metaPack").asText());
            assertEquals("package org.example; class Keep {}\n", Files.readString(user));
            List<MigrationWorkspace.Change> restore = MigrationWorkspace.prepareRestore(workspace, MigrationWorkspace.latest(workspace));
            MigrationWorkspace.commit(workspace, restore, "Restore pack change", MigrationWorkspace.newSnapshotId());
            assertEquals(source, Files.readString(model));
            assertEquals(pom, Files.readString(workspace.resolve(prefix + "pom.xml")));
            assertEquals("package org.example; class Keep {}\n", Files.readString(user));
        }

        @SuppressWarnings("unused") // Invoked reflectively in an isolated session classloader above.
        public static void verify(String id, boolean rejected) throws Exception {
            if (rejected) {
                assertFalse(ComponentLibrary.getMetapackList().contains(id));
                assertFalse(MetaPackResources.installationProblems().isEmpty());
                return;
            }
            assertTrue(ComponentLibrary.getMetapackList().contains(id));
            assertEquals("4.1.6", ComponentLibrary.getMetaPackManifest(id).ikasanVersion());
            assertFalse(ComponentLibrary.getIkasanComponents(id).isEmpty());
            Module module = Module.moduleBuilder().version(id).name("Example")
                    .applicationPackageName("org.example").port("8080").h2PortNumber("8092")
                    .h2WebPortNumber("8093").flows(List.of()).build();
            assertTrue(MetaPackTestKit.render(module).get("Application.java").contains("class Application"));
            String icon = ComponentLibrary.getPaletteComponentList(id).iterator().next().getIconResourceDirectory() + "/small.png";
            assertNotNull(MetaPackResources.resource(icon));
            try (InputStream stream = MetaPackResources.open(icon)) {
                assertNotNull(stream);
                assertTrue(stream.read() >= 0);
            }
            assertThrows(ClassNotFoundException.class, () -> Class.forName("com.intellij.openapi.application.ApplicationManager"));
            assertNotNull(BuildContext.getFreemarkerConfig(id).getTemplate("flowTemplate_en.ftl"));
        }
    }
}
