package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.components.*;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.nio.file.Path;
import java.text.DateFormat;
import java.util.Date;
import java.util.Objects;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.*;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JButton;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller;
import org.ikasan.studio.core.metapack.loading.MetaPackResources;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Candidate;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.RetainedRevision;
import org.ikasan.studio.core.metapack.loading.MetaPackStore;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;
import org.ikasan.studio.ui.StudioUIUtils;
import org.jetbrains.annotations.NotNull;

/** External-pack lifecycle UI; bundled packs continue to be managed by the plugin distribution. */
final class MetaPackManagerDialog extends StudioDialogWrapper {
    private final Project project;
    private final Path directory = new StudioMetaPackDirectoryProvider().directory();
    private final DefaultListModel<PackRow> model = new DefaultListModel<>();
    private final JBList<PackRow> packs = new JBList<>(model);

    record PackRow(String id, String revision, Entry external) {
        PackRow(Entry entry) { this(entry.id(), entry.revision(), entry); }
    }
    private final JBTextArea note = new JBTextArea();
    private Map<String, String> unavailable = Map.of();
    private Set<String> activePacks = Set.of();
    private final JButton install = button("metaPack.InstallNew", this::chooseInstall);
    private final JButton update = button("metaPack.Update", this::chooseUpdate);
    private final JButton remove = button("metaPack.Remove", this::remove);
    private final JButton restore = button("metaPack.Restore", this::restore);
    private final JButton history = button("metaPack.History", this::showHistory);
    private final JButton cancelPending = button("metaPack.CancelPending", this::cancelPending);
    private final Action restartAction = new AbstractAction(StudioBundle.message("metaPack.RestartNow")) {
        @Override public void actionPerformed(ActionEvent event) {
            if (isEnabled() && !isDisposed() && !project.isDisposed()) {
                MetaPackInstallWorkflow.restartIde(() -> close(OK_EXIT_CODE));
            }
        }
    };

    MetaPackManagerDialog(Project project) {
        super(project, true);
        this.project = project;
        setTitle(StudioBundle.message("metaPack.Manage"));
        setOKButtonText(StudioBundle.message("metaPack.Close"));
        packs.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        packs.setCellRenderer((list, row, index, selected, focus) -> {
            String text = row.id() + " (" + row.revision() + ")";
            Entry entry = row.external();
            if (entry == null) {
                text += " — " + StudioBundle.message("metaPack.Bundled");
            } else {
                if (entry.pending() != null) text += " — " + StudioBundle.message("metaPack.Pending." + entry.pending());
                if (entry.problem() != null) text += " — " + entry.problem();
                if (awaitingActivation(entry, unavailable, activePacks)) text += " — " + StudioBundle.message("metaPack.Pending.activation");
            }
            return renderer.getListCellRendererComponent(list, text, index, selected, focus);
        });
        install.setToolTipText(StudioBundle.message("metaPack.InstallNewTooltip"));
        update.setToolTipText(StudioBundle.message("metaPack.UpdateTooltip"));
        restore.setToolTipText(StudioBundle.message("metaPack.RestoreTooltip"));
        packs.addListSelectionListener(event -> updateButtons());
        init();
        updateButtons();
    }

