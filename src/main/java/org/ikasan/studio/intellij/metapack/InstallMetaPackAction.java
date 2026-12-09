package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import org.jetbrains.annotations.NotNull;

/** Find Action/keymap shortcut to the new-pack installation flow in Manage Meta-Packs. */
public final class InstallMetaPackAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(@NotNull AnActionEvent event) {
        event.getPresentation().setEnabled(event.getProject() != null && !event.getProject().isDisposed());
    }
    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        MetaPackInstallWorkflow.choose(event.getProject(), () -> true, installed -> { }, () -> { });
    }
}
