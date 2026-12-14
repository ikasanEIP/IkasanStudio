package org.ikasan.studio.intellij.project;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.core.io.ComponentIO;
import java.nio.file.Files;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.PortableModuleBundle;
import org.ikasan.studio.intellij.metapack.StudioMetaPackDirectoryProvider;
import org.ikasan.studio.core.project.PortableModuleBundle.Bundle;
import org.ikasan.studio.core.project.PortableModuleBundle.Identity;
import org.ikasan.studio.core.project.PortableModuleBundle.Plan;
import org.ikasan.studio.core.persistence.json.StudioJson;
import org.ikasan.studio.intellij.migration.MigrationMavenSync;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.ModelLoadAction;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/** UI boundary for portable module copy; all archive, model and disk work runs under modal progress. */
public final class PortableModuleActions {
    private static final Logger LOG = Logger.getInstance(PortableModuleActions.class);
    private PortableModuleActions() { }

    public static final class Export extends DumbAwareAction {
        @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
        @Override public void update(@NotNull AnActionEvent event) {
            Project project = event.getProject();
            Module module = project == null || project.isDisposed() ? null : project.getService(UiContext.class).getIkasanModule();
            event.getPresentation().setEnabled(project != null && project.getBasePath() != null
                    && module != null && module.isInitialised());
        }
        @Override public void actionPerformed(@NotNull AnActionEvent event) {
            Project project = event.getProject();
            if (project == null || project.isDisposed()) return;
            if (Messages.showYesNoDialog(project, msg("bundle.exportWarning"), msg("bundle.exportTitle"), Messages.getWarningIcon()) != Messages.YES) return;
            FileChooserDescriptor chooser = FileChooserDescriptorFactory.createSingleFolderDescriptor().withTitle(msg("bundle.exportTitle"));
            FileChooser.chooseFile(chooser, project, null, file -> export(project, Path.of(file.getPath())));
        }
    }

    private static void export(Project project, Path parent) {
        if (project.isDisposed()) return;
        UiContext context = project.getService(UiContext.class);
        if (!context.tryBeginMigration()) { busy(project); return; }
        try {
            Path root = requireWorkspaceRoot(project);
            checkSaved(root);
            Module module = context.getIkasanModule();
            if (module == null || !module.isInitialised()) return;
            Path result = background(project, "bundle.exportTitle", () -> {
                String saved = Files.readString(StudioProjectLayout.applicationRoot(root).resolve(ProjectArtifactRenderer.MODEL));
                checkModelMatches(module, saved);
                Path archive = PortableModuleBundle.export(root, module, parent, () -> {});
                // The chosen directory may already be cached by the IDE in another project.
                // Publish the new archive to VFS before reporting completion.
                refreshExportedArchive(archive);
                return archive;
            });
            Messages.showInfoMessage(project, msg("bundle.exported", result), msg("bundle.exportTitle"));
        } catch (Exception failure) { failed(project, failure); }
        finally { context.endMigration(); }
    }

    static void refreshExportedArchive(Path archive) {
        try {
            if (LocalFileSystem.getInstance().refreshAndFindFileByNioFile(archive) == null)
                LOG.warn("Exported module archive is not yet visible in IntelliJ: " + archive);
        } catch (RuntimeException failure) {
            // The export has already committed successfully. A VFS refresh failure must not
            // misreport the archive as failed or encourage an unnecessary duplicate export.
            LOG.warn("Could not refresh the exported module archive in IntelliJ", failure);
        }
    }

