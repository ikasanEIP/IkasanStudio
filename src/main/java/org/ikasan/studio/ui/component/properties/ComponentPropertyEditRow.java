package org.ikasan.studio.ui.component.properties;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.JBUI;
import java.text.NumberFormat;
import java.text.ParseException;
import java.util.*;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.text.JTextComponent;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.model.StringCollectionValues;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.psi.StudioPsiUtils;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;

import static org.ikasan.studio.core.metapack.model.ComponentPropertyMeta.*;

/**
 * Encapsulates the UI component functionality e.g. Label and appropriate editor box for a property,
 * including validation and subsequent value access.
 */
public class ComponentPropertyEditRow {
    private static final Logger LOG = Logger.getInstance("#ComponentPropertyEditRow");
    private final JLabel propertyTitleField;
    private final JButton dataValidationHelper;
    private ComboBox<Object> propertyChoiceValueField;
    private JFormattedTextField propertyValueField;
    private JCheckBox propertyBooleanFieldTrue;
    private JCheckBox propertyBooleanFieldFalse;
    private final JLabel affectsUserImplementedClassIndicator;
    private boolean isList = false;
    // true when the field is currently showing the meta-declared default purely as a preview (e.g. after
    // "Set Defaults", or a boolean's always-shown default) rather than a value the user has genuinely chosen.
    // getValue() reports null while this is set, so previewing a default is never mistaken for a real edit and
    // silently persisted into the model / generated code.
    private boolean showingDefaultOnly = false;
    // Guards the field listeners while we programmatically populate a preview, so that write doesn't itself
    // clear showingDefaultOnly (Swing fires DocumentListener/ItemListener on programmatic changes too, unlike
    // JCheckBox's ActionListener which only fires on genuine user clicks).
    private boolean suppressChangeDetection = false;
    // True while this field's value was derived automatically from another field (see the "__fieldName:" Default
    // button below) rather than typed directly by the user - while true, the derived field keeps tracking every
    // change to its source field live. A genuine keystroke in this field clears it permanently, the same way
    // showingDefaultOnly is cleared, so a deliberate override is never silently clobbered by further auto-sync.
    private boolean autoDerivedValue = false;
    private Supplier<Object> contextualDefault;
    private JButton defaultValueButton;
    private JButton chooseValueButton;
    private JCheckBox rowOverwriteCheckBox;
    private final ComponentPropertyMeta meta;
    private final ComponentProperty componentProperty;
    private final Project project;
    private final Object initialValue;
    // Shared across every row in the panel so a property's validation can consult a sibling's current value -
    // see doValidateAll()'s handling of ComponentPropertyMeta#mandatoryUnlessAnyOf (e.g. an SFTP consumer's
    // password/privateKeyFilename, where exactly one of the two must be supplied, not both).
    private final Map<String, ComponentPropertyEditRow> componentPropertyEditBoxMap;

    /**
     * Constructor
     * @param project the users' current Java project
     * @param componentProperty to be exposed for edit
     * @param componentInitialisation only default the value if this is true
     */
    public ComponentPropertyEditRow(Project project, ComponentProperty componentProperty, boolean componentInitialisation) {
        this(project, componentProperty, componentInitialisation, null, null);
    }

