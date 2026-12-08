package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.DumbAwareAction;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.jetbrains.annotations.NotNull;
import java.nio.file.Path;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.project.Project;

/** Explicit local installation; validation and copying run outside the EDT. */
public final class InstallMetaPackAction extends DumbAwareAction {
    private static final Logger LOG = Logger.getInstance(InstallMetaPackAction.class);
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(@NotNull AnActionEvent event) {
        event.getPresentation().setEnabled(event.getProject() != null && !event.getProject().isDisposed());
    }
    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        if (project == null || project.isDisposed()) return;
        FileChooserDescriptor descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("jar");
        descriptor.setTitle(StudioBundle.message("metaPack.ChooseJar"));
        descriptor.setDescription(StudioBundle.message("metaPack.InstallDescription"));
        StudioProjectFiles.chooseFilePaths(project, descriptor, chosen -> {
            if (project.isDisposed() || chosen == null || chosen.isEmpty()) return;
            Path source = Path.of(chosen.get(0));
            ProgressManager.getInstance().run(new Task.Backgroundable(project, StudioBundle.message("metaPack.Progress"), true) {
                private MetaPackManifest installed;
                @Override public void run(@NotNull ProgressIndicator indicator) {
                    try {
                        installed = MetaPackInstaller.install(source,
                                new StudioMetaPackDirectoryProvider().directory(), indicator::checkCanceled);
                    } catch (ProcessCanceledException cancelled) {
                        throw cancelled;
                    } catch (Exception failure) {
                        throw new IllegalStateException(failure.getMessage(), failure);
                    }
                }
                @Override public void onSuccess() {
                    if (project.isDisposed()) return;
                    String message = StudioBundle.message("metaPack.Installed", installed.id(), installed.packVersion());
                    StudioUIUtils.displayIdeaInfoMessage(project, message);
                    Application application = ApplicationManager.getApplication();
                    String title = StudioBundle.message("metaPack.RestartRequired");
                    if (application.isRestartCapable()) {
                        if (Messages.showYesNoDialog(project, message, title,
                                StudioBundle.message("metaPack.RestartNow"), StudioBundle.message("metaPack.RestartLater"),
                                Messages.getInformationIcon()) == Messages.YES) application.restart();
                    } else {
                        Messages.showInfoMessage(project, message, title);
                    }
                }
                @Override public void onThrowable(@NotNull Throwable failure) {
                    LOG.warn("Meta-pack installation failed", failure);
                    if (!project.isDisposed()) StudioUIUtils.displayIdeaWarnMessage(project,
                            StudioBundle.message("metaPack.Failed", failure.getMessage()));
                }
            });
        });
    }
}
