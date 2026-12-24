package org.ikasan.studio.ui.component.properties;

import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.Dimension;
import java.util.*;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import javax.swing.*;
import javax.swing.JLabel;
import javax.swing.border.TitledBorder;
import org.ikasan.studio.StudioRuntimeException;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.conversion.ConversionRecipeMatcher;
import org.ikasan.studio.core.diagnostics.StudioDiagnosticEvent;
import org.ikasan.studio.core.generation.GenerationRequest;
import org.ikasan.studio.core.generator.GeneratorUtils;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.metapack.model.ConversionRecipeMeta;
import org.ikasan.studio.core.model.analysis.HarnessOverrides;
import org.ikasan.studio.core.model.command.UserClassReference;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.configuration.HarnessOverridesDialog;
import org.ikasan.studio.intellij.editor.IkasanStudioEditorService;
import org.ikasan.studio.intellij.execution.HarnessOverrideService;
import org.ikasan.studio.intellij.execution.IkasanDebugSessionService;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.psi.FlowPackageRefactoring.Plan;
import org.ikasan.studio.intellij.psi.FlowPackageRefactoring;
import org.ikasan.studio.intellij.psi.StudioPsiUtils;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.intellij.testing.FlowTestPropertyWarnings;
import org.ikasan.studio.intellij.testing.FlowTestRenameRefactoring.RenameBlockedException;
import org.ikasan.studio.intellij.testing.FlowTestRenameRefactoring;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.ComponentNavigationAvailability;
import org.ikasan.studio.ui.actions.NavigateToCodeAction;
import org.ikasan.studio.ui.actions.NavigateToPropertiesAction;
import org.ikasan.studio.ui.component.properties.RegenerateUserClassDialog.AffectedClass;
import org.ikasan.studio.ui.theme.ThemeAwareColors;

import static org.ikasan.studio.core.metapack.model.ComponentPropertyMeta.VERSION;
import static org.ikasan.studio.ui.UiContext.PALETTE_TAB_INDEX;

/**
 * Encapsulate the properties entry from a UI and validity perspective.
 */
@SuppressWarnings("rawtypes")
public class ComponentPropertiesPanel extends PropertiesPanel {
    enum PendingEditChoice { APPLY, DISCARD, CANCEL }

    /**
     * Shared by both {@link #confirmSelectionChangeWithPendingEdits(BasicElement)} and
     * {@link #preparePendingChangesForLaunch()} so they agree on what each of UnsavedPropertyChangesDialog's
     * choices mean - both navigation choices decline to apply or discard anything, exactly like the plain
     * Cancel, with the navigation side effect handled by the caller.
     */
    static PendingEditChoice pendingEditChoice(UnsavedPropertyChangesDialog.Choice dialogChoice) {
        return switch (dialogChoice) {
            case APPLY -> PendingEditChoice.APPLY;
            case DISCARD -> PendingEditChoice.DISCARD;
            case JUMP_TO_PROPERTIES, JUMP_TO_CODE, CANCEL -> PendingEditChoice.CANCEL;
        };
    }
    public static final Logger LOG = Logger.getInstance("ComponentPropertiesPanel");
    private transient List<ComponentPropertyEditRow> componentPropertyEditRowList;
    private HtmlScrollingDisplayPanel htmlScrollingDisplayPanel;
    private boolean isExpanded;
    @SuppressWarnings("rawtypes")
    private JBPanel optionalPropertiesEditorPanel;
    @SuppressWarnings("rawtypes")
    private JBPanel optionalPropertiesExpandPanel;
    private JButton toggleOptionalPropertiesButton;
    private JButton setDefaultsButton;
    private JButton clearDefaultsButton;
    // Only visible when the selected component is a FlowUserImplementedElement (Broker, Converter, etc.) - see
    // populatePropertiesEditorPanel(). Lets the user force a resync of a hand-written class against its current
    // properties without first having to change (and revert) some unrelated property just to trigger doOKAction's
    // changed-property-driven regenerate.
    private JButton regenerateClassButton;
    private boolean updateUserCodeManually;
    private JButton cancelEditsButton;
    private JLabel harnessOverrideStatus;
    private final SimpleChangeListener listenerForAnyEditChanges;
    /** Reveal a reported property, including optional rows hidden by the current search/collapse state. */
    public void revealProperty(String property) {
        ComponentPropertyEditRow row = componentPropertyEditBoxMap.get(property);
        if (row == null) return;
        if (propertySearchField != null) propertySearchField.setText(property);
        ComponentInput input = row.getInputField();
        if (input != null) SwingUtilities.invokeLater(() -> {
            JComponent field = input.getFirstFocusComponent();
            if (field != null && field.isShowing()) {
                field.scrollRectToVisible(field.getVisibleRect());
                field.requestFocusInWindow();
            }
        });
    }

    private final Map<String, ComponentPropertyEditRow> componentPropertyEditBoxMap = new HashMap<>();
    private CompletableFuture<Void> latestGeneration = CompletableFuture.completedFuture(null);

    /**
     * Group display order: for everything else, the order groups were first encountered while walking properties
     * sorted by propertyDisplayOrder - i.e. whichever group's lowest-propertyDisplayOrder member is smallest comes
     * first, letting metapack authors control group sequence the same way they control in-group property order.
     * "Miscellaneous" is always second-to-last and "advanced" is always last, regardless of that natural order.
     */
    private static Comparator<String> groupDisplayOrderFor(Map<String, ?> groupedOptionalProperties) {
        List<String> naturalOrder = new ArrayList<>(groupedOptionalProperties.keySet());
        return Comparator.comparingInt(ComponentPropertiesPanel::groupDisplayRank).thenComparingInt(naturalOrder::indexOf);
    }

    private static int groupDisplayRank(String group) {
        if (ComponentPropertyMeta.PROPERTY_GROUP_ADVANCED.equalsIgnoreCase(group)) return 2;
        if (ComponentPropertyMeta.PROPERTY_GROUP_MISCELLANEOUS.equalsIgnoreCase(group)) return 1;
        return 0;
    }

    private static String groupDisplayLabel(String group) {
        if (group == null || group.isEmpty()) return group;
        return Character.toUpperCase(group.charAt(0)) + group.substring(1);
    }

    /**
     * Convenience wrapper for cleaner code in this class.
     * Delegates to centralized ThemeAwareColors utility.
     */
    private static Color getThemeAwareBackgroundColor() {
        return ThemeAwareColors.getBackgroundColor();
    }

    /**
     * Convenience wrapper for cleaner code in this class.
     * Delegates to centralized ThemeAwareColors utility.
     */
    private static Color getThemeAwareBorderColor() {
        return ThemeAwareColors.getBorderColor();
    }
    /**
     * Create the ComponentPropertiesPanel
     * Note that this panel could be reused for different ComponentPropertiesPanel, it is the super.updateTargetComponent
     * that will set the property to be exposed / edited.
     * @param project is the Intellij project instance
     * @param componentInitialisation true if this is for the popup version i.e. the first configuration of this component,
     *                                false if this is for the canvas sidebar.
     */
    public ComponentPropertiesPanel(Project project, boolean componentInitialisation) {
        super(project, componentInitialisation, true);
        this.setBorder(null);
        listenerForAnyEditChanges = () -> {
            if (isJavaManaged()) return;
            List<ValidationInfo> validationIssues = doValidateAll();
            boolean hasValidationIssues = !validationIssues.isEmpty();
            boolean hasPendingChanges = dataHasChangedAndOKToProcess();
            boolean okToProcess = hasPendingChanges && !hasValidationIssues;
            if (cancelEditsButton != null) cancelEditsButton.setEnabled(hasPendingChanges);
            // A disabled button still shows its tooltip on hover (Swing dispatches hover/mouse-motion events to
            // disabled components; only the click itself is suppressed), and the pulsating border draws the
            // developer's eye there in the first place - without both, a validation failure (e.g. a duplicate
            // component name) just disabled the button with no visible explanation at all. Applied to both the
            // in-canvas sidebar's own button AND, via getPropertiesDialogue(), the first-time popup's OK button -
            // DialogWrapper's own doValidateAll()-based balloon requires explicitly opting in to continuous
            // validation (startTrackingValidation()), which this codebase never does, so the popup had exactly
            // the same silent-disable problem.
            String tooltip = hasValidationIssues ? StudioUIUtils.joinValidationMessages(validationIssues) : null;
            if (updateCodeButton != null) {
                updateCodeButton.setEnabled(okToProcess);
                updateCodeButton.setToolTipText(tooltip);
                StudioUIUtils.setAttentionPulse(updateCodeButton, hasPendingChanges || hasValidationIssues);
            }
            if (getPropertiesDialogue() != null) {
                getPropertiesDialogue().setOKActionEnabled(okToProcess);
                getPropertiesDialogue().setValidationFeedback(hasValidationIssues, tooltip);
            }
            // Regenerating the stub class only makes sense once the model is in a settled state - not while
            // Update Code is enabled (there are unsaved edits it would ignore, regenerating against stale
            // values) and not while it's pulsating (the edits aren't even valid yet). Disabling it in both
            // cases avoids a confusing "regenerate against what, exactly?" moment.
            if (regenerateClassButton != null) {
                regenerateClassButton.setEnabled(!okToProcess && !hasValidationIssues);
            }
        };
        if (footerPanel != null) {
            cancelEditsButton = new JButton(StudioBundle.message("button.Cancel"));
            cancelEditsButton.setToolTipText(StudioBundle.message("tooltip.CancelPropertyEdits"));
            cancelEditsButton.setEnabled(false);
            cancelEditsButton.addActionListener(e -> {
                populatePropertiesEditorPanel();
                redrawPanel();
            });
            footerPanel.add(cancelEditsButton);
            regenerateClassButton = new JButton(StudioBundle.message("button.RegenerateClass"));
            regenerateClassButton.setToolTipText(StudioBundle.message("tooltip.RegenerateClass"));
            regenerateClassButton.addActionListener(e -> regenerateSelectedUserImplementedClass());
            regenerateClassButton.setVisible(false);
            footerPanel.add(regenerateClassButton);
        }
    }

    @Override
    public void dispose() {
        StudioUIUtils.setAttentionPulse(updateCodeButton, false);
        super.dispose();
    }

