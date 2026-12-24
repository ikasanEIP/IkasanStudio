package org.ikasan.studio.intellij.migration;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import javax.swing.*;
import org.ikasan.studio.core.migration.ModelMigration;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;

// Local-IDE dialog; remote Split Mode requires a frontend UI and RPC service boundary.
final class MigrationTargetDialog extends StudioDialogWrapper {
    private final JCheckBox updateImports = new JBCheckBox(StudioBundle.message("migration.updateUserImports"), true);
    private final String current;
    private final boolean packChange;
    private final boolean minorUpdate;
    private final ComboBox<String> versions;

    MigrationTargetDialog(Project project, String current, String[] targets, boolean packChange) {
        super(project);
        this.current = current;
        this.packChange = packChange;
        minorUpdate = !packChange && targets.length == 1 && ModelMigration.isMinorUpdate(current, targets[0]);
        versions = new ComboBox<>(targets);
        setTitle(StudioBundle.message(packChange ? "dialog.ChangeMetaPack" : "dialog.MigrateIkasanVersion"));
        setOKButtonText(StudioBundle.message(packChange ? "button.PreviewMetaPackChange" : "button.PreviewMigration"));
        init();
    }
    boolean updateUserImports() { return !packChange && !minorUpdate && updateImports.isSelected(); }
    String targetVersion() { return (String) versions.getSelectedItem(); }
    @Override public JComponent getPreferredFocusedComponent() { return versions; }
    @Override protected JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(JBUI.scale(8), JBUI.scale(8)));
        panel.add(new JBLabel(StudioBundle.message(packChange ? "label.CurrentMetaPack" : "label.CurrentVersion", current)), BorderLayout.NORTH);
        JBLabel target = new JBLabel(StudioBundle.message(packChange ? "label.TargetMetaPack" : "label.TargetIkasanVersion"));
        target.setLabelFor(versions);
        panel.add(target, BorderLayout.WEST);
        panel.add(versions, BorderLayout.CENTER);
        if (packChange) panel.add(new JBLabel(StudioBundle.message("label.MetaPackChangeNotice")), BorderLayout.SOUTH);
        else if (minorUpdate) panel.add(new JBLabel(StudioBundle.message("migration.minorUpdate")), BorderLayout.SOUTH);
        else panel.add(updateImports, BorderLayout.SOUTH);
        return panel;
    }
}