    /** Returns true only once a full import has committed; the caller can then close its wizard. */
    public static boolean importBundle(Project project, Component parent, Consumer<String> reportFailure) {
        FileChooserDescriptor chooser = new FileChooserDescriptor(true, false, true, true, false, false)
                .withTitle(msg("bundle.importTitle"));
        chooser.withFileFilter(file -> file.getName().endsWith(PortableModuleBundle.EXTENSION));
        VirtualFile archive = FileChooser.chooseFile(chooser, parent, project, null);
        if (archive == null || project.isDisposed()) return false;
        UiContext context = project.getService(UiContext.class);
        if (!context.tryBeginMigration()) {
            reportFailure.accept(msg("message.WaitForTheCurrentGenerationOrMigrationToFinish"));
            return false;
        }
        Path snapshot = null;
        try {
            Path root = requireWorkspaceRoot(project);
            checkSaved(root);
            Module blank = context.getIkasanModule();
            if (blank == null || !blank.isInitialised() || !blank.getFlows().isEmpty())
                throw new IllegalStateException(msg("bundle.blankRequired"));
            Bundle bundle = background(project, "bundle.importTitle",
                    () -> PortableModuleBundle.readBundle(Path.of(archive.getPath()),
                            new StudioMetaPackDirectoryProvider().directory()));
            if (!blank.getVersion().equals(bundle.pack())) throw new IllegalStateException(msg("bundle.packMismatch", bundle.pack()));
            IdentityDialog identity = new IdentityDialog(project, parent, bundle, Identity.of(blank));
            if (!identity.showAndGet()) return false;
            Identity selected = identity.identity();
            Plan plan = background(project, "bundle.previewTitle", () -> {
                Plan candidate = PortableModuleBundle.prepare(root, bundle, selected);
                checkModelMatches(blank, candidate.blankModel());
                return candidate;
            });
            ImportDialogWrapper preview = new ImportDialogWrapper(project, parent) {
                {
                    setTitle(msg("bundle.previewTitle"));
                    setOKButtonText(msg(bundle.upgrade() == null ? "bundle.importTitle" : "bundle.upgradeAction"));
                    init();
                }
                @Override protected JComponent createStudioContent() {
                    JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
                    panel.add(new JBLabel(msg("bundle.previewWarning")), BorderLayout.NORTH);
                    JBTextArea report = new JBTextArea(plan.report(), 20, 70);
                    report.setEditable(false); report.setCaretPosition(0);
                    panel.add(new JBScrollPane(report), BorderLayout.CENTER);
                    return panel;
                }
            };
            if (!preview.showAndGet() || project.isDisposed()) return false;
            checkSaved(root);
            if (context.getIkasanModule() != blank || !blank.getFlows().isEmpty()) throw new IllegalStateException(msg("bundle.blankRequired"));
            snapshot = background(project, "bundle.importTitle", () -> {
                checkModelMatches(blank, plan.blankModel());
                return PortableModuleBundle.apply(root, plan);
            });
            if (project.isDisposed()) return true;
            // Refresh disk and cached editor documents before publishing the already validated model.
            background(project, "bundle.refresh", () -> {
                VirtualFile base = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
                if (base != null) base.refresh(false, true);
                return null;
            });
            if (project.isDisposed()) return true;
            FileDocumentManager manager = FileDocumentManager.getInstance();
            for (org.ikasan.studio.core.migration.MigrationWorkspace.Change change : plan.changes()) {
                VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(root.resolve(change.path()));
                Document document = file == null ? null : manager.getCachedDocument(file);
                if (document != null && !manager.isDocumentUnsaved(document)) ApplicationManager.getApplication().runWriteAction(() -> {
                    manager.reloadFromDisk(document);
                    PsiDocumentManager.getInstance(project).commitDocument(document);
                });
            }
            context.setIkasanModule(plan.module());
            context.getOptions().setPackageName(plan.module().getApplicationPackageName());
            context.setIkasanPomModel(null);
            context.setApplicationProperties(null);
            context.allowModelPersistence();
            if (context.getViewHandlerFactory() != null) context.getViewHandlerFactory().clear();
            context.resetSelectionAfterDeletion();
            ModelImporter.refreshDesignerFromModule(project);
            if (context.getDesignerCanvas() != null) context.getDesignerCanvas().setSelectedMetapackVersion(plan.module().getVersion());
            Runnable restoreNavigation = () -> GeneratedProjectSynchronizer.refreshNavigationWhenSmart(project, plan.module());
            restoreNavigation.run();
            // A fire-and-forget Maven refresh can invalidate PSI during target discovery. Await the
            // actual import and restore again in smart mode, even if dependency resolution failed.
            project.getService(MigrationMavenSync.class).syncProject(MavenProjectsManager.getInstance(project),
                    "Ikasan Studio module bundle import", restoreNavigation, restoreNavigation);
            StudioUIUtils.displayIdeaInfoMessage(project, msg("bundle.imported", snapshot));
            return true;
        } catch (PortableModuleBundle.MissingRetainedRevisionException missing) {
            if (!project.isDisposed()) {
                reportFailure.accept(msg("bundle.missingRetainedRevision",
                        missing.pack(), missing.requiredRevision(), missing.installedRevision()));
            }
            return false;
        } catch (Exception failure) {
            if (failure.getMessage() != null && failure.getMessage().contains("Automatic restoration was incomplete"))
                context.blockModelPersistence(failure.getMessage());
            if (project.isDisposed()) return snapshot != null;
            if (snapshot != null) {
                LOG.warn("Module files committed but IDE refresh failed", failure);
                StudioUIUtils.displayIdeaWarnMessage(project, msg("bundle.refreshFailed", snapshot, failure.getMessage()));
                ModelLoadAction.reloadModelFromDisk(project);
                return true;
            }
            LOG.warn("Portable module import failed", failure);
            // The import wizard already owns an IDE-modal window. Report expected conflicts within
            // it rather than opening a second project-owned modal dialog behind its parent.
            reportFailure.accept(failure.getMessage() == null ? failure.toString() : failure.getMessage());
            return false;
        } finally { context.endMigration(); }
    }

