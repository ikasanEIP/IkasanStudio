package org.ikasan.studio.ui.component.properties;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBPanel;
import com.intellij.util.ui.JBUI;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.model.ikasan.instance.ExceptionResolution;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.metapack.model.ExceptionResolverMeta;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.core.generation.GenerationRequest;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.util.List;

/**
 * Exception Resolver Properties Panel - Add new Exception to Action mapping
 * Components:
 * - Exception (to be resolved), the possible values come from the metadata of an exception resolver component
 * - Action (to be taken when the above exception occurs), the possible values come from the metadata of an exception resolver component
 * - Mandatory Properties (relating to the action i.e. some actions have mandatory properties e.g. retry action has 'number of retries')
 * - Option Properties (relating to the action)
 */
@SuppressWarnings("rawtypes")
public class ExceptionResolutionPanel extends PropertiesPanel {
    private static final String OK_BUTTON_TEXT = StudioBundle.message("button.Add");
    private final transient List<String> listOfExceptionsAlreadyConfigured;
    private transient ExceptionResolutionEditBox exceptionResolutionEditBox;
    @SuppressWarnings("rawtypes")
    private final JBPanel exceptionAndActionEditorPanel = new JBPanel(new GridBagLayout());   // contains the Exception and action
    @SuppressWarnings("rawtypes")
    private final JBPanel mandatoryPropertiesEditorPanel = new JBPanel(new GridBagLayout());  // contains the Mandatory properties for the action
    @SuppressWarnings("rawtypes")
    private final JBPanel optionalPropertiesEditorPanel = new JBPanel(new GridBagLayout());   // contains the Optional properties for the action
    private boolean updateActionPropertiesOnly = false;

    /**
     * Create the ExceptionResolutionPanel
     * Note that this panel could be reused for different ExceptionResolutionProperties, it is the super.updateTargetComponent
     * that will set the property to be exposed / edited.
     * @param listOfExceptionsAlreadyConfigured list of exception that already have mappings.
     * @param project is the Intellij project instance
     * @param componentInitialisation true if this is for the popup version, false if this is for the canvas sidebar.
     */
    public ExceptionResolutionPanel(List<String> listOfExceptionsAlreadyConfigured, Project project, boolean componentInitialisation) {
        super(project, componentInitialisation);
        this.listOfExceptionsAlreadyConfigured = listOfExceptionsAlreadyConfigured;
    }