    /**
     * This method is invoked when we have checked it's OK to process the panel i.e. all items are valid
     */
    protected void doOKAction() {
        if (isJavaManaged()) return;
        boolean renamed = propertyHasChanged(ComponentPropertyMeta.NAME);
        updateUserCodeManually = false;
        // Save the model independently of the user's choice to maintain or regenerate their implementation.
        if (!confirmFlowPackageChange()) {
            return;
        }
        List<String> changedAffectingProperties = getSelectedComponent() instanceof Flow
                ? List.of() : getChangedAffectsUserImplementedClassPropertyLabels();
        if (!changedAffectingProperties.isEmpty() && !confirmRegenerateUserImplementedClass(changedAffectingProperties)) {
            return;
        }

        if (!refactorComponentTestReferences()) return;

        if (dataHasChangedAndOKToProcess()) {
            UiContext uiContext = project.getService(UiContext.class);
            StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("message.CodeGenerationInProgressPleaseWait"));
            // If the meta version has changed, we need to rerender the screen
            boolean metaPackChanged = getSelectedComponent().getComponentMeta().isModule() && propertyHasChanged(VERSION);
            updateComponentsWithNewValues();
            project.getService(IkasanDebugSessionService.class)
                    .markRestartRequired(getSelectedComponent());
            if (getSelectedComponent() instanceof FlowElement router
                    && router.getComponentMeta().isRouter()
                    && router.getContainingFlowRoute() != null) {
                // routeNames may just have changed (a route added/renamed) - childRoutes only ever get built
                // from it during a full model.json reload, so a live edit needs the same sync a fresh router
                // drop does (see DesignerCanvas#syncChildRoutesForRouter), or new branches have nothing to
                // drop components into.
                try {
                    router.getContainingFlowRoute().syncChildRoutesForRouter(uiContext.getIkasanModule().getMetaVersion(), router);
                } catch (StudioBuildException se) {
                    LOG.warn("STUDIO: A studio exception was raised while syncing child routes for router " + router.getIdentity() + ", please investigate: " + se.getMessage() + " Trace: " + Arrays.asList(se.getStackTrace()));
                }
            }
            // ComponentPropertyEditRow#initialValue is captured once, at row construction, and is immutable -
            // rebuilding the rows against the just-committed model is the only way to make
            // dataHasChangedAndOKToProcess() (and so isDebugModuleRunning-time callers like
            // LaunchApplicationAction's unsaved-changes check) correctly see "no changes" again after a
            // successful save, rather than comparing forever against the pre-edit values.
            populatePropertiesEditorPanel();
            redrawPanel();
            if (getSelectedComponent() instanceof FlowUserImplementedElement implementation) {
                implementation.setOverwriteEnabled(!updateUserCodeManually && !changedAffectingProperties.isEmpty());
                implementation.setUserClassGenerationDeferred(updateUserCodeManually);
            }
            applyProtectFromOverwritePermissions();
            GenerationRequest generationRequest;
            if (getSelectedComponent() instanceof Module) {
                // Module properties include package/meta-pack switches whose impact is intentionally broad.
                generationRequest = GenerationRequest.full();
            } else if (getSelectedComponent() instanceof Flow flow) {
                generationRequest = GenerationRequest.moduleStructure(flow);
            } else if (getSelectedComponent() instanceof FlowElement flowElement
                    && flowElement.getContainingFlow() != null) {
                generationRequest = GenerationRequest.flow(flowElement.getContainingFlow());
            } else {
                generationRequest = GenerationRequest.full();
            }
            latestGeneration = StudioProjectFiles.refreshCodeFromModel(project, generationRequest);
            if (renamed) latestGeneration.thenRun(() ->
                    FlowTestPropertyWarnings.checkAfterRename(project));
            if (updateUserCodeManually) {
                StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("message.UpdateUserCodeManuallyReminder"));
            }
            // Intellij startup is multi-threaded so caution is required.
            if (metaPackChanged && uiContext.getPalettePanel() != null) {
                uiContext.getPalettePanel().resetPallette();
            }
            uiContext.getCanvasPanel().disableH2Button(uiContext.getIkasanModule().getUseEmbeddedH2());
            uiContext.getDesignerCanvas().setInitialiseAllDimensions(true);
            uiContext.getDesignerCanvas().repaint();
            uiContext.getPalettePanel().repaint();
            // Stay on the Properties tab after Update Code - populatePropertiesEditorPanel() (called above) and
            // updateComponentsWithNewValues() (called above that) both already leave it here; this used to
            // switch to Palette afterwards, which discarded that and jumped the user away from the panel they
            // were just working in.
            uiContext.setRightTabbedPaneFocus(UiContext.PROPERTIES_TAB_INDEX);
        } else {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.DataHasntChangedIgnoringOKAction"));
        }
    }

    /**
     * Resolves pending edits before the reusable sidebar is pointed at another model element. Without this
     * hand-off, updateTargetComponent rebuilds every editor row from the newly selected component and
     * silently discards text still held by the old rows. The developer explicitly chooses to apply or discard
     * the edits, or cancels the selection change.
     *
     * @param clickedComponent the clicked target, retained while the current component's property rows remain dirty
     * @return true when selection may change; false when validation failed or the user declined a required
     * generated-class overwrite confirmation.
     */
    public boolean confirmSelectionChangeWithPendingEdits(BasicElement clickedComponent) {
        if (!dataHasChangedAndOKToProcess()) {
            return true;
        }
        String[] componentAndProperties = describePendingEditsForDialog();
        UnsavedPropertyChangesDialog.Choice choice = showUnsavedPropertyChangesDialog(
                StudioBundle.message("message.UnsavedPropertyChangesBeforeSelectionChange", componentAndProperties[0], componentAndProperties[1]),
                componentAndProperties[0], clickedComponent);
        boolean mayChangeSelection = resolveSelectionChange(pendingEditChoice(choice));
        if (choice == UnsavedPropertyChangesDialog.Choice.JUMP_TO_PROPERTIES && clickedComponent != null) {
            new NavigateToPropertiesAction(project, clickedComponent).actionPerformed(null);
        } else if (choice == UnsavedPropertyChangesDialog.Choice.JUMP_TO_CODE && clickedComponent != null) {
            new NavigateToCodeAction(project, clickedComponent, true).actionPerformed(null);
        }
        return mayChangeSelection;
    }

    boolean resolveSelectionChange(PendingEditChoice choice) {
        if (choice == PendingEditChoice.DISCARD) return true;
        if (choice == PendingEditChoice.CANCEL) return false;
        List<ValidationInfo> validationIssues = doValidateAll();
        if (!validationIssues.isEmpty()) {
            ValidationInfo firstIssue = validationIssues.get(0);
            if (firstIssue.component != null && firstIssue.component.isVisible()) {
                firstIssue.component.requestFocusInWindow();
            }
            Messages.showErrorDialog(project,
                    StudioUIUtils.joinValidationMessages(validationIssues),
                    StudioBundle.message("dialog.ValidationError"));
            return false;
        }

        doOKAction();
        // Declining a generated-class confirmation intentionally leaves the editor dirty. Keep the current
        // selection in that case so those edits remain available rather than being discarded.
        return !dataHasChangedAndOKToProcess();
    }

    /** Resolves unsaved edits for Run/Debug and returns generation completion; null means cancel. */
    public CompletableFuture<Void> preparePendingChangesForLaunch() {
        if (!dataHasChangedAndOKToProcess()) {
            return latestGeneration;
        }
        String[] componentAndProperties = describePendingEditsForDialog();
        UnsavedPropertyChangesDialog.Choice choice = showUnsavedPropertyChangesDialog(
                StudioBundle.message("message.UnsavedPropertyChangesBeforeLaunch", componentAndProperties[0], componentAndProperties[1]),
                componentAndProperties[0]);
        CompletableFuture<Void> result = resolveLaunch(pendingEditChoice(choice));
        if (choice == UnsavedPropertyChangesDialog.Choice.JUMP_TO_PROPERTIES) {
            jumpToPropertiesForCurrentSelection();
        }
        return result;
    }

    private UnsavedPropertyChangesDialog.Choice showUnsavedPropertyChangesDialog(String message, String componentName) {
        return showUnsavedPropertyChangesDialog(message, componentName, null);
    }

    private UnsavedPropertyChangesDialog.Choice showUnsavedPropertyChangesDialog(
            String message, String componentName, BasicElement clickedComponent) {
        ComponentNavigationAvailability navigation = ComponentNavigationAvailability.forComponent(project, clickedComponent);
        UnsavedPropertyChangesDialog dialog = new UnsavedPropertyChangesDialog(project,
                StudioBundle.message("dialog.UnsavedPropertyChanges"), message, componentName, getChangedPropertyDetails(),
                navigation.code() ? clickedComponent.getIdentity() : null,
                navigation.properties() ? clickedComponent.getIdentity() : null);
        dialog.show();
        return dialog.getChoice();
    }

    /** Opens/focuses the Studio editor and switches to the Properties tab - see UnsavedPropertyChangesDialog. */
    private void jumpToPropertiesForCurrentSelection() {
        // Tab focus first: it's synchronous and always correct, so it must land even if opening/focusing the
        // editor itself (heavier platform machinery, e.g. when the tab was already closed) ever fails.
        project.getService(UiContext.class).setRightTabbedPaneFocus(UiContext.PROPERTIES_TAB_INDEX);
        project.getService(IkasanStudioEditorService.class).open();
    }

    CompletableFuture<Void> resolveLaunch(PendingEditChoice choice) {
        if (choice == PendingEditChoice.DISCARD) return CompletableFuture.completedFuture(null);
        if (choice == PendingEditChoice.CANCEL) return null;
        List<ValidationInfo> validationIssues = doValidateAll();
        if (!validationIssues.isEmpty()) {
            Messages.showErrorDialog(project, StudioUIUtils.joinValidationMessages(validationIssues),
                    StudioBundle.message("dialog.ValidationError"));
            return null;
        }
        doOKAction();
        return dataHasChangedAndOKToProcess() ? null : latestGeneration;
    }

    /**
     * "Regenerate Class" button handler: force-regenerates the selected {@link FlowUserImplementedElement}'s own
     * hand-written class from its current properties, without requiring any property to actually change first -
     * contrast {@link #doOKAction()}, whose confirm+regenerate flow only ever fires as a side effect of a real
     * edit. Reuses the same confirm/backup ({@link #confirmForceRegenerateUserImplementedClass()}) and
     * overwrite-enable/refresh plumbing doOKAction uses for a component self-edit, so this doesn't need to
     * duplicate any of the generation logic itself.
     */
    private void regenerateSelectedUserImplementedClass() {
        if (isJavaManaged()) return;
        if (!(getSelectedComponent() instanceof FlowUserImplementedElement flowUserImplementedElement)
                || flowUserImplementedElement.getContainingFlow() == null) {
            return;
        }
        if (!confirmForceRegenerateUserImplementedClass()) {
            return;
        }
        StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("message.CodeGenerationInProgressPleaseWait"));
        flowUserImplementedElement.setOverwriteEnabled(true);
        project.getService(IkasanDebugSessionService.class)
                .markRestartRequired(flowUserImplementedElement);
        StudioProjectFiles.refreshCodeFromModel(project, GenerationRequest.flow(flowUserImplementedElement.getContainingFlow()));
    }

    /**
     * @return the display labels of changed properties that affect a user implemented class, in row order.
     */
    private List<String> getChangedAffectsUserImplementedClassPropertyLabels() {
        return getChangedPropertyLabels(ComponentPropertyMeta::isAffectsUserImplementedClass);
    }

    /**
     * @return the display labels of every changed property on the currently selected component, in row order -
     * used to tell the developer exactly what they are about to apply or discard (see
     * {@link #describePendingEditsForDialog()}).
     */
    private List<String> getChangedPropertyLabels() {
        return getChangedPropertyLabels(meta -> true);
    }

    private List<String> getChangedPropertyLabels(Predicate<ComponentPropertyMeta> includeIf) {
        List<String> changedPropertyLabels = new ArrayList<>();
        if (componentPropertyEditRowList != null) {
            for (ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
                ComponentPropertyMeta meta = componentPropertyEditRow.getMeta();
                if (includeIf.test(meta) && componentPropertyEditRow.propertyValueHasChanged()) {
                    changedPropertyLabels.add(meta.getDisplayLabel() != null ? meta.getDisplayLabel() : meta.getPropertyName());
                }
            }
        }
        return changedPropertyLabels;
    }

    /**
     * The old-&gt;new value of every changed property on the currently selected component, for
     * UnsavedPropertyChangesDialog's expandable "Show Details" section - so a developer who doesn't recognise
     * having made a change can see exactly what it was, rather than only that something on this component
     * changed. {@code getComponentProperty().getValue()} is safe to read as "the old value" here: nothing
     * writes into it until doOKAction() actually applies the row, which by definition hasn't happened yet
     * while this dialog is being shown.
     */
    private List<UnsavedPropertyChangesDialog.PropertyChangeDetail> getChangedPropertyDetails() {
        List<UnsavedPropertyChangesDialog.PropertyChangeDetail> details = new ArrayList<>();
        if (componentPropertyEditRowList != null) {
            for (ComponentPropertyEditRow row : componentPropertyEditRowList) {
                if (row.propertyValueHasChanged()) {
                    ComponentPropertyMeta meta = row.getMeta();
                    String label = meta.getDisplayLabel() != null ? meta.getDisplayLabel() : meta.getPropertyName();
                    details.add(new UnsavedPropertyChangesDialog.PropertyChangeDetail(label,
                            formatPropertyValueForDisplay(row.getComponentProperty().getValue()),
                            formatPropertyValueForDisplay(row.getValue())));
                }
            }
        }
        return details;
    }

    private static String formatPropertyValueForDisplay(Object value) {
        return value == null ? StudioBundle.message("label.EmptyValue") : value.toString();
    }

    /**
     * Names the currently selected component and its changed properties, for the unsaved-changes dialogs shown
     * before a selection change ({@link #confirmSelectionChangeWithPendingEdits(BasicElement)}) or a launch
     * ({@link #preparePendingChangesForLaunch()}) - so the developer isn't left guessing which of possibly
     * several components on the canvas, and which of its properties, the dialog is actually about.
     * @return a two-element array: [0] the selected component's display name, [1] its changed property labels
     * joined for display. Falls back to generic wording if the component has no identity yet.
     */
    private String[] describePendingEditsForDialog() {
        IkasanObject selected = getSelectedComponent();
        String componentName = selected instanceof BasicElement basicElement && basicElement.getIdentity() != null
                && !basicElement.getIdentity().isBlank()
                ? basicElement.getIdentity()
                : StudioBundle.message("label.UnnamedComponent");
        List<String> changedPropertyLabels = getChangedPropertyLabels();
        String propertyList = changedPropertyLabels.isEmpty()
                ? StudioBundle.message("label.UnknownProperties")
                : String.join(", ", changedPropertyLabels);
        return new String[]{componentName, propertyList};
    }

    /**
     * A hand-written class the pending change relates to: {@code flow}/{@code className} to compute old/new
     * package (module-level relocation case), {@code description} for the confirmation dialog, {@code file}
     * (may be null if nothing has been generated yet) for the optional backup (component self-edit case).
     */
    private record AffectedUserImplementedClass(Flow flow, String className, RegenerateUserClassDialog.AffectedClass description, UserClassReference userClassReference) {}

    private boolean refactorComponentTestReferences() {
        if (!(getSelectedComponent() instanceof FlowElement element) || element.getContainingFlow() == null) return true;
        ComponentPropertyEditRow row = componentPropertyEditRowList.stream()
                .filter(r -> r.getPropertyKey().equals(element.getIdentityPropertyMetaKey()))
                .findFirst().orElse(null);
        if (row == null || !row.propertyValueHasChanged() || !(row.getValue() instanceof String name)) return true;
        UiContext context = project.getService(UiContext.class);
        if (!context.tryBeginMigration()) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.FlowRenameBusy"));
            return false;
        }
        try {
            FlowTestRenameRefactoring.renameComponentAndSave(
                    project, context.getIkasanModule(), element, name);
            return true;
        } catch (ProcessCanceledException cancelled) {
            throw cancelled;
        } catch (RenameBlockedException blocked) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("flowTest.renameFailed", blocked.getMessage()));
            return false;
        } catch (RuntimeException failure) {
            LOG.warn("Component test refactoring failed", failure);
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("flowTest.renameFailed", failure.getMessage()));
            return false;
        } finally { context.endMigration(); }
    }

    /** Refactor existing implementations before committing the name or generating any new stubs. */
    private boolean confirmFlowPackageChange() {
        if (!(getSelectedComponent() instanceof Flow flow)) return true;
        ComponentPropertyEditRow row = componentPropertyEditBoxMap.get(ComponentPropertyMeta.NAME);
        if (row == null || !row.propertyValueHasChanged() || !(row.getValue() instanceof String name)) return true;
        UiContext context = project.getService(UiContext.class);
        Module module = context.getIkasanModule();
        String oldPackage = GeneratorUtils.getUserImplementedClassesPackageName(module, flow);
        String newPackage = module.getApplicationPackageName() + "."
                + StudioBuildUtils.toJavaPackageName(name);
        if (!context.tryBeginMigration()) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.FlowRenameBusy"));
            return false;
        }
        try {
            Plan plan = FlowPackageRefactoring.prepare(project, module, flow, name);
            if (plan == null) return false;
            if (!oldPackage.equals(newPackage)
                    && !new FlowPackageChangeDialog(project, oldPackage, newPackage, plan.files()).showAndGet()) return false;
            return FlowPackageRefactoring.renameAndSave(plan, module, flow, name);
        } catch (ProcessCanceledException cancelled) {
            throw cancelled;
        } catch (RenameBlockedException blocked) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.FlowRenameFailed", blocked.getMessage()));
            return false;
        } catch (RuntimeException failure) {
            LOG.warn("STUDIO: Flow package refactoring failed", failure);
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.FlowRenameFailed", failure.getMessage()));
            return false;
        } finally {
            context.endMigration();
        }
    }

    /**
     * Ask the user to confirm the pending change, wording it according to what will actually happen to any
     * hand-written class(es) it names:
     * - Editing a {@link FlowUserImplementedElement} directly (Debug, Converter, GenericConsumer, etc.)
     *   really does regenerate that component's own class - {@link #confirmComponentSelfEdit} offers to back it
     *   up first.
     * - Editing the {@link Module} itself does not: {@code doOKAction} only ever flips a component's own
     *   {@code overwriteEnabled}/{@code protectFromOverwrite} gates for the component currently being edited, so
     *   a Module-level property change (name/applicationPackageName/version) never actually touches any other
     *   flow's hand-written class - those files are simply left where they are. If applicationPackageName is
     *   among the changed properties, {@link #confirmModuleLevelEdit} instead names the exact old package to new
     *   package moves the user needs to make themselves (e.g. via IntelliJ's own "Move Package" refactor, which
     *   correctly updates internal references in a way Studio copying a file never could).
     * @return true if the user confirmed, false if they declined.
     */
    private boolean confirmRegenerateUserImplementedClass(List<String> changedPropertyLabels) {
        if (getSelectedComponent() instanceof Module module) {
            return confirmModuleLevelEdit(module, changedPropertyLabels);
        }
        return confirmComponentSelfEdit(changedPropertyLabels);
    }

    /**
     * Editing a {@link FlowUserImplementedElement} directly: its own class really will be regenerated, so name
     * it and offer to back it up first (ticked by default).
     */
    private boolean confirmComponentSelfEdit(List<String> changedPropertyLabels) {
        List<AffectedUserImplementedClass> affected = getAffectedUserImplementedClasses();
        if (affected.isEmpty()) {
            String message = StudioBundle.message("message.ConfirmRegenerateUserImplementedClass", String.join(", ", changedPropertyLabels));
            int choice = Messages.showYesNoCancelDialog(project, message,
                    StudioBundle.message("dialog.ConfirmRegenerateUserImplementedClass"),
                    StudioBundle.message("button.UpdateUserCodeMyself"),
                    StudioBundle.message("button.RegenerateClass"), StudioBundle.message("button.Cancel"), Messages.getWarningIcon());
            updateUserCodeManually = choice == Messages.YES;
            return choice == Messages.YES || choice == Messages.NO;
        }

        String message = StudioBundle.message("message.ConfirmRegenerateUserImplementedClassNamed",
                String.join(", ", changedPropertyLabels));
        return confirmWithOptionalBackup(message, affected, true);
    }

    /**
     * "Regenerate Class" button handler's confirmation: same backup-checkbox dialog {@link #confirmComponentSelfEdit}
     * uses for a changed-property-triggered regenerate, but worded for an explicit force-regenerate - there are
     * no changed properties to name here, since this button doesn't require anything to have actually changed
     * (unlike doOKAction, where a real property edit is what triggers the confirm+regenerate flow in the first place).
     */
    private boolean confirmForceRegenerateUserImplementedClass() {
        List<AffectedUserImplementedClass> affected = getAffectedUserImplementedClasses();
        if (affected.isEmpty()) {
            String message = StudioBundle.message("message.ConfirmForceRegenerateUserImplementedClass");
            return Messages.showYesNoDialog(project, message, StudioBundle.message("dialog.ConfirmRegenerateUserImplementedClass"), Messages.getWarningIcon()) == Messages.YES;
        }

        String message = StudioBundle.message("message.ConfirmForceRegenerateUserImplementedClassNamed");
        return confirmWithOptionalBackup(message, affected);
    }

    /**
     * Shared backup-checkbox confirmation dialog for both the changed-property-triggered regenerate
     * ({@link #confirmComponentSelfEdit}) and the on-demand "Regenerate Class" button
     * ({@link #confirmForceRegenerateUserImplementedClass}) - only the message text differs between the two.
     */
    private boolean confirmWithOptionalBackup(String message, List<AffectedUserImplementedClass> affected) {
        return confirmWithOptionalBackup(message, affected, false);
    }

    private boolean confirmWithOptionalBackup(String message, List<AffectedUserImplementedClass> affected, boolean allowManualUpdate) {
        RegenerateUserClassDialog dialog = new RegenerateUserClassDialog(project, message,
                affected.stream().map(AffectedUserImplementedClass::description).toList(), allowManualUpdate);
        boolean confirmed = dialog.showAndGet();
        if (confirmed && dialog.isManualUpdateSelected()) {
            updateUserCodeManually = true;
            return true;
        }
        if (confirmed && dialog.isBackupSelected()) {
            try {
                for (AffectedUserImplementedClass affectedClass : affected) {
                    StudioProjectFiles.backupUserImplementedClassFile(project, affectedClass.userClassReference());
                }
            } catch (StudioRuntimeException failure) {
                LOG.warn("User class backup failed; regeneration cancelled", failure);
                Messages.showWarningDialog(project,
                        StudioBundle.message("message.UserClassBackupFailed", failure.getMessage()),
                        StudioBundle.message("dialog.ConfirmRegenerateUserImplementedClass"));
                return false;
            }
        }
        return confirmed;
    }

    /**
     * Editing the Module: no other flow's hand-written class is actually touched by this save. If
     * applicationPackageName changed, name the exact old-package-to-new-package move for every affected class so
     * the user can do it themselves; otherwise just note that hand-written classes are not auto-regenerated here.
     */
    private boolean confirmModuleLevelEdit(Module module, List<String> changedPropertyLabels) {
        List<AffectedUserImplementedClass> affected = getAffectedUserImplementedClasses();
        String pendingApplicationPackageName = getPendingApplicationPackageName();

        List<String> relocations = new ArrayList<>();
        if (pendingApplicationPackageName != null) {
            for (AffectedUserImplementedClass affectedClass : affected) {
                String oldPackage = GeneratorUtils.getUserImplementedClassesPackageName(module, affectedClass.flow());
                String newPackage = pendingApplicationPackageName + "." + affectedClass.flow().getJavaPackageName();
                if (!oldPackage.equals(newPackage)) {
                    relocations.add(oldPackage + "." + affectedClass.className() + "  ->  " + newPackage + "." + affectedClass.className());
                }
            }
        }

        String message = relocations.isEmpty()
                ? StudioBundle.message("message.ConfirmModulePropertiesAffectUserImplementedClass", String.join(", ", changedPropertyLabels))
                : StudioBundle.message("message.ConfirmModulePropertiesRequireManualRelocation",
                        String.join(", ", changedPropertyLabels), String.join("\n", relocations));
        return Messages.showYesNoDialog(project, message, StudioBundle.message("dialog.ModulePropertiesAffectUserImplementedClass"), Messages.getWarningIcon()) == Messages.YES;
    }

    /**
     * @return the not-yet-saved applicationPackageName the user has entered, or null if that property isn't
     * among the ones changed on this save (nothing to relocate).
     */
    private String getPendingApplicationPackageName() {
        ComponentPropertyEditRow row = componentPropertyEditBoxMap.get(ComponentPropertyMeta.APPLICATION_PACKAGE_NAME);
        if (row == null || !row.propertyValueHasChanged()) {
            return null;
        }
        Object value = row.getValue();
        return value instanceof String ? (String) value : null;
    }

    /**
     * Name the hand-written class(es) associated with the pending change - see {@link #confirmRegenerateUserImplementedClass}
     * for what each caller does with them. Returns an empty list (rather than guessing) where a class name can't
     * yet be determined - the caller falls back to a generic confirmation message.
     */
    private List<AffectedUserImplementedClass> getAffectedUserImplementedClasses() {
        if (getSelectedComponent() instanceof Module module) {
            List<AffectedUserImplementedClass> affected = new ArrayList<>();
            if (module.getFlows() != null) {
                for (Flow flow : module.getFlows()) {
                    affected.addAll(affectedUserImplementedClassesForFlow(module, flow));
                }
            }
            return affected;
        } else if (getSelectedComponent() instanceof FlowUserImplementedElement flowUserImplementedElement
                && flowUserImplementedElement.getContainingFlow() != null) {
            Module module = project.getService(UiContext.class).getIkasanModule();
            AffectedUserImplementedClass affectedClass = describeAffectedUserImplementedClass(module, flowUserImplementedElement.getContainingFlow(), flowUserImplementedElement);
            return affectedClass != null ? List.of(affectedClass) : List.of();
        }
        return List.of();
    }

    private List<AffectedUserImplementedClass> affectedUserImplementedClassesForFlow(Module module, Flow flow) {
        List<AffectedUserImplementedClass> affected = new ArrayList<>();
        if (flow.getFlowRoute() == null) {
            return affected;
        }
        for (FlowElement component : flow.getFlowRoute().getConsumerAndFlowRouteElements()) {
            if (component instanceof FlowUserImplementedElement) {
                AffectedUserImplementedClass affectedClass = describeAffectedUserImplementedClass(module, flow, component);
                if (affectedClass != null) {
                    affected.add(affectedClass);
                }
            }
        }
        return affected;
    }

    private AffectedUserImplementedClass describeAffectedUserImplementedClass(Module module, Flow flow, FlowElement component) {
        ComponentProperty classNameProperty = component.getProperty(ComponentPropertyMeta.USER_IMPLEMENTED_CLASS_NAME);
        String className = classNameProperty != null ? (String) classNameProperty.getValue() : null;
        if (className == null) {
            return null;
        }
        String componentType = component.getComponentMeta().getComponentTypeMeta().getComponentShortType();
        AffectedClass description = new RegenerateUserClassDialog.AffectedClass(flow.getIdentity(), componentType, className);
        UserClassReference userClassReference = module != null
                ? new UserClassReference(GeneratorUtils.getUserImplementedClassesPackageName(module, flow), className)
                : null;
        return new AffectedUserImplementedClass(flow, className, description, userClassReference);
    }

    /**
     * For each property row protected from overwrite (a bespoke, user-owned stub), record whether the user has
     * given permission to regenerate it this round - either the row's own overwrite checkbox is ticked, or the
     * property never had a value before (first-time generation, nothing to protect). Unlike the component-level
     * {@link FlowUserImplementedElement#isOverwriteEnabled()} flag set above, this runs independently of whether
     * the row's value text itself changed, since the user may tick the box purely to force a regenerate.
     */
    private void applyProtectFromOverwritePermissions() {
        if (componentPropertyEditRowList != null) {
            for (ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
                if (componentPropertyEditRow.isProtectedFromOverwrite()) {
                    componentPropertyEditRow.getComponentProperty().setOverwriteEnabled(componentPropertyEditRow.isRowOverwriteAllowed());
                }
            }
        }
    }


    private boolean isJavaManaged() {
        return StudioProjectFiles.isJavaManaged(project, getSelectedComponent());
    }

    @Override
    public String getPropertiesPanelTitle() {
        String title = super.getPropertiesPanelTitle();
        return isJavaManaged() ? StudioBundle.message("adoption.readOnlyTitle", title) : title;
    }

    private JBPanel ownershipNotice() {
        JBPanel notice = new JBPanel(new BorderLayout());
        JBTextArea text = new JBTextArea(StudioBundle.message("adoption.readOnly"));
        if (getSelectedComponent() instanceof ExceptionResolver resolver) {
            for (ExceptionResolution rule : resolver.getExceptionResolutionList()) {
                text.append("\n" + ExceptionResolutionEditBox.ruleLabel(rule) + " → " + rule.getTheAction());
                if (rule.getComponentProperties() != null) {
                    rule.getComponentProperties().forEach((key, value) -> text.append("\n    " + key + " = " + value.getValue()));
                }
            }
        }
        text.setEditable(false);
        text.setOpaque(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setCaretPosition(0);
        notice.add(text, BorderLayout.CENTER);
        return notice;
    }

    /**
     * When updateTargetComponent is called, it will set the component to be exposed / edited, it will then
     * delegate update of the editor pane to this component so that we can specialise for different components.
     * For the given component, get all the editable properties and add them to the properties edit panel.
     */
    protected void populatePropertiesEditorPanel() {
        boolean readOnly = isJavaManaged();
        if (footerPanel != null) footerPanel.setVisible(!readOnly);
        if (!componentInitialisation) {
            updateCodeButton.setEnabled(false);
            updateCodeButton.setToolTipText(null);
            StudioUIUtils.setAttentionPulse(updateCodeButton, false);
            if (cancelEditsButton != null) cancelEditsButton.setEnabled(false);
            // Guarded: this is first called from the PropertiesPanel superclass constructor, before this
            // subclass's own constructor body (which creates regenerateClassButton) has run.
            if (regenerateClassButton != null) {
                // Debug excluded: its stub is a transient debugging aid regenerated on every save anyway (and
                // never persisted once the project closes - see the Debug component's own helpText), not a
                // long-lived user-customised class someone would deliberately ask to regenerate on demand.
                regenerateClassButton.setVisible(getSelectedComponent() instanceof FlowUserImplementedElement
                        && !getSelectedComponent().getComponentMeta().isDebug());
                // Fresh/just-saved state: nothing pending, nothing invalid - matches listenerForAnyEditChanges'
                // own baseline, so Regenerate Class starts enabled here rather than waiting for a first edit.
                regenerateClassButton.setEnabled(!readOnly);
            }
        }

        if (getSelectedComponent() != null && getSelectedComponent().getComponentMeta() != null) {
            propertiesEditorScrollingContainer.removeAll();

            propertiesEditorPanel = new JBPanel(new GridBagLayout());
            propertiesEditorPanel.setBackground(getThemeAwareBackgroundColor());

            JBPanel mandatoryPropertiesEditorPanel = new JBPanel(new GridBagLayout());
            mandatoryPropertiesEditorPanel.setBorder(null);
            optionalPropertiesEditorPanel = new JBPanel(new GridBagLayout());
            optionalPropertiesEditorPanel.setBorder(null);
            if (optionalPropertiesExpandPanel == null) {
                optionalPropertiesExpandPanel = getOptionalPropertiesExpandPanel();
            }
            componentPropertyEditRowList = new ArrayList<>();
            componentPropertyEditBoxMap.clear();

            GridBagConstraints gc = new GridBagConstraints();
            gc.fill = GridBagConstraints.HORIZONTAL;
            gc.insets = JBUI.insets(3, 4);

            int mandatoryTabley = 0;
            int optionalTabley = 0;
            // Label-column alignment (see alignPropertyLabelColumnWidths) is applied per section, not across the
            // whole panel: the two sections are independently bordered blocks, and Optional Properties starts
            // collapsed, so letting a long optional label (e.g. SFTP's preferredKeyExchangeAlgorithm) dictate the
            // width of every mandatory label would strand the always-visible fields far to the right to line up
            // with something the user cannot even see.
            List<ComponentPropertyEditRow> flatMandatoryRows = new ArrayList<>();
            List<LabelAlignmentGroup> mandatorySectionGroups = new ArrayList<>();
            mandatorySectionGroups.add(new LabelAlignmentGroup(flatMandatoryRows, 0));
            List<LabelAlignmentGroup> optionalSectionGroups = new ArrayList<>();

            // A resolver stores the values on individual rules, displayed in the read-only notice.
            boolean showingRules = readOnly && getSelectedComponent() instanceof ExceptionResolver;
            if (!showingRules && getSelectedComponent().getIdentityPropertyMetaKey() != null) {
                ComponentPropertyEditRow identityRow = addNameValueToPropertiesEditPanel(
                        mandatoryPropertiesEditorPanel, getSelectedComponent().getProperty(getSelectedComponent().getIdentityPropertyMetaKey()), gc, mandatoryTabley++);
                componentPropertyEditRowList.add(identityRow);
                flatMandatoryRows.add(identityRow);
            }

            if (!showingRules && !getSelectedComponent().getComponentMeta().getAllowableProperties().isEmpty()) {
                List<Map.Entry<String, ComponentPropertyMeta>> sortedProperties = getSelectedComponent().getComponentMeta().getAllowableProperties().entrySet()
                        .stream()
                        .sorted(Comparator.comparingInt((Map.Entry<String, ComponentPropertyMeta> e) -> e.getValue().getPropertyDisplayOrder())
                                .thenComparing(Map.Entry::getKey, String.CASE_INSENSITIVE_ORDER))
                        .toList();
                Map<String, List<ComponentProperty>> groupedOptionalProperties = new LinkedHashMap<>();
                GridBagConstraints mandatoryHeadingGc = new GridBagConstraints();
                mandatoryHeadingGc.fill = GridBagConstraints.HORIZONTAL;
                // No horizontal inset of its own (unlike a flat row's 4px): the sub-panel's titled border already
                // supplies that much padding before its contents start, so adding 4px on top would indent its
                // rows twice over and leave its box stopping short of the section's right edge.
                mandatoryHeadingGc.insets = JBUI.insets(3, 0);
                mandatoryHeadingGc.gridx = 0;
                // REMAINDER, not the default gridwidth of 1: a heading sub-panel is a whole row, so it has to
                // span the same label/aux/field columns a flat row occupies. Left at 1 it sits inside the label
                // column alone, which both stops it ever reaching the panel's right edge AND (because of the
                // weightx below) inflates that label column to the sub-panel's own width, stranding every flat
                // row's label in a needlessly wide column with its field pushed far to the right.
                mandatoryHeadingGc.gridwidth = GridBagConstraints.REMAINDER;
                mandatoryHeadingGc.weightx = 1;
                // Consecutive mandatory-section properties sharing the same mandatorySectionHeading (e.g. Email
                // Producer's six recipient fields, all "At least one of...") are clustered into one titled
                // sub-panel rather than added as flat rows - see flushMandatoryHeadingGroup. Buffered here and
                // flushed as soon as a differently-headed (or header-less) property is encountered, so a group
                // stays contiguous and lands exactly where its properties' own propertyDisplayOrder puts it,
                // the same way groupedOptionalProperties below does for the Optional Properties section.
                String openMandatoryHeading = null;
                List<ComponentProperty> openMandatoryHeadingProperties = new ArrayList<>();
                for (Map.Entry<String, ComponentPropertyMeta> entry : sortedProperties) {
                    String key = entry.getKey();
                    if (!ComponentPropertyMeta.isIdentityKey(key) && !entry.getValue().isHiddenProperty() && !entry.getValue().isIgnoreProperty()) {
                        ComponentProperty property = getSelectedComponent().getProperty(key);
                        if (property == null) {
                            // This property has not yet been set for the component
                            property = new ComponentProperty((getSelectedComponent()).getComponentMeta().getMetadata(key));
                        }
                        if (property.getMeta().isGroupedProperty()) {
                            // Grouped property - keep it out of the always-visible Mandatory section even
                            // though it may also be userSuppliedClass; tucked into "Optional Properties".
                            // A userSuppliedClass property that affects the user-implemented class already
                            // gets the warning icon (getAffectsUserImplementedClassIndicator) and the save-time
                            // confirmation dialog - no separate "regenerating" section needed any more.
                            if (openMandatoryHeading != null) {
                                mandatoryTabley = flushMandatoryHeadingGroup(mandatoryPropertiesEditorPanel, mandatoryHeadingGc, mandatoryTabley, openMandatoryHeading, openMandatoryHeadingProperties, gc, mandatorySectionGroups);
                                openMandatoryHeading = null;
                                openMandatoryHeadingProperties = new ArrayList<>();
                            }
                            groupedOptionalProperties.computeIfAbsent(property.getMeta().getPropertyGroup(), k -> new ArrayList<>()).add(property);
                        } else if (property.getMeta().isMandatory() || property.getMeta().hasMandatoryUnlessAnyOf()
                                || isRecipeProperty(key)) {
                            // hasMandatoryUnlessAnyOf: e.g. an SFTP consumer's password/privateKeyFilename - one
                            // of the two is genuinely required, so (as long as neither carries its own
                            // propertyGroup) both belong in the always-visible Mandatory section rather than
                            // hidden behind the Optional Properties toggle. A pairwise case like that carries
                            // the "(or ...)" label cue instead of a mandatorySectionHeading - see
                            // ComponentPropertyEditRow; a wider group (e.g. email's six recipient fields) uses
                            // a shared heading instead, since a five-way "(or a / b / c / d / e)" suffix on
                            // every row is unreadable.
                            if (property.getMeta().hasMandatorySectionHeading()) {
                                String heading = property.getMeta().getMandatorySectionHeading();
                                if (openMandatoryHeading != null && !openMandatoryHeading.equals(heading)) {
                                    mandatoryTabley = flushMandatoryHeadingGroup(mandatoryPropertiesEditorPanel, mandatoryHeadingGc, mandatoryTabley, openMandatoryHeading, openMandatoryHeadingProperties, gc, mandatorySectionGroups);
                                    openMandatoryHeadingProperties = new ArrayList<>();
                                }
                                openMandatoryHeading = heading;
                                openMandatoryHeadingProperties.add(property);
                            } else {
                                if (openMandatoryHeading != null) {
                                    mandatoryTabley = flushMandatoryHeadingGroup(mandatoryPropertiesEditorPanel, mandatoryHeadingGc, mandatoryTabley, openMandatoryHeading, openMandatoryHeadingProperties, gc, mandatorySectionGroups);
                                    openMandatoryHeading = null;
                                    openMandatoryHeadingProperties = new ArrayList<>();
                                }
                                ComponentPropertyEditRow flatMandatoryRow = addNameValueToPropertiesEditPanel(
                                        mandatoryPropertiesEditorPanel, property, gc, mandatoryTabley++);
                                componentPropertyEditRowList.add(flatMandatoryRow);
                                flatMandatoryRows.add(flatMandatoryRow);
                            }
                        } else {
                            if (openMandatoryHeading != null) {
                                mandatoryTabley = flushMandatoryHeadingGroup(mandatoryPropertiesEditorPanel, mandatoryHeadingGc, mandatoryTabley, openMandatoryHeading, openMandatoryHeadingProperties, gc, mandatorySectionGroups);
                                openMandatoryHeading = null;
                                openMandatoryHeadingProperties = new ArrayList<>();
                            }
                            groupedOptionalProperties.computeIfAbsent(ComponentPropertyMeta.PROPERTY_GROUP_MISCELLANEOUS, k -> new ArrayList<>()).add(property);
                        }
                    }
                }
                if (openMandatoryHeading != null) {
                    mandatoryTabley = flushMandatoryHeadingGroup(mandatoryPropertiesEditorPanel, mandatoryHeadingGc, mandatoryTabley, openMandatoryHeading, openMandatoryHeadingProperties, gc, mandatorySectionGroups);
                }

                GridBagConstraints groupGc = new GridBagConstraints();
                groupGc.fill = GridBagConstraints.HORIZONTAL;
                groupGc.insets = JBUI.insets(3, 4);
                groupGc.gridx = 0;
                groupGc.weightx = 1;
                groupGc.gridy = 0;
                for (String groupName : groupedOptionalProperties.keySet().stream().sorted(groupDisplayOrderFor(groupedOptionalProperties)).toList()) {
                    JBPanel groupPanel = new JBPanel(new GridBagLayout());
                    groupPanel.setBorder(null);
                    int groupTabley = 0;
                    List<ComponentPropertyEditRow> optionalGroupRows = new ArrayList<>();
                    for (ComponentProperty property : groupedOptionalProperties.get(groupName)) {
                        ComponentPropertyEditRow optionalRow = addNameValueToPropertiesEditPanel(
                                groupPanel, property, gc, groupTabley++);
                        componentPropertyEditRowList.add(optionalRow);
                        optionalGroupRows.add(optionalRow);
                        optionalTabley++;
                    }
                    setSubPanel(optionalPropertiesEditorPanel, groupPanel, groupDisplayLabel(groupName), getThemeAwareBorderColor(), groupGc);
                    optionalSectionGroups.add(new LabelAlignmentGroup(optionalGroupRows, subPanelContentIndent(groupPanel, groupGc)));
                }
            }

            if (componentPropertyEditBoxMap.containsKey(ComponentPropertyMeta.CONVERSION_RECIPE_ID)) {
                // 3 rows was tall enough for the shortest recipe descriptions but clipped the common case - most
                // helpText is a full paragraph (source/target line plus several sentences) that wraps to well
                // more than 3 lines once the panel stretches this area to its actual width. The scrollbar below
                // still covers anything longer than this.
                JTextArea recipeHelp = new JBTextArea(6, 20);
                recipeHelp.setEditable(false);
                recipeHelp.setLineWrap(true);
                recipeHelp.setWrapStyleWord(true);
                recipeHelp.setOpaque(false);
                recipeHelp.setFont(UIManager.getFont("Label.font"));
                recipeHelp.getAccessibleContext().setAccessibleName(StudioBundle.message("conversion.Details"));
                GridBagConstraints recipeGc = new GridBagConstraints();
                recipeGc.gridx = 0;
                recipeGc.gridy = mandatoryTabley++;
                recipeGc.gridwidth = GridBagConstraints.REMAINDER;
                recipeGc.weightx = 1;
                recipeGc.fill = GridBagConstraints.HORIZONTAL;
                recipeGc.insets = JBUI.insets(4);
                JLabel recipeDescriptionLabel = new JLabel(StudioBundle.message("conversion.Description"));
                recipeDescriptionLabel.setLabelFor(recipeHelp);
                mandatoryPropertiesEditorPanel.add(recipeDescriptionLabel, recipeGc);
                recipeGc.gridy = mandatoryTabley++;
                JBScrollPane recipeHelpScroll = new JBScrollPane(recipeHelp,
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
                recipeHelpScroll.setBorder(JBUI.Borders.empty());
                // Every row in this GridBagLayout has weighty 0 (the default), so whenever this section ends up
                // even slightly shorter than the sum of its rows' preferred heights - a near-permanent state,
                // since the panel's own preferred height depends on which recipe/component is selected - the
                // layout has to take that shortfall from somewhere. A JScrollPane's own minimumSize collapses to
                // almost nothing, so without a floor here it is always the row picked to absorb the deficit,
                // crushed down regardless of how many rows it asked for as its preferred size (confirmed via
                // RecipeDescriptionSizingHarnessTest: preferred height 102px, actual rendered height 5px). Fixing
                // the true root cause (adding weighty to every mandatory row) risks unbalancing the whole
                // section's layout; a minimum height is the targeted fix - it forces any real shortfall up to the
                // panel's own outer JBScrollPane (see PropertiesPanel), which already scrolls correctly.
                recipeHelpScroll.setMinimumSize(new Dimension(0, JBUI.scale(70)));
                mandatoryPropertiesEditorPanel.add(recipeHelpScroll, recipeGc);
                ConversionRecipeEditor.bind(getSelectedComponent().getComponentMeta().getConversionRecipes(),
                        componentPropertyEditBoxMap, recipeHelp, getSelectedComponent() instanceof FlowElement element
                                ? ConversionRecipeMatcher.downstreamTypes(element) : null, listenerForAnyEditChanges, componentInitialisation);
            }
            alignPropertyLabelColumnWidths(mandatorySectionGroups);
            alignPropertyLabelColumnWidths(optionalSectionGroups);
            // Recipe binding sets field availability. Apply ownership last, including grouped rows.
            if (readOnly) componentPropertyEditRowList.forEach(ComponentPropertyEditRow::makeReadOnly);

            GridBagConstraints gc1 = new GridBagConstraints();
            gc1.fill = GridBagConstraints.HORIZONTAL;
            gc1.insets = JBUI.insets(3, 4);
            gc1.gridx = 0;
            gc1.weightx = 1;
            gc1.gridy = 0;

            if (readOnly) setSubPanel(propertiesEditorPanel, ownershipNotice(), null, null, gc1);
            if (getSelectedComponent() instanceof Module module) {
                ComponentPropertyEditRow http = componentPropertyEditBoxMap.get(ComponentPropertyMeta.APPLICATION_PORT_NUMBER_NAME);
                ComponentPropertyEditRow database = componentPropertyEditBoxMap.get(ComponentPropertyMeta.H2_DB_PORT_NUMBER_NAME);
                ComponentPropertyEditRow web = componentPropertyEditBoxMap.get(ComponentPropertyMeta.H2_WEB_PORT_NUMBER_NAME);
                if (http != null) {
                    if (database != null) database.configureModulePortDefault(http, 1, componentInitialisation, module.hasAutomaticH2Default(ComponentPropertyMeta.H2_DB_PORT_NUMBER_NAME));
                    if (web != null) web.configureModulePortDefault(http, 2, componentInitialisation, module.hasAutomaticH2Default(ComponentPropertyMeta.H2_WEB_PORT_NUMBER_NAME));
                }
            }
            harnessOverrideStatus = null;
            if (getSelectedComponent() instanceof FlowElement endpoint
                    && !HarnessOverrides.kind(
                    project.getService(UiContext.class).getIkasanModule(), endpoint).isEmpty()) {
                JBPanel harnessStatusPanel = new JBPanel(new BorderLayout(0, JBUI.scale(4)));
                harnessOverrideStatus = new JBLabel();
                JButton manage = new JButton(StudioBundle.message("harnessOverrides.manage"));
                manage.addActionListener(event -> HarnessOverridesDialog.show(project));
                harnessStatusPanel.add(harnessOverrideStatus, BorderLayout.NORTH);
                harnessStatusPanel.add(manage, BorderLayout.SOUTH);
                setSubPanel(propertiesEditorPanel, harnessStatusPanel, null, null, gc1);
                refreshHarnessOverrideStatus();
            }
            if (mandatoryTabley > 0) {
                setSubPanel(propertiesEditorPanel, mandatoryPropertiesEditorPanel, StudioBundle.message("label.MandatoryProperties"), ThemeAwareColors.getImportantBorderColor(), gc1);
            }

            if (optionalTabley > 0) {
                optionalPropertiesExpandPanel.setVisible(true);
                setToggleOptionalPropertiesButton(false);
                optionalPropertiesEditorPanel.setVisible(false);
                setSubPanel(propertiesEditorPanel, optionalPropertiesExpandPanel, null, null, gc1);
                setSubPanel(propertiesEditorPanel, optionalPropertiesEditorPanel, null, null, gc1);
            } else if (optionalPropertiesExpandPanel != null) {
                optionalPropertiesExpandPanel.setVisible(false);
            }
            propertiesEditorScrollingContainer.add(propertiesEditorPanel);
            UiContext uiContext = project.getService(UiContext.class);
            uiContext.setRightTabbedPaneFocus(UiContext.PROPERTIES_TAB_INDEX);

            if (htmlScrollingDisplayPanel != null) {
                htmlScrollingDisplayPanel.setText(getDisplayedHelpTextForSelectedComponent());
                htmlScrollingDisplayPanel.setComponentDocumentation(project, getSelectedComponent().getComponentMeta());
            }

            // Rows are freshly rebuilt above - re-apply any search text already typed (e.g. the user switched
            // to a different component on the canvas while a filter was active) rather than silently dropping it.
            if (propertySearchField != null) {
                applyPropertySearchFilter(propertySearchField.getText());
            }
        }
    }

    public void refreshHarnessOverrideStatus() {
        if (harnessOverrideStatus == null || !(getSelectedComponent() instanceof FlowElement endpoint)) return;
        HarnessOverrideService service = project.getService(HarnessOverrideService.class);
        if (service == null) return;
        boolean enabled = service.isEnabled(endpoint);
        boolean active = service.isActive(endpoint);
        harnessOverrideStatus.setText("<html>" + StudioBundle.message(enabled ?
                "harnessOverrides.enabled" : "harnessOverrides.disabled")
                + (service.hasRunningLaunches() ? "<br>" + StudioBundle.message(active ?
                "harnessOverrides.active" : "harnessOverrides.runningConfigured") : "") + "</html>");
        harnessOverrideStatus.setToolTipText(StudioBundle.message("harnessOverrides.componentHelp",
                active ? StudioBundle.message("harnessOverrides.active") : StudioBundle.message("harnessOverrides.none")));
    }

    /**
     * The static component help text, with the component's own name as a heading, a compact "Input:/Output:"
     * type summary, and a best-effort upstream type-mismatch warning all prepended - see
     * StudioUIUtils#buildComponentSummaryHtml and FlowElement#getEffectiveInputTypeDescription /
     * #getEffectiveOutputTypeDescription / #getUpstreamTypeMismatchWarning. Kept separate from the raw meta
     * helpText (which no longer carries its own hardcoded name heading - see buildComponentSummaryHtml) so none
     * of this leaks into anything that reads getComponentMeta().getHelpText() directly.
     */
    private String getDisplayedHelpTextForSelectedComponent() {
        ComponentMeta componentMeta = getSelectedComponent().getComponentMeta();
        String helpText = componentMeta.getHelpText();
        if (getSelectedComponent() instanceof FlowElement flowElement) {
            String implementingClassName = componentMeta.isUseImplementingClassInFactory() ? componentMeta.getImplementingClass() : null;
            StringBuilder prefix = new StringBuilder(StudioUIUtils.buildComponentSummaryHtml(componentMeta.getDisplayName(), implementingClassName,
                    flowElement.getEffectiveInputTypeDescription(), flowElement.getEffectiveOutputTypeDescription(), false));
            String warning = flowElement.getUpstreamTypeMismatchWarning(this::isConfirmedSerializable);
            if (warning != null) {
                String[] warningParagraphs = warning.split("\\R");
                for (int i = 0; i < warningParagraphs.length; i++) {
                    prefix.append("<p><b><font color=\"red\">");
                    if (i == 0) {
                        prefix.append("Warning: ");
                    }
                    prefix.append(StudioUIUtils.escapeHtml(warningParagraphs[i])).append("</font></b></p>");
                }
            }
            helpText = prefix + helpText;
        }
        String moreInfo = StudioUIUtils.buildMoreInfoLinkHtml(StudioUIUtils.componentWebHelpUrl(componentMeta));
        return moreInfo != null ? helpText + moreInfo : helpText;
    }

    // class name -> confirmed answer, once a background resolution has actually completed for it.
    private final Map<String, Boolean> serializableResolutionCache = new ConcurrentHashMap<>();
    // Guards against firing a second background resolution for a class that's already got one in flight -
    // e.g. rapidly clicking between flow elements that share the same upstream type before the first
    // lookup has returned.
    private final Set<String> serializableResolutionInFlight = ConcurrentHashMap.newKeySet();

    /**
     * Resolves whether a fully-qualified class implements java.io.Serializable, for
     * FlowElement#getUpstreamTypeMismatchWarning(Function)'s one Serializable candidate - which that method
     * can't check itself, since it lives in the framework-independent core layer and must never depend on PSI
     * (see LayerBoundaryTest/ArchitectureBoundaryTest). Mirrors SendTestMessagePayloadDialog's own
     * InheritanceUtil.isInheritor usage for the identical question.
     * -
     * PREVIOUSLY ran this synchronously via runReadAction, on the (wrong) assumption that a single class lookup
     * plus one interface check was cheap enough to do inline - that broke in practice: this is called from
     * getDisplayedHelpTextForSelectedComponent(), invoked directly off DesignerCanvas's mouse-click handling
     * (i.e. on the EDT) every time a component is selected, and IntelliJ's platform enforces "Slow operations
     * are prohibited on EDT" for exactly this kind of PSI/index access (confirmed via a real stack trace off
     * that exact call chain, not assumed) - the very SlowOperations violation SendTestMessagePayloadDialog's
     * own comment already warns about, which its own async ReadAction.nonBlocking already avoids. Now mirrors
     * that: resolves in the background, caches the answer once known, and returns null (unknown) immediately
     * for any not-yet-resolved class - which getUpstreamTypeMismatchWarning already treats as "stay silent",
     * so the very first render simply shows no Serializable-related warning until the async lookup catches up,
     * at which point the properties panel's help text is refreshed once for the currently-selected component
     * (guarded so a late callback for a component the user has since deselected doesn't overwrite what's shown).
     * -
     * expireWith(this) - PropertiesPanel now implements Disposable purely so panel-scoped async work like this
     * has a real, narrow-lived parent to hang off (JetBrains' own "Choosing a Disposable Parent" guidance warns
     * against using Project itself here, which is what this originally did before that warning was raised - a
     * whole-project-lived anchor for a single panel's background lookup was a mismatch). PropertiesPopupDialogue
     * registers whichever panel it wraps against its own getDisposable(), and DesignerUI's persistent
     * canvas-sidebar instance is registered the same way CanvasPanel already is - so this panel is genuinely
     * disposed, and any in-flight resolution cancelled, whenever its own dialog/sidebar goes away.
     */
    private Boolean isConfirmedSerializable(String fullyQualifiedClassName) {
        Boolean cached = serializableResolutionCache.get(fullyQualifiedClassName);
        if (cached != null) {
            return cached;
        }
        if (serializableResolutionInFlight.add(fullyQualifiedClassName)) {
            BasicElement requestingComponent = getSelectedComponent();
            StudioPsiUtils.isClassSerializable(project, this, ModalityState.any(), fullyQualifiedClassName, true, resolved -> {
                serializableResolutionInFlight.remove(fullyQualifiedClassName);
                if (resolved != null) {
                    serializableResolutionCache.put(fullyQualifiedClassName, resolved);
                    if (htmlScrollingDisplayPanel != null && getSelectedComponent() == requestingComponent) {
                        htmlScrollingDisplayPanel.setText(getDisplayedHelpTextForSelectedComponent());
                    }
                }
            });
        }
        return null;
    }

    /**
     * Live-filters property rows by name/help text as the user types into propertySearchField - see that field's
     * javadoc in PropertiesPanel for why. A property whose row lives in the (possibly collapsed) Optional
     * Properties section is forced visible while a search is active and matches something there, so the user
     * never has to manually expand it first; the section reverts to whatever the Expand/Ignore toggle last left
     * it at once the search is cleared.
     * @param query the search field's current, un-trimmed text.
     */
    @Override
    protected void onPropertySearchChanged(String query) {
        applyPropertySearchFilter(query);
    }

    private void applyPropertySearchFilter(String query) {
        if (componentPropertyEditRowList == null) {
            return;
        }
        boolean searching = query != null && !query.isBlank();
        boolean anyOptionalMatch = false;
        for (ComponentPropertyEditRow row : componentPropertyEditRowList) {
            boolean matches = row.matchesSearch(query);
            row.setRowVisible(matches);
            if (matches && isInOptionalSection(row.getMeta())) {
                anyOptionalMatch = true;
            }
        }
        if (optionalPropertiesEditorPanel != null) {
            optionalPropertiesEditorPanel.setVisible(searching ? anyOptionalMatch : isExpanded);
        }
        // false: don't steal focus back to the first row - the user is actively typing in propertySearchField.
        redrawPanel(false);
    }

    /**
     * Mirrors the placement decision made while building the panel (see the loop in populatePropertiesEditorPanel
     * above), inverted: a property lands in the always-visible Mandatory section only if it isn't grouped and is
     * mandatory (unconditionally or via mandatoryUnlessAnyOf) - everything else, including mandatoryIfTrue
     * properties like FtpConsumer's ftpsKeyStoreFilePath, lives in the Optional section, i.e. this is true for it.
     */
    private boolean isRecipeProperty(String key) {
        if (ComponentPropertyMeta.CONVERSION_RECIPE_ID.equals(key)) return true;
        if (getSelectedComponent() == null || getSelectedComponent().getComponentMeta() == null) return false;
        List<ConversionRecipeMeta> recipes = getSelectedComponent().getComponentMeta().getConversionRecipes();
        return recipes != null && recipes.stream().anyMatch(recipe -> recipe.getConfigurationProperties() != null
                && recipe.getConfigurationProperties().contains(key));
    }

    private boolean isInOptionalSection(ComponentPropertyMeta meta) {
        return !isRecipeProperty(meta.getPropertyName())
                && (meta.isGroupedProperty() || (!meta.isMandatory() && !meta.hasMandatoryUnlessAnyOf()));
    }

    private void toggleOptionalSection() {
        isExpanded = !isExpanded;
        setToggleOptionalPropertiesButton(isExpanded);
        for (ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
            // isInOptionalSection(), not getMeta().isOptional() - isOptional() only checks the raw `mandatory`
            // flag and knows nothing of hasMandatoryUnlessAnyOf(), so a field like Email Producer's toRecipient
            // (mandatory-unless-any-of, not unconditionally mandatory) read as "optional" here even though it
            // lives in the always-visible Mandatory section. resetDataEntryComponentsWithNewValues() re-derives
            // the widget's text from the still-uncommitted model value (typed text is never live-bound to the
            // model - see updateValueObjectWithEnteredValues(), only called from "Update Code") - so calling it
            // on a Mandatory-section row wiped out whatever the user had just typed there, the moment they
            // clicked Expand/Collapse on the unrelated Optional Properties section.
            if (isInOptionalSection(componentPropertyEditRow.getMeta())) {
                componentPropertyEditRow.resetDataEntryComponentsWithNewValues();
            }
        }
        if (getPropertiesDialogue() != null) {
            getPropertiesDialogue().pack();
        } else {
            Window window = SwingUtilities.getWindowAncestor(this);
            Window ideWindow = WindowManager.getInstance().getFrame(project);
            if (window != null && window != ideWindow) {
                window.pack();
            }
        }
    }

    private void setToggleOptionalPropertiesButton(boolean enable) {
        optionalPropertiesEditorPanel.setVisible(enable);
        boolean writable = !isJavaManaged();
        setDefaultsButton.setVisible(writable);
        clearDefaultsButton.setVisible(writable);
        setDefaultsButton.setEnabled(writable && enable);
        clearDefaultsButton.setEnabled(writable && enable);
        toggleOptionalPropertiesButton.setText(enable ? StudioBundle.message("button.Ignore") : StudioBundle.message("button.Expand"));
    }

    @SuppressWarnings("rawtypes")
    protected JBPanel getOptionalPropertiesExpandPanel() {
        @SuppressWarnings("rawtypes")
        JBPanel optionalPropertiesPanel = new JBPanel(new FlowLayout(FlowLayout.LEFT));
        optionalPropertiesPanel.setBorder(null);
        JLabel optionalPropertiesLabel = new JLabel(StudioBundle.message("label.OptionalProperties"));
        // Create the buttons
        toggleOptionalPropertiesButton = new JButton(StudioBundle.message("button.Expand"));
        toggleOptionalPropertiesButton.addActionListener(e -> toggleOptionalSection());
        setDefaultsButton = new JButton(StudioBundle.message("button.SetDefaults"));
        setDefaultsButton.addActionListener(e -> setOptionalPropertiesToDefaultVales());
        clearDefaultsButton = new JButton(StudioBundle.message("button.ClearDefaults"));
        clearDefaultsButton.addActionListener(e -> clearOptionalProperties());
        clearDefaultsButton.setEnabled(false);
        // Add buttons to the panel
        optionalPropertiesPanel.add(optionalPropertiesLabel);
        optionalPropertiesPanel.add(toggleOptionalPropertiesButton);
        optionalPropertiesPanel.add(setDefaultsButton);
        optionalPropertiesPanel.add(clearDefaultsButton);

        return optionalPropertiesPanel;
    }

    protected void clearOptionalProperties() {
        for (ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
            // isInOptionalSection(), not getMeta().isOptional() - see the identical fix/comment in
            // toggleOptionalSection(). Clear only optional editor values; the model changes on Update Code.
            if (isInOptionalSection(componentPropertyEditRow.getMeta())) {
                componentPropertyEditRow.clearValue();
            }
        }
        listenerForAnyEditChanges.actionEvent();
        redrawPanel();
    }

    protected void setOptionalPropertiesToDefaultVales() {
        for (ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
            // isInOptionalSection(), not getMeta().isOptional() - see the identical fix/comment in
            // toggleOptionalSection() and clearOptionalProperties() above.
            if (isInOptionalSection(componentPropertyEditRow.getMeta())) {
                componentPropertyEditRow.setDefaultValue();
            }
        }
        redrawPanel();
    }

    /**
     * Get the field that should be given the focus in popup or in-screen form
     * @return the component that should be given focus or null
     */
    public JComponent getFirstFocusField() {
        JComponent firstComponent = null;
        if (componentPropertyEditRowList != null && !componentPropertyEditRowList.isEmpty()) {
            firstComponent = componentPropertyEditRowList.get(0).getInputField().getFirstFocusComponent();
        }
        return firstComponent;
    }

    /**
     * Makes every property label in the panel - flat rows and rows tucked inside a titled sub-panel alike -
     * start its input field at the same x. Each titled sub-panel (a mandatorySectionHeading cluster like SFTP
     * Producer's "Provide password or"/"Provide key and hosts", or an Optional Properties group like
     * "Connection") is its own independent JBPanel with its own GridBagLayout, so left to itself GridBagLayout
     * sizes each one's label column only to the widest label inside THAT sub-panel - "Password" alone ends up in
     * a narrower column than "Private Key Filename"/"Known Hosts Filename" next to it, so their fields visibly
     * don't line up with each other or with the flat rows above/below (componentName, remoteHost, ...), even
     * though every row uses the same gc.gridx=0/1 convention.
     * -
     * Fixed by giving every label across the whole panel the same explicit preferredSize width - the widest
     * natural label width found anywhere in {@link #componentPropertyEditRowList} - once all rows (mandatory
     * flat, mandatory sub-panels, and every Optional Properties group) have already been added. Each
     * GridBagLayout then sizes its own label column to that shared width instead of its own local maximum,
     * which lines every field up at the same x regardless of which sub-panel its row actually lives in.
     * -
     * A sub-panel also sits {@code indent} pixels further right than a flat row (its own titled border's left
     * inset), so simply giving every label the same width would still leave its field that far off. Each group's
     * labels are therefore made {@code indent} narrower, exactly cancelling the container's own offset, so every
     * field lands on the same x whatever it is nested inside.
     * -
     * Package-private (not private) and takes the groups explicitly, rather than reading
     * {@link #componentPropertyEditRowList} itself, purely so this can be exercised directly from a same-package
     * test against real {@link ComponentPropertyEditRow}s wired into standalone panels, without needing a full
     * ComponentPropertiesPanel/Project to construct.
     */
    static void alignPropertyLabelColumnWidths(List<LabelAlignmentGroup> groups) {
        int widestLabelColumn = 0;
        for (LabelAlignmentGroup group : groups) {
            for (ComponentPropertyEditRow row : group.rows()) {
                JLabel label = row.getPropertyTitleField();
                if (label != null) {
                    widestLabelColumn = Math.max(widestLabelColumn, label.getPreferredSize().width + group.indent());
                }
            }
        }
        if (widestLabelColumn <= 0) {
            return;
        }
        for (LabelAlignmentGroup group : groups) {
            for (ComponentPropertyEditRow row : group.rows()) {
                JLabel label = row.getPropertyTitleField();
                if (label != null) {
                    label.setPreferredSize(new Dimension(widestLabelColumn - group.indent(), label.getPreferredSize().height));
                }
            }
        }
    }

    /**
     * One run of property rows that share a container, and how far that container's own border/insets push their
     * content right of the section's left edge (0 for rows added straight into the section panel).
     */
    record LabelAlignmentGroup(List<ComponentPropertyEditRow> rows, int indent) {
    }

    /**
     * Builds a titled sub-panel for one run of mandatory-section properties that share a
     * {@code mandatorySectionHeading} (e.g. Email Producer's six recipient fields under "At least one of..."),
     * adds it into {@code mandatoryPropertiesEditorPanel} at the given row, and returns the next free row -
     * mirrors the optional-groups loop in {@link #populatePropertiesEditorPanel()} but embedded inside the
     * Mandatory Properties section instead of Optional Properties, so these fields stay always-visible (see
     * feedback_mandatory_properties_must_stay_ungrouped).
     * @param mandatoryPropertiesEditorPanel the always-visible Mandatory section panel to add the sub-panel into
     * @param headingGc layout constraints tracking the next free row in mandatoryPropertiesEditorPanel - mutated
     *                  (gridy advanced) by this call, same pattern as setSubPanel's own gc1
     * @param mandatoryTabley the row this heading group's sub-panel should be placed at
     * @param heading the shared mandatorySectionHeading text, used as this sub-panel's titled border
     * @param properties every buffered property sharing this heading, in display order
     * @param rowGc layout constraints reused for each property's own row inside the sub-panel
     * @param mandatorySectionGroups collects this sub-panel's rows (with the indent its own border/insets impose)
     *                               alongside the panel's own master list, so {@link #alignPropertyLabelColumnWidths}
     *                               can line its fields up with the Mandatory section's flat rows and other sub-panels
     * @return the next free row in mandatoryPropertiesEditorPanel, for the caller to resume flat-row placement at
     */
    private int flushMandatoryHeadingGroup(JBPanel mandatoryPropertiesEditorPanel, GridBagConstraints headingGc, int mandatoryTabley,
                                            String heading, List<ComponentProperty> properties, GridBagConstraints rowGc,
                                            List<LabelAlignmentGroup> mandatorySectionGroups) {
        JBPanel headingPanel = new JBPanel(new GridBagLayout());
        headingPanel.setBorder(null);
        int innerTabley = 0;
        List<ComponentPropertyEditRow> headingRows = new ArrayList<>();
        for (ComponentProperty property : properties) {
            ComponentPropertyEditRow row = addNameValueToPropertiesEditPanel(headingPanel, property, rowGc, innerTabley++);
            componentPropertyEditRowList.add(row);
            headingRows.add(row);
        }
        headingGc.gridy = mandatoryTabley;
        setSubPanel(mandatoryPropertiesEditorPanel, headingPanel, heading, getThemeAwareBorderColor(), headingGc);
        mandatorySectionGroups.add(new LabelAlignmentGroup(headingRows, subPanelContentIndent(headingPanel, headingGc)));
        return headingGc.gridy;
    }

    /**
     * How far a titled sub-panel pushes its own contents right of the section panel's left edge: its
     * GridBagConstraints' left inset plus its titled border's left inset. {@link #alignPropertyLabelColumnWidths}
     * subtracts this from the sub-panel's label width so its fields still land on the section's shared field x.
     * Must be called after the border has been set (i.e. after setSubPanel), since that is what supplies most of it.
     */
    private static int subPanelContentIndent(JBPanel subPanel, GridBagConstraints subPanelGc) {
        int borderLeftInset = subPanel.getBorder() != null ? subPanel.getBorder().getBorderInsets(subPanel).left : 0;
        return (subPanelGc.insets != null ? subPanelGc.insets.left : 0) + borderLeftInset;
    }

    /**
     * The properties panel has a series of subsections for mandatory, options and code regenerating components
     * @param allPropertiesEditorPanel is the parent
     * @param subPanel is the subsection (e.g. mandatory, optional, code regenerating)
     * @param title to place on the subsection
     * @param borderColor of the subsection
     * @param gc1 is used to dictate layout and relay layout to the next subsection.
     */
    private void setSubPanel(JBPanel allPropertiesEditorPanel, JBPanel subPanel, String title, Color borderColor, GridBagConstraints gc1) {
        subPanel.setBackground(getThemeAwareBackgroundColor());
        if (title != null) {
        subPanel.setBorder(BorderFactory.createTitledBorder(
                BorderFactory.createLineBorder(borderColor),
                title,
                TitledBorder.LEFT,
                TitledBorder.TOP));
        }
        allPropertiesEditorPanel.add(subPanel, gc1);
        gc1.gridy += 1;
    }

    /**
     *
     * @param propertiesEditorPanel to hold the name/value pair
     * @param componentProperty being added
     * @param gc is used to dictate layout and relay layout to the next subsection.
     * @param tabley is used to convey the row number
     * @return a populated 'row' i.e. a container that supports the edit of the supplied name / value pair.
     */
    private ComponentPropertyEditRow addNameValueToPropertiesEditPanel(JBPanel propertiesEditorPanel, ComponentProperty componentProperty, GridBagConstraints gc, int tabley) {
        componentProperty = withUiOwnedVersionChoices(componentProperty);
        String recipeKey = componentProperty.getMeta().getPropertyName();
        if (Set.of("conversionRecipeId", "recipeCharset", "recipeFilename", "recipeMediaType", "recipeEmailBody").contains(recipeKey)) {
            componentProperty = new ComponentProperty(componentProperty.getMeta().toBuilder()
                    .displayLabel(StudioBundle.message("conversion." + recipeKey)).build(), componentProperty.getValue());
        }
        ComponentPropertyEditRow componentPropertyEditRow = new ComponentPropertyEditRow(project, componentProperty, componentInitialisation, listenerForAnyEditChanges, componentPropertyEditBoxMap);
        if (getSelectedComponent() instanceof Module) {
            String key = componentProperty.getMeta().getPropertyName();
            if (ComponentPropertyMeta.H2_DB_PORT_NUMBER_NAME.equals(key)) componentPropertyEditRow.prepareModulePortDefaultButton(1);
            if (ComponentPropertyMeta.H2_WEB_PORT_NUMBER_NAME.equals(key)) componentPropertyEditRow.prepareModulePortDefaultButton(2);
        }
        if (!componentInitialisation && getSelectedComponent() instanceof Module
                && VERSION.equals(componentProperty.getMeta().getPropertyName())) {
            ComboBox<Object> choice = componentPropertyEditRow.getInputField().getPropertyChoiceValueField();
            if (choice != null) {
                choice.setEnabled(false);
                choice.setToolTipText(StudioBundle.message("tooltip.ConfiguredMetaPack"));
            }
            if (componentPropertyEditRow.getDefaultValueButton() != null) componentPropertyEditRow.getDefaultValueButton().setEnabled(false);
        }
        if (!componentInitialisation && !isJavaManaged()) {
            componentPropertyEditRow.getInputField().applyOnEnter(updateCodeButton);
        }
        addLabelAndParamInput(propertiesEditorPanel, gc, tabley, componentPropertyEditRow.getPropertyTitleField(), componentPropertyEditRow.getDataValidationHelper(), componentPropertyEditRow.getDefaultValueButton(), componentPropertyEditRow.getChooseValueButton(), componentPropertyEditRow.getRowOverwriteCheckBox(), componentPropertyEditRow.getAffectsUserImplementedClassIndicator(), componentPropertyEditRow.getInputField(), componentPropertyEditRow.getMeta());
        return componentPropertyEditRow;
    }

    /** The installed-pack list is UI/session state and must never be written into shared metapack metadata. */
    private ComponentProperty withUiOwnedVersionChoices(ComponentProperty property) {
        if (!(getSelectedComponent() instanceof Module)
                || property == null || property.getMeta() == null
                || !VERSION.equals(property.getMeta().getPropertyName())) {
            return property;
        }
        ComponentPropertyMeta uiMeta = property.getMeta().toBuilder()
                .choices(componentInitialisation
                        ? ComponentLibrary.getMetapackList(IkasanStudioSettings.areSnapshotMetaPacksAllowed())
                        : List.copyOf(ComponentLibrary.getMetapackList()))
                .build();
        ComponentProperty uiProperty = new ComponentProperty(uiMeta, property.getValue());
        uiProperty.setOverwriteEnabled(property.isOverwriteEnabled());
        return uiProperty;
    }

    private void addLabelAndParamInput(JBPanel propertiesEditorPanel, GridBagConstraints gc, int tabley, JLabel propertyLabel, JButton helpButton, JButton defaultValueButton, JButton chooseValueButton, JCheckBox overwriteCheckBox, JLabel affectsUserImplementedClassIndicator, ComponentInput componentInput, ComponentPropertyMeta meta) {
        gc.weightx = 0.0;
        gc.gridx = 0;
        gc.gridy = tabley;
        propertiesEditorPanel.add(propertyLabel, gc);
        ++gc.gridx;
        List<JComponent> auxiliaryWidgets = new ArrayList<>();
        if (helpButton != null) auxiliaryWidgets.add(helpButton);
        if (defaultValueButton != null) auxiliaryWidgets.add(defaultValueButton);
        if (chooseValueButton != null) auxiliaryWidgets.add(chooseValueButton);
        if (overwriteCheckBox != null) auxiliaryWidgets.add(overwriteCheckBox);
        if (affectsUserImplementedClassIndicator != null) auxiliaryWidgets.add(affectsUserImplementedClassIndicator);
        if (auxiliaryWidgets.size() > 1) {
            JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
            buttonPanel.setBackground(getThemeAwareBackgroundColor());
            auxiliaryWidgets.forEach(buttonPanel::add);
            propertiesEditorPanel.add(buttonPanel, gc);
        } else if (auxiliaryWidgets.size() == 1) {
            propertiesEditorPanel.add(auxiliaryWidgets.get(0), gc);
        }
        ++gc.gridx;
        if (!componentInput.isBooleanInput()) {
            gc.weightx = 1.0;
            propertiesEditorPanel.add(componentInput.getFirstFocusComponent(), gc);
        } else {
            // Match the text-field branch's weightx=1.0: without it, this column only gets stretch/left-anchor
            // behaviour when some OTHER row sharing this group panel's GridBagLayout happens to be a text field
            // that sets it - a boolean-only group (e.g. a single checkbox row with no sibling text rows) would
            // otherwise get weightx=0 for every column, which GridBagLayout centers instead of left-anchoring.
            gc.weightx = 1.0;
            JBPanel booleanPanel = new JBPanel(new FlowLayout(FlowLayout.LEFT));
            booleanPanel.setBackground(getThemeAwareBackgroundColor());
            String trueLabel = (meta != null && meta.getTrueLabel() != null) ? meta.getTrueLabel() : StudioBundle.message("label.True");
            String falseLabel = (meta != null && meta.getFalseLabel() != null) ? meta.getFalseLabel() : StudioBundle.message("label.False");
            booleanPanel.add(new JLabel(trueLabel));
            booleanPanel.add(componentInput.getTrueBox());
            booleanPanel.add(new JLabel(falseLabel));
            booleanPanel.add(componentInput.getFalseBox());
            propertiesEditorPanel.add(booleanPanel, gc);
        }
    }

    @Override
    protected BasicElement getSelectedComponent() {
        return (BasicElement)super.getSelectedComponent();
    }

    /**
     * Check the before and after images of the fields if they differ, then data has changed.
     * @return true if the above conditions hold, otherwise false.
     */
    @Override
    public boolean dataHasChangedAndOKToProcess() {
        if (isJavaManaged()) return false;
        boolean modelUpdated = false;
        if (componentPropertyEditRowList != null) {
            for (final ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
                if (componentPropertyEditRow.propertyValueHasChanged()) {
                    LOG.debug(StudioDiagnosticEvent.format(StudioDiagnosticEvent.Event.PROPERTY_CHANGED, null, null, null, getSelectedComponent() == null ? null : getSelectedComponent().getIdentity()));
                    modelUpdated = true;
                    break;
                }
            }
        }
        return modelUpdated;
    }

    /**
     * Determine if the named property has changed
     * @return true if the named property has changed
     */
    public boolean propertyHasChanged(String propertyNameToSearchFor) {
        boolean propertyHasChanged = false;
        if (componentPropertyEditRowList != null) {
            for (final ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
                if (componentPropertyEditRow.getMeta().getPropertyName().equals(propertyNameToSearchFor)) {
                    if (componentPropertyEditRow.propertyValueHasChanged()) {
                        propertyHasChanged = true;
                        break;
                    }
                }
            }
        }
        return propertyHasChanged;
    }


    /**
     * Check to see if any new values have been entered, update the model and return true if that is the case.
     */
    public void updateComponentsWithNewValues() {
        if (isJavaManaged()) return;
        if (componentPropertyEditRowList != null) {
            for (final ComponentPropertyEditRow componentPropertyEditRow : componentPropertyEditRowList) {
                if (componentPropertyEditRow.propertyValueHasChanged()) {
                    if (getSelectedComponent() instanceof FlowUserImplementedElement) {
                        ((FlowUserImplementedElement)getSelectedComponent()).setOverwriteEnabled(true);
                    }
                    // Property has been unset e.g. a boolean, validation would ensure mandatory must be set.
                    if (!componentPropertyEditRow.editBoxHasValue()) {
                        getSelectedComponent().removeProperty(componentPropertyEditRow.getPropertyKey());
                    } else { // update existing
                        ComponentProperty componentProperty = componentPropertyEditRow.updateValueObjectWithEnteredValues();
                        // If its new this will insert, existing will just overwrite.
                        getSelectedComponent().addComponentProperty(componentPropertyEditRow.getPropertyKey(), componentProperty);
                    }
                    UiContext uiContext = project.getService(UiContext.class);
                    uiContext.setRightTabbedPaneFocus(PALETTE_TAB_INDEX);
                }
            }
        }
    }

    public List<ComponentPropertyEditRow> getComponentPropertyEditBoxList() {
        return componentPropertyEditRowList;
    }

    /**
     * Validates the values populated
     * @return a populated ValidationInfo array if there are any validation issues.
     */
    static List<ValidationInfo> validateModulePorts(Map<String, ComponentPropertyEditRow> rows) {
        List<ValidationInfo> result = new ArrayList<>();
        HashSet<Integer> ports = new HashSet<>();
        for (String key : List.of(ComponentPropertyMeta.APPLICATION_PORT_NUMBER_NAME,
                ComponentPropertyMeta.H2_DB_PORT_NUMBER_NAME, ComponentPropertyMeta.H2_WEB_PORT_NUMBER_NAME)) {
            ComponentPropertyEditRow row = rows.get(key);
            if (row == null) continue;
            String value = Objects.toString(row.getValue(), "");
            if (value.isBlank()) continue; // Mandatory row validation supplies the missing-value message.
            if (!value.matches("[0-9]{1,5}") || Integer.parseInt(value) < 1 || Integer.parseInt(value) > 65535)
                result.add(new ValidationInfo(StudioBundle.message("modulePorts.invalid", key), row.getOverridingInputField()));
            else if (!ports.add(Integer.parseInt(value))) result.add(new ValidationInfo(StudioBundle.message("modulePorts.duplicate", key), row.getOverridingInputField()));
        }
        return result;
    }

    protected List<ValidationInfo> doValidateAll() {
        List<ValidationInfo> result = new ArrayList<>();
        for (final ComponentPropertyEditRow editPair: getComponentPropertyEditBoxList()) {
            result.addAll(editPair.doValidateAll());
        }
        if (getSelectedComponent() instanceof Module) result.addAll(validateModulePorts(componentPropertyEditBoxMap));
        if (getSelectedComponent() != null) result.addAll(ConversionRecipeEditor.validate(
                getSelectedComponent().getComponentMeta().getConversionRecipes(), componentPropertyEditBoxMap));
        if (getSelectedComponent() instanceof FlowElement router && router.getComponentMeta().isRouter()
                && router.getContainingFlowRoute() != null) {
            ComponentPropertyEditRow names = componentPropertyEditBoxMap.get(ComponentPropertyMeta.ROUTE_NAMES);
            if (names != null && names.getValue() instanceof List<?> desired) {
                String problem = router.getContainingFlowRoute().validateChildRouteNames(desired);
                if (problem != null) result.add(new ValidationInfo(problem, names.getOverridingInputField()));
            }
        }
        result.addAll(validateComponentNameIsUniqueInFlow());
        result.addAll(validateNameHasNoComma());
        return result;
    }

    /**
     * Ikasan reads flow and component names from comma-separated settings with no quoting (flowStartupTypes is
     * "flowName,startupType" split at the first comma, and the wiretap triggers likewise), so a name containing a
     * comma made the generated application fail to start. A flow name also names a Spring relaxed-binding map key
     * (ikasan.flow.configuration[name].isRecording): "[" broke that key's own bracket matching with no way to
     * escape it (confirmed at runtime), so it is rejected too, even though "]" alone is harmless.
     * @return a single ValidationInfo if the flow or component name being edited contains a comma or "[", otherwise empty.
     */
    private List<ValidationInfo> validateNameHasNoComma() {
        BasicElement selected = getSelectedComponent();
        if (!(selected instanceof Flow) && !(selected instanceof FlowElement)) {
            return List.of();
        }
        String identityKey = selected.getIdentityPropertyMetaKey();
        ComponentPropertyEditRow nameRow = getComponentPropertyEditBoxList().stream()
                .filter(row -> identityKey.equals(row.getPropertyKey()))
                .findFirst().orElse(null);
        if (nameRow == null || !(nameRow.getValue() instanceof String name)) {
            return List.of();
        }
        if (name.contains(",")) return List.of(new ValidationInfo(StudioBundle.message("message.NameMustNotContainComma", name), nameRow.getOverridingInputField()));
        if (name.contains("[")) return List.of(new ValidationInfo(StudioBundle.message("message.NameMustNotContainOpenBracket", name), nameRow.getOverridingInputField()));
        return List.of();
    }

    /**
     * componentName's own helpText already documents "should be unique for the flow", but nothing previously
     * enforced it - two components silently sharing a name overwrite each other's generated bean, since
     * componentName becomes the Spring bean id. A flow only ever has a handful of components, so this is a
     * single small in-memory pass, not worth worrying about cost.
     * @return a single ValidationInfo if the currently-edited component's name collides with a sibling in the
     * same flow, otherwise empty.
     */
    private List<ValidationInfo> validateComponentNameIsUniqueInFlow() {
        if (!(getSelectedComponent() instanceof FlowElement flowElement) || flowElement.getContainingFlow() == null) {
            return List.of();
        }
        String identityKey = flowElement.getIdentityPropertyMetaKey();
        ComponentPropertyEditRow componentNameRow = getComponentPropertyEditBoxList().stream()
                .filter(row -> identityKey.equals(row.getPropertyKey()))
                .findFirst().orElse(null);
        if (componentNameRow == null) {
            return List.of();
        }
        Object candidateValue = componentNameRow.getValue();
        if (!(candidateValue instanceof String candidateName) || candidateName.isBlank()) {
            return List.of();
        }
        // Names that differ only by spaces/dots generate the same Java member (e.g. "Read Files" and "ReadFiles"
        // both give getReadFiles()), so compare the generated name as well as the raw text.
        String candidateJavaName = StudioBuildUtils.toPascalCase(candidateName);
        FlowElement clash = flowElement.getContainingFlow().ftlGetConsumerAndFlowElements().stream()
                .filter(sibling -> sibling != flowElement && sibling.getIdentity() != null
                        && (candidateName.equals(sibling.getIdentity())
                        || candidateJavaName.equals(StudioBuildUtils.toPascalCase(sibling.getIdentity()))))
                .findFirst().orElse(null);
        if (clash != null) {
            String message = candidateName.equals(clash.getIdentity())
                    ? StudioBundle.message("message.ComponentNameMustBeUniqueInFlow", candidateName)
                    : StudioBundle.message("message.ComponentNameCollidesInFlow", candidateName, clash.getIdentity());
            return List.of(new ValidationInfo(message, componentNameRow.getOverridingInputField()));
        }
        return List.of();
    }

    @Override
    public void paint(Graphics g) {
        super.paint(g);
    }

    public void setComponentDescription(HtmlScrollingDisplayPanel htmlScrollingDisplayPanel) {
        this.htmlScrollingDisplayPanel = htmlScrollingDisplayPanel;
    }
}