    /**
     * Constructor
     * @param project the users' current Java project
     * @param componentProperty to be exposed for edit
     * @param componentInitialisation only default the value if this is true
     * @param listenerFoAnyEditChanges used by the parent to detect changes to the values being edited. If this is not required, use the other constructor.
     * @param componentPropertyEditBoxMap a growing list of propertyName -> ComponentPropertyEditRow, this instance will be added to it in the constructor.
     *                                    This is needed if fields could default off each other. If this is not required, use the other constructor.
     */
    public ComponentPropertyEditRow(Project project, ComponentProperty componentProperty, boolean componentInitialisation, SimpleChangeListener listenerFoAnyEditChanges, Map<String, ComponentPropertyEditRow> componentPropertyEditBoxMap) {
        this.project = project;
        this.componentProperty = componentProperty;
        this.initialValue = componentProperty.getValue();
        String labelText = componentProperty.getMeta().getDisplayLabel() != null ? componentProperty.getMeta().getDisplayLabel() : componentProperty.getMeta().getPropertyName();
        if (componentProperty.getMeta().hasMandatoryUnlessAnyOf() && !componentProperty.getMeta().hasMandatorySectionHeading()) {
            // Derived from the same list doValidateAll() enforces, so the cue can never drift out of sync with
            // the actual either/or requirement - e.g. "Password (or privateKeyFilename)". Skipped when a
            // mandatorySectionHeading is set instead (e.g. Email Producer's six recipient fields, clustered
            // under "At least one of..." in ComponentPropertiesPanel) - a five-way "(or a / b / c / d / e)"
            // suffix on every single row is unreadable, and the shared group heading already says it once.
            labelText += " (or " + String.join(" / ", componentProperty.getMeta().getMandatoryUnlessAnyOf()) + ")";
        }
        if (componentProperty.getMeta().hasMandatoryIfTrue()) {
            // Derived from the same field doValidateAll() enforces, so the cue can never drift out of sync -
            // e.g. FtpConsumer's "ftpsKeyStoreFilePath (required if ftps is enabled)".
            labelText += " (required if " + componentProperty.getMeta().getMandatoryIfTrue() + " is enabled)";
        }
        this.propertyTitleField = new JBLabel(labelText);
        this.meta = componentProperty.getMeta();
        PropertyHelpSupport.installLabel(propertyTitleField, meta);
        this.componentPropertyEditBoxMap = componentPropertyEditBoxMap;
        if (componentPropertyEditBoxMap != null) {
            componentPropertyEditBoxMap.put(getPropertyKey(), this);
        }

        if (    componentInitialisation &&
                componentProperty.getValue() == null &&
                !meta.isOptional() &&
                meta.getDefaultValue() != null &&
                !ComponentPropertyMeta.isSubstitutionValue(meta.getDefaultValue())) {
            componentProperty.setValue(componentProperty.getDefaultValue());
        }

        // @todo we can have all types of components with rich pattern matching validation
        if (meta.getChoices() != null) {
            propertyChoiceValueField = new ComboBox<>();
            if (meta.isOptional()) {
                propertyChoiceValueField.addItem("");
            }
            meta.getChoices()
                .forEach( choice -> propertyChoiceValueField.addItem(choice));
            // choicesEditable is a free-text escape hatch (e.g. emailFormat's MIME type) - the suggested choices
            // stay one click away, but typing any other value directly into the field is also accepted.
            if (meta.isChoicesEditable()) {
                propertyChoiceValueField.setEditable(true);
                if (listenerFoAnyEditChanges != null && propertyChoiceValueField.getEditor().getEditorComponent() instanceof JTextComponent editorField) {
                    editorField.getDocument().addDocumentListener(new DocumentListener() {
                        @Override
                        public void insertUpdate(DocumentEvent e) {
                            if (!suppressChangeDetection) {
                                showingDefaultOnly = false;
                            }
                            listenerFoAnyEditChanges.actionEvent();
                        }
                        @Override
                        public void removeUpdate(DocumentEvent e) {
                            if (!suppressChangeDetection) {
                                showingDefaultOnly = false;
                            }
                            listenerFoAnyEditChanges.actionEvent();
                        }
                        @Override
                        public void changedUpdate(DocumentEvent e) {
                            if (!suppressChangeDetection) {
                                showingDefaultOnly = false;
                            }
                            listenerFoAnyEditChanges.actionEvent();
                        }
                    });
                }
            }
            if (listenerFoAnyEditChanges != null) {
                propertyChoiceValueField.addItemListener(e -> {
                    if (!suppressChangeDetection) {
                        showingDefaultOnly = false;
                    }
                    listenerFoAnyEditChanges.actionEvent();
                });
            }
        } else if (meta.getPropertyDataType() == Integer.class || meta.getPropertyDataType() == Long.class) {
            // NUMERIC INPUT
            NumberFormat amountFormat = NumberFormat.getNumberInstance();
            // Grouping is on by default, which renders values like a port or timeout as "2,121" - not wanted for any property here.
            amountFormat.setGroupingUsed(false);
            this.propertyValueField = new JFormattedTextField(amountFormat);
            if (listenerFoAnyEditChanges != null) {
                this.propertyValueField.getDocument().addDocumentListener(new DocumentListener() {
                    // @See ComponentPropertiesPanel#editBoxChangeListener()
                    @Override
                    public void insertUpdate(DocumentEvent e) {
                        if (!suppressChangeDetection) {
                            showingDefaultOnly = false;
                        }
                        listenerFoAnyEditChanges.actionEvent();
                    }
                    @Override
                    public void removeUpdate(DocumentEvent e) {
                        if (!suppressChangeDetection) {
                            showingDefaultOnly = false;
                        }
                        listenerFoAnyEditChanges.actionEvent();
                    }
                    @Override
                    public void changedUpdate(DocumentEvent e) {
                        if (!suppressChangeDetection) {
                            showingDefaultOnly = false;
                        }
                        listenerFoAnyEditChanges.actionEvent();
                    }
                });
            }
        } else if (meta.getPropertyDataType() == Boolean.class) {
            boolean isMandatory = componentProperty.getMeta().isMandatory();
            // BOOLEAN INPUT
            propertyBooleanFieldTrue = new JBCheckBox();
            propertyBooleanFieldFalse = new JBCheckBox();
            propertyBooleanFieldTrue.setBackground(JBColor.WHITE);
            propertyBooleanFieldFalse.setBackground(JBColor.WHITE);
            propertyBooleanFieldTrue.addActionListener(e -> {
                // A genuine click - Swing never fires ActionListener for the programmatic .setSelected() calls
                // used to preview the default, so no suppressChangeDetection guard is needed here.
                showingDefaultOnly = false;
                if (propertyBooleanFieldTrue.isSelected() && propertyBooleanFieldFalse.isSelected()) {
                    propertyBooleanFieldFalse.setSelected(false);
                } else if (isMandatory && !propertyBooleanFieldTrue.isSelected()) {
                    propertyBooleanFieldFalse.setSelected(true);
                }
                if (listenerFoAnyEditChanges != null) {
                    listenerFoAnyEditChanges.actionEvent();
                }
            });
            propertyBooleanFieldFalse.addActionListener(e -> {
                showingDefaultOnly = false;
                if (propertyBooleanFieldFalse.isSelected() && propertyBooleanFieldTrue.isSelected()) {
                    propertyBooleanFieldTrue.setSelected(false);
                } else if (isMandatory && !propertyBooleanFieldFalse.isSelected()) {
                    propertyBooleanFieldTrue.setSelected(true);
                }
                if (listenerFoAnyEditChanges != null) {
                    listenerFoAnyEditChanges.actionEvent();
                }
            });
        } else {
            // STRING INPUT
            this.propertyValueField = new JFormattedTextField();

            if (isTypedCollection()) {
                propertyValueField.setEditable(false);
                chooseValueButton = new JButton(StudioBundle.message("collection.Edit"));
                chooseValueButton.setEnabled(!meta.isReadOnlyProperty());
                chooseValueButton.addActionListener(e -> {
                    StringCollectionDialog dialog = new StringCollectionDialog(project, meta, getValue());
                    if (dialog.showAndGet()) {
                        Object edited = dialog.value();
                        showingDefaultOnly = false;
                        propertyValueField.setText(edited == null ? "" : StringCollectionValues.json(edited));
                    }
                });
            }

            // For list, allow comma seperated entry then convert to/from at start/end
            if (!isTypedCollection() && meta.getUsageDataType().equals(STRING_LIST)) {
                isList = true;
            }

            // CLASS_LITERAL properties include payload types from project sources, libraries and the JDK.
            // Offer the native class chooser while retaining free-text entry for arrays and generics.
            if (CLASS_LITERAL.equals(meta.getUsageDataType())) {
                chooseValueButton = new JButton(StudioBundle.message("button.ChooseClass"));
                chooseValueButton.addActionListener(e -> chooseClass());
                PropertyHelpSupport.installInput(chooseValueButton, meta);
            }

            if (ComponentPropertyMeta.PACKAGE_NAME_LIST.equals(meta.getUsageDataType())) {
                chooseValueButton = new JButton(StudioBundle.message("button.AddPackage"));
                chooseValueButton.setToolTipText(StudioBundle.message("tooltip.AddPackage"));
                chooseValueButton.addActionListener(e -> choosePackage());
            }

            if (listenerFoAnyEditChanges != null) {
                this.propertyValueField.getDocument().addDocumentListener(new DocumentListener() {
                    // @See ComponentPropertiesPanel#editBoxChangeListener()
                    @Override
                    public void insertUpdate(DocumentEvent e) {
                        if (!suppressChangeDetection) {
                            showingDefaultOnly = false;
                            autoDerivedValue = false;
                        }
                        listenerFoAnyEditChanges.actionEvent();
                    }
                    @Override
                    public void removeUpdate(DocumentEvent e) {
                        if (!suppressChangeDetection) {
                            showingDefaultOnly = false;
                            autoDerivedValue = false;
                        }
                        listenerFoAnyEditChanges.actionEvent();
                    }
                    @Override
                    public void changedUpdate(DocumentEvent e) {
                        if (!suppressChangeDetection) {
                            showingDefaultOnly = false;
                            autoDerivedValue = false;
                        }
                        listenerFoAnyEditChanges.actionEvent();
                    }
                });
            }

            // For fields that derive their default value from another field, provide a "D" button to apply the default on demand.
            if (componentPropertyEditBoxMap != null && meta.getDefaultValue() != null && meta.getDefaultValue().toString().startsWith(SUBSTITUTION_FIELD_NAME)) {
                String[] parts = componentProperty.getDefaultValue().toString().split(SUBSTITUTION_NAME_VALUE_DELIM);
                String literal = parts.length > 2 ? parts[2] : "";
                if (parts.length > 1) {
                    String targetComponentName = parts[1];
                    ComponentPropertyEditRow targetComponentPropertyEditRow = componentPropertyEditBoxMap.get(targetComponentName);
                    if (targetComponentPropertyEditRow != null) {
                        String defaultButtonLabel = StudioBundle.message("button.Default");
                        String clearButtonLabel = StudioBundle.message("button.Clear");
                        String setDefaultTooltip = StudioBundle.message("message.SetDefaultValueDerivedFrom", targetComponentName);
                        defaultValueButton = new JButton(defaultButtonLabel);
                        defaultValueButton.setToolTipText(setDefaultTooltip);
                        defaultValueButton.addActionListener(e -> {
                            if (defaultButtonLabel.equals(defaultValueButton.getText())) {
                                if (propertyValueField.getValue() == null || propertyValueField.getText().isBlank()) {
                                    applyDerivedValue(targetComponentPropertyEditRow, literal);
                                    if (listenerFoAnyEditChanges != null) {
                                        listenerFoAnyEditChanges.actionEvent();
                                    }
                                }
                                // A deliberate click re-enables live tracking even if a prior direct edit had
                                // turned it off - the user is explicitly asking to follow the source field again.
                                autoDerivedValue = true;
                                defaultValueButton.setText(clearButtonLabel);
                                defaultValueButton.setToolTipText(StudioBundle.message("message.ClearTheDefaultValue"));
                            } else {
                                propertyValueField.setValue(null);
                                propertyValueField.setText("");
                                autoDerivedValue = false;
                                defaultValueButton.setText(defaultButtonLabel);
                                defaultValueButton.setToolTipText(setDefaultTooltip);
                            }
                        });

                        // Keep this field silently tracking its source field's live (not yet saved) edits, so the
                        // user never has to click Default at all - but only when this field is mandatory. A
                        // mandatory field always ends up needing some value, so auto-deriving one is pure
                        // convenience; a non-mandatory field left blank may be a deliberate "no user code needed"
                        // choice, and auto-populating it would silently turn that into a real, changed value the
                        // user never asked for - so those keep the manual Default button as their only path.
                        if (meta.isMandatory() && initialValue == null) {
                            autoDerivedValue = true;
                            targetComponentPropertyEditRow.addValueChangeListener(() -> {
                                if (autoDerivedValue) {
                                    applyDerivedValue(targetComponentPropertyEditRow, literal);
                                    defaultValueButton.setText(clearButtonLabel);
                                    defaultValueButton.setToolTipText(StudioBundle.message("message.ClearTheDefaultValue"));
                                    if (listenerFoAnyEditChanges != null) {
                                        listenerFoAnyEditChanges.actionEvent();
                                    }
                                }
                            });
                        }
                    }
                }
            }
        }
        if (propertyValueField != null) {
            // Update/Cancel own the edit transaction and validation reads the live text. A focus-loss
            // formatter rewrite removes then reinserts the document, transiently disabling Update Code
            // for a required field and disarming the mouse click that transferred focus to that button.
            propertyValueField.setFocusLostBehavior(JFormattedTextField.PERSIST);
        }
        resetDataEntryComponentsWithNewValues();
        propertyTitleField.setToolTipText(PropertyHelpSupport.tooltip(meta, null));
        PropertyHelpSupport.installInput(propertyValueField, meta);
        PropertyHelpSupport.installInput(propertyBooleanFieldTrue, meta);
        PropertyHelpSupport.installInput(propertyBooleanFieldFalse, meta);
        PropertyHelpSupport.installInput(propertyChoiceValueField, meta);
        if (propertyChoiceValueField != null && propertyChoiceValueField.isEditable()
                && propertyChoiceValueField.getEditor().getEditorComponent() instanceof JComponent editor) {
            PropertyHelpSupport.installInput(editor, meta);
        }
        if (componentProperty.getMeta().getDataValidationType() != null) {
            // "..." rather than a help/"?" icon: this button opens a builder popup (currently always the cron
            // expression builder) to construct the value, it doesn't just show help text. Revisit with a proper
            // icon-per-dataValidationType scheme once a second popup type exists.
            dataValidationHelper = new JButton("...");
            dataValidationHelper.setToolTipText(StudioBundle.message("tooltip.HelpWithCronConfiguration"));
            dataValidationHelper.getAccessibleContext().setAccessibleName(StudioBundle.message("tooltip.HelpWithCronConfiguration"));
            // A margin (not setBorder) just pads the label - setBorder(...) previously replaced the button's
            // whole default border/chrome, which is why it rendered with no visible outline at all.
            dataValidationHelper.setMargin(JBUI.insets(2, 8));
            dataValidationHelper.addActionListener(e -> doDataValidationHelperPopup());
        } else {
            dataValidationHelper = null;
        }

        if (componentProperty.affectsUserImplementedClass() && !componentInitialisation) {
            // Nothing to protect yet on first-time creation (componentInitialisation) - the indicator/confirmation
            // only matters once a user-implemented class stub may already exist to be regenerated.
            affectsUserImplementedClassIndicator = new JBLabel(AllIcons.General.Warning);
            affectsUserImplementedClassIndicator.setToolTipText(StudioBundle.message("tooltip.AffectsUserImplementedClass"));
        } else {
            affectsUserImplementedClassIndicator = null;
        }

        // A bespoke, user-owned stub already exists for this property - offer a per-row checkbox to allow
        // regeneration, mirroring the component-level "Allow Update" checkbox but scoped to just this property.
        // Nothing to protect yet if the property has never been given a value.
        if (meta.isProtectFromOverwrite() && !componentInitialisation && componentProperty.getValue() != null) {
            rowOverwriteCheckBox = new JBCheckBox();
            rowOverwriteCheckBox.setToolTipText(StudioBundle.message("tooltip.CheckTheBoxIfYouWishToRewriteOverwriteTheExistingCode"));
        }
    }

