package org.ikasan.studio.intellij.configuration;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.table.AbstractTableModel;
import org.ikasan.studio.core.configuration.LocalConfigurationImport;
import org.ikasan.studio.core.configuration.LocalConfigurationImport.Candidate;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.OverrideKey;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Status;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview.Use;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;
import org.ikasan.studio.intellij.project.ImportDialogWrapper;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.jetbrains.annotations.NotNull;

/** Only shown for a staged module file with a matching test resource. No test values are rendered. */
final class LocalOverridesPanel extends JPanel {
    record Option(Candidate file, LocalConfigurationImport local, PropertyPlaceholderReview review,
                  long supplied, String error) {
        boolean usable() { return local != null; }
        boolean changesModule() {
            return usable() && review.overrides().stream()
                    .anyMatch(key -> key.changesValue() && "module.name".equals(key.declaration().property()));
        }
    }

    private final Project project;
    private final JBCheckBox use = new JBCheckBox();
    private final ComboBox<String> files = new ComboBox<>();
    private final JBLabel summary = new JBLabel();
    private final JBLabel order = new JBLabel();
    private final JButton keys = new JButton(StudioBundle.message("environment.local.keys"));
    private final Runnable changed;
    private List<Option> options = List.of();
    private boolean updating;
    private String setName;

    LocalOverridesPanel(Project project, Runnable changed) {
        super(new BorderLayout(0, JBUI.scale(3)));
        this.project = project;
        this.changed = changed;
        files.getAccessibleContext().setAccessibleName(StudioBundle.message("environment.local.source"));
        JPanel choice = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        choice.add(use, BorderLayout.WEST);
        choice.add(files, BorderLayout.SOUTH);
        choice.add(keys, BorderLayout.EAST);
        add(choice, BorderLayout.NORTH);
        add(summary, BorderLayout.CENTER);
        add(order, BorderLayout.SOUTH);
        setVisible(false);
        use.addActionListener(event -> selectionChanged());
        files.addActionListener(event -> selectionChanged());
        keys.addActionListener(event -> keysDialog().show());
    }

    /** Run off the EDT. A malformed optional fixture must not prevent a plain module import. */
    static List<Option> inspect(Path root, List<Candidate> candidates, List<Option> previous, String module,
                                String generated, PropertyPlaceholderReview plain) {
        List<Option> options = new ArrayList<>();
        for (Candidate file : candidates) {
            try {
                LocalConfigurationImport local = previous.stream().filter(o -> o.file().equals(file) && o.usable())
                        .map(Option::local).findFirst().orElse(null);
                if (local == null) local = LocalConfigurationImport.preview(root, file);
                PropertyPlaceholderReview review = local.inspect(module, generated);
                options.add(option(file, local, review, plain));
            } catch (IOException | IllegalArgumentException problem) {
                options.add(new Option(file, null, null, 0, problem.getMessage()));
            }
        }
        return List.copyOf(options);
    }

    private static Option option(Candidate file, LocalConfigurationImport local, PropertyPlaceholderReview review,
                                 PropertyPlaceholderReview plain) {
        Set<String> suppliedByTest = review.overrides().stream().map(OverrideKey::declaration)
                .filter(use -> use.file().equals(file.source())).map(Use::property).collect(Collectors.toSet());
        long supplied = plain.references().stream().filter(ref -> ref.status() == Status.MISSING)
                .filter(ref -> suppliedByTest.contains(ref.key())).count();
        return new Option(file, local, review, supplied, null);
    }

    List<Option> options() { return options; }
    String setName() { return setName; }

