package org.ikasan.studio.intellij.importer;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import org.ikasan.studio.intellij.project.ImportModelJsonDialog;
import org.jetbrains.annotations.NotNull;
import com.intellij.openapi.project.Project;
import java.awt.Component;

public final class ImportModuleWizardAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        event.getPresentation().setEnabled(project != null && !project.isDisposed() && project.getBasePath() != null);
    }
    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        open(event.getProject(), null);
    }

    /** The same full import wizard serves Tools and the first-use canvas. */
    public static void open(Project project, Component parent) {
        if (project == null || project.isDisposed()) return;
        ImportModelJsonDialog dialog = new ImportModelJsonDialog(project, parent);
        dialog.enableSourceWizard();
        dialog.show();
    }
}