    /**
     * Resolve and write this field's value from a source field's current (possibly not yet saved) value plus any
     * literal suffix from a "__fieldName:X:literal" default, sanitised into a legal Java class name when this
     * property affects a generated user-implemented class - the same derivation the Default button always did,
     * now shared with the live auto-sync listener below. No-ops while the source field has nothing typed into it
     * yet. The write is guarded so it is never itself mistaken for a direct user edit (which would otherwise
     * clear showingDefaultOnly/autoDerivedValue); callers that need listeners re-notified after calling this
     * (the button click has no other row's listener to piggyback on) must do so themselves.
     */
    private void applyDerivedValue(ComponentPropertyEditRow sourceRow, String literal) {
        Object sourceValue = sourceRow.getValue();
        if (sourceValue == null || sourceValue.toString().isBlank()) {
            return;
        }
        String derivedValue = sourceValue + literal;
        if (componentProperty.affectsUserImplementedClass()) {
            derivedValue = StudioBuildUtils.toJavaClassName(derivedValue);
        }
        suppressChangeDetection = true;
        try {
            propertyValueField.setValue(derivedValue);
        } finally {
            suppressChangeDetection = false;
        }
    }

    /**
     * Notify the given listener whenever this row's live (not yet saved) value may have changed - lets a
     * dependent row (see the "__fieldName:" Default button above) track this field's edits as they happen. Only
     * supported for plain string fields, the only kind ever used as a "__fieldName:" target today.
     */
    public void addValueChangeListener(Runnable onChange) {
        if (propertyValueField != null) {
            propertyValueField.getDocument().addDocumentListener(new DocumentListener() {
                @Override public void insertUpdate(DocumentEvent e) { onChange.run(); }
                @Override public void removeUpdate(DocumentEvent e) { onChange.run(); }
                @Override public void changedUpdate(DocumentEvent e) { onChange.run(); }
            });
        }
    }

