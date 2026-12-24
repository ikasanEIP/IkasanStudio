package org.ikasan.studio.ui.component.properties;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBTextField;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;
import org.ikasan.studio.core.model.ikasan.instance.ExceptionResolution;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.metapack.model.ExceptionActionMeta;
import org.ikasan.studio.core.metapack.model.ExceptionResolverMeta;
import org.ikasan.studio.ui.StudioBundle;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import java.awt.Dimension;
import java.awt.FontMetrics;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Encapsulates the UI component functionality e.g. Label and appropriate editor box for a property,
 * including validation and subsequent value access.
 */
public class ExceptionResolutionEditBox {
    private final Project project;
    ExceptionResolverMeta exceptionResolverMeta;
    private final ExceptionResolutionPanel resolutionPanel;
    private final JLabel exceptionTitleField;
    private final ComboBox<String> exceptionJComboBox;
    private final JBTextField causeField = new JBTextField();
    private final JBCheckBox directCauseOnly = new JBCheckBox(StudioBundle.message("label.DirectCauseOnly"));
    private final JLabel actionTitleField;
    private String currentAction = null;
    private final ComboBox<String> actionJComboBox;
    private List<ComponentPropertyEditRow> componentPropertyEditRowList = new ArrayList<>();
    private final boolean componentInitialisation;
    private final ExceptionResolution exceptionResolution;

    public ExceptionResolutionEditBox(Project project, ExceptionResolverMeta exceptionResolverMeta, ExceptionResolutionPanel resolutionPanel, ExceptionResolution exceptionResolution, boolean componentInitialisation) {
        this.project = project;
        this.exceptionResolverMeta = exceptionResolverMeta;
        this.resolutionPanel = resolutionPanel;
        this.exceptionResolution = exceptionResolution;
        this.componentInitialisation = componentInitialisation;

        this.actionTitleField = new JLabel(StudioBundle.message("label.Action"));

        List<String> currentExceptions = exceptionResolverMeta.getExceptionsCaught();
        String[] exceptions = currentExceptions.toArray(new String[0]);
        String[] actions = exceptionResolverMeta.getActionList().stream()
                .map(ExceptionActionMeta::getActionName)
                .toArray(String[]::new);

        this.actionJComboBox = new ComboBox<>(actions);
        this.exceptionJComboBox = new ComboBox<>(exceptions);
        // Unlike a plain Swing JComboBox, IntelliJ's ComboBox does not size itself to its widest item (e.g.
        // "org.ikasan.spec.component.transformation.TransformationException.class") - it defaults to a modest
        // fixed width regardless of content, which is why this dropdown's own longer entries used to render
        // truncated until the containing PropertiesPopupDialogue was dragged wider by hand. Sizing it explicitly
        // here means DialogWrapper's own pack() (which sizes the dialog from its content's preferred size) gets
        // it right the first time, with no user resizing needed.
        widenToFitContents(exceptionJComboBox, exceptions);

        this.exceptionJComboBox.setEditable(true);
        this.exceptionTitleField = new JLabel(StudioBundle.message("label.Exception"));
        if (exceptionResolution.getExceptionsCaught() != null) {
            // There might be a bespoke exception already set
            exceptionJComboBox.setSelectedItem(exceptionResolution.getExceptionsCaught());
        }
        if (exceptionResolverMeta.isSupportsExceptionCauses()) {
            causeField.getEmptyText().setText(StudioBundle.message("label.ExceptionCauseExample"));
            causeField.setToolTipText(StudioBundle.message("message.ExceptionCauseHelp"));
            causeField.setText(exceptionResolution.getCauseClass());
            directCauseOnly.setSelected(exceptionResolution.isDirectCauseOnly());
            directCauseOnly.setEnabled(!causeField.getText().isBlank());
            causeField.getDocument().addDocumentListener(new DocumentAdapter() {
                @Override protected void textChanged(DocumentEvent event) {
                    directCauseOnly.setEnabled(!causeField.getText().isBlank());
                }
            });
        }

        // Setup the box for update if they already exist
        if (exceptionResolution.getTheAction() != null) {
            currentAction = exceptionResolution.getTheAction();
            actionJComboBox.setSelectedItem(currentAction);
            if (exceptionResolution.getComponentProperties() != null) {
                componentPropertyEditRowList = new ArrayList<>();
                for (ComponentProperty property : exceptionResolution.getComponentProperties().values()) {
                    ComponentPropertyEditRow actionParam = new ComponentPropertyEditRow(project, property, this.componentInitialisation);
                    componentPropertyEditRowList.add(actionParam);
                }
            }
        }
        
        actionJComboBox.addActionListener (e ->
            setNewActionParams()
        );
    }

