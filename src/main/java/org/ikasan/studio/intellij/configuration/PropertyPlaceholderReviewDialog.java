package org.ikasan.studio.intellij.configuration;

import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import org.ikasan.studio.core.configuration.LocalConfigurationImport;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Reference;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Status;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Use;
import org.ikasan.studio.intellij.configuration.ImportEnvironmentPropertiesDialog.CheckedProperties;
import org.ikasan.studio.intellij.project.ImportDialogWrapper;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;

/** An isolated edit of the staged destination. Only the parent import can write project files. */
final class PropertyPlaceholderReviewDialog extends ImportDialogWrapper {
    private final Project project;
    private final String generated;
    private final String module;
    private final LocalConfigurationImport local;
    private final boolean importing;
    private String text;
    private PropertyPlaceholderReview review;
    private final Map<String, String> additions = new HashMap<>();
    private Map<String, String> matches = Map.of();
    private final Set<String> fromFile = new HashSet<>();
    private List<Reference> rows = List.of();
    private final References model = new References();
    private final JBTable table = new JBTable(model);
    private final JBTextArea locations = new JBTextArea(3, 60);
    private final JBCheckBox showAll = new JBCheckBox(StudioBundle.message("environment.placeholders.showAll"));
    private final JBCheckBox runtime = new JBCheckBox(StudioBundle.message("environment.placeholders.runtime"));
    private final JButton load = new JButton(StudioBundle.message("environment.placeholders.load"));
    private final JBLabel matchSummary = new JBLabel();
    private int lookupRequest;

    PropertyPlaceholderReviewDialog(Project project, Component parent, String text, String generated,
                                    PropertyPlaceholderReview review, boolean importing, boolean deferred) {
        this(project, parent, text, generated, review, importing, deferred, null);
    }