    /**
     * Class-literal properties can name project, library or JDK classes, including router input types.
     */
    private void chooseClass() {
        String selected = StudioPsiUtils.chooseClassQualifiedName(project, StudioBundle.message("dialog.ChooseClass"));
        if (selected != null) {
            // A genuine, deliberate edit - goes through the field's own DocumentListener like any typed change,
            // so showingDefaultOnly/autoDerivedValue are cleared and listenerFoAnyEditChanges fires normally.
            propertyValueField.setText(selected);
        }
    }

    private void choosePackage() {
        if (project == null || project.isDisposed()) {
            return;
        }
        if (DumbService.isDumb(project)) {
            DumbService.getInstance(project)
                    .showDumbModeNotification(StudioBundle.message("message.PackageChooserIndexing"));
            return;
        }
        try {
            String selected = StudioPsiUtils.chooseProjectPackageQualifiedName(project,
                    StudioBundle.message("dialog.AddPackage"));
            appendSelectedPackage(selected);
        } catch (ProcessCanceledException cancelled) {
            throw cancelled;
        } catch (Exception failure) {
            LOG.warn("Unable to open package chooser", failure);
            Messages.showWarningDialog(project,
                    StudioBundle.message("message.PackageChooserFailed"), StudioBundle.message("dialog.AddPackage"));
        }
    }

    void appendSelectedPackage(String selected) {
        if (selected == null || selected.isBlank()) {
            return;
        }
        String existing = propertyValueField.getText().trim();
        boolean alreadyPresent = Arrays.stream(existing.split(","))
                .map(String::trim).anyMatch(selected::equals);
        if (!alreadyPresent) {
            // Goes through the document listener so the normal unsaved-edit and validation behavior applies.
            propertyValueField.setText(existing.isEmpty() ? selected
                    : existing + (existing.endsWith(",") ? " " : ", ") + selected);
        }
    }

    private void doDataValidationHelperPopup() {
        CronPanel cronPanel = new CronPanel(project, (String)getValue());
        CronPopupDialogue cronPopupDialogue = new CronPopupDialogue(project, cronPanel);
        if (cronPopupDialogue.showAndGet()) {
            propertyValueField.setText(cronPanel.getValue());
        }
    }

    private String getListAsText(String bracketedCommList) {
        String returnValue = "";
        if (bracketedCommList != null) {
            // Filename entries are regexes. Brackets may be valid character classes, or an invalid
            // legacy list wrapper the user must be able to see and correct. Never silently hide them.
            returnValue = "filenames".equals(meta.getPropertyName()) ? bracketedCommList
                    : bracketedCommList.replace("[", "").replace("]", "");
        }
        return returnValue;
    }

    /**
     * For a simple property, the key IS the property name.
     * @return the key for this property.
     */
    public String getPropertyKey() { return componentProperty.getMeta().getPropertyName(); }

    public boolean isChoiceProperty() {
        return propertyChoiceValueField != null;
    }
    public boolean isBooleanProperty() {
        return propertyBooleanFieldTrue != null;
    }

