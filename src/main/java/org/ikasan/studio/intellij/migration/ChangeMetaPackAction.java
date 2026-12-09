package org.ikasan.studio.intellij.migration;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.ui.UiContext;
import org.jetbrains.annotations.NotNull;

/** Switches compatible adapters without migrating the Ikasan runtime. */
public final class ChangeMetaPackAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(AnActionEvent event) {
        Project project = event.getProject();
        Module module = project == null || project.isDisposed() ? null : project.getService(UiContext.class).getIkasanModule();
        event.getPresentation().setEnabled(module != null && module.isInitialised());
    }
    @Override public void actionPerformed(AnActionEvent event) {
        if (event.getProject() != null) MigrationController.openPackChange(event.getProject());
    }
}
