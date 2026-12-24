package org.ikasan.studio.intellij.migration;

import org.ikasan.studio.intellij.project.StudioProjectFiles;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.compiler.CompilerManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import org.ikasan.studio.core.generator.AiProjectContractGenerator;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.migration.*;
import org.ikasan.studio.core.migration.MigrationWorkspace.Change;
import org.ikasan.studio.core.migration.MigrationWorkspace.Snapshot;
import org.ikasan.studio.core.migration.ModelMigration.Plan;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.ikasan.studio.intellij.project.GeneratedProjectSynchronizer;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.jetbrains.idea.maven.project.MavenProjectsManager;
import org.ikasan.studio.core.project.StudioProjectLayout;

/** Modal review keeps canvas edits out of a background migration; file preconditions cover external edits. */
public final class MigrationController {
    private static final Logger LOG = Logger.getInstance(MigrationController.class);
    private MigrationController() { }
    private record Preview(String report, List<MigrationWorkspace.Change> changes, Module module, boolean canApply) { }

    public static void open(Project project, boolean restore) {
        open(project, restore, false);
    }

    public static void openPackChange(Project project) {
        open(project, false, true);
    }

    private static void open(Project project, boolean restore, boolean packChange) {
        if (project.isDisposed()) return;
        UiContext context = project.getService(UiContext.class);
        String title = restore ? StudioBundle.message("dialog.RestorePreviousIkasanMigration")
                : StudioBundle.message(packChange ? "dialog.ChangeMetaPack" : "dialog.MigrateIkasanVersion");
        boolean acquired = false;
        Path appliedSnapshot = null;
        try {
            String workspacePath = project.getBasePath();
            if (workspacePath == null || StudioProjectFiles.getApplicationBasePath(project) == null) throw new IllegalStateException(StudioBundle.message("message.OpenAnIkasanProjectFirst"));
            if (DumbService.isDumb(project)) throw new IllegalStateException(StudioBundle.message("message.WaitForProjectIndexingToFinishBeforeMigrating"));
            if (!restore && context.isModelPersistenceBlocked()) throw new IllegalStateException(StudioBundle.message("message.LoadAValidStudioModelBeforeMigrating"));
            if (context.getPropertiesPanel() != null && context.getPropertiesPanel().dataHasChangedAndOKToProcess()) {
                throw new IllegalStateException(StudioBundle.message("message.ApplyOrDiscardThePendingPropertyEditsBeforeMigrating"));
            }
            checkUnsaved(project);
            if (!context.tryBeginMigration()) throw new IllegalStateException(StudioBundle.message("message.WaitForTheCurrentGenerationOrMigrationToFinish"));
            acquired = true;
            Path root = Path.of(workspacePath);
            String modelPath = StudioProjectLayout.applicationPath(root, MigrationArtifacts.MODEL);
            String pomPath = StudioProjectLayout.applicationPath(root, "pom.xml");
            String target = null;
            boolean updateImports = false;
            if (!restore) {
                Module live = context.getIkasanModule();
                if (live == null || !live.isInitialised()) throw new IllegalStateException(StudioBundle.message("message.ConfigureAndSaveTheModuleFirst"));
                String current = live.getMetaVersion();
                String[] choices;
                if (packChange) {
                    boolean allowSnapshots = IkasanStudioSettings.areSnapshotMetaPacksAllowed();
                    choices = background(project, title, () -> ModelMigration.compatiblePackTargets(current, allowSnapshots).toArray(String[]::new));
                    if (choices.length == 0) {
                        Messages.showInfoMessage(project, StudioBundle.message("message.NoCompatibleMetaPacks", current), title);
                        return;
                    }
                } else {
                    choices = ModelMigration.runtimeTargets(current).toArray(String[]::new);
                    if (choices.length == 0) {
                        Messages.showInfoMessage(project, StudioBundle.message("message.NoRuntimeMigration", current), title);
                        return;
                    }
                }
                MigrationTargetDialog chooser = new MigrationTargetDialog(project, current, choices, packChange);
                if (!chooser.showAndGet()) return;
                target = chooser.targetVersion();
                updateImports = chooser.updateUserImports();
            }
            String selectedTarget = target;
            boolean selectedUpdateImports = updateImports;
            Preview preview = background(project, packChange ? title : "Preparing migration preview", () -> {
                if (restore) {
                    Snapshot snapshot = MigrationWorkspace.latest(root);
                    List<Change> changes = MigrationWorkspace.prepareRestore(root, snapshot);
                    String restored = changes.stream().filter(c -> c.path().equals(modelPath)).findFirst().orElseThrow().afterText();
                    Module module = ComponentIO.validatePersistedModuleJson(restored, "migration snapshot", false);
                    return new Preview(StudioBundle.message("message.RestoreSnapshotReport", snapshot.id(), snapshot.report()), changes, module, true);
                }
                String source = Files.readString(root.resolve(modelPath));
                Module persisted = ComponentIO.validatePersistedModuleJson(source, "migration source", false);
                if (!StudioJson.newObjectMapper().readTree(ModelTemplate.create(persisted)).equals(
                        StudioJson.newObjectMapper().readTree(ModelTemplate.create(context.getIkasanModule())))) {
                    throw new IllegalStateException(StudioBundle.message("message.TheCanvasAndSavedModelDiffer"));
                }
                Plan plan = packChange ? ModelMigration.analysePackChange(source, selectedTarget) : ModelMigration.analyse(source, selectedTarget);
                if (!plan.canApply()) return new Preview(plan.report(), List.of(), null, false);
                String sourcePom = Files.readString(root.resolve(pomPath));
                Map<String,String> artifacts = MigrationArtifacts.render(root, plan, sourcePom);
                if (!Files.exists(root.resolve("AGENTS.md"))) artifacts.put("AGENTS.md", AiProjectContractGenerator.agentsGuide());
                ArrayList<Change> changes = new ArrayList<>(MigrationWorkspace.prepare(root, artifacts));
                List<Change> importChanges = selectedUpdateImports ? UserImportMigration.prepare(root, plan) : List.of();
                changes.addAll(importChanges);
                if (changes.stream().anyMatch(c -> c.path().equals("AGENTS.md") && c.before() != null)) {
                    throw new IllegalStateException(StudioBundle.message("message.ProjectInstructionsWereAddedWhilePreparingMigration"));
                }
                // Preparation must not accept a source file which changed while templates were rendering.
                if (!changes.stream().filter(c -> c.path().equals(modelPath)).findFirst().orElseThrow().beforeText().equals(source)) {
                    throw new IllegalStateException(StudioBundle.message("message.TheModelChangedWhilePreparingMigration"));
                }
                if (!changes.stream().filter(c -> c.path().equals(pomPath)).findFirst().orElseThrow().beforeText().equals(sourcePom)) {
                    throw new IllegalStateException(StudioBundle.message("message.ThePomChangedWhilePreparingMigration"));
                }
                return new Preview(selectedUpdateImports ? UserImportMigration.report(plan.report(), importChanges) : plan.report(), changes, ComponentIO.validatePersistedModuleJson(plan.targetJson(), "target", false), true);
            });
            if (project.isDisposed()) return;
            int requiredJava = preview.module() == null ? 0 : background(project, "Checking target Java version", () ->
                    Integer.parseInt(ComponentLibrary
                            .getMetaPackManifest(preview.module().getMetaVersion()).javaVersion()));
            String snapshotId = MigrationWorkspace.newSnapshotId();
            String savedReport = MigrationWorkspace.reportWithSaveLocation(preview.report(),
                    root.resolve(MigrationWorkspace.HISTORY).resolve(snapshotId + ".json"));
            MigrationPreviewDialog dialog = new MigrationPreviewDialog(project, title, savedReport, preview.changes(), preview.canApply(), requiredJava, packChange);
            if (!dialog.showAndGet()) return;
            if (project.isDisposed()) return;
            Module migratedModule = Objects.requireNonNull(preview.module(), "Applicable migration must have a target module");
            checkUnsaved(project);
            Sdk selectedJdk = dialog.selectedJdk();
            Path snapshot = background(project, packChange ? title : "Applying Ikasan migration", () -> {
                if (selectedJdk == null || selectedJdk.getHomePath() == null
                        || !JavaSdk.getInstance().isValidSdkHome(selectedJdk.getHomePath())) {
                    throw new IllegalStateException(StudioBundle.message("message.TheSelectedJdkIsUnavailable", requiredJava));
                }
                return MigrationWorkspace.commit(root, preview.changes(), savedReport, snapshotId);
            });
            appliedSnapshot = snapshot;
            if (!packChange || !Objects.equals(ProjectRootManager.getInstance(project).getProjectSdk(), selectedJdk)) {
                MigrationJdk.apply(project, selectedJdk, requiredJava);
            }
            context.setIkasanModule(migratedModule);
            background(project, packChange ? title : "Refreshing migrated project", () -> {
                VirtualFile base = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
                if (base != null) base.refresh(false, true);
                return null;
            });
            context.setIkasanPomModel(null);
            context.setApplicationProperties(null);
            context.allowModelPersistence();
            if (context.getViewHandlerFactory() != null) context.getViewHandlerFactory().clear();
            context.resetSelectionAfterDeletion();
            if (context.getPalettePanel() != null) context.getPalettePanel().resetPallette();
            if (context.getDesignerCanvas() != null) {
                context.getDesignerCanvas().setInitialiseAllDimensions(true);
                context.getDesignerCanvas().repaint();
            }
            if (context.getCanvasPanel() != null) context.getCanvasPanel().disableH2Button(migratedModule.getUseEmbeddedH2());
            ApplicationManager.getApplication().executeOnPooledThread(() -> {
                if (!project.isDisposed() && context.getIkasanModule() == migratedModule) {
                    try { new GeneratedProjectSynchronizer(project).initialisePsiFileHandles(); }
                    catch (RuntimeException ex) { LOG.warn("Could not refresh migration navigation targets", ex); }
                }
            });
            MavenProjectsManager maven = MavenProjectsManager.getInstance(project);
            if (maven != null && dialog.shouldCompile()) {
                importBeforeCompile(maven, project, snapshot, () ->
                        ApplicationManager.getApplication().invokeLater(() -> {
                            if (project.isDisposed()) return;
                            DumbService.getInstance(project).smartInvokeLater(() -> {
                                if (context.getIkasanModule() != migratedModule) return;
                                CompilerManager.getInstance(project).make((aborted, errors, warnings, compileContext) -> {
                                    String result = aborted ? StudioBundle.message("message.BuildCancelled")
                                            : errors == 0 ? StudioBundle.message("message.BuildPassed")
                                            : StudioBundle.message("message.BuildFailedWithNErrors", errors);
                                    NotificationGroupManager.getInstance().getNotificationGroup("Ikasan Studio")
                                            .createNotification(StudioBundle.message(packChange ? "message.MetaPackChangeBuildResult" : "message.IkasanMigrationResult", result),
                                                    StudioBundle.message("message.RecoverySnapshotRunApplicationTests", snapshot),
                                                    errors == 0 && !aborted ? NotificationType.INFORMATION : NotificationType.WARNING)
                                            .notify(project);
                                });
                            });
                        }));
            } else if (maven != null) maven.forceUpdateAllProjectsOrFindAllAvailablePomFiles();
            Messages.showInfoMessage(project, StudioBundle.message(packChange ? "message.MetaPackChangeApplied" : "message.MigrationApplied", snapshot)
                    + (dialog.shouldCompile() ? StudioBundle.message("message.ABuildWillRunAfterMavenImport") : ""), title);
        } catch (Exception failure) {
            LOG.warn("Ikasan migration could not complete", failure);
            if (failure.getMessage() != null && failure.getMessage().contains("Automatic restoration was incomplete")) {
                context.blockModelPersistence(failure.getMessage());
            }
            if (project.isDisposed()) return;
            String detail = failure.getMessage() == null ? failure.toString() : failure.getMessage();
            if (appliedSnapshot != null) detail = StudioBundle.message("message.TheFilesWereMigratedButAFollowUpStepFailed", detail, appliedSnapshot);
            Messages.showWarningDialog(project, detail, title);
        } finally {
            if (acquired) context.endMigration();
        }
    }