    public ComponentInput getInputField() {
        ComponentInput componentInput = null;
        if (meta.getPropertyDataType() == null && meta.getUsageDataType() == null) {
            // there is no value to enter, just a label to display
            LOG.info("STUDIO: NOTE: Not data type detected, no componentInput box generated");
        } else if (isChoiceProperty()) {
            componentInput = new ComponentInput(propertyChoiceValueField);
        } else if (isBooleanProperty()) {
            componentInput = new ComponentInput(propertyBooleanFieldTrue, propertyBooleanFieldFalse);
        } else {
            componentInput = new ComponentInput(propertyValueField);
        }
        if (componentInput != null) {
            String name = propertyTitleField.getText();
            for (JButton button : new JButton[] {defaultValueButton, chooseValueButton}) {
                if (button != null) button.getAccessibleContext().setAccessibleDescription(name);
            }
            if (rowOverwriteCheckBox != null) rowOverwriteCheckBox.getAccessibleContext().setAccessibleName(
                    StudioBundle.message("tooltip.CheckTheBoxIfYouWishToRewriteOverwriteTheExistingCode") + ": " + name);
            JComponent input = componentInput.getFirstFocusComponent();
            propertyTitleField.setLabelFor(input);
            input.getAccessibleContext().setAccessibleName(name);
            input.getAccessibleContext().setAccessibleDescription(meta.getHelpText());
            if (componentInput.isBooleanInput()) {
                componentInput.getTrueBox().getAccessibleContext().setAccessibleName(name + ": "
                        + (meta.getTrueLabel() != null ? meta.getTrueLabel() : StudioBundle.message("label.True")));
                componentInput.getFalseBox().getAccessibleContext().setAccessibleName(name + ": "
                        + (meta.getFalseLabel() != null ? meta.getFalseLabel() : StudioBundle.message("label.False")));
                componentInput.getFalseBox().getAccessibleContext().setAccessibleDescription(meta.getHelpText());
            }
        }
        if (meta.isReadOnlyProperty() && componentInput != null) {
            componentInput.setEnabled(false);
        }
        return componentInput;
    }

    /**
     * "Set Defaults" - every field now previews its declared default unconditionally (see
     * resetDataEntryComponentsWithNewValues()), so this just re-affirms that preview. Nothing is persisted
     * (and so nothing is written into generated code) unless the user goes on to genuinely interact with the
     * field - typing, ticking a checkbox, or picking a choice.
     */
    void prepareModulePortDefaultButton(int offset) {
        defaultValueButton = new JButton(StudioBundle.message("button.Default"));
        defaultValueButton.setToolTipText(StudioBundle.message("message.SetDefaultValueDerivedFrom", "port + " + offset));
        defaultValueButton.addActionListener(event -> {
            if (contextualDefault != null) { autoDerivedValue = false; applyContextualDefault(); }
        });
    }

    void configureModulePortDefault(ComponentPropertyEditRow http, int offset, boolean initialisation) {
        configureModulePortDefault(http, offset, initialisation, false);
    }

    void configureModulePortDefault(ComponentPropertyEditRow http, int offset, boolean initialisation, boolean automaticallyDefaulted) {
        contextualDefault = () -> Module.derivedH2Port(
                Objects.toString(http.getValue(), ""), offset);
        if (initialisation && (initialValue == null || automaticallyDefaulted)) {
            autoDerivedValue = true;
            applyContextualDefault();
            http.addValueChangeListener(() -> { if (autoDerivedValue) applyContextualDefault(); });
        }
    }

    private void applyContextualDefault() {
        suppressChangeDetection = true;
        try { propertyValueField.setValue(contextualDefault.get()); showingDefaultOnly = false; }
        finally { suppressChangeDetection = false; }
    }

    public void setDefaultValue() {
        if (contextualDefault != null) { applyContextualDefault(); return; }
        resetDataEntryComponentsWithNewValues();
    }

    public void clearValue() {
        if (componentProperty != null) {
            showingDefaultOnly = false;
            if (meta.getChoices() != null) {
                propertyChoiceValueField.setSelectedItem("");
            } else if (meta.getPropertyDataType() == Boolean.class) {
                if (propertyBooleanFieldTrue != null) propertyBooleanFieldTrue.setSelected(false);
                if (propertyBooleanFieldFalse != null) propertyBooleanFieldFalse.setSelected(false);
            } else {
                propertyValueField.setText("");
            }
        }
    }