    PropertyPlaceholderReviewDialog(Project project, Component parent, String text, String generated,
                                    PropertyPlaceholderReview review, boolean importing, boolean deferred,
                                    LocalConfigurationImport local) {
        super(project, parent);
        this.project = project;
        this.module = text;
        this.local = local;
        this.text = local == null ? text : local.text();
        this.generated = generated;
        this.review = review;
        this.importing = importing;
        table.setAutoCreateRowSorter(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setShowGrid(false);
        table.putClientProperty("terminateEditOnFocusLost", Boolean.TRUE);
        table.getColumnModel().getColumn(0).setPreferredWidth(JBUI.scale(240));
        table.getColumnModel().getColumn(1).setPreferredWidth(JBUI.scale(150));
        table.getColumnModel().getColumn(2).setPreferredWidth(JBUI.scale(220));
        table.getColumnModel().getColumn(3).setMaxWidth(JBUI.scale(96));
        table.getAccessibleContext().setAccessibleName(StudioBundle.message("environment.placeholders.title"));
        table.getSelectionModel().addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) showLocations();
        });
        showAll.setSelected(review.outstanding() == 0);
        showAll.addActionListener(event -> refresh());
        runtime.setSelected(deferred);
        load.addActionListener(event -> chooseValues());
        setTitle(StudioBundle.message("environment.placeholders.title"));
        setOKButtonText(StudioBundle.message(importing ? "environment.import" : "environment.placeholders.apply"));
        init();
        refresh();
    }

    @Override protected JComponent createStudioContent() {
        JPanel content = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        JPanel header = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JBTextArea help = new JBTextArea(StudioBundle.message(local == null ? "environment.placeholders.help"
                : "environment.local.help"), 3, 64);
        help.setEditable(false);
        help.setOpaque(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        header.add(help, BorderLayout.NORTH);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(6), 0));
        actions.add(showAll);
        actions.add(load);
        header.add(actions, BorderLayout.WEST);
        header.add(matchSummary, BorderLayout.CENTER);
        content.add(header, BorderLayout.NORTH);
        content.add(new JBScrollPane(table), BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        JBLabel label = new JBLabel(StudioBundle.message("environment.placeholders.uses"));
        label.setLabelFor(locations);
        locations.setEditable(false);
        locations.setLineWrap(true);
        locations.setWrapStyleWord(true);
        footer.add(label, BorderLayout.NORTH);
        footer.add(new JBScrollPane(locations), BorderLayout.CENTER);
        footer.add(runtime, BorderLayout.SOUTH);
        content.add(footer, BorderLayout.SOUTH);
        content.setPreferredSize(JBUI.size(820, 460));
        return content;
    }

    private void refresh() {
        table.clearSelection();
        rows = showAll.isSelected() ? review.references() : review.references().stream().filter(Reference::needsReview).toList();
        model.fireTableDataChanged();
        showAll.setEnabled(review.outstanding() > 0 && review.outstanding() < review.references().size());
        load.setEnabled(review.hasMissing());
        runtime.setVisible(review.outstanding() > 0);
        if (rows.isEmpty()) locations.setText("");
        else table.setRowSelectionInterval(0, 0);
    }

    private void showLocations() {
        int row = table.getSelectedRow();
        if (row < 0) return;
        Reference selected = rows.get(table.convertRowIndexToModel(row));
        String hint = switch (selected.status()) {
            case CYCLE -> StudioBundle.message("environment.placeholders.cycleHelp") + "\n";
            case CHECK -> StudioBundle.message("environment.placeholders.expressionHelp") + "\n";
            default -> "";
        };
        Use definition = review.definition(selected.key());
        String supplied = definition == null ? "" : StudioBundle.message("environment.local.supplied",
                definition.file(), Integer.toString(definition.line())) + "\n";
        locations.setText(hint + supplied + selected.uses().stream().map(use -> use.file() + ":" + use.line() + "   " + use.property())
                .collect(Collectors.joining("\n")));
        locations.setCaretPosition(0);
    }

    private void chooseValues() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        int request = ++lookupRequest;
        PropertyPlaceholderReview current = review;
        StudioProjectFiles.chooseFileAndReadProperties(project,
                new FileChooserDescriptor(true, false, false, false, false, false)
                        .withFileFilter(file -> file.getName().endsWith(".properties"))
                        .withTitle(StudioBundle.message("environment.placeholders.load")), result -> {
                    if (isDisposed() || project.isDisposed() || request != lookupRequest || current != review) return;
                    if (result.content() == null) { setErrorText(result.errorMessage()); return; }
                    loadValues(result.path(), result.content());
                });
    }

    void loadValues(String source, String contents) {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        PropertyPlaceholderReview current = review;
        Map<String, String> values = ImportEnvironmentPropertiesDialog.background(project, getContentPane(),
                () -> current.matchingValues(contents));
        if (values == null || current != review || isDisposed()) return;
        // Keep previous choices as explicit edits. Only the currently selected file supplies new suggestions.
        matches = values;
        fromFile.clear();
        int separator = Math.max(source.lastIndexOf('/'), source.lastIndexOf('\\'));
        matchSummary.setText(StudioBundle.message("environment.placeholders.matches", matches.size(), source.substring(separator + 1)));
        matchSummary.setToolTipText(source);
        setErrorText(null);
        refresh();
    }

    String text() { return text; }
    PropertyPlaceholderReview review() { return review; }
    boolean leaveForRuntime() { return runtime.isSelected(); }

    @Override protected void doOKAction() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        if (!additions.isEmpty()) {
            Map<String, String> selected = Map.copyOf(additions);
            String pending = text;
            PropertyPlaceholderReview current = review;
            CheckedProperties checked = ImportEnvironmentPropertiesDialog.background(project, getContentPane(), () -> {
                String updated = current.addValues(pending, selected);
                return new CheckedProperties(updated, local == null ? PropertyPlaceholderReview.inspect(updated, generated)
                        : local.withText(updated).inspect(module, generated));
            });
            if (checked == null || current != review || isDisposed()) return;
            // A chosen value can itself contain a placeholder. A previous decision cannot cover new findings.
            Set<Reference> previous = Set.copyOf(review.references());
            if (checked.review().references().stream().anyMatch(ref -> ref.needsReview() && !previous.contains(ref))) {
                runtime.setSelected(false);
            }
            text = checked.text();
            review = checked.review();
            additions.clear();
            fromFile.clear();
            matches = Map.of();
            matchSummary.setText("");
            matchSummary.setToolTipText(null);
        }
        if (importing && review.outstanding() > 0 && !runtime.isSelected()) {
            refresh();
            setErrorText(StudioBundle.message("environment.placeholders.remaining", review.outstanding()));
            return;
        }
        super.doOKAction();
    }

    private static String statusLabel(Status status) {
        return switch (status) {
            case MISSING -> StudioBundle.message("environment.placeholders.MISSING");
            case CYCLE -> StudioBundle.message("environment.placeholders.CYCLE");
            case CHECK -> StudioBundle.message("environment.placeholders.CHECK");
            case DEFAULT -> StudioBundle.message("environment.placeholders.DEFAULT");
            case LOCAL -> StudioBundle.message("environment.placeholders.LOCAL");
            case GENERATED -> StudioBundle.message("environment.placeholders.GENERATED");
            case OVERRIDE -> StudioBundle.message("environment.placeholders.OVERRIDE");
        };
    }

    private final class References extends AbstractTableModel {
        private final String[] columns = {
                StudioBundle.message("environment.placeholders.key"),
                StudioBundle.message("environment.placeholders.status"),
                StudioBundle.message("environment.placeholders.value"),
                StudioBundle.message("environment.placeholders.useFile")
        };

        @Override public int getRowCount() { return rows.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) {
            return columns[column];
        }
        @Override public Class<?> getColumnClass(int column) { return column == 3 ? Boolean.class : String.class; }

        @Override public boolean isCellEditable(int row, int column) {
            Reference ref = rows.get(row);
            if (ref.status() != Status.MISSING) return false;
            return column == 2 || column == 3 && matches.containsKey(ref.key())
                    && (!additions.containsKey(ref.key()) || fromFile.contains(ref.key()));
        }

        @Override public Object getValueAt(int row, int column) {
            Reference ref = rows.get(row);
            boolean missing = ref.status() == Status.MISSING;
            return switch (column) {
                case 0 -> ref.key();
                case 1 -> {
                    if (missing && additions.containsKey(ref.key())) yield StudioBundle.message("environment.placeholders.added");
                    if (missing && matches.containsKey(ref.key())) yield StudioBundle.message("environment.placeholders.available");
                    yield statusLabel(ref.status());
                }
                case 2 -> missing ? additions.getOrDefault(ref.key(), "") : "";
                default -> missing && fromFile.contains(ref.key());
            };
        }

        @Override public void setValueAt(Object value, int row, int column) {
            if (!isCellEditable(row, column)) return;
            String key = rows.get(row).key();
            if (column == 3 && Boolean.TRUE.equals(value)) {
                fromFile.add(key);
                additions.put(key, matches.get(key));
            } else {
                fromFile.remove(key);
                if (column == 2 && value instanceof String entered && !entered.isEmpty()) additions.put(key, entered);
                else additions.remove(key);
            }
            fireTableRowsUpdated(row, row);
        }
    }
}