    void present(List<Option> choices) {
        boolean fresh = options.isEmpty();
        int selected = files.getSelectedIndex();
        options = choices;
        updating = true;
        try {
            files.removeAllItems();
            setVisible(!choices.isEmpty());
            if (choices.isEmpty()) {
                use.setSelected(false);
                return;
            }
            for (Option option : choices) files.addItem(option.file().source());
            if (fresh) {
                Set<String> names = project.getService(IkasanRunConfigurationService.class).savedConfigurationSets().stream()
                        .map(ConfigurationSet::name).collect(Collectors.toSet());
                String baseName = StudioProjectFiles.layout(project) == null ? "Local" : "local";
                setName = baseName;
                for (int n = 2; names.contains(setName); n++) setName = baseName + " " + n;
                use.setText(StudioBundle.message("environment.local.create", setName));
                // A test application.properties can be a completely different test fixture.
                List<Option> matches = choices.stream().filter(o -> o.usable() && o.supplied() > 0).toList();
                selected = matches.size() == 1 ? choices.indexOf(matches.get(0)) : 0;
                use.setSelected(matches.size() == 1 && !matches.get(0).changesModule());
            }
            files.setSelectedIndex(selected);
        } finally {
            updating = false;
        }
        refresh();
    }

    private void selectionChanged() {
        if (updating || options.isEmpty()) return;
        refresh();
        changed.run();
    }

    private Option current() { return options.get(files.getSelectedIndex()); }

    Option selected() {
        return !options.isEmpty() && use.isSelected() && current().usable() ? current() : null;
    }

    void updateLocal(String text, PropertyPlaceholderReview review, PropertyPlaceholderReview plain) {
        Option current = current();
        List<Option> revised = new ArrayList<>(options);
        revised.set(files.getSelectedIndex(), option(current.file(), current.local().withText(text), review, plain));
        options = List.copyOf(revised);
        refresh();
    }

    private void refresh() {
        Option option = current();
        use.setEnabled(option.usable());
        if (!option.usable()) use.setSelected(false);
        keys.setEnabled(option.usable() && !option.review().overrides().isEmpty());
        files.setToolTipText(option.file().source());
        summary.setText(option.changesModule() ? StudioBundle.message("environment.local.identity")
                : option.usable() ? StudioBundle.message("environment.local.summary", option.supplied(),
                option.review().overrides().stream().filter(key -> key.replaces() != null).count())
                : StudioBundle.message("environment.local.invalid", option.error()));
        summary.setToolTipText(summary.getText());
        order.setText(selected() == null ? StudioBundle.message("environment.local.off") :
                StudioBundle.message(option.local().hasExecutionOverrides() ? "environment.local.last" : "environment.local.copy"));
        order.setToolTipText(order.getText());
    }

    private static String location(Use use) {
        return use.file() + ":" + use.line();
    }

    ImportDialogWrapper keysDialog() {
        List<OverrideKey> rows = current().review().overrides();
        return new ImportDialogWrapper(project, this) {
            {
                setTitle(StudioBundle.message("environment.local.keys"));
                setOKButtonText(StudioBundle.message("environment.local.close"));
                init();
            }

            @Override protected JComponent createStudioContent() {
                JBTable table = new JBTable(new AbstractTableModel() {
                    private final String[] columns = {StudioBundle.message("environment.placeholders.key"),
                            StudioBundle.message("environment.local.location"), StudioBundle.message("environment.local.replaces")};

                    @Override public int getRowCount() { return rows.size(); }
                    @Override public int getColumnCount() { return columns.length; }
                    @Override public String getColumnName(int column) { return columns[column]; }
                    @Override public Object getValueAt(int row, int column) {
                        OverrideKey key = rows.get(row);
                        return switch (column) {
                            case 0 -> key.declaration().property();
                            case 1 -> location(key.declaration());
                            default -> key.replaces() == null ? "" : location(key.replaces());
                        };
                    }
                });
                table.setAutoCreateRowSorter(true);
                table.getAccessibleContext().setAccessibleName(StudioBundle.message("environment.local.keys"));
                table.getColumnModel().getColumn(0).setPreferredWidth(JBUI.scale(270));
                table.getColumnModel().getColumn(1).setPreferredWidth(JBUI.scale(340));
                table.getColumnModel().getColumn(2).setPreferredWidth(JBUI.scale(220));
                JBScrollPane scroll = new JBScrollPane(table);
                scroll.setPreferredSize(JBUI.size(850, 380));
                return scroll;
            }

            @Override protected Action @NotNull [] createActions() {
                return new Action[]{ getOKAction() };
            }
        };
    }
}