    public void resetDataEntryComponentsWithNewValues() {
        Object value = componentProperty.getValue();
        if (isTypedCollection()) {
            Object display = value != null ? value : previewableDefault();
            suppressChangeDetection = true;
            try { propertyValueField.setText(display == null ? "" : display instanceof String ? display.toString() : StringCollectionValues.json(display)); }
            finally { suppressChangeDetection = false; }
            showingDefaultOnly = value == null && display != null;
            return;
        }
        if (meta.getChoices() != null) {
            if (componentProperty.getValue() != null) {
                propertyChoiceValueField.setSelectedItem(componentProperty.getValue());
                showingDefaultOnly = false;
            } else {
                Object defaultValue = previewableDefault();
                showingDefaultOnly = defaultValue != null;
                suppressChangeDetection = true;
                try {
                    propertyChoiceValueField.setSelectedItem(defaultValue != null ? defaultValue : (meta.isOptional() ? "" : null));
                } finally {
                    suppressChangeDetection = false;
                }
            }
        } else if (meta.getPropertyDataType() == Integer.class || meta.getPropertyDataType() == Long.class) {
            // NUMERIC INPUT
            if (value != null) {
                // Coming from a property this may not be the correct type yet
                if (value instanceof String) {
                    if (((String) value).isEmpty()) {
                        value = 0;
                    } else {
                        value = Integer.valueOf((String) value);
                    }
                }
                this.propertyValueField.setValue(value);
                showingDefaultOnly = false;
            } else {
                // Preview the declared default purely for display, same idea as the boolean fallback below -
                // useful for reviewing e.g. timeout defaults without committing them. showingDefaultOnly (and
                // suppressChangeDetection while writing the widget) keeps this from being mistaken for a
                // genuinely-entered value.
                Object defaultValue = previewableDefault();
                showingDefaultOnly = defaultValue != null;
                if (defaultValue != null) {
                    suppressChangeDetection = true;
                    try {
                        this.propertyValueField.setValue(defaultValue);
                    } finally {
                        suppressChangeDetection = false;
                    }
                } else {
                    this.propertyValueField.setValue(null);
                }
            }
        } else if (meta.getPropertyDataType() == Boolean.class) {
            // Fall back to the meta-declared default purely for display - the property itself stays
            // unset (componentProperty.getValue() still returns null) until the user actually interacts
            // with it. Without this, a never-set boolean (e.g. a brand new Flow's isRecording) left both
            // checkboxes in their fresh, unchecked Swing-default state instead of showing the declared
            // default (false) as selected. showingDefaultOnly tracks that so this preview is never mistaken
            // for a genuinely-chosen value.
            Object displayValue = value != null ? value : previewableDefault();
            showingDefaultOnly = (value == null && displayValue != null);
            if (displayValue != null) {
                // Defensive, just in case not set correctly
                if (displayValue instanceof String) {
                    if (((String) displayValue).isBlank()) {
                        displayValue = Boolean.FALSE;
                    } else {
                        displayValue = Boolean.valueOf((String) displayValue);
                    }
                }
                // Now we can be sure displayValue is Boolean
                if (displayValue instanceof Boolean) {
                    if ((Boolean) displayValue) {
                        propertyBooleanFieldTrue.setSelected(true);
                        propertyBooleanFieldFalse.setSelected(false);
                    } else {
                        propertyBooleanFieldFalse.setSelected(true);
                        propertyBooleanFieldTrue.setSelected(false);
                    }
                }
            } else {
                propertyBooleanFieldTrue.setSelected(false);
                propertyBooleanFieldFalse.setSelected(false);
            }
        } else {
            if (value != null) {
                if (isList) {
                    String strValue;
                    if (value instanceof List<?>) {
                        strValue = getListAsText(((List<?>)value).stream().<String>map(Object::toString).collect(Collectors.joining(",")));
                    } else {
                        strValue = getListAsText((String)value);
                    }
                    this.propertyValueField.setText(strValue);
                } else {
                    this.propertyValueField.setText(value.toString());
                }
                showingDefaultOnly = false;
            } else {
                // Preview the declared default purely for display - see the numeric branch above for why.
                Object defaultValue = previewableDefault();
                showingDefaultOnly = defaultValue != null;
                suppressChangeDetection = true;
                try {
                    this.propertyValueField.setText(defaultValue != null ? defaultValue.toString() : "");
                } finally {
                    suppressChangeDetection = false;
                }
            }
        }
    }

    /**
     * @return the meta-declared default for this property, or null if there isn't one usable for preview - either
     * because none is declared, or because it's a "__..." substitution placeholder (e.g. configurationId's
     * "__module-__flow-__component") meant to be resolved via the separate "Default"/derive button or the
     * generator's own substitution, not shown to the user as a literal string.
     */
    private Object previewableDefault() {
        Object defaultValue = contextualDefault == null ? componentProperty.getDefaultValue() : contextualDefault.get();
        return (defaultValue == null || ComponentPropertyMeta.isSubstitutionValue(defaultValue)) ? null : defaultValue;
    }

    /**
     * Given the class of the property, return a value of the appropriate type.
     * @return the value of the property updated by the user.
     */
    public Object getValue() {
        // The field may just be previewing the meta-declared default (a boolean's always-shown default, or
        // "Set Defaults") rather than holding a value the user has genuinely chosen - report unset until it is.
        if (showingDefaultOnly) {
            return null;
        }
        if (isTypedCollection()) {
            try { return StringCollectionValues.normalize(meta.getPropertyDataType(), propertyValueField.getText()); }
            catch (IllegalArgumentException failure) { return propertyValueField.getText(); }
        }
        Object returnValue = null;
        if (isChoiceProperty()) {
            Object selected = meta.isChoicesEditable() ? propertyChoiceValueField.getEditor().getItem()
                    : propertyChoiceValueField.getSelectedItem();
            if (selected instanceof String text && meta.isChoicesEditable()) selected = normalizeEditedText(text);
            returnValue = (selected == null || "".equals(selected)) ? null : selected;
        } else if (meta.getPropertyDataType() == Boolean.class) {
            // It is possible that neither are currently selected i.e. the property is unset
            if (isBooleanProperty() && propertyBooleanFieldTrue.isSelected()) {
                returnValue = true;
            } else if (propertyBooleanFieldFalse != null && propertyBooleanFieldFalse.isSelected()) {
                returnValue = false;
            }
        } else if (meta.getUsageDataType().equals(STRING_LIST)) {
            String rawValue = propertyValueField.getText();

            // An emptied field must report as genuinely unset, not a value - "".split(",") still yields a single
            // blank element ([""]), which downstream code (e.g. componentFactory_en.ftl, which only skips
            // emitting a setter call for a null property value) would otherwise treat as "has a value",
            // generating an uncompilable empty-argument setter call like ".setToRecipients()". So only parse
            // the list out when there's really something there - a blank field leaves returnValue at its
            // already-null default.
            if (!rawValue.isBlank()) {
                List<String> rawList = Arrays.asList(rawValue.split("\\s*,\\s*", -1));
                Set<String> deduplicate = new LinkedHashSet<>(rawList);
                if (rawList.size() > deduplicate.size()) {
                    StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.DuplicatesInTheListWillBeRemoved"));
                    returnValue = new ArrayList<>(deduplicate);
                } else {
                    returnValue = rawList;
                }
            }
        } else if (meta.getPropertyDataType() == String.class) {
            // The formatter would be null if this was a standard text field.
            returnValue = normalizeEditedText(propertyValueField.getText());
        } else {
            returnValue = getLiveNumericValue();
        }
        return returnValue;
    }

    /**
     * Validate the eventual saved value without changing the document during typing.
     * Untouched existing values remain verbatim when another property is updated.
     */
    private String normalizeEditedText(String text) {
        return meta.isPreserveWhitespace() || meta.isReadOnlyProperty()
                || Objects.equals(text, initialValue) ? text : text.strip();
    }