    /**
     * Once the action has been chosen, need to determine if there are new params for the action, if so add them and redraw.
     */
    private void setNewActionParams() {
        String actionSelected = (String)actionJComboBox.getSelectedItem();
        if (actionSelected != null && ! actionSelected.equals(currentAction)) {
            currentAction = (String)actionJComboBox.getSelectedItem();
            componentPropertyEditRowList = new ArrayList<>();
            ExceptionActionMeta exceptionActionMeta = exceptionResolverMeta.getExceptionActionWithName(currentAction);

            if (exceptionActionMeta != null) {
                for (ComponentPropertyMeta propertyMeta : exceptionActionMeta.getActionProperties().values()) {
                    if (!propertyMeta.isVoid()) {
                        ComponentProperty newActionProperty = new ComponentProperty(propertyMeta);
                        ComponentPropertyEditRow actionParam = new ComponentPropertyEditRow(project, newActionProperty, this.componentInitialisation);
                        componentPropertyEditRowList.add(actionParam);
                    }
                }
            }
            resolutionPanel.populatePropertiesEditorPanel();
            resolutionPanel.redrawPanel();
        }
    }

    /**
     * Usually the final step of edit, update the original value object with the entered data
     */
    public void updateValueObjectWithEnteredValues() {
        exceptionResolution.setExceptionsCaught(selectedException());
        exceptionResolution.setCauseClass(selectedCause());
        exceptionResolution.setDirectCauseOnly(matchesDirectCauseOnly());
        exceptionResolution.setTheAction((String)actionJComboBox.getSelectedItem());
        Map<String, ComponentProperty> properties = new LinkedHashMap<>();
        for (ComponentPropertyEditRow row : componentPropertyEditRowList) {
            ComponentProperty property = row.updateValueObjectWithEnteredValues();
            properties.put(property.getMeta().getPropertyName(), property);
        }
        exceptionResolution.setComponentProperties(properties);
    }

    /**
     * Determine if the edit box has values in all mandatory fields.
     * @return true if the editbox has a non-whitespace / real value.
     */
    public boolean editBoxHasValue() {
        boolean hasValue = false;

        String selectedException = selectedException();
        String selectedAction = (String)actionJComboBox.getSelectedItem();
        if (selectedException != null && ! selectedException.isEmpty() &&
            selectedAction != null && ! selectedAction.isEmpty()) {
            if (componentPropertyEditRowList.isEmpty()) {
                hasValue = true;
            } else {

                // Either all mandatory fields have value, or at least 1 non-mandatory field has value
                boolean nonMandatoryHasValue = false;
                boolean hasNonMandatory = false;
                boolean mandatoryHasValue = true;
                for(ComponentPropertyEditRow editBox : componentPropertyEditRowList) {
                    if (!editBox.isMandatory()) {
                        hasNonMandatory = true ;
                    }
                    if (editBox.isMandatory() && !editBox.editBoxHasValue()) {
                        mandatoryHasValue = false;
                        break;
                    } else if (editBox.editBoxHasValue() && !editBox.isMandatory()) {
                        nonMandatoryHasValue = true;
                    }
                }
                if (mandatoryHasValue || (hasNonMandatory && nonMandatoryHasValue)) {
                    hasValue = true;
                }
            }
        }
        return hasValue;
    }

    /**
     * Determine if the data entered differs from the value object (ikasanExceptionResolution)
     * @return true if the property has been altered
     */
    public boolean propertyValueHasChanged() {
        boolean hasChanged = false;

        String selectedException = selectedException();
        String selectedAction = (String) actionJComboBox.getSelectedItem();

        if (editBoxHasValue() && selectedAction != null && selectedException != null) {
            if (!selectedException.equals(exceptionResolution.getExceptionsCaught()) ||
                    !Objects.equals(selectedCause(), exceptionResolution.getCauseClass()) ||
                    matchesDirectCauseOnly() != exceptionResolution.isDirectCauseOnly() ||
                    !selectedAction.equals(exceptionResolution.getTheAction())) {
                hasChanged = true;
            } else {
                // Check to see if the values of any action params has changed
                for (ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
                    if (componentPropertyEditRow.propertyValueHasChanged()) {
                        hasChanged = true;
                        break;
                    }
                }
            }
        } else if (exceptionResolution.getExceptionsCaught() != null || exceptionResolution.getTheAction() != null){
            hasChanged = true;
        }
        return hasChanged;
    }

    public String getAction() {
        return (String)actionJComboBox.getSelectedItem();
    }

