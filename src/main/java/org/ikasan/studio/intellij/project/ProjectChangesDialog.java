package org.ikasan.studio.intellij.project;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestPanel;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.project.Project;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import org.ikasan.studio.core.project.DistributionScaffolding.FileChange;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;

public final class ProjectChangesDialog extends StudioDialogWrapper {
    private final Project project;
    private final List<FileChange> changes;

    private final String guidance;

    public ProjectChangesDialog(Project project, List<FileChange> changes, String title, String apply, String guidance) {
        super(project);
        this.project = project;
        this.changes = changes;
        this.guidance = guidance;
        setTitle(title);
        setOKButtonText(apply);
        init();
    }

    @Override protected JComponent createStudioContent() {
        JBList<String> files = new JBList<>(changes.stream().map(FileChange::path).toArray(String[]::new));
        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        DiffRequestPanel diff = DiffManager.getInstance().createRequestPanel(project, getDisposable(), null);
        files.addListSelectionListener(event -> {
            int index = files.getSelectedIndex();
            if (index < 0) return;
            FileChange change = changes.get(index);
            diff.setRequest(new SimpleDiffRequest(change.path(),
                    DiffContentFactory.getInstance().create(project, change.previous() == null ? "" : change.previous()),
                    DiffContentFactory.getInstance().create(project, change.content()),
                    StudioBundle.message(change.previous() == null ? "label.NewFile" : "label.Current"),
                    StudioBundle.message("label.Proposed")));
        });
        JBSplitter split = new JBSplitter(false, 0.28f);
        split.setFirstComponent(new JBScrollPane(files));
        split.setSecondComponent(diff.getComponent());
        files.setSelectedIndex(0);
        JPanel content = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        content.setPreferredSize(JBUI.size(940, 595));
        content.add(new JBLabel(guidance), BorderLayout.NORTH);
        content.add(split, BorderLayout.CENTER);
        return content;
    }
}