    /** JFormattedTextField does not update getValue() until focus is committed; parse its document instead. */
    private Object getLiveNumericValue() {
        String text = propertyValueField.getText();
        if (text == null || text.isBlank()) {
            return null;
        }
        Object committedValue = propertyValueField.getValue();
        if (committedValue != null && text.equals(committedValue.toString())) {
            return committedValue;
        }
        try {
            Object parsed = propertyValueField.getFormatter().stringToValue(text);
            if (parsed instanceof Number number) {
                if (meta.getPropertyDataType() == Integer.class) {
                    return number.intValue();
                }
                return number.longValue();
            }
            return parsed;
        } catch (ParseException e) {
            return text;
        }
    }

    /**
     * @param siblingPropertyNames propertyName keys to look up in the shared componentPropertyEditBoxMap.
     * @return true if any of the named sibling rows currently holds a genuinely set value (a merely-previewed
     * default doesn't count - inputfieldIsUnset()/getValue() already treat that as unset, which is exactly right
     * here too: previewing a default for one of two mutually exclusive fields must not silently satisfy the other).
     */
    private boolean anySiblingHasValue(List<String> siblingPropertyNames) {
        if (componentPropertyEditBoxMap == null) {
            return false;
        }
        for (String siblingPropertyName : siblingPropertyNames) {
            ComponentPropertyEditRow sibling = componentPropertyEditBoxMap.get(siblingPropertyName);
            if (sibling != null && !sibling.missingRequiredValue()) {
                return true;
            }
        }
        return false;
    }

    /**
     * @param siblingPropertyName propertyName key to look up in the shared componentPropertyEditBoxMap.
     * @return true if that sibling row currently holds a genuinely set value (not merely a previewed default -
     * see anySiblingHasValue() above) of Boolean.TRUE.
     */
    private boolean siblingIsTrue(String siblingPropertyName) {
        if (componentPropertyEditBoxMap == null) {
            return false;
        }
        ComponentPropertyEditRow sibling = componentPropertyEditBoxMap.get(siblingPropertyName);
        return sibling != null && Boolean.TRUE.equals(sibling.getValue());
    }

    /**
     * For the given field type, determine if a valid value has been set.
     * @return true if the field is empty or unset
     */
    private boolean isTypedCollection() {
        return StringCollectionValues.supports(meta.getPropertyDataType());
    }

    public boolean inputfieldIsUnset() {
        if (isTypedCollection()) return getValue() == null;
        boolean fieldNotSet = false;
        // For boolean we don't current support unset @todo support unset if we need to

        Object value = getValue();
        if (value == null) {
            fieldNotSet = true;
        } else if (isList) {
            List<?> listValue = (List<?>) value;
            fieldNotSet = listValue.isEmpty() ||
                    (listValue.size() == 1 && listValue.get(0) instanceof String && ((String)listValue.get(0)).isEmpty());
        } else if (meta.getPropertyDataType() == String.class) {
            fieldNotSet = ((String)value).isEmpty();
        } else if (meta.getPropertyDataType() == Long.class || meta.getPropertyDataType() == Integer.class) {
            if (value instanceof Long) {
                fieldNotSet = ((Long)value == 0);
            } else if (value instanceof Integer) {
                fieldNotSet = ((Integer)value == 0);
            }
        }
        return fieldNotSet;
    }

    /**
     * Validates the values populated
     * @return a populated ValidationInfo array if there are any validation issues.
     */
    private boolean missingRequiredValue() {
        Object value = getValue();
        return inputfieldIsUnset() || value instanceof Collection<?> entries && entries.isEmpty()
                || value instanceof Map<?, ?> mappings && mappings.isEmpty();
    }

    protected List<ValidationInfo> doValidateAll() {
        //@todo setup once in class and clear down
        List<ValidationInfo> result = new ArrayList<>();
        if (isTypedCollection() && getValue() instanceof String)
            result.add(new ValidationInfo(StudioBundle.message("collection.InvalidLegacy"), propertyValueField));
        if ((meta.getPropertyDataType() == Integer.class
                || meta.getPropertyDataType() == Long.class)
                && getValue() instanceof String) {
            result.add(new ValidationInfo(meta.getPropertyName() + " must be a valid number", getOverridingInputField()));
        }
        // 1. force population of mandatory properties - either unconditionally, or conditionally where none of
        // this property's mandatoryUnlessAnyOf siblings has been genuinely set (e.g. an SFTP consumer's password
        // is only required if privateKeyFilename hasn't been supplied instead, and vice versa).
        if (meta.isMandatory() && missingRequiredValue()) {
            result.add(new ValidationInfo(componentProperty.getMeta().getPropertyName() + " must be set to a valid value", getOverridingInputField()));
        } else if (meta.hasMandatoryUnlessAnyOf() && missingRequiredValue() && !anySiblingHasValue(meta.getMandatoryUnlessAnyOf())) {
            result.add(new ValidationInfo(componentProperty.getMeta().getPropertyName() + " must be set, unless "
                    + String.join(" or ", meta.getMandatoryUnlessAnyOf()) + " is provided instead", getOverridingInputField()));
        } else if (meta.hasMandatoryIfTrue() && missingRequiredValue() && siblingIsTrue(meta.getMandatoryIfTrue())) {
            result.add(new ValidationInfo(componentProperty.getMeta().getPropertyName() + " must be set, because "
                    + meta.getMandatoryIfTrue() + " is enabled", getOverridingInputField()));
        }
        // 2. Validate populated values. Required empty fields are handled above;
        // optional fields must remain clearable even when their pattern requires a value.
        if (!inputfieldIsUnset()) {
            String issue = patternValidationMessage(meta, getValue());
            if (issue != null) result.add(new ValidationInfo(issue, getOverridingInputField()));
        }
        String feedback = result.isEmpty() ? null : result.get(0).message;
        if (propertyValueField != null) {
            propertyValueField.putClientProperty("JComponent.outline", feedback == null ? null : "error");
            propertyValueField.setToolTipText(PropertyHelpSupport.tooltip(meta, feedback));
        }
        propertyTitleField.setIcon(feedback == null ? null : AllIcons.General.Error);
        propertyTitleField.setToolTipText(PropertyHelpSupport.tooltip(meta, feedback));
        return result;
    }

