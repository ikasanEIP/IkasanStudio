package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import java.nio.file.Path;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.Installation;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.PackIdConflictException;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller.Status;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.RevisionConflictException;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;

/** Shared new-pack installation path for the manager and the Find Action/keymap shortcut. */
final class MetaPackInstallWorkflow {
    private static final Logger LOG = Logger.getInstance(MetaPackInstallWorkflow.class);

    private MetaPackInstallWorkflow() { }

    static void choose(Project project, BooleanSupplier ownerOpen, Consumer<MetaPackManifest> onInstalled,
                       Runnable beforeRestart) {
        if (project == null || project.isDisposed() || !ownerOpen.getAsBoolean()) return;
        FileChooserDescriptor descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("jar");
        descriptor.setTitle(StudioBundle.message("metaPack.ChooseJar"));
        descriptor.setDescription(StudioBundle.message("metaPack.InstallDescription"));
        StudioProjectFiles.chooseFilePaths(project, descriptor, chosen -> {
            if (project.isDisposed() || !ownerOpen.getAsBoolean() || chosen == null || chosen.isEmpty()) return;
            Installation result;
            try {
                Path source = Path.of(chosen.get(0));
                result = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), true,
                        () -> MetaPackInstaller.installWithResult(source, new StudioMetaPackDirectoryProvider().directory(),
                                ProgressManager::checkCanceled, null));
            } catch (ProcessCanceledException cancelled) {
                return;
            } catch (Exception failure) {
                LOG.warn("Meta-pack installation failed", failure);
                if (!project.isDisposed() && ownerOpen.getAsBoolean()) {
                    Messages.showErrorDialog(project, failureMessage(failure),
                            StudioBundle.message("metaPack.ChooseJar"));
                }
                return;
            }
            if (project.isDisposed() || !ownerOpen.getAsBoolean()) return;
            onInstalled.accept(result.manifest());
            if (project.isDisposed() || !ownerOpen.getAsBoolean()) return;
            if (result.status() == Status.INSTALLED) showRestartPrompt(project, result.manifest(), beforeRestart);
            else StudioUIUtils.displayIdeaInfoMessage(project, unchangedMessage(result.status(),
                    result.manifest().id(), result.manifest().packVersion()));
        });
    }

    static String unchangedMessage(Status status, String id, String revision) {
        return StudioBundle.message(status == Status.ALREADY_STAGED
                ? "metaPack.AlreadyStaged" : "metaPack.AlreadyInstalled", id, revision);
    }

    static String failureMessage(Exception failure) {
        if (failure instanceof PackIdConflictException conflict) {
            String key = switch (conflict.kind()) {
                case BUNDLED -> "metaPack.InstallConflictBundled";
                case ACTIVE_EXTERNAL -> "metaPack.InstallConflictActive";
                case INSTALLED_EXTERNAL -> "metaPack.InstallConflictOnDisk";
            };
            return StudioBundle.message(key, conflict.packId());
        }
        if (failure instanceof RevisionConflictException conflict) {
            String key = conflict.kind() == RevisionConflictException.Kind.CURRENT
                    ? "metaPack.RevisionConflictCurrent" : "metaPack.RevisionConflictHistory";
            return StudioBundle.message(key, conflict.packId(), conflict.revision());
        }
        return StudioBundle.message("metaPack.Failed", failure.getMessage());
    }

    private static void showRestartPrompt(Project project, MetaPackManifest installed, Runnable beforeRestart) {
        String message = StudioBundle.message("metaPack.Installed", installed.id(), installed.packVersion());
        StudioUIUtils.displayIdeaInfoMessage(project, message);
        Application application = ApplicationManager.getApplication();
        String title = StudioBundle.message("metaPack.RestartRequired");
        if (application.isRestartCapable()) {
            if (Messages.showYesNoDialog(project, message, title,
                    StudioBundle.message("metaPack.RestartNow"), StudioBundle.message("metaPack.RestartLater"),
                    Messages.getInformationIcon()) == Messages.YES) {
                restartIde(beforeRestart);
            }
        } else {
            Messages.showInfoMessage(project, message, title);
        }
    }

    static void restartIde(Runnable beforeRestart) {
        Application application = ApplicationManager.getApplication();
        if (!application.isRestartCapable()) return;
        // Dismiss the modal manager before requesting a normal platform restart;
        // an exit request from a modal context can be ignored by the IDE.
        beforeRestart.run();
        application.invokeLater(application::restart, ModalityState.nonModal());
    }

}
