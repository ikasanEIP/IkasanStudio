package org.ikasan.studio.intellij.configuration;

import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Component;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.table.AbstractTableModel;
import org.ikasan.studio.core.configuration.GeneratedPropertiesComparison.Property;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;

final class GeneratedPropertiesComparisonDialog extends StudioDialogWrapper {
    private final List<Property> properties;
    private final List<String> values;
    private final boolean[] included;
    private final JBTable table;

    GeneratedPropertiesComparisonDialog(Project project, Component parent, List<Property> properties) {
        super(project, parent, true, IdeModalityType.IDE);
        this.properties = properties;
        values = new ArrayList<>(properties.size());
        included = new boolean[properties.size()];
        for (int index = 0; index < properties.size(); index++) {
            Property property = properties.get(index);
            values.add(property.sourceValue());
            included[index] = property.isNew();
        }
        table = new JBTable(new PropertiesModel());
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(4).setMaxWidth(JBUI.scale(85));
        table.getAccessibleContext().setAccessibleName(StudioBundle.message("environment.generatedComparison"));
        setTitle(StudioBundle.message("environment.generatedComparison"));
        setOKButtonText(StudioBundle.message("environment.applySelection"));
        init();
    }

    @Override protected JComponent createStudioContent() {
        JPanel content = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        content.add(new JBLabel(StudioBundle.message("environment.generatedComparisonHelp")), BorderLayout.NORTH);
        content.add(new JBScrollPane(table), BorderLayout.CENTER);
        content.setPreferredSize(JBUI.size(860, 420));
        return content;
    }

    @Override protected void doOKAction() {
        if (table.isEditing() && !table.getCellEditor().stopCellEditing()) return;
        super.doOKAction();
    }

    Map<String, String> selectedValues() {
        Map<String, String> result = new LinkedHashMap<>();
        for (int index = 0; index < properties.size(); index++) {
            if (included[index]) result.put(properties.get(index).key(), values.get(index));
        }
        return result;
    }

    private final class PropertiesModel extends AbstractTableModel {
        private final String[] columns = {"key", "importValue", "generatedValue", "status", "include"};

        @Override public int getRowCount() { return properties.size(); }
        @Override public int getColumnCount() { return columns.length; }
        @Override public String getColumnName(int column) {
            return StudioBundle.message("environment.property." + columns[column]);
        }
        @Override public Class<?> getColumnClass(int column) { return column == 4 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int column) { return column == 1 || column == 4; }

        @Override public Object getValueAt(int row, int column) {
            Property property = properties.get(row);
            String value = values.get(row);
            return switch (column) {
                case 0 -> property.key();
                case 1 -> value;
                case 2 -> property.generatedValue();
                case 3 -> StudioBundle.message(property.isNew() ? "environment.property.new"
                        : value.equals(property.generatedValue()) ? "environment.property.same" : "environment.property.override");
                default -> included[row];
            };
        }

        @Override public void setValueAt(Object value, int row, int column) {
            if (column == 1) {
                String edited = (String) value;
                if (edited.equals(values.get(row))) return;
                values.set(row, edited);
                included[row] = true;
            } else if (column == 4) {
                included[row] = Boolean.TRUE.equals(value);
            }
            fireTableRowsUpdated(row, row);
        }
    }
}
