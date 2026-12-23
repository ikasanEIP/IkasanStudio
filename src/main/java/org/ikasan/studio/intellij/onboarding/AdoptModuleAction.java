package org.ikasan.studio.intellij.onboarding;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.ThrowableComputable;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.importer.SourceModuleImport;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.project.DistributionScaffolding.FileChange;
import org.ikasan.studio.core.project.ExistingModuleAdoption;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Inspection;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Preview;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Request;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Row;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.intellij.editor.IkasanStudioEditorService;
import org.ikasan.studio.intellij.importer.ImportSourceModuleDialog;
import org.ikasan.studio.intellij.project.ImportDialogWrapper;
import org.ikasan.studio.intellij.project.ImportModelJsonDialog;
import org.ikasan.studio.intellij.project.ModelImporter;
import org.ikasan.studio.intellij.project.ProjectChangesDialog;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.intellij.project.StudioMavenImport;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.project.StudioProjectInitialisationService;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.jetbrains.annotations.NotNull;
import static org.ikasan.studio.ui.StudioBundle.message;

/** The existing checkout is the project open in the IDE. No second checkout or live source link. */
public final class AdoptModuleAction extends DumbAwareAction {
    @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }

    @Override public void update(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        event.getPresentation().setEnabled(project != null && !project.isDisposed() && project.getBasePath() != null);
    }

    @Override public void actionPerformed(@NotNull AnActionEvent event) {
        open(event.getProject(), null);
    }

    public static void transferFlow(Project project, @NotNull String flowName) {
        open(project, flowName);
    }

    private static void open(Project project, String transfer) {
        if (project == null || project.isDisposed() || project.getBasePath() == null) return;
        Path root = Path.of(project.getBasePath());
        try {
            UiContext context = project.getService(UiContext.class);
            if (context.getPropertiesPanel() != null && context.getPropertiesPanel().dataHasChangedAndOKToProcess())
                throw new IllegalStateException(message("adoption.pendingProperties"));
            SetupStudioProjectAction.checkSaved(project);
            String saved = background(project, () -> {
                if (!Files.isRegularFile(root.resolve("jar/pom.xml"))) throw new IllegalStateException(message("adoption.openRoot"));
                return Files.isRegularFile(root.resolve(StudioProjectLayout.ownershipFile(root)))
                        ? Files.readString(root.resolve(ProjectArtifactRenderer.MODEL)) : null;
            });
            if (saved != null) {
                review(project, root, saved, transfer);
            } else if (transfer != null) {
                throw new IllegalStateException(message("adoption.stale"));
            } else {
                ImportModelJsonDialog dialog = new ImportModelJsonDialog(project, null);
                dialog.enableAdoption(json -> review(project, root, json, null),
                        (parent, metadata) -> inspect(project, root, parent, metadata));
                dialog.show();
            }
        } catch (ProcessCanceledException cancelled) { throw cancelled; }
        catch (Exception failure) { Messages.showErrorDialog(project, failure.getMessage(), message("adoption.title")); }
    }

    private static void inspect(Project project, Path root, Component parent, String metadata) {
        try {
            SetupStudioProjectAction.checkSaved(project);
            String report = background(project, () -> AdoptionDiscoveryDialog.describe(
                    ExistingModuleAdoption.discover(root, metadata, ProgressManager::checkCanceled)));
            if (!project.isDisposed()) new AdoptionDiscoveryDialog(project, parent, report).show();
        } catch (ProcessCanceledException cancelled) { throw cancelled; }
        catch (Exception failure) {
            if (!project.isDisposed()) Messages.showErrorDialog(parent, failure.getMessage(), message("adoption.inspectTitle"));
        }
    }

    private static boolean review(Project project, Path root, String json, String transfer) {
        try {
            Inspection inspection = background(project, () -> {
                Inspection result = ExistingModuleAdoption.inspect(root, json, ProgressManager::checkCanceled);
                if (!IkasanStudioSettings.areSnapshotMetaPacksAllowed()
                        && ComponentLibrary.isSnapshotRuntime(ComponentLibrary.getMetaPackManifest(result.pack())))
                    throw new IllegalArgumentException(message("metaPack.SnapshotsDisabled", result.pack()));
                return result;
            });
            if (transfer != null && (inspection.currentLayout() == null || inspection.rows().stream()
                    .noneMatch(row -> transfer.equals(row.flow()) && !row.managed() && row.original() != null)))
                throw new IllegalStateException(message("adoption.stale"));
            return new Review(project, root, json, inspection, transfer).showAndGet();
        } catch (ProcessCanceledException cancelled) { throw cancelled; }
        catch (Exception failure) {
            Messages.showErrorDialog(project, failure.getMessage(), message("adoption.title"));
            return false;
        }
    }

    private static <T> T background(Project project, ThrowableComputable<T, Exception> task) throws Exception {
        return ProgressManager.getInstance().runProcessWithProgressSynchronously(task, message("adoption.title"), true, project);
    }

    static final class Review extends ImportDialogWrapper {
        private final Project project;
        private final Path root;
        private final String json;
        private final Inspection inspection;
        private final String transfer;
        private final Map<String,JBCheckBox> choices = new LinkedHashMap<>();
        private final DefaultListModel<Path> directories = new DefaultListModel<>();
        private final JBCheckBox useJdk;
        private final JBCheckBox spring = new JBCheckBox(message("adoption.spring"), false);
        private final JBCheckBox preservePom;

        Review(Project project, Path root, String json, Inspection inspection, String transfer) {
            super(project, null);
            this.project = project;
            this.root = root;
            this.json = json;
            this.inspection = inspection;
            this.transfer = transfer;
            boolean first = inspection.currentLayout() == null;
            preservePom = new JBCheckBox(message("adoption.preservePom"), first || inspection.currentLayout().preservePom());
            preservePom.setEnabled(first);
            preservePom.setToolTipText(message("adoption.preservePomHelp"));
            useJdk = new JBCheckBox(message("adoption.useJdk", inspection.javaVersion()), false);
            setTitle(transfer == null ? message("adoption.review", inspection.name(), inspection.pack())
                    : message("adoption.transferTitle", transfer));
            setOKButtonText(message("adoption.preview"));
            init();
        }

        @Override protected JComponent createStudioContent() {
            JPanel view = new JPanel(new BorderLayout(0, JBUI.scale(8)));
            view.setPreferredSize(JBUI.size(790, 510));
            view.add(help(transfer == null ? message("adoption.explain", root)
                    : message("adoption.transferHelp", transfer)), BorderLayout.NORTH);
            JPanel flows = new JPanel();
            flows.setLayout(new BoxLayout(flows, BoxLayout.Y_AXIS));
            for (Row row : inspection.rows()) {
                JBCheckBox select = new JBCheckBox(row.flow(), row.managed() || row.flow().equals(transfer));
                select.setEnabled(transfer == null && !row.managed());
                choices.put(row.flow(), select);
                flows.add(select);
                String original = row.original() == null ? message("adoption.unverified") : row.original().location();
                flows.add(new JBLabel("    " + (row.managed() ? message("adoption.generated") : original)));
                flows.add(new JBLabel("    " + String.join(" → ", row.components())));
            }
            inspection.findings().forEach(finding -> flows.add(new JBLabel(finding)));
            view.add(new JBScrollPane(flows), BorderLayout.CENTER);
            JPanel bottom = new JPanel(new BorderLayout());
            bottom.add(new JBLabel(message("adoption.references")), BorderLayout.NORTH);
            JBList<Path> paths = new JBList<>(directories);
            paths.setVisibleRowCount(3);
            paths.getAccessibleContext().setAccessibleName(message("adoption.references"));
            bottom.add(new JBScrollPane(paths), BorderLayout.CENTER);
            JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING));
            JButton add = new JButton(message("adoption.add"));
            add.addActionListener(event -> StudioProjectFiles.chooseFilePaths(project,
                    new FileChooserDescriptor(false, true, false, false, false, true), selected -> {
                        if (!isDisposed() && selected != null) for (String value : selected) {
                            Path path = Path.of(value);
                            if (!directories.contains(path)) directories.addElement(path);
                        }
                    }));
            JButton remove = new JButton(message("adoption.remove"));
            remove.addActionListener(event -> paths.getSelectedValuesList().forEach(directories::removeElement));
            actions.add(add);
            actions.add(remove);
            JPanel options = new JPanel();
            options.setLayout(new BoxLayout(options, BoxLayout.Y_AXIS));
            actions.setAlignmentX(JComponent.LEFT_ALIGNMENT);
            options.add(actions);
            options.add(preservePom);
            if (transfer == null) options.add(spring);
            options.add(useJdk);
            bottom.add(options, BorderLayout.SOUTH);
            view.add(bottom, BorderLayout.SOUTH);
            return view;
        }

        private static JBTextArea help(String text) {
            JBTextArea area = new JBTextArea(text, 4, 70);
            area.setEditable(false);
            area.setOpaque(false);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            area.setFont(UIUtil.getLabelFont());
            return area;
        }

        @Override protected void doOKAction() {
            UiContext context = project.getService(UiContext.class);
            if (!context.tryBeginMigration()) {
                setErrorText(message("message.WaitForTheCurrentGenerationOrMigrationToFinish"));
                return;
            }
            boolean applied = false;
            try {
                SetupStudioProjectAction.checkSaved(project);
                Set<String> selected = choices.entrySet().stream().filter(e -> e.getValue().isSelected())
                        .map(Map.Entry::getKey).collect(Collectors.toSet());
                Request request = new Request(json, selected, Collections.list(directories.elements()),
                        spring.isSelected(), preservePom.isSelected());
                Preview preview = background(project, () -> ExistingModuleAdoption.prepare(root, request, ProgressManager::checkCanceled));
                if (!inspection.equals(preview.inspection())) throw new IllegalStateException(message("adoption.stale"));
                List<FileChange> files = background(project, () -> preview.writes().changes().stream()
                        .map(change -> new FileChange(change.path(), decode(change.before()), decode(change.after()))).toList());
                if (!new ProjectChangesDialog(project, files, message("adoption.preview"), message("adoption.apply"),
                        message("adoption.reviewChanges")).showAndGet()) return;
                SetupStudioProjectAction.checkSaved(project);
                Path backup = background(project, () -> ExistingModuleAdoption.apply(root, preview, ProgressManager::checkCanceled));
                applied = true;
                SetupStudioProjectAction.refreshProjectFiles(project, root, message("adoption.title"));
                if (useJdk.isSelected()) ModelImporter.applyMatchingJdk(project, Integer.parseInt(inspection.javaVersion()));
                context.setIkasanPomModel(null);
                context.setApplicationProperties(null);
                context.allowModelPersistence();
                StudioUIUtils.displayIdeaInfoMessage(project, message("adoption.saved", backup));
                ApplicationManager.getApplication().invokeLater(() -> finish(project, root, preview), ModalityState.nonModal());
                close(OK_EXIT_CODE);
            } catch (ProcessCanceledException cancelled) { throw cancelled; }
            catch (Exception failure) {
                if (applied) {
                    Messages.showErrorDialog(project, message("setup.ReloadFailed", failure.getMessage()), message("adoption.title"));
                    close(OK_EXIT_CODE);
                } else setErrorText(failure.getMessage());
            } finally { context.endMigration(); }
        }

        private static String decode(String encoded) {
            return encoded == null ? null : new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
        }
    }

    private static void finish(Project project, Path root, Preview preview) {
        if (project.isDisposed()) return;
        project.getService(StudioProjectInitialisationService.class).reloadModel();
        project.getService(IkasanStudioEditorService.class).open();
        try {
            Analysis saved = background(project, () -> SourceModuleImport.analyse(root.resolve("jar"), root, ProgressManager::checkCanceled));
            ImportSourceModuleDialog.continueAdoption(project, saved, root.resolve(preview.report()));
        } catch (ProcessCanceledException cancelled) {
            StudioMavenImport.request(project);
            throw cancelled;
        } catch (Exception failure) {
            StudioMavenImport.request(project);
            Messages.showErrorDialog(project, message("setup.ReloadFailed", failure.getMessage()), message("adoption.title"));
        }
    }
}