    /**
     * This method is invoked when we have checked it's OK to process the panel i.e. all items are valid
     */
    protected void doOKAction() {
        // maybe validate and either force to correct or add the data back to the model
        if (dataHasChangedAndOKToProcess()) {
            StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("message.CodeGenerationInProgressPleaseWait"));
            updateComponentsWithNewValues();
            ExceptionResolution selectedResolution = getSelectedComponent();
            Flow affectedFlow = project.getService(UiContext.class).getIkasanModule().getFlows().stream()
                    .filter(flow -> flow.getExceptionResolver() != null)
                    .filter(flow -> flow.getExceptionResolver().getExceptionResolutionList()
                            .contains(selectedResolution))
                    .findFirst()
                    .orElse(null);
            StudioProjectFiles.refreshCodeFromModel(project,
                    affectedFlow != null
                            ? GenerationRequest.flow(affectedFlow)
                            : GenerationRequest.full());
            StudioProjectFiles.causeRedraw(project);
        } else {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.DataHasNotChangedInExceptionResolution"));
        }
    }

    @Override
    protected ExceptionResolution getSelectedComponent() {
        return (ExceptionResolution)super.getSelectedComponent();
    }

    @Override
    public boolean dataHasChangedAndOKToProcess() {
        return exceptionResolutionEditBox != null && exceptionResolutionEditBox.propertyValueHasChanged();
    }

    /**
     * Called once the OK button is pressed.
     * Check to see if any new values have been entered, update the model and return true if that is the case.
     */
    @Override
    public void updateComponentsWithNewValues() {
        if (dataHasChangedAndOKToProcess()) {
                exceptionResolutionEditBox.updateValueObjectWithEnteredValues();
        }
    }

    /**
     * When updateTargetComponent is called, it will set the component to be exposed / edited, it will then
     * delegate update of the editor pane to this component so that we can specialise for different components.
     * {@code @See} PropertiesPanel.updateTargetComponent
     * For the given component, get all the editable properties and add them the to properties edit panel.
     */
    protected void populatePropertiesEditorPanel() {
        if (!componentInitialisation) {
            updateCodeButton.setEnabled(false);
        }

        if (getSelectedComponent() != null) {
            // For this properties panel, the reset will only be for the action.
            if (! updateActionPropertiesOnly) {
                propertiesEditorScrollingContainer.removeAll();
                propertiesEditorPanel = new JBPanel(new GridBagLayout());
                propertiesEditorPanel.setBorder(null);
                propertiesEditorPanel.setBackground(JBColor.WHITE);
                propertiesEditorScrollingContainer.add(propertiesEditorPanel);
                updateExceptionAndAction();

                updateActionPropertiesOnly = true;
            }
            updatePropertiesForAction();
            if (updateCodeButton != null) {
                updateCodeButton.setEnabled(true);
            }
        }
    }

    /**
     * Update the upper portion of the popu i.e.
     * Exception
     * Action
     */
    private void updateExceptionAndAction() {
        exceptionAndActionEditorPanel.removeAll();
        ExceptionResolverMeta exceptionResolverMeta = null;
        UiContext uiContext = project.getService(UiContext.class);
        try {
            exceptionResolverMeta = ComponentLibrary.getExceptionResolverMetaMandatory(uiContext.getIkasanModule().getMetaVersion());
        } catch (StudioBuildException se) {
            StudioUIUtils.displayIdeaWarnMessage(project, "A problem occurred trying to get the meta pack information (" + se.getMessage() + "), please review the logs.");
        }

        if (exceptionResolverMeta != null) {
            exceptionResolutionEditBox = new ExceptionResolutionEditBox(project, exceptionResolverMeta, this, getSelectedComponent(), componentInitialisation);
            GridBagConstraints gc = new GridBagConstraints();
            gc.fill = GridBagConstraints.HORIZONTAL;
            gc.insets = JBUI.insets(3, 4);

            addLabelAndSimpleInput(exceptionAndActionEditorPanel, gc, 0, exceptionResolutionEditBox.getExceptionTitleField(), exceptionResolutionEditBox.getExceptionJComboBox());
            int row = 1;
            if (exceptionResolverMeta.isSupportsExceptionCauses()) {
                JLabel cause = new JLabel(StudioBundle.message("label.ExceptionCause"));
                cause.setLabelFor(exceptionResolutionEditBox.getCauseField());
                addLabelAndSimpleInput(exceptionAndActionEditorPanel, gc, row++, cause, exceptionResolutionEditBox.getCauseField());
                gc.gridy = row++;
                exceptionAndActionEditorPanel.add(exceptionResolutionEditBox.getDirectCauseOnly(), gc);
            }
            addLabelAndSimpleInput(exceptionAndActionEditorPanel, gc, row, exceptionResolutionEditBox.getActionTitleField(), exceptionResolutionEditBox.getActionJComboBox());
            addToScrollPanelContent(exceptionAndActionEditorPanel, "", StudioUIUtils.getLineColor(), 0);
        }
    }

    /**
     * Update the lower part of the popup i.e.
     * Mandatory Properties
     * OptionParpertied`
     */
    private void updatePropertiesForAction() {
        mandatoryPropertiesEditorPanel.removeAll();
        optionalPropertiesEditorPanel.removeAll();

        GridBagConstraints gc = new GridBagConstraints();
        gc.fill = GridBagConstraints.HORIZONTAL;
        gc.insets = JBUI.insets(3, 4);

        // Populate the list of params to be displayed and add to respective panels
        int mandatoryParamsTabley = 0;
        int optionalParamsTabley = 0;
        List<ComponentPropertyEditRow> actionParams = exceptionResolutionEditBox.getActionParamsEditBoxList();
        if (actionParams != null && !actionParams.isEmpty()) {
            for (ComponentPropertyEditRow actionParamEditBox : actionParams) {
                if (actionParamEditBox.isMandatory()) {
                    addLabelAndParamInput(mandatoryPropertiesEditorPanel, gc, mandatoryParamsTabley++, actionParamEditBox.getPropertyTitleField(), actionParamEditBox.getInputField());
                } else {
                    addLabelAndParamInput(optionalPropertiesEditorPanel, gc, optionalParamsTabley++, actionParamEditBox.getPropertyTitleField(), actionParamEditBox.getInputField());
                }
            }
        }

        // Add the params to the display panels.
        // The panels even if empty, so we can update subsequently.
        addToScrollPanelContent(mandatoryPropertiesEditorPanel, StudioBundle.message("label.MandatoryProperties"), JBColor.RED, 1);
        addToScrollPanelContent(optionalPropertiesEditorPanel, StudioBundle.message("label.OptionalProperties"), JBColor.LIGHT_GRAY, 2);
    }

    @Override
    protected String getOKButtonText() {
        return OK_BUTTON_TEXT;
    }

    /**
     * This panel's popup OK button is labelled "Add" and only stages a new exception/action mapping; the actual
     * Update Code generation happens later from the parent ExceptionResolverPanel, so the module-restart warning
     * must not be shown at this point.
     */
    @Override
    protected boolean showModuleRestartWarningOnOk() {
        return false;
    }

    /**
     * Get the field that should be given the focus in popup or inscreen form
     * @return the component that should be given focus or null
     */
    public JComponent getFirstFocusField() {
        JComponent firstFocus = null;
        if (exceptionResolutionEditBox != null) {
            firstFocus = exceptionResolutionEditBox.getExceptionJComboBox();
        }
        return firstFocus;
    }

    /**
     * The scrollPanelContent panel has a series of subsections for Exceptions, actions and properties
     * @param subPanel is the subsection (e.g. Exception/Action, properties)
     * @param title to place on the subsection
     * @param borderColor of the subsection
     * @param rowNumber for this label/inpur pair
     */
    private void addToScrollPanelContent(@SuppressWarnings("rawtypes") JBPanel subPanel, String title, Color borderColor, int rowNumber) {
        GridBagConstraints subPanelgc = new GridBagConstraints();
        subPanelgc.fill = GridBagConstraints.HORIZONTAL;
        subPanelgc.insets = JBUI.insets(3, 4);
        subPanelgc.gridx = 0;
        subPanelgc.weightx = 1;
        subPanelgc.gridy = rowNumber;
        subPanel.setBackground(JBColor.WHITE);
        subPanel.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(borderColor), title,
                TitledBorder.LEFT,
                TitledBorder.TOP));
        propertiesEditorPanel.add(subPanel, subPanelgc);
    }


    private void addLabelAndSimpleInput(@SuppressWarnings("rawtypes") JBPanel propertiesEditorPanel, GridBagConstraints gc, int tabley, JLabel propertyLabel, JComponent propertyInputField) {
        gc.weightx = 0.0;
        gc.gridx = 0;
        gc.gridy = tabley;
        propertiesEditorPanel.add(propertyLabel, gc);
        gc.weightx = 1.0;
        gc.gridx = 1;
        propertiesEditorPanel.add(propertyInputField, gc);
    }

    private void addLabelAndParamInput(@SuppressWarnings("rawtypes") JBPanel propertiesEditorPanel, GridBagConstraints gc, int tabley, JLabel propertyLabel, ComponentInput componentInput) {
        gc.weightx = 0.0;
        gc.gridx = 0;
        gc.gridy = tabley;
        propertiesEditorPanel.add(propertyLabel, gc);
        ++gc.gridx;
        if (!componentInput.isBooleanInput()) {
            gc.weightx = 1.0;
            propertiesEditorPanel.add(componentInput.getFirstFocusComponent(), gc);
        } else {
            @SuppressWarnings("rawtypes")
            JBPanel booleanPanel = new JBPanel(new FlowLayout(FlowLayout.LEFT));
            booleanPanel.setBackground(JBColor.WHITE);
            booleanPanel.add(new JLabel(StudioBundle.message("label.True")));
            booleanPanel.add(componentInput.getTrueBox());
            booleanPanel.add(new JLabel(StudioBundle.message("label.False")));
            booleanPanel.add(componentInput.getFalseBox());
            propertiesEditorPanel.add(booleanPanel, gc);
        }
    }

    /**
     * Ensure the fields are valid and the exception / action combo does not already exist.
     * -
     * This Object holds the metadata for the object
     * -
     * @return a list of ValidationInfo that will only be populated if there are validation errors on the form.
     */
    protected List<ValidationInfo> doValidateAll() {
        return exceptionResolutionEditBox.doValidateAll();
    }

    public boolean hasExceptionAlreadyBeenConfigured(String exception) {
        return listOfExceptionsAlreadyConfigured.stream().anyMatch(res -> res.equals(exception));
    }
}