    @Override protected JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(JBUI.scale(8), JBUI.scale(8)));
        note.setText(StudioBundle.message("metaPack.ManageNote"));
        note.setEditable(false); note.setLineWrap(true); note.setWrapStyleWord(true); note.setOpaque(false);
        note.setFont(UIManager.getFont("Label.font")); note.setFocusable(false);
        JPanel header = new JPanel(new BorderLayout(JBUI.scale(4), JBUI.scale(4)));
        header.add(note, BorderLayout.NORTH);
        JPanel newPackActions = new JPanel(new FlowLayout(FlowLayout.LEADING));
        newPackActions.add(install);
        newPackActions.add(history);
        header.add(newPackActions, BorderLayout.CENTER);
        panel.add(header, BorderLayout.NORTH);
        JBScrollPane scroll = new JBScrollPane(packs); scroll.setPreferredSize(JBUI.size(640, 240));
        packs.getEmptyText().setText(StudioBundle.message("metaPack.NoPacks"));
        packs.getAccessibleContext().setAccessibleName(StudioBundle.message("metaPack.PackList"));
        panel.add(scroll, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT));
        buttons.add(update); buttons.add(remove); buttons.add(restore); buttons.add(cancelPending);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }
    @Override protected Action @NotNull [] createActions() { return new Action[]{restartAction, getOKAction()}; }

    void reload() {
        reload(packs.getSelectedValue() == null ? null : packs.getSelectedValue().id());
    }

    private void reload(String selected) {
        perform(() -> {
            PackList result = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Loading"), () -> {
                Set<String> active = Set.copyOf(ComponentLibrary.getMetapackList());
                List<PackRow> rows = new ArrayList<>();
                for (String id : active.stream().filter(MetaPackResources::isBundled).sorted().toList()) {
                    rows.add(new PackRow(id, ComponentLibrary.getMetaPackManifest(id).packVersion(), null));
                }
                MetaPackStore.list(directory).forEach(entry -> rows.add(new PackRow(entry)));
                return new PackList(rows, ComponentLibrary.getUnavailableMetaPacks(), active);
            });
            unavailable = result.unavailable();
            activePacks = result.activePacks();
            model.clear();
            model.addAll(result.rows());
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).id().equals(selected)) {
                    packs.setSelectedIndex(i);
                    break;
                }
            }
            if (packs.getSelectedIndex() < 0 && !model.isEmpty()) packs.setSelectedIndex(0);
            updateButtons();
        });
    }
    private record PackList(List<PackRow> rows, Map<String, String> unavailable, Set<String> activePacks) { }

    private Entry selectedExternal() {
        PackRow row = packs.getSelectedValue();
        return row == null ? null : row.external();
    }

    static String noteKey(Entry selected, Map<String, String> unavailable) {
        if (selected == null) return "metaPack.ManageNote";
        if (selected.problem() != null) return "metaPack.ManageInvalidNote";
        if ("removed".equals(selected.pending())) return "metaPack.ManageRemovedNote";
        if (selected.pending() != null) return "metaPack.ManagePendingNote";
        if (RetiredSnapshotRemoval.PACK_ID.equals(selected.id())) return "metaPack.ManageOutdatedNote";
        if (unavailable.containsKey(selected.id()) || unavailable.containsKey(selected.file().toString()))
            return "metaPack.ManageUnavailableNote";
        return "metaPack.ManageNote";
    }

    static boolean awaitingActivation(Entry entry, Map<String, String> unavailable, Set<String> activePacks) {
        return entry != null && entry.pending() == null && entry.problem() == null
                && !activePacks.contains(entry.id())
                && !unavailable.containsKey(entry.id()) && !unavailable.containsKey(entry.file().toString());
    }

    static boolean hasPendingRestart(List<Entry> entries, Map<String, String> unavailable, Set<String> activePacks) {
        return entries.stream().anyMatch(entry -> awaitingActivation(entry, unavailable, activePacks)
                || (entry.problem() == null && ("update".equals(entry.pending()) || "remove".equals(entry.pending()))));
    }

    private void updateButtons() {
        Entry selected = selectedExternal();
        String guidance = packs.getSelectedValue() != null && selected == null ? "metaPack.ManageBundledNote"
                : awaitingActivation(selected, unavailable, activePacks) ? "metaPack.ManageActivationNote"
                : noteKey(selected, unavailable);
        note.setText(StudioBundle.message(guidance));
        note.setCaretPosition(0);
        boolean usable = selected != null && selected.problem() == null;
        boolean pending = usable && selected.pending() != null;
        update.setEnabled(usable && !pending); remove.setEnabled(usable && !pending);
        history.setEnabled(usable);
        restore.setEnabled(usable && (!pending || "removed".equals(selected.pending())));
        cancelPending.setEnabled(selected != null && selected.pending() != null && !"removed".equals(selected.pending()));
        boolean restartSupported = ApplicationManager.getApplication().isRestartCapable();
        List<Entry> external = Collections.list(model.elements()).stream().map(PackRow::external).filter(Objects::nonNull).toList();
        boolean restartRequired = restartSupported && hasPendingRestart(external, unavailable, activePacks);
        restartAction.setEnabled(restartRequired);
        StudioUIUtils.setAttentionPulse(getButton(restartAction), restartRequired);
        restartAction.putValue(Action.SHORT_DESCRIPTION,
                StudioBundle.message(restartSupported ? "metaPack.RestartTooltip" : "metaPack.RestartManualTooltip"));
    }
    @Override protected void dispose() {
        StudioUIUtils.setAttentionPulse(getButton(restartAction), false);
        super.dispose();
    }

    private void chooseInstall() {
        MetaPackInstallWorkflow.choose(project, () -> !isDisposed(), installed -> reload(installed.id()),
                () -> close(OK_EXIT_CODE));
    }

    private void chooseUpdate() {
        Entry selected = selectedExternal();
        if (selected == null) return;
        FileChooserDescriptor descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("jar");
        descriptor.setTitle(StudioBundle.message("metaPack.Update"));
        StudioProjectFiles.chooseFilePaths(project, descriptor, files -> {
            if (isDisposed() || project.isDisposed() || files == null || files.isEmpty()) return;
            perform(() -> reviewUpdate(selected, Path.of(files.get(0))));
        });
    }
    private void reviewUpdate(MetaPackStore.Entry selected, Path source) throws Exception {
        Candidate candidate = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () -> MetaPackStore.review(source));
        if (!selected.id().equals(candidate.manifest().id())) throw new IllegalArgumentException(StudioBundle.message("metaPack.WrongId", selected.id()));
        // For the current revision the store can only confirm identical bytes or report a conflict.
        // Recheck the reviewed file and installed digest under the lock before reporting success.
        if (!"removed".equals(selected.pending()) && selected.revision().equals(candidate.manifest().packVersion())) {
            stageUpdate(selected, source, candidate);
            StudioUIUtils.displayIdeaInfoMessage(project, MetaPackInstallWorkflow.unchangedMessage(
                    MetaPackInstaller.Status.ALREADY_INSTALLED, selected.id(), selected.revision()));
            return;
        }
        String review = "removed".equals(selected.pending())
                ? StudioBundle.message("metaPack.ConfirmRestore", selected.id(), candidate.manifest().packVersion())
                : StudioBundle.message("metaPack.ConfirmUpdate", selected.id(), selected.revision(), candidate.manifest().packVersion());
        if (Messages.showYesNoDialog(project, review, StudioBundle.message("metaPack.Update"), Messages.getQuestionIcon()) != Messages.YES) return;
        if ("removed".equals(selected.pending())) {
            MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () ->
                    MetaPackInstaller.install(source, directory, ProgressManager::checkCanceled, candidate));
        } else {
            stageUpdate(selected, source, candidate);
        }
        reload();
    }

    private void stageUpdate(Entry selected, Path source, Candidate candidate) throws Exception {
        MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () -> MetaPackStore.stageUpdate(
                source, selected.file(), directory, ProgressManager::checkCanceled, candidate, selected.sha256()));
    }
    private void remove() {
        Entry selected = selectedExternal();
        if (selected == null) return;
        if (Messages.showYesNoDialog(project, StudioBundle.message("metaPack.ConfirmRemove", selected.id(), selected.revision()),
                StudioBundle.message("metaPack.Remove"), Messages.getWarningIcon()) != Messages.YES) return;
        perform(() -> {
            MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () -> {
                MetaPackStore.stageRemoval(selected.file(), directory, selected.sha256()); return null;
            });
            reload();
        });
    }
    private void cancelPending() {
        Entry selected = selectedExternal();
        if (selected == null) return;
        perform(() -> {
            MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () -> { MetaPackStore.cancel(directory, selected.id()); return null; });
            reload();
        });
    }
    private void showHistory() {
        Entry selected = selectedExternal();
        if (selected == null) return;
        perform(() -> {
            String active = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Loading"),
                    () -> activePacks.contains(selected.id())
                            ? ComponentLibrary.getMetaPackManifest(selected.id()).packVersion() : null);
            DefaultListModel<RetainedRevision> revisions = new DefaultListModel<>();
            loadHistory(selected.id(), revisions);
            JBList<RetainedRevision> list = new JBList<>(revisions);
            list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            list.getEmptyText().setText(StudioBundle.message("metaPack.NoHistory"));
            list.getAccessibleContext().setAccessibleName(StudioBundle.message("metaPack.History"));
            DateFormat dates = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT);
            DefaultListCellRenderer renderer = new DefaultListCellRenderer();
            list.setCellRenderer((owner, revision, index, selectedRow, focus) ->
                    renderer.getListCellRendererComponent(owner, StudioBundle.message("metaPack.HistoryRow",
                            revision.revision(), dates.format(new Date(revision.retainedAt().toMillis()))),
                            index, selectedRow, focus));
            boolean pending = selected.pending() != null && !"removed".equals(selected.pending());
            StudioDialogWrapper dialog = new StudioDialogWrapper(project, false) {
                {
                    setTitle(StudioBundle.message("metaPack.HistoryTitle", selected.id()));
                    setOKButtonText(StudioBundle.message("metaPack.Close"));
                    init();
                }
                @Override protected Action @NotNull [] createActions() { return new Action[]{getOKAction()}; }

                @Override protected JComponent createStudioContent() {
                    JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
                    JPanel status = new JPanel(new GridLayout(0, 1));
                    status.add(new JBLabel(StudioBundle.message("metaPack.HistoryActive",
                            active == null ? StudioBundle.message("metaPack.HistoryNone") : active)));
                    if (pending) status.add(new JBLabel(StudioBundle.message("metaPack.Pending." + selected.pending())));
                    panel.add(status, BorderLayout.NORTH);
                    JBScrollPane scroll = new JBScrollPane(list);
                    scroll.setPreferredSize(JBUI.size(460, 200));
                    panel.add(scroll, BorderLayout.CENTER);
                    JButton forget = button("metaPack.HistoryRemove", () -> removeHistoryRevision(
                            panel, selected.id(), active, list.getSelectedValue(), revisions));
                    forget.setEnabled(false);
                    list.addListSelectionListener(event -> {
                        RetainedRevision revision = list.getSelectedValue();
                        forget.setEnabled(!pending && revision != null && !Objects.equals(active, revision.revision())
                                && ("removed".equals(selected.pending()) || !selected.revision().equals(revision.revision())));
                    });
                    JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING));
                    actions.add(forget);
                    panel.add(actions, BorderLayout.SOUTH);
                    return panel;
                }
            };
            dialog.show();
            reload();
        });
    }

    private void loadHistory(String id, DefaultListModel<RetainedRevision> revisions) throws Exception {
        List<RetainedRevision> retained = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Loading"),
                () -> MetaPackStore.retainedRevisions(directory, id));
        revisions.clear();
        retained.forEach(revisions::addElement);
    }

    private void removeHistoryRevision(Component parent, String id, String active, RetainedRevision revision,
                                       DefaultListModel<RetainedRevision> revisions) {
        if (revision == null || project.isDisposed()) return;
        if (Messages.showYesNoDialog(parent, StudioBundle.message("metaPack.HistoryConfirmRemove", id, revision.revision()),
                StudioBundle.message("metaPack.HistoryRemove"), Messages.getWarningIcon()) != Messages.YES) return;
        perform(() -> {
            MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () -> {
                MetaPackStore.removeRetainedRevision(directory, id, revision, active);
                return null;
            });
            revisions.removeElement(revision);
        });
    }

    private record Previous(String label, Path file) { @Override public @NotNull String toString() { return label; } }
    private void restore() {
        Entry selected = selectedExternal();
        if (selected == null) return;
        perform(() -> {
            List<Previous> previous = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Loading"), () -> {
                ArrayList<Previous> result = new ArrayList<>();
                for (Path file : MetaPackStore.history(directory, selected.id())) {
                    MetaPackManifest manifest = MetaPackStore.manifest(file);
                    if ("removed".equals(selected.pending()) || !manifest.packVersion().equals(selected.revision())) result.add(new Previous(manifest.packVersion(), file));
                }
                return result;
            });
            if (previous.isEmpty()) {
                Messages.showInfoMessage(project, StudioBundle.message("metaPack.NoHistory"), StudioBundle.message("metaPack.Restore")); return;
            }
            JBList<Previous> choices = new JBList<>(previous); choices.setSelectedIndex(0);
            StudioDialogWrapper picker = new StudioDialogWrapper(project, true) {
                { setTitle(StudioBundle.message("metaPack.Restore")); init(); }
                @Override protected JComponent createStudioContent() { return new JBScrollPane(choices); }
            };
            if (picker.showAndGet() && choices.getSelectedValue() != null) reviewUpdate(selected, choices.getSelectedValue().file());
        });
    }
    private static JButton button(String key, Runnable action) {
        JButton button = new JButton(StudioBundle.message(key)); button.addActionListener(event -> action.run()); return button;
    }
    @FunctionalInterface private interface Work { void run() throws Exception; }
    private void perform(Work work) {
        try { work.run(); }
        catch (ProcessCanceledException cancelled) { throw cancelled; }
        catch (Exception e) { Messages.showErrorDialog(project, MetaPackInstallWorkflow.failureMessage(e), StudioBundle.message("metaPack.Manage")); }
    }
}
