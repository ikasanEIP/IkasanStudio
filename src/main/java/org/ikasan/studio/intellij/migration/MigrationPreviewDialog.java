package org.ikasan.studio.intellij.migration;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestPanel;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.projectRoots.ProjectJdkTable;
import com.intellij.openapi.projectRoots.Sdk;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.components.*;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.util.List;
import java.util.Objects;
import javax.swing.*;
import org.ikasan.studio.core.migration.MigrationWorkspace.Change;
import org.ikasan.studio.core.migration.MigrationWorkspace;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;

// Local-IDE dialog; remote Split Mode requires a frontend UI and RPC service boundary.
final class MigrationPreviewDialog extends StudioDialogWrapper {
    private final ComboBox<Sdk> jdks =
            new ComboBox<>();
    private final int requiredJava;
    private final boolean canApply;
    private final boolean packChange;
    private final String report;
    private final List<MigrationWorkspace.Change> changes;
    private final Project project;
    private final JBCheckBox compile = new JBCheckBox(StudioBundle.message("checkbox.BuildTheProjectAfterApplying"), true);

    MigrationPreviewDialog(Project project, String title, String report, List<MigrationWorkspace.Change> changes, boolean canApply, int requiredJava, boolean packChange) {
        super(project);
        this.project = project;
        this.requiredJava = requiredJava;
        this.canApply = canApply;
        this.packChange = packChange;
        for (Sdk sdk : ProjectJdkTable.getInstance().getAllJdks()) {
            if (MigrationJdk.matches(sdk, requiredJava)) jdks.addItem(sdk);
        }
        Sdk current = ProjectRootManager.getInstance(project).getProjectSdk();
        if (packChange && MigrationJdk.matches(current, requiredJava)) jdks.setSelectedItem(current);
        jdks.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                    boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list,
                        value instanceof Sdk sdk ? sdk.getName() : StudioBundle.message("label.NoMatchingJdkConfigured"),
                        index, selected, focus);
            }
        });
        this.report = report;
        this.changes = changes;
        setTitle(title);
        setOKButtonText(StudioBundle.message(packChange ? "button.ApplyMetaPackChange" : "button.ApplyMigration"));
        init();
        setOKActionEnabled(canApply && jdks.getItemCount() > 0);
        compile.setEnabled(canApply);
    }

    Sdk selectedJdk() {
        return (Sdk) jdks.getSelectedItem();
    }

    @Override protected ValidationInfo doValidate() {
        if (canApply && !MigrationJdk.matches(selectedJdk(), requiredJava)) {
            return new ValidationInfo(
                    StudioBundle.message("message.ConfigureJdkInProjectStructure", requiredJava), jdks);
        }
        return null;
    }

    boolean shouldCompile() { return compile.isSelected(); }

    @Override
    protected JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(JBUI.scale(8), JBUI.scale(8)));
        panel.setPreferredSize(JBUI.size(960, 650));
        JBTabbedPane tabs = new JBTabbedPane();
        JBTextArea summary = new JBTextArea(report);
        summary.setEditable(false);
        summary.setLineWrap(true);
        summary.setWrapStyleWord(true);
        tabs.addTab(StudioBundle.message(packChange ? "tab.MetaPackChangeReport" : "tab.MigrationReport"), new JBScrollPane(summary));
        List<MigrationWorkspace.Change> changed = changes.stream().filter(c -> !Objects.equals(c.before(), c.after())).toList();
        if (!changed.isEmpty()) {
            JBList<String> paths = new JBList<>(changed.stream().map(MigrationWorkspace.Change::path).toArray(String[]::new));
            paths.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            DiffRequestPanel diff = DiffManager.getInstance().createRequestPanel(project, getDisposable(), null);
            paths.addListSelectionListener(event -> {
                int index = paths.getSelectedIndex();
                if (index < 0) return;
                Change change = changed.get(index);
                diff.setRequest(new SimpleDiffRequest(change.path(),
                        DiffContentFactory.getInstance().create(project, change.beforeText()),
                        DiffContentFactory.getInstance().create(project, change.afterText()),
                        change.before() == null ? StudioBundle.message("label.NewFile") : StudioBundle.message("label.Current"),
                        change.after() == null ? StudioBundle.message("label.DeleteFile") : StudioBundle.message("label.Proposed")));
            });
            JBSplitter split = new JBSplitter(false, 0.3f);
            split.setFirstComponent(new JBScrollPane(paths));
            split.setSecondComponent(diff.getComponent());
            tabs.addTab(StudioBundle.message("tab.FileChangesCount", changed.size()), split);
            paths.setSelectedIndex(0);
        }
        panel.add(tabs, BorderLayout.CENTER);
        if (!canApply) {
            panel.add(new JBLabel(StudioBundle.message(packChange ? "metaPackChange.preview.blocked" : "migration.preview.blocked")), BorderLayout.NORTH);
        } else if (jdks.getItemCount() == 0) {
            panel.add(new JBLabel(StudioBundle.message("message.ConfigureJdkInProjectStructure", requiredJava)), BorderLayout.NORTH);
        }
        JPanel preparation = new JPanel(new GridBagLayout());
        GridBagConstraints row = new GridBagConstraints();
        row.gridx = 0;
        row.gridy = GridBagConstraints.RELATIVE;
        row.weightx = 1;
        row.fill = GridBagConstraints.HORIZONTAL;
        row.anchor = GridBagConstraints.NORTHWEST;
        row.insets = JBUI.insetsBottom(4);
        JBLabel label = new JBLabel(StudioBundle.message("label.TargetJdkJava", requiredJava));
        label.setLabelFor(jdks);
        preparation.add(label, row);
        preparation.add(jdks, row);
        preparation.add(new JBLabel(StudioBundle.message(packChange ? "label.MetaPackChangePreparationNotice" : "label.MigrationPreparationNotice", requiredJava)), row);
        row.insets = JBUI.emptyInsets();
        preparation.add(compile, row);
        if (canApply) panel.add(preparation, BorderLayout.SOUTH);
        return panel;
    }
}
