package org.ikasan.studio.intellij.project;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.DiffRequestPanel;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.nio.file.Path;
import java.util.List;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.project.DistributionScaffolding;
import org.ikasan.studio.core.project.DistributionScaffolding.FileChange;
import org.ikasan.studio.core.project.DistributionSettings;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.jetbrains.annotations.NotNull;

/** A deployment change has its own explicit preview, independent of source transfer and model generation. */
public final class DistributionAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }

    @Override public void update(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        event.getPresentation().setEnabled(project != null && !project.isDisposed() && project.getBasePath() != null
                && project.getService(UiContext.class).getIkasanModule() != null);
    }

    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        if (project != null) open(project, null);
    }

    public static void open(Project project, DistributionProfile suggestion) {
        if (project.isDisposed() || project.getBasePath() == null) return;
        UiContext context = project.getService(UiContext.class);
        Module module = context.getIkasanModule();
        if (module == null) return;
        Path workspace = Path.of(project.getBasePath());
        String version = module.getMetaVersion();
        String title = StudioBundle.message("distribution.title");
        if (!context.tryBeginMigration()) {
            Messages.showInfoMessage(project, StudioBundle.message("message.WaitForTheCurrentGenerationOrMigrationToFinish"), title);
            return;
        }
        boolean applied = false;
        try {
            record Setup(MetaPackManifest pack, DistributionSettings current) { }
            Setup setup = background(project, () -> {
                if (!StudioProjectLayout.isNested(workspace)) return null;
                MetaPackManifest pack = ComponentLibrary.getMetaPackManifest(version);
                return new Setup(pack, DistributionScaffolding.current(workspace, pack));
            });
            if (project.isDisposed()) return;
            if (setup == null) {
                Messages.showInfoMessage(project, StudioBundle.message("distribution.nested"), title);
                return;
            }
            DistributionSettings current = setup.current();
            boolean supported = setup.pack().deployment().supportedProfiles().contains(suggestion == null ? current.profile() : suggestion);
            DistributionProfile target = supported && suggestion != null ? suggestion
                    : setup.pack().deployment().supportedProfiles().contains(current.profile()) ? current.profile()
                    : setup.pack().deployment().defaultProfile();
            String moduleName = module.getIdentity();
            String name = (!current.profile().shell() || suggestion != null && supported) && DistributionSettings.validName(moduleName)
                    ? moduleName : current.name();
            if (current.profile() == suggestion && name.equals(current.name())) return;
            DistributionSettings initial = new DistributionSettings(target, name,
                    target.shell() && (!current.profile().shell() || current.independentH2()),
                    target.shell() && setup.pack().deployment().migrationTools() && (!current.profile().shell() || current.migrationTools()));
            DistributionOptionsPanel panel = new DistributionOptionsPanel();
            panel.configure(setup.pack(), initial);
            StudioDialogWrapper options = new StudioDialogWrapper(project) {
                {
                    setTitle(title);
                    setOKButtonText(StudioBundle.message("distribution.preview"));
                    init();
                }
                @Override protected ValidationInfo doValidate() { return panel.validateOptions(); }
                @Override protected JComponent createStudioContent() {
                    JPanel content = new JPanel(new BorderLayout(0, JBUI.scale(8)));
                    content.add(new JBLabel(StudioBundle.message(suggestion == null ? "distribution.current" : "distribution.recommended",
                                    DistributionOptionsPanel.label(current.profile()), suggestion == null ? "" : DistributionOptionsPanel.label(suggestion))),
                            BorderLayout.NORTH);
                    content.add(panel, BorderLayout.CENTER);
                    if (!supported) content.add(new JBLabel(StudioBundle.message("distribution.unsupported")), BorderLayout.SOUTH);
                    return content;
                }
            };
            if (!options.showAndGet() || project.isDisposed()) return;
            DistributionSettings selected = panel.settings();
            List<FileChange> changes = background(project, () -> DistributionScaffolding.prepare(workspace, setup.pack(), selected));
            if (project.isDisposed()) return;
            if (changes.isEmpty()) {
                Messages.showInfoMessage(project, StudioBundle.message("distribution.unchanged"), title);
                return;
            }
            if (!new Preview(project, changes).showAndGet() || project.isDisposed()) return;
            if (module != context.getIkasanModule() || !version.equals(module.getMetaVersion())
                    || !changes.equals(background(project, () -> DistributionScaffolding.prepare(workspace, setup.pack(), selected))))
                throw new IllegalStateException(StudioBundle.message("distribution.stale"));
            CommandProcessor.getInstance().executeCommand(project, () -> {
                GenerationTransactionManager.begin(project);
                try {
                    for (FileChange change : changes)
                        GenerationTransactionManager.stageWorkspace(change.path(), change.previous(), change.content());
                    GenerationTransactionManager.commit(project);
                } finally { GenerationTransactionManager.abort(); }
            }, title, null);
            applied = true;
            StudioMavenImport.request(project);
            StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("distribution.saved", DistributionOptionsPanel.label(selected.profile())));
        } catch (ProcessCanceledException cancelled) {
            throw cancelled;
        } catch (Exception error) {
            if (!project.isDisposed()) Messages.showErrorDialog(project,
                    StudioBundle.message(applied ? "distribution.reloadFailed" : "distribution.failed", error.getMessage()), title);
        } finally { context.endMigration(); }
    }

    private static <T> T background(Project project, ThrowableComputable<T, Exception> work) throws Exception {
        return ProgressManager.getInstance().runProcessWithProgressSynchronously(work,
                StudioBundle.message("distribution.title"), true, project);
    }

    private static final class Preview extends StudioDialogWrapper {
        private final Project project;
        private final List<FileChange> changes;

        Preview(Project project, List<FileChange> changes) {
            super(project);
            this.project = project;
            this.changes = changes;
            setTitle(StudioBundle.message("distribution.preview"));
            setOKButtonText(StudioBundle.message("distribution.apply"));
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
            content.add(new JBLabel(StudioBundle.message("distribution.review")), BorderLayout.NORTH);
            content.add(split, BorderLayout.CENTER);
            return content;
        }
    }
}