    /** Typed collection patterns apply per entry; legacy comma-separated patterns apply to the whole list. */
    static String patternValidationMessage(ComponentPropertyMeta meta, Object value) {
        if (!meta.hasValidation() || value == null) return null;
        value = meta.patternValidationValue(value);
        if (value instanceof List<?> entries) {
            for (int i = 0; i < entries.size(); i++) {
                if (!(entries.get(i) instanceof String text) || !meta.matchesValidation(text)) {
                    return StudioBundle.message("validation.CollectionEntry", meta.getPropertyName(), i + 1, meta.getValidationMessage());
                }
            }
        } else if (value instanceof String text && !meta.matchesValidation(text)) {
            return meta.getPropertyName() + ": " + meta.getValidationMessage();
        }
        return null;
    }

    /**
     * Determine if the edit box has a valid value
     * @return true if the editbox has a non-whitespace / real value.
     */
    boolean editBoxHasValue() {
        boolean hasValue = false;

        Object value = getValue();
        if (value instanceof String) {
            if (!((String) value).isEmpty()) {
                hasValue = true;
            }
        } else {
            hasValue = (value != null);
        }

        return hasValue;
    }

    /**
     * @param query a search term in any case/whitespace - normalised internally, so callers never need to
     *              pre-process it. A null/blank term always matches (nothing typed yet means show everything).
     * @return true if this row's property name, display label, or help text contains the term.
     */
    public boolean matchesSearch(String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String normalizedQuery = query.trim().toLowerCase();
        return containsIgnoreCase(meta.getDisplayLabel(), normalizedQuery)
                || containsIgnoreCase(meta.getPropertyName(), normalizedQuery)
                || containsIgnoreCase(meta.getHelpText(), normalizedQuery);
    }

    private static boolean containsIgnoreCase(String haystack, String normalizedNeedle) {
        return haystack != null && haystack.toLowerCase().contains(normalizedNeedle);
    }

    /**
     * Show/hide every rendered component for this row (label and input, plus any auxiliary buttons/indicators) -
     * used by the properties-search filter. GridBagLayout reclaims a row's space once every component in it
     * reports isVisible()==false, so hidden rows leave no blank gap in the parent panel.
     */
    private boolean matchesVisibilityFilter = true;
    private boolean applicable = true;

    /** Recipe applicability and the properties search must both permit displaying a row. */
    public void setApplicable(boolean applicable) {
        this.applicable = applicable;
        setRowVisible(matchesVisibilityFilter);
    }

    public void setRowVisible(boolean visible) {
        matchesVisibilityFilter = visible;
        visible = visible && applicable;
        propertyTitleField.setVisible(visible);
        if (dataValidationHelper != null) {
            dataValidationHelper.setVisible(visible);
        }
        if (defaultValueButton != null) {
            defaultValueButton.setVisible(visible);
        }
        if (chooseValueButton != null) {
            chooseValueButton.setVisible(visible);
        }
        if (rowOverwriteCheckBox != null) {
            rowOverwriteCheckBox.setVisible(visible);
        }
        if (affectsUserImplementedClassIndicator != null) {
            affectsUserImplementedClassIndicator.setVisible(visible);
        }
        ComponentInput inputField = getInputField();
        if (inputField != null) {
            inputField.setVisible(visible);
        }
    }

    /**
     * Usually the final step of edit, update the original value object with the entered data
     */
    public ComponentProperty updateValueObjectWithEnteredValues() {
        Object value = getValue();
        componentProperty.setValue(value);
        if (value instanceof String text) {
            if (isChoiceProperty() && meta.isChoicesEditable()) {
                propertyChoiceValueField.setSelectedItem(text);
            } else if (!isChoiceProperty() && propertyValueField != null
                    && !text.equals(propertyValueField.getText())) {
                propertyValueField.setValue(text);
            }
        }
        return componentProperty;
    }

    /**
     * Determine if the data entered differs from the value object (componentProperty)
     * @return true if the property has been altered
     */
    public boolean propertyValueHasChanged() {
        Object enteredValue = getValue();
        // Compare list contents so selecting a component alone does not count as an edit.
        // Filename regexes retain their brackets in getListAsText, so removing a legacy wrapper
        // is detected as a real correction rather than mistaken for the unchanged displayed value.
        if (isList && initialValue instanceof String text) {
            String displayed = getListAsText(text);
            Object initialList = displayed.isBlank() ? null : Arrays.asList(displayed.split("\\s*,\\s*"));
            return !Objects.equals(initialList, enteredValue);
        }
        return ((initialValue == null && editBoxHasValue()) ||
                (initialValue != null && !initialValue.equals(enteredValue)));
    }

    public Project getProject() { return project; }

    void makeReadOnly() {
        getInputField().setEnabled(false);
        for (AbstractButton edit : new AbstractButton[] {defaultValueButton, chooseValueButton, dataValidationHelper, rowOverwriteCheckBox}) {
            if (edit != null) edit.setEnabled(false);
        }
    }

    public JLabel getPropertyTitleField() {
        return propertyTitleField;
    }
    public JButton getDataValidationHelper() {
        return dataValidationHelper;
    }
    public JButton getDefaultValueButton() {
        return defaultValueButton;
    }
    public JButton getChooseValueButton() {
        return chooseValueButton;
    }
    public JFormattedTextField getOverridingInputField() {
        return propertyValueField;
    }

    public ComponentPropertyMeta getMeta() {
        return meta;
    }
    public boolean isMandatory() {
        return meta.isMandatory();
    }
    public ComponentProperty getComponentProperty() {
        return componentProperty;
    }

    public JLabel getAffectsUserImplementedClassIndicator() {
        return affectsUserImplementedClassIndicator;
    }

    public JCheckBox getRowOverwriteCheckBox() {
        return rowOverwriteCheckBox;
    }

    public boolean isProtectedFromOverwrite() {
        return meta.isProtectFromOverwrite();
    }

    /**
     * @return true if this property's generated stub may be (re)written: either it never had a value before
     * (first-time generation, nothing to protect), or the user has explicitly ticked this row's checkbox.
     */
    public boolean isRowOverwriteAllowed() {
        return initialValue == null || (rowOverwriteCheckBox != null && rowOverwriteCheckBox.isSelected());
    }
}