    public List<ComponentPropertyEditRow> getActionParamsEditBoxList() {
        return componentPropertyEditRowList;
    }

    /**
     * Validate the selected values
     * @return a non-empty ValidationInfo list if there are validation errors
     */
    protected List<ValidationInfo> doValidateAll() {
        List<ValidationInfo> result = new ArrayList<>();
        String exception = selectedException();
        String cause = selectedCause();
        if (!ExceptionResolution.isClassLiteral(exception)) {
            result.add(new ValidationInfo(StudioBundle.message("message.AValidExceptionMustBeSet"), exceptionJComboBox));
        } else if (cause != null && !ExceptionResolution.isClassLiteral(cause)) {
            result.add(new ValidationInfo(StudioBundle.message("message.InvalidExceptionCause"), causeField));
        } else if (resolutionPanel.hasExceptionAlreadyBeenConfigured(
                ExceptionResolution.ruleKey(exception, cause, matchesDirectCauseOnly()))) {
            result.add(new ValidationInfo(StudioBundle.message("message.TheExceptionAlreadyHasAnAssignedAction",
                    ruleLabel(exception, cause, matchesDirectCauseOnly()))));
        } else if (actionJComboBox.getSelectedItem() == null) {
            result.add(new ValidationInfo(StudioBundle.message("message.AnActionMustBeChosen")));
        } else if (!ExceptionResolverMeta.isValidAction((String) actionJComboBox.getSelectedItem())) {
            result.add(new ValidationInfo(StudioBundle.message("message.TheActionIsNotRecognised", actionJComboBox.getSelectedItem())));
        } else {
            // By now the action params should have been set (if there are any)
            if (!componentPropertyEditRowList.isEmpty()) {
                for (ComponentPropertyEditRow param : componentPropertyEditRowList) {
                    result.addAll(param.doValidateAll());
                }
            }
        }
        return  result;
    }

    private static String classLiteral(String value) {
        if (value == null || value.isBlank()) return null;
        String name = value.strip();
        return name.endsWith(".class") ? name : name + ".class";
    }

    private String selectedException() {
        return classLiteral((String) exceptionJComboBox.getEditor().getItem());
    }

    private String selectedCause() {
        return exceptionResolverMeta.isSupportsExceptionCauses() ? classLiteral(causeField.getText()) : null;
    }

    private boolean matchesDirectCauseOnly() {
        return selectedCause() != null && directCauseOnly.isSelected();
    }

    static String ruleLabel(ExceptionResolution rule) {
        return ruleLabel(rule.getExceptionsCaught(), rule.getCauseClass(), rule.isDirectCauseOnly());
    }

    private static String ruleLabel(String exception, String cause, boolean directOnly) {
        if (cause == null) return exception;
        return StudioBundle.message(directOnly ? "label.ExceptionDirectCause" : "label.ExceptionNestedCause", exception, cause);
    }

    JBTextField getCauseField() { return causeField; }
    JBCheckBox getDirectCauseOnly() { return directCauseOnly; }

    public JLabel getExceptionTitleField() {
        return exceptionTitleField;
    }

    public JComboBox<String> getExceptionJComboBox() {
        return exceptionJComboBox;
    }

    public JLabel getActionTitleField() {
        return actionTitleField;
    }

    public JComboBox<String> getActionJComboBox() {
        return actionJComboBox;
    }

    /**
     * Widens {@code comboBox}'s own preferred size to fit its widest item, so the box itself (and, once
     * DialogWrapper packs the containing dialog, the dialog too) is wide enough to show every configured value
     * without truncation - unlike a plain Swing JComboBox, IntelliJ's ComboBox does not do this on its own.
     * Package-private (not private) so a same-package test can verify the computed width directly, without
     * needing a full ExceptionResolutionEditBox/Project to construct.
     */
    static void widenToFitContents(JComboBox<String> comboBox, String[] items) {
        FontMetrics metrics = comboBox.getFontMetrics(comboBox.getFont());
        int widestItem = 0;
        for (String item : items) {
            if (item != null) {
                widestItem = Math.max(widestItem, metrics.stringWidth(item));
            }
        }
        if (widestItem <= 0) {
            return;
        }
        Dimension currentPreferred = comboBox.getPreferredSize();
        // Padding for the dropdown arrow button, borders, and the editor's own insets - just widening to the
        // exact text width still clips the last character or two once those are accounted for.
        int padding = 48;
        comboBox.setPreferredSize(new Dimension(Math.max(currentPreferred.width, widestItem + padding), currentPreferred.height));
    }
}