    private static void importBeforeCompile(MavenProjectsManager maven, Project project, Path snapshot,
                                            Runnable onImported) {
        project.getService(MigrationMavenSync.class).importBeforeCompile(maven, onImported,
                () -> notifyImportFailure(project, snapshot));
    }

    private static void notifyImportFailure(Project project, Path snapshot) {
        if (project.isDisposed()) return;
        NotificationGroupManager.getInstance().getNotificationGroup("Ikasan Studio")
                .createNotification(StudioBundle.message("message.IkasanMigrationMavenImportFailed"),
                        StudioBundle.message("message.FilesWereMigratedButCompilationCouldNotStart", snapshot),
                        NotificationType.WARNING).notify(project);
    }

    private static void checkUnsaved(Project project) {
        FileDocumentManager manager = FileDocumentManager.getInstance();
        for (Document document : manager.getUnsavedDocuments()) {
            VirtualFile file = manager.getFile(document);
            if (file != null && file.getPath().startsWith(project.getBasePath() + "/")) {
                throw new IllegalStateException(StudioBundle.message("message.SaveTheProjectsOpenFilesBeforeMigration", file.getName()));
            }
        }
    }

    private static <T> T background(Project project, String title, Callable<T> work) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try { result.set(work.call()); } catch (Exception ex) { failure.set(ex); }
        }, title, false, project);
        if (failure.get() != null) throw failure.get();
        return result.get();
    }
}