    private static final class IdentityDialog extends ImportDialogWrapper {
        private final Identity destination;
        private final Bundle bundle;
        private final JBTextField name = new JBTextField();
        private final JBTextField pack = new JBTextField();
        private final JBTextField http = new JBTextField();
        private final JBTextField h2 = new JBTextField();
        private final JBTextField h2Web = new JBTextField();
        IdentityDialog(Project project, Component parent, Bundle bundle, Identity destination) {
            super(project, parent);
            this.destination = destination; this.bundle = bundle;
            setTitle(msg("bundle.importTitle")); setOKButtonText(msg("bundle.previewTitle")); init();
        }
        @Override protected JComponent createStudioContent() {
            JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
            JPanel fields = new JPanel(new GridLayout(0, 2, JBUI.scale(8), JBUI.scale(5)));
            name.setText(destination.name());
            pack.setText(bundle.canChangePackage() ? destination.applicationPackage() : bundle.identity().applicationPackage());
            pack.setEditable(bundle.canChangePackage());
            http.setText(destination.http()); h2.setText(destination.h2()); h2Web.setText(destination.h2Web());
            row(fields, "bundle.name", name); row(fields, "bundle.package", pack);
            row(fields, "bundle.http", http); row(fields, "bundle.h2", h2); row(fields, "bundle.h2Web", h2Web);
            panel.add(new JBLabel(msg("bundle.source", bundle.identity().name(), bundle.pack(), bundle.flowCount())), BorderLayout.NORTH);
            panel.add(fields, BorderLayout.CENTER);
            panel.add(new JBLabel(msg(bundle.canChangePackage() ? "bundle.packageHelp" : "bundle.packageLocked")), BorderLayout.SOUTH);
            return panel;
        }
        Identity identity() { return new Identity(name.getText().trim(), pack.getText().trim(), http.getText().trim(), h2.getText().trim(), h2Web.getText().trim()); }
        private static void row(JPanel panel, String key, JBTextField field) {
            JBLabel label = new JBLabel(msg(key)); label.setLabelFor(field); panel.add(label); panel.add(field);
        }
    }

    private static void checkModelMatches(Module live, String saved) throws Exception {
        if (!StudioJson.newObjectMapper().readTree(ModelTemplate.create(live)).equals(
                StudioJson.newObjectMapper().readTree(ModelTemplate.create(
                        ComponentIO.validatePersistedModuleJson(saved, "saved model", false)))))
            throw new IllegalStateException(msg("bundle.saveModel"));
    }

    private static Path requireWorkspaceRoot(Project project) {
        String basePath = project.getBasePath();
        if (basePath == null) throw new IllegalStateException(msg("bundle.projectUnavailable"));
        return Path.of(basePath);
    }

    private static void checkSaved(Path root) {
        FileDocumentManager manager = FileDocumentManager.getInstance();
        for (Document doc : manager.getUnsavedDocuments()) {
            VirtualFile file = manager.getFile(doc);
            if (file != null && file.getPath().startsWith(FileUtil.toSystemIndependentName(root.toString()) + "/"))
                throw new IllegalStateException(msg("bundle.saveFiles"));
        }
    }
    private static <T> T background(Project project, String key, Callable<T> work) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try { result.set(work.call()); } catch (Exception exception) { failure.set(exception); }
        }, msg(key), false, project);
        if (failure.get() != null) throw failure.get();
        return result.get();
    }
    private static String msg(String key, Object... args) { return StudioBundle.message(key, args); }
    private static void busy(Project project) { Messages.showWarningDialog(project, msg("message.WaitForTheCurrentGenerationOrMigrationToFinish"), msg("bundle.importTitle")); }
    private static void failed(Project project, Exception failure) {
        LOG.warn("Portable module operation failed", failure);
        if (!project.isDisposed()) Messages.showWarningDialog(project, String.valueOf(failure.getMessage()), msg("bundle.importTitle"));
    }
}
