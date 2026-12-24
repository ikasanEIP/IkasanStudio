package org.ikasan.studio.intellij.migration;

import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.project.DumbAwareAction;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.core.migration.ModelMigration;
import java.util.List;
import com.intellij.openapi.project.Project;
import org.ikasan.studio.core.model.ikasan.instance.Module;

public final class MigrateIkasanVersionAction extends DumbAwareAction {
    @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(AnActionEvent event) {
        Project project = event.getProject();
        Module module = project == null ? null : project.getService(UiContext.class).getIkasanModule();
        event.getPresentation().setEnabled(module != null && module.isInitialised());
        event.getPresentation().setText(actionText(module));
    }

    public static String actionText(Module module) {
        if (module != null && module.isInitialised()) {
            String current = module.getMetaVersion();
            List<String> targets = ModelMigration.runtimeTargets(current);
            if (targets.size() == 1 && ModelMigration.isMinorUpdate(current, targets.get(0)))
                return StudioBundle.message("migration.updateAvailable", targets.get(0));
        }
        return StudioBundle.message("action.IkasanStudio.MigrateVersion.text");
    }
    @Override public void actionPerformed(AnActionEvent event) {
        if (event.getProject() != null) MigrationController.open(event.getProject(), false);
    }
}
