package org.ikasan.studio.ui.component.canvas;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.DataSink;
import com.intellij.openapi.actionSystem.PlatformDataKeys;
import com.intellij.openapi.actionSystem.UiDataProvider;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.IconLoader;
import com.intellij.ui.Gray;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.scale.JBUIScale;
import com.intellij.util.ui.ImageUtil;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.DefaultComboBoxModel;
import javax.swing.UIManager;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.StudioBuildUtils;
import org.ikasan.studio.core.conversion.ConversionRecipeMatcher;
import org.ikasan.studio.core.generation.GenerationRequest;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.metapack.model.ConversionRecipeMeta;
import org.ikasan.studio.core.model.analysis.FtpFlowConnections.Link;
import org.ikasan.studio.core.model.analysis.FtpFlowConnections;
import org.ikasan.studio.core.model.analysis.HarnessOverrides.Target;
import org.ikasan.studio.core.model.analysis.HarnessOverrides;
import org.ikasan.studio.core.model.analysis.JmsFlowConnections;
import org.ikasan.studio.core.model.analysis.TestFtpServerConfiguration;
import org.ikasan.studio.core.model.analysis.TestFtpServerLinks;
import org.ikasan.studio.core.model.analysis.TestJmsHarnessLinks;
import org.ikasan.studio.core.model.analysis.TestMailServerLinks;
import org.ikasan.studio.core.model.command.FlowElementMove;
import org.ikasan.studio.core.model.ikasan.instance.*;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.ai.StudioAiConnectionAction;
import org.ikasan.studio.intellij.execution.HarnessOverrideService;
import org.ikasan.studio.intellij.execution.IkasanDebugSessionService;
import org.ikasan.studio.intellij.importer.ImportModuleWizardAction;
import org.ikasan.studio.intellij.project.ModelImporter;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.psi.UserImplementedClassRelocator;
import org.ikasan.studio.intellij.runtime.FlowErrorMonitorService;
import org.ikasan.studio.intellij.runtime.HarnessEndpointSettings;
import org.ikasan.studio.intellij.runtime.TestFtpServerService;
import org.ikasan.studio.intellij.runtime.TestMailServerSessionService;
import org.ikasan.studio.intellij.runtime.TestSftpServerService;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.runtime.state.FlowErrorStates;
import org.ikasan.studio.runtime.state.FlowRuntimeStatuses;
import org.ikasan.studio.ui.PaintMode;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.*;
import org.ikasan.studio.ui.component.properties.ComponentPropertiesPanel;
import org.ikasan.studio.ui.component.properties.ExceptionResolverPanel;
import org.ikasan.studio.ui.component.properties.PropertiesPopupDialogue;
import org.ikasan.studio.ui.icons.ComponentIconProvider;
import org.ikasan.studio.ui.model.MutablePair;
import org.ikasan.studio.ui.theme.ThemeAwareColors;
import org.ikasan.studio.ui.viewmodel.*;
import org.ikasan.studio.ui.viewmodel.AbstractViewHandlerIntellij;
import org.ikasan.studio.ui.viewmodel.IkasanFlowComponentViewHandler;
import org.ikasan.studio.ui.viewmodel.IkasanFlowViewHandler;

import static org.ikasan.studio.core.StudioBuildUtils.substitutePlaceholderInPascalCase;
import static org.ikasan.studio.core.metapack.model.ComponentPropertyMeta.USER_IMPLEMENTED_CLASS_NAME;

/**
 * The main painting / design panel
 */
public class DesignerCanvas extends JPanel implements UiDataProvider {
    private final FlowClipboardActions flowClipboardActions;

    @Override
    public void uiDataSnapshot(DataSink sink) {
        sink.set(PlatformDataKeys.COPY_PROVIDER, flowClipboardActions);
        sink.set(PlatformDataKeys.PASTE_PROVIDER, flowClipboardActions);
    }

    FlowClipboardActions getFlowClipboardActions() { return flowClipboardActions; }

    record DropContext(Flow flow, FlowRoute route) { }

    static DropContext resolveDropContext(IkasanComponent target) {
        if (target instanceof Flow flow) {
            return new DropContext(flow, flow.getFlowRoute());
        }
        if (target instanceof FlowRoute route) {
            return new DropContext(route.getFlow(), route);
        }
        if (target instanceof FlowElement element) {
            return new DropContext(element.getContainingFlow(), element.getContainingFlowRoute());
        }
        return null;
    }
    private static final Logger LOG = Logger.getInstance("#DesignerCanvas");
    private static final String MODULE_LAUNCHED_PROPERTY = "ikasan.studio.onboarding.moduleLaunched";
    private static final String CONSOLE_OPENED_PROPERTY = "ikasan.studio.onboarding.consoleOpened";
    private boolean initialiseAllDimensions = true;
    private int clickStartMouseX = 0 ;
    private int clickStartMouseY = 0 ;
    private boolean screenChanged = false;
    private static final int COMPONENT_DRAG_THRESHOLD = 5;
    private FlowElement dragCandidate;
    private FlowElement draggedElement;
    private Point dragPoint;
    // Lazily started the first time a flow is flagged in error, stopped again once none are - see
    // updateFlowErrorFlashState(). Kept as a plain Swing Timer, not an Alarm, since it exists purely to drive
    // repaint() on the EDT at a fixed visual cadence - it has no work of its own to do off-EDT.
    private Timer flowErrorFlashTimer;
    private boolean flowErrorFlashOn = false;
    private boolean disposed;
    private boolean showSharedEndpoints = IkasanStudioSettings.areSharedEndpointsShown();
    private final List<SharedEndpointLine> sharedEndpointLines = new ArrayList<>();
    private record SharedEndpointLine(Shape hitArea, FtpFlowConnections.Link link) { }

    public void setShowSharedEndpoints(boolean show) {
        showSharedEndpoints = show;
        sharedEndpointLines.clear();
        repaint();
    }

    @Override
    public String getToolTipText(MouseEvent event) {
        for (SharedEndpointLine line : sharedEndpointLines) {
            if (line.link().isVisible(project.getService(UiContext.class).getSelectedComponent(), showSharedEndpoints)
                    && line.hitArea().contains(event.getPoint())) {
                return StudioBundle.message("tooltip.SharedFtpEndpoint", line.link().endpoint().address());
            }
        }
        return super.getToolTipText(event);
    }

    // The OS-level click that brings the whole IDE window back into focus (e.g. after switching to
    // another desktop app) is also delivered to whichever component is underneath it as a genuine
    // MOUSE_PRESSED event. If that happens to land on empty canvas, it would otherwise be treated as a
    // deliberate click to select the Module, silently discarding whatever was selected in Properties.
    // A short suppression window after the application regains OS focus treats that first click as
    // "bring to front" only, not a selection click.
    private static final long SUPPRESS_CLICK_AFTER_APP_REACTIVATION_MS = 500;
    private volatile long applicationReactivatedAtMillis = 0;
    private final Project project;
    private final JButton startButton = new JButton(
        StudioBundle.message("button.ConfigureModule"),
        IconLoader.getIcon("/studio/icons/configure-module.svg", DesignerCanvas.class));
    private final ComboBox<String> metaDataVersionComboBox;
    private final JPanel newModulePanel;
    private final EmptyCanvasStartPanel emptyStartPanel;

    /**
     * Convenience wrapper for cleaner code in this class.
     * Delegates to centralized ThemeAwareColors utility.
     */
    private static Color getThemeAwareBackgroundColor() {
        return ThemeAwareColors.getBackgroundColor();
    }

    private List<String> availableMetaPacks = List.of();
    private Set<String> snapshotMetaPacks = Set.of();

    /** Called on the EDT after background initialization validates and classifies the packs. */
    public void setAvailableMetaPacks(List<String> packs, Set<String> snapshots) {
        availableMetaPacks = List.copyOf(packs);
        snapshotMetaPacks = Set.copyOf(snapshots);
        refreshMetaPackChoices();
    }

    /** Uses the background-validated index; does no discovery on settings Apply. */
    public void refreshMetaPackChoices() {
        if (availableMetaPacks.isEmpty()) return;
        boolean allowSnapshots = IkasanStudioSettings.areSnapshotMetaPacksAllowed();
        Object selected = metaDataVersionComboBox.getSelectedItem();
        ArrayList<String> sorted = new ArrayList<>(availableMetaPacks.stream().filter(id -> allowSnapshots || !snapshotMetaPacks.contains(id)).toList());
        sorted.sort(String::compareToIgnoreCase);
        metaDataVersionComboBox.setModel(new DefaultComboBoxModel<>(sorted.toArray(String[]::new)));
        if (selected instanceof String version && sorted.contains(version)) metaDataVersionComboBox.setSelectedItem(version);
    }

    public DesignerCanvas(Project project) {
        this.project = project;
        this.flowClipboardActions = new FlowClipboardActions(project, this);
        setBackground(getThemeAwareBackgroundColor());
        // Plain JPanels aren't focusable by default, so this canvas never became the focus owner - which
        // meant IntelliJ's Edit > Undo/Redo (resolved from the focused component's DataContext via
        // PlatformCoreDataKeys.FILE_EDITOR) could never find this editor and stayed permanently disabled
        // while working here, regardless of what was on the undo stack.
        setFocusable(true);
        ToolTipManager.sharedInstance().registerComponent(this);
        CanvasKeyboardNavigation.install(this, project);
        addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                LOG.trace("STUDIO: Mouse press x "+ e.getX() + " y " + e.getY());
                requestFocusInWindow();
                if (System.currentTimeMillis() - applicationReactivatedAtMillis < SUPPRESS_CLICK_AFTER_APP_REACTIVATION_MS) {
                    applicationReactivatedAtMillis = 0;
                    return;
                }
                mouseClickAction(e, e.getX(),e.getY());
            }
        });
        addMouseListener(new MouseAdapter() {
            @Override
            public void mouseReleased(MouseEvent e) {
                LOG.trace("STUDIO: Mouse release click x "+ e.getX() + " y " + e.getY());
                mouseReleaseAction(e.getX(), e.getY());
            }
        });
        addMouseMotionListener(new MouseAdapter() {
            @Override
            public void mouseDragged(MouseEvent e) {
                LOG.trace("STUDIO: DesignerCanvas listening to mouse drag x " + e.getX() + " y " + e.getY());
                mouseDragAction(e.getX(),e.getY());
            }
        });

        if (project.getService(UiContext.class).getOptions().isHintsEnabled()) {
            addMouseMotionListener(new MouseAdapter() {
                @Override
                public void mouseMoved(MouseEvent e) {
                    LOG.trace("STUDIO: DesignerCanvas listening to mouse move x " + e.getX() + " y " + e.getY());
                mouseMoveAction(e.getX(),e.getY());
                }
            });
        }
        setTransferHandler(new CanvasImportTransferHandler( this));

        // Discovery and validation belong to the background initialization service.
        metaDataVersionComboBox = new ComboBox<>(new String[0]);
        metaDataVersionComboBox.getAccessibleContext().setAccessibleName(StudioBundle.message("label.IkasanVersion"));
        startButton.setToolTipText(StudioBundle.message("tooltip.ConfigureThisModuleUsingTheSelectedIkasanVersion"));
        newModulePanel = createNewModulePanel();
        emptyStartPanel = new EmptyCanvasStartPanel(this::createFirstFlow, this::importFirstModule);
        add(emptyStartPanel);
        // Create the properties popup panel for a new Module
        startButton.addActionListener(e ->
            {
                UiContext uiContext = project.getService(UiContext.class);
                String metapackVersion = (String) metaDataVersionComboBox.getSelectedItem();
                if (metapackVersion == null) {
                    StudioUIUtils.displayIdeaInfoMessage(this.project,
                            StudioBundle.message("message.ChooseAnIkasanVersionBeforeConfiguringTheModule"));
                } else {
                    if (ComponentLibrary.versionNotContained(metapackVersion)) {
                        try {
                            ComponentLibrary.refreshComponentLibrary(metapackVersion);
                        } catch (StudioBuildException ex) {
                            LOG.warn("STUDIO: Could not load component library " + metapackVersion, ex);
                            StudioUIUtils.displayIdeaInfoMessage(this.project,
                                    StudioBundle.message("message.TheComponentLibraryCouldNotBeLoaded", metapackVersion));
                            return;
                        }
                    }
                    Module moduleDraft;
                    try {
                        moduleDraft = createModuleDraft(
                                uiContext.getIkasanModule(),
                                metapackVersion,
                                project.getName(),
                                uiContext.getOptions().getPackageName());
                    } catch (StudioBuildException ex) {
                        LOG.warn("STUDIO: Could not create module for " + metapackVersion, ex);
                        StudioUIUtils.displayIdeaInfoMessage(this.project,
                                StudioBundle.message("message.TheModuleCouldNotBeCreated", metapackVersion));
                        return;
                    }
                    ComponentPropertiesPanel componentPropertiesPanel = new ComponentPropertiesPanel(this.project, true);
                    componentPropertiesPanel.updateTargetComponent(moduleDraft);
                    PropertiesPopupDialogue propertiesPopupDialogue = new PropertiesPopupDialogue(
                            this.project,
                            componentPropertiesPanel,
                            true);
                    if (propertiesPopupDialogue.showAndGet()) {
                        uiContext.setIkasanModule(moduleDraft);
                        if (uiContext.getPalettePanel() != null) {
                            uiContext.getPalettePanel().resetPallette();
                        }
                        StudioUIUtils.displayIdeaInfoMessage(this.project, StudioBundle.message("message.PleaseWaitForIntellijToInitialise"));
                        StudioProjectFiles.refreshCodeFromModel(this.project);
                        disableModuleInitialiseProcess();
                    }
                }
            }
        );
    }

    /**
     * Creates an isolated configuration draft so cancelling the properties dialog cannot mutate the live canvas model.
     */
    static Module createModuleDraft(Module sourceModule, String metapackVersion, String defaultName,
                                    String defaultPackageName) throws StudioBuildException {
        // The initial canvas uses a non-null "dumb" module as a placeholder, so a missing
        // identity is the reliable signal that this is the first module configuration.
        boolean creatingNewModule = sourceModule == null || sourceModule.getIdentity() == null;
        Module draft = sourceModule == null
                ? Module.moduleBuilder().version(metapackVersion).build()
                : sourceModule.cloneToVersion(metapackVersion);
        if (draft == null) {
            throw new StudioBuildException("Could not create a module draft for " + metapackVersion);
        }
        if (draft.getIdentity() == null) {
            draft.setName(defaultName);
            draft.setApplicationPackageName(defaultPackageName);
        }
        if (creatingNewModule) {
            ComponentPropertyMeta flowStartupTypeMeta = draft.getComponentMeta().getMetadata("flowStartupType");
            if (flowStartupTypeMeta != null && flowStartupTypeMeta.getDefaultValue() != null) {
                draft.setPropertyValue("flowStartupType", flowStartupTypeMeta.getDefaultValue());
            }
        }
        return draft;
    }

    private JPanel createNewModulePanel() {
        JBPanel<?> panel = new JBPanel<>();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(JBUI.Borders.empty(20));

        JBLabel heading = new JBLabel(StudioBundle.message("label.CreateYourIkasanModule"));
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, heading.getFont().getSize2D() + 2));
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(heading);
        panel.add(Box.createVerticalStrut(JBUI.scale(8)));

        JBTextArea explanation = new JBTextArea(StudioBundle.message("label.ChooseIkasanVersionExplanation"));
        explanation.setEditable(false);
        explanation.setFocusable(false);
        explanation.setLineWrap(true);
        explanation.setWrapStyleWord(true);
        explanation.setOpaque(false);
        explanation.setColumns(58);
        explanation.setBorder(JBUI.Borders.empty());
        explanation.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(explanation);
        panel.add(Box.createVerticalStrut(JBUI.scale(12)));

        JBPanel<?> chooserRow = new JBPanel<>(new FlowLayout(FlowLayout.LEFT, 0, 0));
        chooserRow.add(new JBLabel("Ikasan version: "));
        chooserRow.add(metaDataVersionComboBox);
        chooserRow.add(Box.createHorizontalStrut(JBUI.scale(8)));
        chooserRow.add(startButton);
        chooserRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(chooserRow);

        panel.add(Box.createVerticalStrut(JBUI.scale(16)));
        JButton importModelJsonButton = new JButton(StudioBundle.message("button.ImportModelJson"));
        importModelJsonButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        importModelJsonButton.addActionListener(event ->
                ModelImporter.openImportDialog(this.project, this));
        panel.add(importModelJsonButton);

        panel.add(Box.createVerticalStrut(JBUI.scale(24)));
        JBLabel aiHeading = new JBLabel(StudioBundle.message("ai.OnboardingHeading"));
        aiHeading.setFont(aiHeading.getFont().deriveFont(Font.BOLD));
        aiHeading.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(aiHeading);
        panel.add(Box.createVerticalStrut(JBUI.scale(8)));

        JBTextArea aiExplanation = new JBTextArea(StudioBundle.message("ai.OnboardingExplanation"));
        aiExplanation.setEditable(false);
        aiExplanation.setFocusable(false);
        aiExplanation.setLineWrap(true);
        aiExplanation.setWrapStyleWord(true);
        aiExplanation.setOpaque(false);
        aiExplanation.setFont(UIManager.getFont("Label.font"));
        aiExplanation.setColumns(58);
        aiExplanation.setBorder(JBUI.Borders.empty());
        aiExplanation.setAlignmentX(Component.LEFT_ALIGNMENT);
        aiExplanation.getAccessibleContext().setAccessibleName(StudioBundle.message("ai.OnboardingHeading"));
        panel.add(aiExplanation);
        panel.add(Box.createVerticalStrut(JBUI.scale(12)));

        JButton connectAiButton = new JButton(StudioBundle.message("ai.ConnectionTitle"));
        connectAiButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        connectAiButton.addActionListener(event ->
                StudioAiConnectionAction.open(project));
        panel.add(connectAiButton);
        return panel;
    }

    /**
     * Selects the given meta-pack in the module-creation chooser - used by model.json import so the combo visibly
     * agrees with the imported model's recorded version.
     */
    public void setSelectedMetapackVersion(String version) {
        if (version != null && metaDataVersionComboBox != null) {
            metaDataVersionComboBox.setSelectedItem(version);
        }
    }

    public void enableModuleInitialiseProcess() {
        if (newModulePanel.getParent() != this) {
            this.add(newModulePanel);
        }
    }

    public void disableModuleInitialiseProcess() {
        if (newModulePanel.getParent() == this) {
            this.remove(newModulePanel);
        }
    }

    /**
     * This is called by the mouse click Listener
     * @param me mouse event
     * @param x of the start of the mouse click
     * @param y of the start of the mouse click
     */
    private void mouseClickAction(MouseEvent me, int x, int y) {
        clickStartMouseX = x;
        clickStartMouseY = y;
        if (me.getButton() == MouseEvent.BUTTON3) {
            FlowElement testFtpServerOwner = getOwnerForTestFtpServerNodeAtXY(x, y);
            if (testFtpServerOwner != null) {
                DesignCanvasContextMenu.showStopTestFtpServerMenu(project, this, me, testFtpServerOwner);
                return;
            }
            if (getOwnerForTestSftpServerNodeAtXY(x, y) != null) {
                DesignCanvasContextMenu.createTestSftpServerMenu(project).show(this, me.getX(), me.getY());
                return;
            }
            FlowElement testMailServerNodeOwner = getOwnerForTestMailServerNodeAtXY(x, y);
            if (testMailServerNodeOwner != null) {
                DesignCanvasContextMenu.showStopTestMailServerMenu(project, this, me, testMailServerNodeOwner);
                return;
            }
            TestJmsHarnessLinks.Link jmsHarnessLink = getJmsHarnessLinkAtXY(x, y);
            if (jmsHarnessLink != null) {
                DesignCanvasContextMenu.showRemoveJmsHarnessMenu(project, this, me, jmsHarnessLink);
                return;
            }
            // A click on a component's own external endpoint pill (e.g. its FTP/Channel/Email/File Endpoint,
            // drawn outside the flow's border - see IkasanFlowRouteViewHandler#displayExternalEndpointIfExists)
            // resolves back to the same owning FlowElement getComponentAtXY() would find for its main icon box
            // further down, but that full component menu (Delete/Edit/Wiretap/Help/etc.) doesn't belong on a
            // click that visually targets "the external system", not "this step in the flow" - checked here,
            // ahead of the generic fallthrough, so only the endpoint-relevant subset is shown instead.
            FlowElement endpointOwner = getOwnerForEndpointAtXY(x, y);
            if (endpointOwner != null) {
                DesignCanvasContextMenu.showEndpointMenu(project, this, me, endpointOwner);
                return;
            }
        }
        // Left-click (any count) on the compact Test JMS harness node - not a real, normally-positioned
        // FlowElement, so it must be handled here rather than falling through to getComponentAtXY() below
        // (which would find nothing there and just fall through further, into the same click being treated as
        // an empty-canvas deselect). Double-click navigates straight to the harness's own Debug component's
        // generated code, reusing NavigateToCodeAction exactly as a direct double-click on a Debug component
        // would (see below) - single-click is otherwise a no-op, since there's no ordinary property panel for
        // a synthetic node like this.
        if (me.getButton() == MouseEvent.BUTTON1) {
            TestJmsHarnessLinks.Link jmsHarnessLink = getJmsHarnessLinkAtXY(x, y);
            if (jmsHarnessLink != null) {
                if (me.getClickCount() == 2 && !me.isConsumed()) {
                    me.consume();
                    if (jmsHarnessLink.debugComponent() != null) {
                        new NavigateToCodeAction(project, jmsHarnessLink.debugComponent(), true)
                                .actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "navigateToCode"));
                    } else {
                        StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.CouldNotNavigateToDebugComponentForJmsHarness"));
                    }
                }
                return;
            }
        }
        if (me.getButton() == MouseEvent.BUTTON1) {
            MutablePair<Flow, FlowTransportAction> transportClick = getFlowTransportButtonAtXY(x, y);
            if (transportClick != null) {
                Flow flow = transportClick.getLeft();
                FlowTransportAction action = transportClick.getRight();
                String rawState = project.getService(FlowErrorMonitorService.class).getFlowStatuses().getRawState(flow.getIdentity());
                if (FlowTransportAction.isEnabledFor(action, rawState)) {
                    FlowTransportControlAction.fire(project, flow.getIdentity(), action, rawState);
                }
                return;
            }
            Flow errorStatusOwner = getFlowStatusLabelOwnerAtXY(x, y);
            if (errorStatusOwner != null) {
                FlowErrorStates.ErrorInfo error = project.getService(FlowErrorMonitorService.class)
                        .getErrorStates().getError(errorStatusOwner.getIdentity());
                if (error != null) {
                    String report = error.details() != null && !error.details().isBlank()
                            ? error.details() : error.summary();
                    if (report != null && !report.isBlank()) {
                        new ErrorDetailsDialog(project, errorStatusOwner.getIdentity(), report).show();
                    }
                    return;
                }
            }
        }
        FlowElement sendTestMessageOwner = getOwnerForSendTestMessageAtXY(x, y);
        IkasanComponent selectedComponent = getComponentAtXY(x, y);
        dragCandidate = me.getButton() == MouseEvent.BUTTON1 && selectedComponent instanceof FlowElement flowElement
                && !flowElement.getComponentMeta().isInternalEndpoint() ? flowElement : null;

        if (!(selectedComponent instanceof BasicElement ikasanBasicElement)) {
            return;
        }
        // Right-click - popup menus
        if (me.getButton() == MouseEvent.BUTTON3) {
            DesignCanvasContextMenu.showPopupAndNavigateMenu(project, this, me, ikasanBasicElement);
        } // Left-click on the Send Test Message / Trigger badge
        else if (me.getButton() == MouseEvent.BUTTON1 && sendTestMessageOwner != null) {
            if (IkasanFlowRouteViewHandler.usesTriggerBadge(sendTestMessageOwner)) {
                new TriggerScheduledConsumerAction(project, sendTestMessageOwner)
                        .actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "triggerScheduledConsumer"));
            } else {
                new SendTestMessageAction(project, sendTestMessageOwner)
                        .actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "sendTestMessage"));
            }
        } // Double-click -> go to source
        else if (me.getButton() == MouseEvent.BUTTON1 && me.getClickCount() == 2 && ! me.isConsumed()) {
            me.consume();
            new NavigateToCodeAction(project, ikasanBasicElement, true)
                    .actionPerformed(new ActionEvent(this, ActionEvent.ACTION_PERFORMED, "navigateToCode"));
        } // Single Left-click -> update properties
        else if (me.getButton() == MouseEvent.BUTTON1 &&
                ViewHandlerCache.getAbstractViewHandler(project, ikasanBasicElement) != null) {
            editComponent(ikasanBasicElement);
        }
    }

    /**
     * Records that the whole IDE application just regained OS-level focus, so the next canvas click
     * (which may just be the click that brought the window forward) is not treated as a selection click.
     */
    public void notifyApplicationReactivated() {
        applicationReactivatedAtMillis = System.currentTimeMillis();
    }

    /**
     * Place the provided Ikasan Basic Element into the properties panel in edit mode
     * @param basicElement to be edited.
     */
    public void editComponent(BasicElement basicElement) {
        UiContext uiContext = project.getService(UiContext.class);
        ComponentPropertiesPanel currentProperties = uiContext.getPropertiesPanel();
        if (currentProperties != null && currentProperties.isEditingComponent(basicElement)) {
            // Re-selecting a target should reveal its existing form, preserving unsaved edits.
            uiContext.setRightTabbedPaneFocus(UiContext.PROPERTIES_TAB_INDEX);
            return;
        }
        if (currentProperties != null
                && !currentProperties.confirmSelectionChangeWithPendingEdits(basicElement)) {
            return;
        }
        setSelectedComponent(basicElement);
        uiContext.setSelectedComponent(basicElement);
        repaint();
        if (basicElement instanceof ExceptionResolver resolver) {
            ExceptionResolverPanel exceptionResolverPanel = new ExceptionResolverPanel(project, true);
            exceptionResolverPanel.updateTargetComponent(basicElement);
            PropertiesPopupDialogue propertiesPopupDialogue = new PropertiesPopupDialogue(
                    project,
                    exceptionResolverPanel,
                    false);
            if (propertiesPopupDialogue.showAndGet()) {
                StudioProjectFiles.refreshCodeFromModel(project,
                        resolver.getContainingFlow() != null
                                ? GenerationRequest.flow(resolver.getContainingFlow())
                                : GenerationRequest.full());
                uiContext.getCanvasPanel().disableH2Button(uiContext.getIkasanModule().getUseEmbeddedH2());
            }
        } else {
            uiContext.getPropertiesTabPanel().updateTargetComponent(basicElement);
        }
    }

    /**
     * This will be called to redraw the screen after the mouse movement is over, the mouse movement will allow the
     * component to move across the screen but not redraw the connectors, this will ensure all connectors and whole
     * screen is redrawn
     */
    private void mouseReleaseAction(int mouseX, int mouseY){
        if (draggedElement != null) completeComponentMove(mouseX, mouseY);
        dragCandidate = null;
        draggedElement = null;
        dragPoint = null;
        resetContextSensitiveHighlighting();
        if (screenChanged) {
            this.repaint();
            screenChanged = false;
        }
    }

    /**
     * This will be called for every mouse movement on the canvas so use sparingly

     * @param mouseX of the current pointer
     * @param mouseY of the current pointer
     */
    private void mouseMoveAction(int mouseX, int mouseY) {
        MutablePair<Flow, FlowTransportAction> transportButton = getFlowTransportButtonAtXY(mouseX, mouseY);
        if (transportButton != null) {
            this.setToolTipText(transportButton.getRight().getTooltip());
            return;
        }
        Flow statusLabelOwner = getFlowStatusLabelOwnerAtXY(mouseX, mouseY);
        if (statusLabelOwner != null) {
            FlowErrorStates.ErrorInfo error = project.getService(FlowErrorMonitorService.class)
                    .getErrorStates().getError(statusLabelOwner.getIdentity());
            this.setToolTipText(error != null && error.summary() != null
                    ? error.summary() + " — " + StudioBundle.message("tooltip.ClickForFullErrorDetails") : "");
            return;
        }
        TestJmsHarnessLinks.Link harnessLink = getJmsHarnessLinkAtXY(mouseX, mouseY);
        if (harnessLink != null) {
            this.setToolTipText(isRestartPendingFor(harnessLink.harnessFlow())
                    ? StudioBundle.message("tooltip.ModuleRestartRequiredForChange") : "");
            return;
        }
        IkasanComponent mouseSelectedComponent = getComponentAtXY(mouseX, mouseY);
        if (mouseSelectedComponent instanceof Flow && ((Flow) mouseSelectedComponent).getFlowIntegrityStatus() != null) {
            this.setToolTipText(((Flow) mouseSelectedComponent).getFlowIntegrityStatus());
        } else if (mouseSelectedComponent instanceof FlowElement flowElement) {
            String tooltip = buildInputOutputTooltip(flowElement);
            HarnessOverrideService selections = project.getService(HarnessOverrideService.class);
            if (selections != null && (selections.isEnabled(flowElement) || selections.isActive(flowElement))) {
                tooltip += " — " + StudioBundle.message(selections.isActive(flowElement) ?
                        "harnessOverrides.active" : "harnessOverrides.enabled");
            }
            this.setToolTipText(isRestartPendingFor(flowElement) ? appendRestartWarning(tooltip) : tooltip);
        } else {
            this.setToolTipText("");
        }
    }

    /**
     * Appends the "restart required" warning to a component tooltip, keeping the existing HTML envelope intact.
     */
    static String appendRestartWarning(String tooltip) {
        String warning = StudioBundle.message("tooltip.ModuleRestartRequiredForChange");
        if (tooltip == null || tooltip.isBlank()) {
            return warning;
        }
        String content = tooltip.startsWith("<html>") && tooltip.endsWith("</html>")
                ? tooltip.substring(0, tooltip.length() - "</html>".length())
                : "<html>" + StudioUIUtils.escapeHtml(tooltip);
        return content + "<br><b>" + StudioUIUtils.escapeHtml(warning) + "</b></html>";
    }

    /**
     * Compact hover tooltip naming what payload type flows into/out of this component - the same data source
     * as the properties panel's Input:/Output: summary and the upstream type-mismatch warning (see
     * FlowElement#getEffectiveInputTypeDescription / #getEffectiveOutputTypeDescription), so all three can
     * never disagree. Returns "" (never null) when nothing can be said (e.g. an Endpoint marker, which has no
     * payload type of its own), matching this method's existing "no tooltip" convention below.
     */
    private String buildInputOutputTooltip(FlowElement flowElement) {
        String input = flowElement.getEffectiveInputTypeDescription();
        String output = flowElement.getEffectiveOutputTypeDescription();
        if (input == null && output == null) {
            return "";
        }
        StringBuilder tooltip = new StringBuilder("<html>");
        if (input != null) {
            tooltip.append("Input: ").append(StudioUIUtils.escapeHtml(input));
        }
        if (output != null) {
            if (input != null) {
                tooltip.append("<br>");
            }
            tooltip.append("Output: ").append(StudioUIUtils.escapeHtml(output));
        }
        tooltip.append("</html>");
        return tooltip.toString();
    }

    /**
     * Called by the mouse drag listener
     * @param mouseX at the start of the drag
     * @param mouseY at the start of the drag
     */
    private void mouseDragAction(int mouseX, int mouseY) {
        if (dragCandidate == null) return;
        if (draggedElement == null && Point.distance(clickStartMouseX, clickStartMouseY, mouseX, mouseY) < COMPONENT_DRAG_THRESHOLD) return;
        draggedElement = dragCandidate;
        dragPoint = new Point(mouseX, mouseY);
        screenChanged = true;
        componentDraggedToFlowAction(mouseX, mouseY, draggedElement);
        repaint();
    }

    private void completeComponentMove(int mouseX, int mouseY) {
        IkasanComponent target = getComponentAtXY(mouseX, mouseY);
        Flow targetFlow = target instanceof Flow flow ? flow : target instanceof FlowRoute route ? route.getFlow()
                : target instanceof FlowElement element ? element.getContainingFlow() : null;
        FlowRoute targetRoute = target instanceof FlowRoute route ? route
                : target instanceof FlowElement element ? element.getContainingFlowRoute()
                : targetFlow != null ? targetFlow.getFlowRoute() : null;
        if (targetFlow == null) return;
        int insertionIndex = insertionIndexAtX(targetRoute, mouseX);
        if (target instanceof FlowElement targetElement && targetRoute != null) {
            if (targetElement.getComponentMeta().isConsumer()) {
                // Consumers live on Flow rather than in FlowRoute.flowElements. Dropping on the consumer
                // means immediately after it: index zero of the root route, not the route's end.
                insertionIndex = 0;
            } else {
                int targetIndex = targetRoute.getFlowElements().indexOf(targetElement);
                if (targetIndex >= 0) {
                    AbstractViewHandlerIntellij handler = ViewHandlerCache.getAbstractViewHandler(project, targetElement);
                    insertionIndex = mouseX < handler.getCentrePoint().x ? targetIndex : targetIndex + 1;
                }
            }
        }
        Flow sourceFlow = draggedElement.getContainingFlow();
        FlowElement movingElement = draggedElement;
        int destinationIndex = insertionIndex;
        CommandProcessor.getInstance().executeCommand(project, () -> {
            FlowElementMove.MoveResult result = FlowElementMove.move(
                    movingElement, targetFlow, targetRoute, destinationIndex);
            if (!result.accepted() || !result.changed()) return;
            if (sourceFlow != targetFlow) {
                UserImplementedClassRelocator.relocateIfNeeded(project, getIkasanModule(), movingElement, sourceFlow, targetFlow);
            }
            GenerationRequest request = sourceFlow == targetFlow
                    ? GenerationRequest.flow(targetFlow) : GenerationRequest.full();
            UndoManager.getInstance(project).undoableActionPerformed(new DeleteComponentUndoableAction(
                    project, () -> result.undo(movingElement), () -> result.redo(movingElement), request));
            StudioProjectFiles.refreshCodeFromModelAndCauseRedraw(project, request);
            initialiseAllDimensions = true;
        }, StudioBundle.message("menu.MoveComponent"), null);
    }

    private int insertionIndexAtX(FlowRoute route, int mouseX) {
        if (route == null) return 0;
        List<FlowElement> elements = route.getFlowElements();
        for (int i = 0; i < elements.size(); i++) {
            AbstractViewHandlerIntellij handler = ViewHandlerCache.getAbstractViewHandler(project, elements.get(i));
            if (handler != null && mouseX < handler.getCentrePoint().x) return i;
        }
        return elements.size();
    }

    /**
     * We have clicked on the canvas.
     * If we are on a flow component, set the selected component
     * If we are on a flow but not over a flow component, make the flow the selected component
     * If we are on the  canvas and not any flow, set the module as the selected component
     * @param ikasanBasicElement currently pointed to by the mouse.
     */
    public void setSelectedComponent(BasicElement ikasanBasicElement) {
        getAccessibleContext().setAccessibleName(StudioBundle.message("accessible.DesignerCanvas")
                + (ikasanBasicElement == null ? "" : ": " + ikasanBasicElement.getIdentity()));
        Module ikasanModule = getIkasanModule();
        deSelectAllComponentsAndFlows();
        // Set selected
        if (ikasanBasicElement instanceof FlowElement) {
            ikasanModule.getFlows()
                    .stream()
                    .flatMap(x -> x.getFlowRoute().getConsumerAndFlowRouteElements().stream())
                    .filter(x -> x.equals(ikasanBasicElement))
                    .forEach(x -> ViewHandlerCache.getAbstractViewHandler(project, x).setAlreadySelected(true));
        } else if (ikasanBasicElement instanceof Flow) {
            ikasanModule.getFlows()
                    .stream()
                    .filter(x -> x.equals(ikasanBasicElement))
                    .forEach(x -> ViewHandlerCache.getAbstractViewHandler(project, x).setAlreadySelected(true));
        } else {
            ViewHandlerCache.getAbstractViewHandler(project, ikasanModule).setAlreadySelected(true);
        }
    }

    /**
     * Ensure everything is deselected.
     */
    private void deSelectAllComponentsAndFlows() {
        Module ikasanModule = getIkasanModule();
        ViewHandlerCache.getAbstractViewHandler(project, ikasanModule).setAlreadySelected(false);
        ikasanModule.getFlows()
                .stream()
                .peek(x -> ViewHandlerCache.getAbstractViewHandler(project, x).setAlreadySelected(false))
                .flatMap(x -> x.getFlowRoute().getConsumerAndFlowRouteElements().stream())
                .filter(x -> ViewHandlerCache.getAbstractViewHandler(project, x).isAlreadySelected())
                .forEach(x -> ViewHandlerCache.getAbstractViewHandler(project, x).setAlreadySelected(false));
    }

    /**
     * Given the x and y coords, return the ikasan elements that reside at that x,y.
     * This will either be an ikasan flows component, an ikasan flow or the whole module.
     * @param xpos of the mouse click
     * @param ypos of the mouse click
     * @return the ikasan component (flows component, flow, module) currently selected.
     */
    public IkasanComponent getComponentAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        IkasanComponent ikasanComponent = null;
        if (ikasanModule != null) {
            ikasanComponent = ikasanModule.getFlows()
                    .stream()
                    .flatMap(x -> x.getFlowElementsNoExternalEndPoints().stream())
                    .filter(x -> ViewHandlerCache.getFlowComponentViewHandler(project, x).isComponentAtXY(xpos, ypos))
                    .findFirst()
                    .orElse(null);
        }
        if (ikasanComponent == null) {
            ikasanComponent = getOwnerForEndpointAtXY(xpos, ypos);
        }
        if (ikasanComponent == null) {
            ikasanComponent =  getFlowExceptionResolverAtXY(xpos, ypos);
        }
        if (ikasanComponent == null) {
            ikasanComponent =  getFlowRouteAtXY(xpos, ypos);
        }
        if (ikasanComponent == null) {
            ikasanComponent =  getFlowAtXY(xpos, ypos);
        }
        if (ikasanComponent == null) {
            ikasanComponent = ikasanModule;
        }
        return ikasanComponent;
    }

    /**
     * Given the x and y coords, return the ikasan flow exception resolver that resides at that x,y.
     * or null if no resoler resides at that XY
     * @param xpos of the mouse click
     * @param ypos of the mouse click
     * @return the ikasan component (flows component, flow, module) currently selected.
     */
    public BasicElement getFlowExceptionResolverAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        BasicElement ikasanComponent = null;
        if (ikasanModule != null) {
            ikasanComponent = ikasanModule.getFlows()
                    .stream()
                    .filter(Flow::hasExceptionResolver)
                    .filter(x -> ViewHandlerCache.getAbstractViewHandler(project, x.getExceptionResolver()).getLeftX() <= xpos &&
                            ViewHandlerCache.getAbstractViewHandler(project, x.getExceptionResolver()).getRightX() >= xpos &&
                            ViewHandlerCache.getAbstractViewHandler(project, x.getExceptionResolver()).getTopY() <= ypos &&
                            ViewHandlerCache.getAbstractViewHandler(project, x.getExceptionResolver()).getBottomY() >= ypos)
                    .findFirst()
                    .orElse(null);

            if (ikasanComponent != null) {
                ikasanComponent = ((Flow) ikasanComponent).getExceptionResolver();
            }
        }

        return ikasanComponent;
    }

    /**
     * Given x,y coords, check whether the click landed on an external endpoint icon.
     * If so, return the owning consumer or producer FlowElement so its properties are shown.
     * Returns null if no endpoint was hit.
     */
    private FlowElement getOwnerForEndpointAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        if (ikasanModule == null) {
            return null;
        }
        for (Flow flow : ikasanModule.getFlows()) {
            IkasanFlowViewHandler flowViewHandler = ViewHandlerCache.getFlowViewHandler(project, flow);
            if (flowViewHandler != null) {
                FlowElement owner = flowViewHandler.getOwnerForEndpointAtXY(xpos, ypos);
                if (owner != null) {
                    return owner;
                }
            }
        }
        return null;
    }

    /**
     * Given x,y coords, check whether the click landed on the shared "Test Mail Server" node (see
     * {@link #paintTestMailServerNode}) - only ever present while that address is actually listening, using the
     * exact same bounds the paint method draws the icon at. Returns the anchor producer FlowElement (any
     * producer sharing the link resolves to the same address, per {@link TestMailServerLinks#findLinks}), so the
     * existing Start/Stop actions - which only need *a* FlowElement that supportsTestMailServer(), not a
     * specific one - work unchanged.
     * Returns null if no Test Mail Server node was hit.
     */
    private FlowElement getOwnerForTestMailServerNodeAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        if (ikasanModule == null || ikasanModule.getFlows() == null) {
            return null;
        }
        List<TestMailServerLinks.Link> links = effectiveMailLinks(ikasanModule);
        if (links.isEmpty()) {
            return null;
        }
        TestMailServerSessionService sessionService = project.getService(TestMailServerSessionService.class);
        for (TestMailServerLinks.Link link : links) {
            if (!sessionService.isListening(link.host(), link.port())) {
                continue;
            }
            FlowElement anchorProducer = firstByModuleOrder(ikasanModule, link.producers());
            IkasanFlowViewHandler anchorFlowHandler = flowHandlerFor(anchorProducer);
            IkasanFlowComponentViewHandler anchorEndpointHandler = anchorFlowHandler != null ? anchorFlowHandler.getEndpointViewHandlerFor(anchorProducer) : null;
            if (anchorEndpointHandler == null) {
                continue;
            }
            Point anchorRight = anchorEndpointHandler.getRightConnectorPoint();
            int nodeLeftX = anchorRight.x + TEST_MAIL_SERVER_NODE_GAP;
            int nodeTopY = anchorRight.y - (TEST_MAIL_SERVER_NODE_HEIGHT / 2);
            Rectangle nodeBounds = new Rectangle(nodeLeftX, nodeTopY, TEST_MAIL_SERVER_NODE_WIDTH, TEST_MAIL_SERVER_NODE_HEIGHT);
            if (nodeBounds.contains(xpos, ypos)) {
                return anchorProducer;
            }
        }
        return null;
    }

    /**
     * Given x,y coords, check whether the click landed on a Send Test Message badge (rendered centred above
     * an external endpoint icon). If so, return the owning Consumer FlowElement.
     * Returns null if no badge was hit.
     */
    private FlowElement getOwnerForSendTestMessageAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        if (ikasanModule == null) {
            return null;
        }
        for (Flow flow : ikasanModule.getFlows()) {
            IkasanFlowViewHandler flowViewHandler = ViewHandlerCache.getFlowViewHandler(project, flow);
            if (flowViewHandler != null) {
                FlowElement owner = flowViewHandler.getOwnerForSendTestMessageAtXY(xpos, ypos);
                if (owner != null) {
                    return owner;
                }
            }
        }
        return null;
    }

    /**
     * Given the x and y coords, return the ikasan flow that resides at that x,y.
     *
     * @param xpos of the mouse click
     * @param ypos of the mouse click
     * @return the ikasan component (flows component, flow, module) currently selected.
     */
    public BasicElement getFlowAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        BasicElement ikasanComponent = null;
        if (ikasanModule != null) {

            ikasanComponent = ikasanModule.getFlows()
                    .stream()
                    .filter(x -> ViewHandlerCache.getAbstractViewHandler(project, x).getLeftX() <= xpos && ViewHandlerCache.getAbstractViewHandler(project, x).getRightX() >= xpos && ViewHandlerCache.getAbstractViewHandler(project, x).getTopY() <= ypos && ViewHandlerCache.getAbstractViewHandler(project, x).getBottomY() >= ypos)
                    .findFirst()
                    .orElse(null);
        }
        return ikasanComponent;
    }

    /**
     * Given the x and y coords, return the ikasan flow route that resides at that x,y.
     * This is essentially the space between the components in a flow
     *
     * @param xpos of the mouse click
     * @param ypos of the mouse click
     * @return the ikasan component (flows component, flow, module) currently selected.
     */
    public IkasanComponent getFlowRouteAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        IkasanComponent ikasanComponent = null;
        IkasanFlowRouteViewHandler ikasanFlowRouteViewHandler = ikasanModule.getFlows()
                .stream()
                .map(x -> ViewHandlerCache.getAbstractViewHandler(project, x))
                .map(x -> ((IkasanFlowViewHandler) x))
                .flatMap(x -> x.getFlowRouteViewHandler().getAllFlowRouteViewHandlers(new ArrayList<>(), x.getFlowRouteViewHandler()).stream())
                .filter(x -> x.getLeftX() <= xpos && x.getRightX() >= xpos && x.getTopY() <= ypos && x.getBottomY() >= ypos)
                .findFirst()
                .orElse(null);
        if (ikasanFlowRouteViewHandler != null) {
            ikasanComponent = ikasanFlowRouteViewHandler.getFlowRoute();
        }
        return ikasanComponent;
    }

    /**
     * The transferHandler has indicated we are over a flow, decide how we will highlight that flow
     * Return true if its OK for the component to be dropped
     */
    public boolean componentDraggedToFlowAction(int mouseX, int mouseY, final BasicElement ikasanBasicElement) {
        boolean okToAdd = false;
        if (ikasanBasicElement != null) {
            final IkasanComponent targetElement = getComponentAtXY(mouseX, mouseY);

            DropContext dropContext = resolveDropContext(targetElement);
            Flow targetFlow = dropContext == null ? null : dropContext.flow();
            FlowRoute targetFlowRoute = dropContext == null ? null : dropContext.route();
            if (targetElement instanceof Module) {
                if (ikasanBasicElement instanceof Flow) {
                    okToAdd = true;
                }
            }

            if ((ikasanBasicElement.getComponentMeta().isDebug() && targetElement instanceof FlowElement && !((FlowElement)targetElement).getComponentMeta().isProducer()) ||
                (!ikasanBasicElement.getComponentMeta().isDebug() && (targetFlowRoute != null || targetFlow != null))) {

                String issue = "";
                if (targetFlowRoute != null) {
                    issue = targetFlowRoute.issueCausedByAdding(ikasanBasicElement.getComponentMeta());
                }
                if (targetFlow != null) {
                    issue += targetFlow.issueCausedByAdding(ikasanBasicElement.getComponentMeta(), targetFlowRoute);
                    IkasanFlowViewHandler ikasanFlowViewHandler = ViewHandlerCache.getFlowViewHandler(project, targetFlow);
                    if (issue.isEmpty()) {
                        okToAdd = true;
                        if (ikasanFlowViewHandler.setFlowReceptiveMode()) {
                            this.repaint();
                        }
                    } else {
                        if (ikasanFlowViewHandler.setFlowlWarningMode(mouseX, mouseY, issue)) {
                            this.repaint();
                        }
                    }
                }
            } else if (okToAdd) {
                // e.g. a new Flow being dragged onto empty canvas - a valid drop, nothing to warn about.
                resetContextSensitiveHighlighting();
            } else {
                // A drag is in progress but the mouse isn't over anywhere it could be dropped right now.
                setAllFlowsNotDropTargetMode();
            }
        }
        return okToAdd;
    }

    public void resetContextSensitiveHighlighting() {
        Module ikasanModule = getIkasanModule();
        boolean redrawNeeded = false;
        for (Flow flow : ikasanModule.getFlows()) {
            if (((IkasanFlowViewHandler) ViewHandlerCache.getAbstractViewHandler(project, flow)).setFlowNormalMode()) {
                redrawNeeded = true;
            }
        }
        if (redrawNeeded) {
            this.repaint();
        }
    }

    /**
     * A drag is in progress but the mouse is not currently over a valid drop target, so every flow's border
     * shows red until the user drags over a flow that can accept the component (or the drag ends).
     */
    private void setAllFlowsNotDropTargetMode() {
        Module ikasanModule = getIkasanModule();
        boolean redrawNeeded = false;
        for (Flow flow : ikasanModule.getFlows()) {
            if (((IkasanFlowViewHandler) ViewHandlerCache.getAbstractViewHandler(project, flow)).setFlowNotDropTargetMode()) {
                redrawNeeded = true;
            }
        }
        if (redrawNeeded) {
            this.repaint();
        }
    }

    /**
     * Given
     * @param xpos of element
     * @param ypos of element
     * @return ikasan elements to the left or right (or both) within reasonable bounds
     */
    public MutablePair<FlowElement, FlowElement> getSurroundingComponents(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        MutablePair<FlowElement, FlowElement> surroundingComponents = new MutablePair<>();
        Point dragged = new Point(xpos, ypos);
        MutablePair<Integer, Integer> proximityDetect = IkasanFlowComponentViewHandler.getProximityDetect();
        int nearestLeftDistance = Integer.MAX_VALUE;
        int nearestRightDistance = Integer.MAX_VALUE;

        if (ikasanModule != null) {
            for (Flow flow : ikasanModule.getFlows()) {
                for (FlowElement ikasanFlowComponent : flow.getFlowElementsNoExternalEndPoints()) {
                    Point componentCentre = ViewHandlerCache.getAbstractViewHandler(project, ikasanFlowComponent).getCentrePoint();
                    Proximity draggedToComponent = Proximity.getRelativeProximity(dragged, componentCentre, proximityDetect);
                    int horizontalDistance = Math.abs(dragged.x - componentCentre.x);
                    if (draggedToComponent == Proximity.LEFT && horizontalDistance < nearestLeftDistance) {
                        surroundingComponents.setLeft(ikasanFlowComponent);
                        nearestLeftDistance = horizontalDistance;
                    } else if ((draggedToComponent == Proximity.RIGHT || draggedToComponent == Proximity.CENTER)
                            && horizontalDistance < nearestRightDistance) {
                        surroundingComponents.setRight(ikasanFlowComponent);
                        nearestRightDistance = horizontalDistance;
                    }
                }
            }
        }
        // A Producer is always a route's terminal element - "left" here means "immediately after this
        // component", which nothing can legally be for a Producer. Proximity is purely a left/right split
        // around each candidate's own centre point (see Proximity#getRelativeProximity), so a drop landing on
        // the half of a Producer's box further from its preceding neighbour still resolves the Producer into
        // "left" - re-expressing that as "right" (i.e. "we're positioned immediately before this Producer",
        // the only legal reading) lets callers fall through to Flow#findPayloadSourceElement's real structural
        // walk for the actual preceding element, instead of silently treating the Producer as a dead end with
        // no upstream at all (ComponentMeta#getEffectiveOutputTypeDescription correctly returns null for a
        // Producer, since it is one - see FlowElement#getEffectiveOutputTypeDescription's own javadoc).
        if (surroundingComponents.getLeft() != null && surroundingComponents.getLeft().getComponentMeta().isProducer()) {
            surroundingComponents.setRight(surroundingComponents.getLeft());
            surroundingComponents.setLeft(null);
        }
        return surroundingComponents;
    }

    /**
     * We must be on a flow, with a flow component 'in hand', lets see if we can add it to the flow.
     * @param x location of the mouse
     * @param y location of the mouse
     * @param ikasanComponentType to be added
     * @return true of we managed to add the component.
     */
    public boolean requestToAddComponent(int x, int y, ComponentMeta ikasanComponentType) {
        UiContext uiContext = project.getService(UiContext.class);
        Module ikasanModule = getIkasanModule();
        if (x >= 0 && y >= 0) {
            IkasanComponent targetElement = getComponentAtXY(x,y);
            FlowElement newComponent;
            if (targetElement instanceof FlowElement || targetElement instanceof Flow || targetElement instanceof FlowRoute) {
                DropContext dropContext = resolveDropContext(targetElement);
                Flow containingFlow = dropContext == null ? null : dropContext.flow();
                FlowRoute containingFlowRoute = dropContext == null ? null : dropContext.route();

                // Defensive
                if (containingFlow == null || containingFlowRoute == null || containingFlow.getFlowRoute() == null) {
                    LOG.warn("STUDIO: WARNING: despite thinking we are over a flow, it appears either of the following were null which is not expected " +
                            "containingFlow " + containingFlow + " containingFlowRoute " + containingFlowRoute + " containingFlow.getFlowRoute() null " +
                        " x " + x + " y " + y);
                    resetContextSensitiveHighlighting();
                    return false;
                }

                //  If the add is not allowed, return false.
                if (! containingFlowRoute.isValidToAdd(ikasanComponentType) || !containingFlow.getFlowRoute().isValidToAdd(ikasanComponentType)) {
                    resetContextSensitiveHighlighting();
                    return false;
                }

                newComponent = null;
                try {
                    newComponent = createViableFlowComponent(ikasanComponentType, containingFlow, containingFlowRoute, x, y);
                } catch (Exception ex) {
                    // Any exceptions raised here were silently handled, now exposed at least as logs
                    LOG.warn("STUDIO: ERROR: Intercept silent popup box failure, " + ex + " trace: " + Arrays.toString(ex.getStackTrace()));
                }
                if (newComponent != null) {
                    if (newComponent instanceof ExceptionResolver) {
                        containingFlow.setExceptionResolver((ExceptionResolver) newComponent);
                    } else {
                        newComponent.defaultUnsetMandatoryProperties();
                        insertNewComponentBetweenSurroundingPair(containingFlow, containingFlowRoute, newComponent, x, y);
                        markRestartPendingIfModuleRunning(newComponent);
                        if (newComponent.getComponentMeta().isRouter()) {
                            syncChildRoutesForRouter(newComponent);
                        }
                    }
                } else {
                    return false;
                }

            } else {
                // The targetElement was the module, so we must be adding a new flow.
                return addNewFlow(ikasanModule);
            }
            GenerationRequest generationRequest = GenerationRequest.flow(newComponent.getContainingFlow());
            StudioProjectFiles.refreshCodeFromModel(project, generationRequest);
            uiContext.getCanvasPanel().disableH2Button(uiContext.getIkasanModule().getUseEmbeddedH2());

            initialiseAllDimensions = true;
            this.repaint();
            return true;
        } else {
            return false;
        }
    }

    /** Both the empty-canvas button and palette drag use the existing flow properties and generation path. */
    private boolean addNewFlow(Module module) {
        UiContext context = project.getService(UiContext.class);
        try {
            Flow flow = (Flow) createViableComponent(Flow.flowBuilder().metapackVersion(module.getMetaVersion()).build());
            if (flow == null) return false;
            module.addFlow(flow);
            StudioProjectFiles.refreshCodeFromModel(project, GenerationRequest.moduleStructure(flow));
            context.getCanvasPanel().disableH2Button(module.getUseEmbeddedH2());
            initialiseAllDimensions = true;
            syncEmptyCanvasStart(module);
            repaint();
            return true;
        } catch (StudioBuildException failure) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.ThereWasAProblemTryingToGetMetaPackInfo", failure.getMessage()));
            return false;
        }
    }

    private void createFirstFlow() {
        Module module = getIkasanModule();
        if (canStartEmptyCanvas(module)) addNewFlow(module);
    }

    private void importFirstModule() {
        if (canStartEmptyCanvas(getIkasanModule())) ImportModuleWizardAction.open(project, this);
    }

    private boolean canStartEmptyCanvas(Module module) {
        return !disposed && !project.isDisposed() && getGettingStartedHint(module) == GettingStartedHint.NO_FLOWS
                && !project.getService(UiContext.class).isModelPersistenceBlocked();
    }

    void syncEmptyCanvasStart(Module module) {
        boolean show = canStartEmptyCanvas(module);
        emptyStartPanel.setVisible(show);
        if (show) {
            emptyStartPanel.setDetailedHints(IkasanStudioSettings.areGettingStartedHintsEnabled());
            emptyStartPanel.layoutWithin(getVisibleRect());
        }
    }

    @Override public void doLayout() {
        super.doLayout();
        if (emptyStartPanel != null && emptyStartPanel.isVisible()) emptyStartPanel.layoutWithin(getVisibleRect());
    }

    /**
     * Creation for a flow component
     * @param ikasanComponentType to create
     * @param containingFlow that will hold this component
     * @param x drop location, used only to suggest a starting value for the new component's declared input
     *          type (see {@link #applySuggestedInputTypeFromUpstream}) before its properties dialog is shown -
     *          the component is not actually positioned in the flow until insertNewComponentBetweenSurroundingPair
     * @param y drop location, see x
     * @return the fully populated component or null if the action was cancelled.
     */
    private FlowElement createViableFlowComponent(ComponentMeta ikasanComponentType, Flow containingFlow, FlowRoute containingFlowFoute, int x, int y) {
        UiContext uiContext = project.getService(UiContext.class);
        FlowElement newComponent = null;
        try {
            newComponent = FlowElementFactory.createFlowElement(uiContext.getIkasanModule().getMetaVersion(), ikasanComponentType, containingFlow, containingFlowFoute, null);
        } catch (StudioBuildException e) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.ThereWasAProblemTryingToGetMetaPackInfo", e.getMessage()));
            return newComponent;
        }
        applySuggestedInputTypeFromUpstream(newComponent, containingFlow, x, y);
        applySuggestedOutputTypeFromDownstream(newComponent, containingFlow, x, y);
        if (ikasanComponentType.isExceptionResolver()) {
            return (FlowElement)createExceptionResolver((ExceptionResolver)newComponent);
        } else {
            return (FlowElement)createViableComponent(newComponent);
        }
    }

    /**
     * Pre-fills newComponent's declared input-type property (see ComponentMeta#getExpectedInputTypeProperty -
     * 'fromType' by convention, e.g. Converter/Broker/Splitter/Filter/Router/Producer, or a differently-named
     * property such as Object To XML String Converter's 'objectClass') with whatever the nearest upstream
     * payload-bearing component at the drop point declares as its effective output type (see
     * FlowElement#getEffectiveOutputTypeDescription) - a live 'toType' property for most components, but also a
     * fixed metadata constant for components with no such property of their own (e.g. a Consumer's
     * producedOutputType). Routers, Filters and Debug breakpoints are skipped over since none of them change the
     * payload's type (see Flow#skipNonPayloadBearingElements).
     * -
     * This is only a starting suggestion shown (and freely editable) in the properties dialog that follows -
     * left alone whenever newComponent has no such property, or there is nothing upstream to suggest from (e.g.
     * dropped right after a Consumer, or right after a component with no declared output type of its own).
     * @param newComponent just created, not yet positioned in the flow
     * @param containingFlow the new component is being added to
     * @param x drop location
     * @param y drop location
     */
    private void applySuggestedInputTypeFromUpstream(FlowElement newComponent, Flow containingFlow, int x, int y) {
        if (newComponent == null || newComponent.getComponentMeta() == null) {
            return;
        }
        String propertyName = newComponent.getComponentMeta().getEffectiveInputTypePropertyName();
        ComponentPropertyMeta propertyMeta = newComponent.getComponentMeta().getMetadata(propertyName);
        if (propertyMeta == null || propertyMeta.isHiddenProperty()) {
            // No such property (most components), or it's hidden from the user (e.g. Debug's fromType, always
            // java.lang.Object by design) - nothing sensible to suggest either way.
            return;
        }
        MutablePair<FlowElement, FlowElement> surroundingComponents = getSurroundingComponents(x, y);
        FlowElement downstream = surroundingComponents.getRight();
        FlowElement left = surroundingComponents.getLeft();
        FlowElement upstream;
        if (isConsumer(downstream)) {
            upstream = downstream;
        } else if (isConsumer(left)) {
            upstream = left;
        } else {
            upstream = downstream != null && downstream.getContainingFlow() == containingFlow
                    ? containingFlow.findPayloadSourceElement(downstream)
                    : containingFlow.skipNonPayloadBearingElements(left);
        }
        if (upstream == null) {
            return;
        }
        String upstreamOutputType = upstream.getEffectiveOutputTypeDescription();
        if (upstreamOutputType != null && !upstreamOutputType.isBlank()) {
            newComponent.setPropertyValue(propertyName, ConversionRecipeMatcher.javaType(upstreamOutputType));
        }
    }

    /**
     * Pre-fills a newly dropped component's { toType} when its immediate downstream neighbour declares one
     * unambiguous input type. This complements applySuggestedInputTypeFromUpstream, and is particularly useful
     * when inserting a Converter to resolve a type mismatch between two existing components.
     */
    private void applySuggestedOutputTypeFromDownstream(FlowElement newComponent, Flow containingFlow, int x, int y) {
        if (newComponent == null || newComponent.getComponentMeta() == null) {
            return;
        }
        ComponentPropertyMeta toTypeMeta = newComponent.getComponentMeta().getMetadata(ComponentPropertyMeta.TO_TYPE);
        if (toTypeMeta == null || toTypeMeta.isHiddenProperty()) {
            return;
        }
        MutablePair<FlowElement, FlowElement> surrounding = getSurroundingComponents(x, y);
        FlowElement downstream = suggestedDownstreamTypeConstraint(containingFlow, surrounding);
        if (downstream == null) {
            return;
        }
        String downstreamInputType = downstream.getEffectiveInputTypeDescription();
        if (downstreamInputType == null || downstreamInputType.isBlank()) {
            return;
        }
        String resolvedType = resolveSingleCandidateType(newComponent, downstreamInputType);
        if (resolvedType == null) {
            return;
        }
        newComponent.setPropertyValue(ComponentPropertyMeta.TO_TYPE, resolvedType);
    }

    /**
     * downstreamInputType may name a single type, or (e.g. a Producer accepting several, such as
     * "java.lang.String, byte[], java.util.Map, java.io.Serializable") a comma-separated list of candidates.
     * A single type is used as-is, once the unconstrained Object/FlowEvent placeholders are filtered out. A list
     * is only resolved when newComponent declares a conversion recipe whose targetType exactly matches exactly
     * one candidate for the already-suggested sourceType (set moments earlier by
     * applySuggestedInputTypeFromUpstream) - guessing among several equally-plausible types with no such recipe
     * to arbitrate would silently commit to the wrong one.
     */
    private String resolveSingleCandidateType(FlowElement newComponent, String downstreamInputType) {
        String[] candidates = downstreamInputType.split(",");
        if (candidates.length == 1) {
            String candidate = candidates[0].trim();
            String simpleName = candidate.substring(candidate.lastIndexOf('.') + 1);
            return inputTypeIsUnconstrained(simpleName) ? null : candidate;
        }
        List<ConversionRecipeMeta> recipes = newComponent.getComponentMeta().getConversionRecipes();
        if (recipes == null) {
            return null;
        }
        String sourceType = newComponent.getPropertyValueAsString(ComponentPropertyMeta.FROM_TYPE);
        String resolved = null;
        for (String candidate : candidates) {
            String trimmed = candidate.trim();
            boolean matchesARecipe = recipes.stream().anyMatch(recipe -> recipe.matches(sourceType, trimmed));
            if (matchesARecipe) {
                if (resolved != null) {
                    // More than one candidate type has a matching recipe - ambiguous, leave toType unset.
                    return null;
                }
                resolved = trimmed;
            }
        }
        return resolved;
    }

    private FlowElement suggestedDownstreamTypeConstraint(Flow flow,
                                                          MutablePair<FlowElement, FlowElement> surrounding) {
        FlowElement candidate = surrounding.getRight();
        if (isConsumer(candidate)) {
            candidate = nextFlowElement(flow, candidate);
        } else if (candidate == null && isConsumer(surrounding.getLeft())) {
            candidate = nextFlowElement(flow, surrounding.getLeft());
        }

        Set<FlowElement> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        while (candidate != null && visited.add(candidate)) {
            String inputType = candidate.getEffectiveInputTypeDescription();
            String simpleName = inputType == null ? "" : inputType.substring(inputType.lastIndexOf('.') + 1);
            boolean passThrough = candidate.getComponentMeta() != null
                    && (candidate.getComponentMeta().isDebug()
                        || candidate.getComponentMeta().isFilter()
                        || candidate.getComponentMeta().isRouter()
                        || candidate.getComponentMeta().isInternalEndpoint());
            if (!passThrough && !inputTypeIsUnconstrained(simpleName)) {
                return candidate;
            }
            candidate = nextFlowElement(flow, candidate);
        }
        return null;
    }

    private FlowElement nextFlowElement(Flow flow, FlowElement element) {
        if (flow == null || element == null || flow.getFlowRoute() == null) {
            return null;
        }
        FlowRoute route;
        if (isConsumer(element)) {
            route = flow.getFlowRoute();
        } else {
            route = flow.getFlowRouteContaining(flow.getFlowRoute(), element);
        }
        if (route == null || route.getFlowElements() == null) {
            return null;
        }
        if (isConsumer(element)) {
            return route.getFlowElements().isEmpty() ? null : route.getFlowElements().get(0);
        }
        int index = route.getFlowElements().indexOf(element);
        return index >= 0 && index + 1 < route.getFlowElements().size()
                ? route.getFlowElements().get(index + 1) : null;
    }

    private static boolean isConsumer(FlowElement element) {
        return element != null && element.getComponentMeta() != null && element.getComponentMeta().isConsumer();
    }

    private static boolean inputTypeIsUnconstrained(String simpleName) {
        return simpleName == null || simpleName.isBlank()
                || "Object".equals(simpleName) || "FlowEvent".equals(simpleName);
    }

    /**
     * Create the popup properties panel for a new component
     * @param newComponent to be included in panel
     * @return the populated component or null if the action was cancelled.
     */
    private BasicElement createViableComponent(BasicElement newComponent) {
        UiContext uiContext = project.getService(UiContext.class);
        // Now this is a serious components, ensure any property with tag placeholder are updated to real values
        if (newComponent instanceof FlowElement newFlowComponent) {
            StudioBuildUtils.substituteAllPlaceholderInPascalCase(uiContext.getIkasanModule(), newFlowComponent.getContainingFlow(), newFlowComponent);
            if (newComponent.getComponentMeta().isDebug()) {
                newFlowComponent.defaultUnsetMandatoryProperties();
            }
        }

        boolean offersRecipes = newComponent.getComponentMeta().getConversionRecipes() != null
                && !newComponent.getComponentMeta().getConversionRecipes().isEmpty();
        if (newComponent.hasUnsetMandatoryProperties() || offersRecipes) {
            // Add new component
            ComponentPropertiesPanel componentPropertiesPanel = new ComponentPropertiesPanel(project, true);
            componentPropertiesPanel.updateTargetComponent(newComponent);
            PropertiesPopupDialogue propertiesPopupDialogue = new PropertiesPopupDialogue(
                    project,
                    componentPropertiesPanel,
                    false);
            if (! propertiesPopupDialogue.showAndGet()) {
                // i.e. cancel.
                newComponent = null;
            }
        }
        return newComponent;
    }

    /**
     * Create the popup properties panel for a new component
     * @param newExceptionResolver to be included in panel
     * @return the populated component or null if the action was cancelled.
     */
    private BasicElement createExceptionResolver(ExceptionResolver newExceptionResolver) {
        if (    newExceptionResolver.hasUnsetMandatoryProperties() ||
                newExceptionResolver.getIkasanExceptionResolutionMap() == null ||
                newExceptionResolver.getIkasanExceptionResolutionMap().isEmpty() ) {

            ExceptionResolverPanel exceptionResolverPanel = new ExceptionResolverPanel(project, true);
            exceptionResolverPanel.updateTargetComponent(newExceptionResolver);
            PropertiesPopupDialogue propertiesPopupDialogue = new PropertiesPopupDialogue(
                    project,
                    exceptionResolverPanel,
                    false);
            if (! propertiesPopupDialogue.showAndGet()) {
                // i.e. cancel.
                newExceptionResolver = null;
            }
        }
        return newExceptionResolver;
    }

    /**
     * Now we have validated it is OK to add the component, insert it at the drag point
     * @param containingFlow holding the new component
     * @param ikasanFlowComponent to be added
     * @param x location of the drop
     * @param y location of the drop
     */
    private void insertNewComponentBetweenSurroundingPair(Flow containingFlow, FlowRoute containingFlowRoute, FlowElement ikasanFlowComponent, int x, int y) {
        if (ikasanFlowComponent.getComponentMeta().isConsumer()) {
            containingFlow.setConsumer(ikasanFlowComponent);
        } else {
            // insert new component between surrounding pair
            MutablePair<FlowElement, FlowElement> surroundingComponents = getSurroundingComponents(x, y);
            // No routes currently exist
            if (containingFlowRoute == null && !containingFlow.anyFlowRouteHasComponents(containingFlow.getFlowRoute())) {
                List<FlowElement> components = containingFlow.getFlowRoute().getFlowElements() ;
                containingFlow.getFlowRoute().insertFlowElement(components.size(), ikasanFlowComponent);
            } else {

                FlowRoute targetRoute = containingFlowRoute;
                if (targetRoute == null && surroundingComponents.getRight() != null) {
                    targetRoute = containingFlow.getFlowRouteContaining(containingFlow.getFlowRoute(), surroundingComponents.getRight());
                }
                if (targetRoute == null && surroundingComponents.getLeft() != null) {
                    targetRoute = containingFlow.getFlowRouteContaining(containingFlow.getFlowRoute(), surroundingComponents.getLeft());
                }

                // Prefer the LEFT (preceding) component for naming, matching insertDebugComponentAfter's
                // convention (a Debug names itself after the component it follows, e.g. "MytDebug" for a Debug
                // dropped right after "myt") - RIGHT is only a fallback for the edge case of dropping a Debug
                // at the very start of a route, before anything else exists to its left.
                FlowElement debugNamingAnchor = surroundingComponents.getLeft() != null
                        ? surroundingComponents.getLeft() : surroundingComponents.getRight();
                if (ikasanFlowComponent.getComponentMeta().isDebug() && debugNamingAnchor != null) {
                    // The LEFT neighbour picked above may itself be a Debug (dropping a second Debug right
                    // after an existing one) - name after the real component the chain is actually debugging,
                    // not after the other Debug (which would otherwise compound into e.g. "MytDebugDebug").
                    FlowElement realAnchor = resolveRealDebugAnchor(debugNamingAnchor, targetRoute, containingFlow);
                    if (realAnchor == null) {
                        realAnchor = debugNamingAnchor;
                    }
                    assignDebugIdentityAndClassName(ikasanFlowComponent, realAnchor.getIdentity(), containingFlow);
                }
                if (targetRoute != null) {
                    List<FlowElement> components = targetRoute.getFlowElements();
                    int numberOfComponents = components.size();

                    // The Consumer is never a member of components (it's held on the Flow, not the FlowRoute),
                    // so it can never be matched by the loop below regardless of which side it resolved to -
                    // insert at the front instead. Which side it resolves to depends on exactly where within
                    // the Consumer's icon the drop landed, so both sides must be checked.
                    boolean droppedAdjacentToConsumer =
                            (surroundingComponents.getRight() != null && surroundingComponents.getRight().getComponentMeta().isConsumer()) ||
                            (surroundingComponents.getLeft() != null && surroundingComponents.getLeft().getComponentMeta().isConsumer());

                    if (numberOfComponents == 0 || droppedAdjacentToConsumer) {
                        targetRoute.insertFlowElement(0, ikasanFlowComponent);
                    } else {
                        boolean inserted = false;
                        for (int ii = 0; ii < numberOfComponents; ii++) {
                            // getSurroundingComponents never resolves "left" to a Producer (it re-expresses
                            // that as "right" instead, since nothing may legally follow one) - only the
                            // getRight() match below is ever needed to insert before one.
                            if (components.get(ii).equals(surroundingComponents.getRight())) {
                                // A Router Endpoint (isInternalEndpoint) always anchors the very start of its
                                // route - it's the branch's connection point back to the router, so nothing may
                                // ever land before it here, however the left/right proximity resolved. Without
                                // this, a drop that misjudges which side of a freshly-created branch's endpoint
                                // it landed on inserts the new component before the endpoint, drawing it before
                                // the "ball" instead of after (only a full model.json reload self-heals that,
                                // since ModuleDeserializer always rebuilds a branch with its endpoint first).
                                int insertAt = components.get(ii).getComponentMeta().isInternalEndpoint() ? ii + 1 : ii;
                                targetRoute.insertFlowElement(insertAt, ikasanFlowComponent);
                                inserted = true;
                                break;
                            } else if (components.get(ii).equals(surroundingComponents.getLeft())) {
                                targetRoute.insertFlowElement(ii + 1, ikasanFlowComponent);
                                inserted = true;
                                break;
                            }
                        }
                        if (!inserted) {
                            LOG.warn("STUDIO: Dropped " + ikasanFlowComponent.getIdentity() + " at (" + x + "," + y +
                                    ") but could not resolve an insertion point (left=" +
                                    (surroundingComponents.getLeft() != null ? surroundingComponents.getLeft().getIdentity() : "null") + ", right=" +
                                    (surroundingComponents.getRight() != null ? surroundingComponents.getRight().getIdentity() : "null") +
                                    "); nothing was added to the flow.");
                        }
                    }
                } else {
                    LOG.warn("STUDIO: Could not resolve a target FlowRoute to insert " + ikasanFlowComponent.getIdentity() + " into at (" + x + "," + y + "); nothing was added.");
                }
            }
        }
    }

    /**
     * A router's childRoutes only ever get built from its routeNames property during a full model.json reload
     * (see ModuleDeserializer#addNewRoutesForRouter) - a live drag-and-drop add never does that, so without
     * this a freshly dropped router has no branches to drop a Producer (or anything else) into, and the canvas
     * would wrongly report "cannot have a router AND a producer" against the router's own containing route.
     * -
     * A router must always be the LAST element of the FlowRoute it lives in (see the comment in
     * ModuleDeserializer#buildRouteTree: "the router always marks the end of a route") - both rendering
     * (IkasanFlowRouteViewHandler lays out a route's own flowElements in one straight line, then starts its
     * childRoutes from wherever that line ends up) and code generation assume this. Dropping a router in the
     * MIDDLE of an existing chain (e.g. just before an already-placed Producer) only satisfies half of that:
     * insertNewComponentBetweenSurroundingPair splices the router into the flat list at the drop point, but
     * leaves whatever already followed it still sitting after it in that SAME list - so any such trailing
     * elements are relocated into the router's own first new branch below, matching the drag-and-drop's own
     * intent (auto-attach the existing downstream chain onto the router's first route, leaving the rest
     * dangling for the user to complete) instead of them staying wrongly attached past the router itself.
     * @param router just added to the canvas
     */
    private void syncChildRoutesForRouter(FlowElement router) {
        FlowRoute containingFlowRoute = router.getContainingFlowRoute();
        if (containingFlowRoute == null) {
            LOG.warn("STUDIO: SERIOUS: Newly added router " + router.getIdentity() + " had no containing FlowRoute, could not sync its child routes.");
            return;
        }
        try {
            containingFlowRoute.syncChildRoutesForRouter(getIkasanModule().getMetaVersion(), router);
        } catch (StudioBuildException se) {
            LOG.warn("STUDIO: A studio exception was raised while syncing child routes for router " + router.getIdentity() + ", please investigate: " + se.getMessage() + " Trace: " + Arrays.asList(se.getStackTrace()));
            return;
        }
        moveTrailingElementsIntoRoutersFirstBranch(containingFlowRoute, router);
    }

    /**
     * See syncChildRoutesForRouter above - if the router was dropped in the middle of an existing chain rather
     * than at its own route's very end, whatever already followed it there is moved into the router's first
     * branch (right after that branch's own Router Endpoint marker), instead of being left dangling past the
     * router in the same flat list.
     */
    private void moveTrailingElementsIntoRoutersFirstBranch(FlowRoute containingFlowRoute, FlowElement router) {
        List<FlowElement> components = containingFlowRoute.getFlowElements();
        int routerIndex = components.indexOf(router);
        if (routerIndex < 0 || routerIndex == components.size() - 1) {
            // Router is already the last element (the common case - dropped at the end of the chain, or
            // standalone) - nothing to relocate.
            return;
        }
        List<FlowElement> trailingElements = new ArrayList<>(components.subList(routerIndex + 1, components.size()));
        components.subList(routerIndex + 1, components.size()).clear();

        if (containingFlowRoute.getChildRoutes() == null || containingFlowRoute.getChildRoutes().isEmpty()) {
            LOG.warn("STUDIO: SERIOUS: Router " + router.getIdentity() + " had trailing elements to relocate but no child routes were created for it.");
            return;
        }
        FlowRoute firstBranch = containingFlowRoute.getChildRoutes().get(0);
        for (FlowElement trailingElement : trailingElements) {
            trailingElement.setContainingFlowRoute(firstBranch);
            firstBranch.getFlowElements().add(trailingElement);
        }
    }

    /**
     * Inserts a Debug component immediately after the given target, so its generated debug() method
     * can be used as an IntelliJ breakpoint to inspect the payload the target just produced.
     * Reuses the same component-creation machinery as drag-and-drop ({@link #createViableFlowComponent})
     * rather than the x/y-proximity-based {@link #insertNewComponentBetweenSurroundingPair}, since there
     * is no drag position to work from here.
     * @param targetElement the component to add a Debug component after
     * @param debugKey the meta-pack key for the selected Debug component
     * @return the inserted Debug FlowElement, or null if it could not be added (invalid target,
     *         missing Debug component meta, or the user cancelled the properties popup)
     */
    public FlowElement insertDebugComponentAfter(FlowElement targetElement, String debugKey) {
        FlowElement debugComponent = insertDebugInModel(targetElement, debugKey);
        if (debugComponent == null) return null;
        StudioProjectFiles.refreshCodeFromModel(project, GenerationRequest.flow(targetElement.getContainingFlow()));
        markRestartPendingIfModuleRunning(debugComponent);
        initialiseAllDimensions = true;
        repaint();
        return debugComponent;
    }

    /** Build a reader off the canvas so its owner and debug component can be saved together. */
    public FlowElement addDebugToNewReader(Flow reader) {
        return insertDebugInModel(reader.getConsumer(), ComponentMeta.DEBUG_KEY);
    }

    private FlowElement insertDebugInModel(FlowElement targetElement, String debugKey) {
        if (targetElement.getComponentMeta().isProducer() || targetElement.getComponentMeta().isDebug()) {
            LOG.warn("STUDIO: Debug cannot be added after a Producer (it is the last component in a flow) or another Debug component: " + targetElement.getIdentity());
            return null;
        }

        Flow containingFlow = targetElement.getContainingFlow();
        FlowRoute containingFlowRoute = targetElement.getContainingFlowRoute();
        if (containingFlow == null || containingFlowRoute == null) {
            return null;
        }

        ComponentMeta debugMeta;
        try {
            debugMeta = ComponentLibrary.getIkasanComponents(getIkasanModule().getMetaVersion()).values().stream()
                    .filter(meta -> meta.isDebug() && debugKey.equals(meta.getAdditionalKey()))
                    .findFirst()
                    .orElse(null);
        } catch (StudioBuildException e) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.ThereWasAProblemTryingToGetMetaPackInfo", e.getMessage()));
            return null;
        }
        if (debugMeta == null) {
            LOG.warn("STUDIO: No Debug component meta found for this metapack version");
            return null;
        }

        // No drag position exists for this programmatic insertion path (see class javadoc above) - harmless,
        // since Debug's fromType is hidden and skipped by applySuggestedInputTypeFromUpstream regardless.
        FlowElement debugComponent = createViableFlowComponent(debugMeta, containingFlow, containingFlowRoute, 0, 0);
        if (debugComponent == null) {
            // User cancelled the properties popup, or an error was already reported.
            return null;
        }

        assignDebugIdentityAndClassName(debugComponent, targetElement.getIdentity(), containingFlow);

        List<FlowElement> components = containingFlowRoute.getFlowElements();
        if (targetElement.getComponentMeta().isConsumer()) {
            // The consumer is not itself a member of the route's element list (it's held on the Flow),
            // so "after the consumer" is always index 0 of the route.
            components.add(0, debugComponent);
        } else {
            int targetIndex = components.indexOf(targetElement);
            if (targetIndex < 0) {
                return null;
            }
            components.add(targetIndex + 1, debugComponent);
        }

        return debugComponent;
    }

    /**
     * Sets a Debug component's identity (derived from the component it's attached to) and, from that, its
     * generated userImplementedClassName - called from both debug-insertion paths (context-menu
     * insertDebugComponentAfter and drag-and-drop insertNewComponentBetweenSurroundingPair).
     * -
     * Must derive the classname from the PRISTINE "__module__flow__componentDebug" template read straight off
     * the component-TYPE metadata (getComponentMeta().getAllowableProperties()), not from this FlowElement's
     * own current property value/meta. By the time this runs, createViableComponent's generic
     * StudioBuildUtils#substituteAllPlaceholderInPascalCase call has already substituted "__component" once,
     * using whatever placeholder/still-default identity the component had at THAT point - i.e. before this
     * method gives it its real, per-anchor identity below. Every Debug component created in the same flow hits
     * that generic substitution with the same not-yet-real identity, so without re-deriving from the pristine
     * template here, they'd all resolve to the exact same userImplementedClassName and silently overwrite one
     * another's generated file - only ever leaving one Debug class behind, no matter how many were added.
     */
    private void assignDebugIdentityAndClassName(FlowElement debugComponent, String anchorIdentity, Flow containingFlow) {
        // Multiple Debugs can legitimately end up wanting the same base name - e.g. two Debugs dropped right
        // after the same real component (via the context menu twice), or several chained one after another
        // (resolveRealDebugAnchor collapses those all onto the same real anchor). Appending an ascending
        // integer (2, 3, ...) keeps each one uniquely identified/generated instead of silently colliding.
        String baseIdentity = anchorIdentity + (debugComponent.getComponentMeta().isFlowEventDebug() ? "DebugEvent" : "Debug");
        String candidateIdentity = baseIdentity;
        int suffix = 2;
        while (isIdentityTakenByAnotherComponent(candidateIdentity, debugComponent, containingFlow)) {
            candidateIdentity = baseIdentity + suffix;
            suffix++;
        }
        debugComponent.setIdentity(candidateIdentity);
        String pristineClassnameTemplate = (String) debugComponent.getComponentMeta()
                .getAllowableProperties().get(USER_IMPLEMENTED_CLASS_NAME).getDefaultValue();
        String substitutedClassname = substitutePlaceholderInPascalCase(getIkasanModule(), containingFlow, debugComponent, pristineClassnameTemplate);
        debugComponent.setPropertyValue(USER_IMPLEMENTED_CLASS_NAME, substitutedClassname);
    }

    private boolean isIdentityTakenByAnotherComponent(String candidateIdentity, FlowElement debugComponent, Flow containingFlow) {
        return containingFlow.ftlGetConsumerAndFlowElements().stream()
                .anyMatch(sibling -> sibling != debugComponent
                        && StudioBuildUtils.sameGeneratedName(candidateIdentity, sibling.getIdentity()));
    }

    /**
     * Walks backward from candidate through any chain of Debug components already attached one after another,
     * to find the nearest REAL (non-Debug) component - a Debug should always be named after what it's actually
     * debugging, not after another Debug it happens to be chained onto. Falls back to the flow's consumer if
     * the chain runs all the way back to the start of the route.
     * @return the real component, or null if candidate itself is null or the route can't be resolved.
     */
    private FlowElement resolveRealDebugAnchor(FlowElement candidate, FlowRoute route, Flow containingFlow) {
        FlowElement current = candidate;
        while (current != null && current.getComponentMeta().isDebug()) {
            current = previousComponentInRoute(current, route, containingFlow);
        }
        return current;
    }

    private FlowElement previousComponentInRoute(FlowElement component, FlowRoute route, Flow containingFlow) {
        if (route == null) {
            return null;
        }
        List<FlowElement> components = route.getFlowElements();
        int index = components.indexOf(component);
        if (index > 0) {
            return components.get(index - 1);
        }
        // Either the very first element in the route, or not found in this route at all (e.g. it's the
        // consumer, which is never a member of route.getFlowElements()) - either way, the consumer is the
        // correct "previous" component to fall back to.
        return containingFlow.getConsumer();
    }

    /**
     * This overrides the parent JPanel paintComponent.
     */
    @Override
    public void paintComponent(Graphics g) {
        sharedEndpointLines.clear();
        Module ikasanModule = getIkasanModule();
        syncEmptyCanvasStart(ikasanModule);
        if (ikasanModule != null && ikasanModule.isInitialised()) {
            disableModuleInitialiseProcess();
        } else {
            enableModuleInitialiseProcess();
        }
        if (ikasanModule != null) {
            AbstractViewHandlerIntellij moduleViewHandler = ViewHandlerCache.getAbstractViewHandler(project, ikasanModule);
            // If it was null, we have already logged
            if (moduleViewHandler instanceof IkasanModuleViewHandler layout) {
                if (initialiseAllDimensions || layout.runtimeLayoutChanged()) {
                    int previousFlowLeft = layout.getFlowLeftX();
                    layout.initialiseDimensions(g, 0, 0, this.getWidth(), this.getHeight());
                    if (previousFlowLeft > 0) preserveHorizontalScroll(layout.getFlowLeftX() - previousFlowLeft);
                    initialiseAllDimensions = false;
                }
                // Typically, when pasting in a model.json from an Ikasan module, some studio-specific properties might be absent.
                // Note this is the main paint loop, so DO NOT pop up any dialogues here.
                if (ikasanModule.hasUnsetMandatoryProperties()) {
                    String msg = "The model has the following unset mandatory properties [" + ikasanModule.listUnsetMandatoryProperties() +
                            "] setting to defaults";
                    ikasanModule.defaultUnsetMandatoryProperties();
                    if (ikasanModule.hasUnsetMandatoryProperties()) {
                        msg += " failed. Please add these manually and 'Refresh' design.";
                    }
                    LOG.info("STUDIO: WARN: " + msg);
                }
                int newWidth = moduleViewHandler.getWidth();
                int newHeight = moduleViewHandler.getHeight();
                Dimension preferred = JBUI.size(newWidth, newHeight);
                if (!preferred.equals(getPreferredSize())) {
                    setPreferredSize(preferred);
                    revalidate();
                }
                super.paintComponent(g);
                moduleViewHandler.paintComponent(this, g, -1, -1);
                paintHarnessOverrideIndicators(g, ikasanModule);
                paintDraggedComponentGhost(g);
                paintJmsDestinationConnectors(g, ikasanModule);
                paintSharedFtpEndpoints(g, ikasanModule);
                paintTestMailServerNode(g, ikasanModule);
                paintTestFtpServerNode(g, ikasanModule);
                paintTestSftpServerNode(g, ikasanModule);
                paintTestJmsHarnessNode(g, ikasanModule);
                updateFlowErrorFlashState(ikasanModule);
                paintFlowTransportControls(g, ikasanModule);
            }
        }
        paintGettingStartedHint(g, ikasanModule);
        updateRunModuleButtonState(ikasanModule);
    }

    private void preserveHorizontalScroll(int offset) {
        if (offset == 0 || !(getParent() instanceof JViewport viewport)) return;
        Point previous = viewport.getViewPosition();
        // At the left edge, keep newly shown controls in view. Anchor a scrolled canvas to its content.
        if (previous.x == 0) return;
        SwingUtilities.invokeLater(() -> {
            if (disposed || viewport.getView() != this || !previous.equals(viewport.getViewPosition())) return;
            int maximumX = Math.max(0, getWidth() - viewport.getExtentSize().width);
            viewport.setViewPosition(new Point(Math.max(0, Math.min(previous.x + offset, maximumX)), previous.y));
        });
    }

    private List<TestFtpServerLinks.Link> effectiveFtpLinks(Module module) {
        ArrayList<TestFtpServerLinks.Link> links = new ArrayList<>();
        for (TestFtpServerLinks.Link original : TestFtpServerLinks.findLinks(module)) {
            ArrayList<FlowElement> elements = new ArrayList<>(original.consumers());
            elements.addAll(original.producers());
            for (FlowElement element : elements) {
                TestFtpServerConfiguration configuration = HarnessEndpointSettings.effective(project, element)
                        ? HarnessEndpointSettings.localFtp(project) : original.configuration();
                TestFtpServerLinks.Link link = links.stream().filter(l -> l.configuration().sameAddressAs(configuration)).findFirst().orElse(null);
                if (link == null) {
                    link = new TestFtpServerLinks.Link(configuration, new ArrayList<>(), new ArrayList<>());
                    links.add(link);
                }
                (element.getComponentMeta().isConsumer() ? link.consumers() : link.producers()).add(element);
            }
        }
        return links;
    }

    private List<TestMailServerLinks.Link> effectiveMailLinks(Module module) {
        ArrayList<TestMailServerLinks.Link> links = new ArrayList<>();
        for (TestMailServerLinks.Link original : TestMailServerLinks.findLinks(module)) for (FlowElement element : original.producers()) {
            boolean local = HarnessEndpointSettings.effective(project, element);
            String host = local ? TestMailServerLinks.DEFAULT_SMTP_HOST : original.host();
            int port = local ? TestMailServerLinks.DEFAULT_SMTP_PORT : original.port();
            TestMailServerLinks.Link link = links.stream().filter(l -> l.host().equals(host) && l.port() == port).findFirst().orElse(null);
            if (link == null) {
                link = new TestMailServerLinks.Link(host, port, new ArrayList<>());
                links.add(link);
            }
            link.producers().add(element);
        }
        return links;
    }

    private void paintHarnessOverrideIndicators(Graphics graphics, Module module) {
        HarnessOverrideService selections = project.getService(HarnessOverrideService.class);
        if (selections == null) return;
        for (Target target : HarnessOverrides.targets(module)) {
            if (!selections.isEnabled(target.element()) && !selections.isActive(target.element())) continue;
            AbstractViewHandlerIntellij handler = ViewHandlerCache.getAbstractViewHandler(project, target.element());
            if (handler == null) continue;
            Graphics badge = graphics.create();
            try {
                badge.setColor(ThemeAwareColors.getSuccessColor());
                badge.setFont(graphics.getFont().deriveFont(Font.BOLD));
                badge.drawString("H", handler.getRightX() - JBUI.scale(12), handler.getTopY() + JBUI.scale(12));
            } finally { badge.dispose(); }
        }
    }

    private void paintSharedFtpEndpoints(Graphics graphics, Module module) {
        Object selection = project.getService(UiContext.class).getSelectedComponent();
        if (!showSharedEndpoints && !(selection instanceof FlowElement)) return;
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new JBColor(new Color(126, 92, 153), new Color(183, 151, 210)));
            g.setStroke(new BasicStroke(JBUIScale.scale(1.5f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND,
                    0, new float[]{JBUIScale.scale(4f), JBUIScale.scale(5f)}, 0));
            int index = 0;
            for (Link link : FtpFlowConnections.findMatchingLinks(module)) {
                if (!link.isVisible(selection, showSharedEndpoints)) continue;
                IkasanFlowViewHandler producerFlow = flowHandlerFor(link.producer());
                IkasanFlowViewHandler consumerFlow = flowHandlerFor(link.consumer());
                IkasanFlowComponentViewHandler producer = producerFlow == null ? null : producerFlow.getEndpointViewHandlerFor(link.producer());
                IkasanFlowComponentViewHandler consumer = consumerFlow == null ? null : consumerFlow.getEndpointViewHandlerFor(link.consumer());
                if (producer == null || consumer == null) continue;
                List<Point> route = areAdjacentDownstreamFlows(module, link.producer().getContainingFlow(), link.consumer().getContainingFlow())
                        ? jmsAdjacentFlowRoute(new Rectangle(producerFlow.getLeftX(), producerFlow.getTopY(), producerFlow.getWidth(), producerFlow.getHeight()),
                            new Rectangle(consumerFlow.getLeftX(), consumerFlow.getTopY(), consumerFlow.getWidth(), consumerFlow.getHeight()),
                            producer.getRightConnectorPoint(), consumer.getLeftConnectorPoint())
                        : jmsPerimeterRoute(externalJmsRoutingBounds(), producer.getRightConnectorPoint(), consumer.getLeftConnectorPoint(), index);
                Path2D path = new Path2D.Double();
                path.moveTo(route.get(0).x, route.get(0).y);
                for (int i = 1; i < route.size(); i++) path.lineTo(route.get(i).x, route.get(i).y);
                g.draw(path);
                paintArrowhead(g, consumer.getLeftConnectorPoint());
                sharedEndpointLines.add(new SharedEndpointLine(new BasicStroke(JBUIScale.scale(10f)).createStrokedShape(path), link));
                index++;
            }
        } finally {
            g.dispose();
        }
    }

    private void paintDraggedComponentGhost(Graphics graphics) {
        if (draggedElement == null || dragPoint == null || !(graphics instanceof Graphics2D)) return;
        IkasanFlowComponentViewHandler handler = ViewHandlerCache.getFlowComponentViewHandler(project, draggedElement);
        if (handler == null || handler.getCanvasIcon() == null) return;
        Graphics2D ghost = (Graphics2D) graphics.create();
        try {
            ghost.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, 0.45f));
            int x = dragPoint.x - handler.getCanvasIcon().getIconWidth() / 2;
            int y = dragPoint.y - handler.getCanvasIcon().getIconHeight() / 2;
            handler.getCanvasIcon().paintIcon(this, ghost, x, y);
        } finally {
            ghost.dispose();
        }
    }

    // Deliberately its own fixed colour (light/dark variants), not sourced via ThemeAwareColors - those look
    // up generic UIManager keys first, which are non-null in virtually every theme and so silently shadow a
    // custom accent colour with a neutral one (see StudioUIUtils#ATTENTION_PULSE_COLOR's own comment for the
    // same reasoning).
    private static final JBColor JMS_CONNECTOR_COLOR = new JBColor(new Color(70, 130, 180), new Color(120, 170, 220));
    private static final float[][] JMS_CONNECTOR_PATTERNS = {
            {7f, 5f},
            {1.5f, 4f},
            {8f, 4f, 2f, 4f}
    };
    private static final int JMS_CONNECTOR_GUTTER_MARGIN = 30;
    private static final int JMS_CONNECTOR_STANDOFF = 20;
    private static final int JMS_CONNECTOR_GAP_CLEARANCE = 10;
    private static final int JMS_CONNECTOR_STAGGER = 14;
    private static final int JMS_CONNECTOR_ARROW_SIZE = 6;

    /**
     * Draws an ESB-style orthogonal connector between a JMS Producer and a JMS Consumer, in different flows of
     * this module, that reference the same destination - see {@link JmsFlowConnections#findMatchingLinks}. All
     * flows have already had {@code initialiseDimensions} run for this paint cycle by the time this is called
     * (it runs after {@code moduleViewHandler.paintComponent} above), so every component's connector points are
     * safe to read.
     */
    private void paintJmsDestinationConnectors(Graphics graphics, Module ikasanModule) {
        if (ikasanModule == null || !(graphics instanceof Graphics2D) || !IkasanStudioSettings.areJmsConnectorsEnabled()) {
            return;
        }
        List<JmsFlowConnections.JmsLink> links = JmsFlowConnections.findMatchingLinks(ikasanModule, e ->
                HarnessEndpointSettings.effective(project, e));
        if (links.isEmpty()) {
            return;
        }

        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            g2d.setColor(JMS_CONNECTOR_COLOR);
            int index = 0;
            for (JmsFlowConnections.JmsLink link : links) {
                IkasanFlowViewHandler producerFlowHandler = flowHandlerFor(link.producer());
                IkasanFlowViewHandler consumerFlowHandler = flowHandlerFor(link.consumer());
                AbstractViewHandlerIntellij producerHandler = producerFlowHandler != null ? producerFlowHandler.getEndpointViewHandlerFor(link.producer()) : null;
                AbstractViewHandlerIntellij consumerHandler = consumerFlowHandler != null ? consumerFlowHandler.getEndpointViewHandlerFor(link.consumer()) : null;
                if (producerFlowHandler == null || consumerFlowHandler == null || producerHandler == null || consumerHandler == null) {
                    continue;
                }
                g2d.setStroke(jmsConnectorStroke(index));
                boolean consumerIsNextFlow = areAdjacentDownstreamFlows(ikasanModule,
                        link.producer().getContainingFlow(), link.consumer().getContainingFlow());
                paintElbowConnector(g2d, producerHandler.getRightConnectorPoint(),
                        consumerHandler.getLeftConnectorPoint(), producerFlowHandler, consumerFlowHandler,
                        consumerIsNextFlow, index);
                index++;
            }
        } finally {
            g2d.dispose();
        }
    }

    /**
     * A consumer/producer's own in-route box is not what's visually at the edge of its flow - Consumer and
     * Producer components are also drawn with a separate, externally-positioned "channel endpoint" pill
     * outside the flow's border (see {@code IkasanFlowRouteViewHandler#displayExternalEndpointIfExists}), and
     * that pill is what a connector line needs to touch. This gets the containing flow's own handler, needed
     * both to resolve the pill ({@link IkasanFlowViewHandler#getEndpointViewHandlerFor}) and to route around
     * that flow's own content (see {@link #paintElbowConnector}).
     */
    private static BasicStroke jmsConnectorStroke(int index) {
        float[] pattern = JMS_CONNECTOR_PATTERNS[index % JMS_CONNECTOR_PATTERNS.length];
        return new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0, pattern, 0);
    }

    private static boolean areAdjacentDownstreamFlows(Module module, Flow producer, Flow consumer) {
        if (module == null || module.getFlows() == null) {
            return false;
        }
        int producerIndex = module.getFlows().indexOf(producer);
        return producerIndex >= 0 && producerIndex + 1 < module.getFlows().size()
                && module.getFlows().get(producerIndex + 1) == consumer;
    }

    private IkasanFlowViewHandler flowHandlerFor(FlowElement owner) {
        Flow containingFlow = owner != null ? owner.getContainingFlow() : null;
        return containingFlow != null ? ViewHandlerCache.getFlowViewHandler(project, containingFlow) : null;
    }

    /**
     * Bounding box of every flow and external endpoint, expanded for harness nodes and flow guidance. Cross-flow
     * connectors route around this perimeter rather than attempting to thread through gaps between flow rows.
     */
    private Rectangle externalJmsRoutingBounds() {
        Module module = getIkasanModule();
        Rectangle bounds = null;
        if (module != null) {
            for (Flow flow : module.getFlows()) {
                IkasanFlowViewHandler flowHandler = ViewHandlerCache.getFlowViewHandler(project, flow);
                if (flowHandler == null) {
                    continue;
                }
                Rectangle flowBounds = new Rectangle(flowHandler.getLeftX(), flowHandler.getTopY(),
                        flowHandler.getWidth(), flowHandler.getHeight());
                bounds = bounds == null ? flowBounds : bounds.union(flowBounds);
                for (FlowElement element : flow.ftlGetConsumerAndFlowElements()) {
                    AbstractViewHandlerIntellij endpoint = flowHandler.getEndpointViewHandlerFor(element);
                    if (endpoint != null) {
                        Rectangle endpointBounds = new Rectangle(endpoint.getLeftX(), endpoint.getTopY(),
                                endpoint.getWidth(), endpoint.getHeight());
                        bounds = bounds.union(endpointBounds);
                    }
                }
            }
        }
        if (bounds == null) {
            return new Rectangle(0, 0, getWidth(), getHeight());
        }

        TestFtpServerService ftpService = project.getService(TestFtpServerService.class);
        TestMailServerSessionService mailService = project.getService(TestMailServerSessionService.class);
        // module is provably non-null here: bounds is only ever assigned inside the "if (module != null)" block
        // above, so the "bounds == null" early return already ruled out module being null by this point.
        List<TestFtpServerLinks.Link> ftpLinks = effectiveFtpLinks(module);
        boolean hasLeftHarness = ftpLinks.stream()
                .anyMatch(link -> ftpService.isRunningAt(link.configuration()) && !link.consumers().isEmpty());
        boolean hasRightFtpHarness = ftpLinks.stream()
                .anyMatch(link -> ftpService.isRunningAt(link.configuration()) && !link.producers().isEmpty());
        boolean hasRightMailHarness = effectiveMailLinks(module).stream()
                .anyMatch(link -> mailService.isListening(link.host(), link.port()));
        boolean sftpRunning = isLocalSftpServerRunning();
        hasLeftHarness |= sftpRunning && !selectedSftpMembers(module, true).isEmpty();
        boolean hasRightHarness = hasRightFtpHarness || hasRightMailHarness
                || sftpRunning && !selectedSftpMembers(module, false).isEmpty();
        int leftReserve = hasLeftHarness ? TEST_FTP_SERVER_NODE_WIDTH + TEST_FTP_SERVER_NODE_GAP : 0;
        int rightReserve = hasRightHarness ? TEST_FTP_SERVER_NODE_WIDTH + TEST_FTP_SERVER_NODE_GAP : 0;
        int bottomReserve = 70; // clears the lowest flow's getting-started guidance as well as its border
        return new Rectangle(bounds.x - leftReserve, bounds.y,
                bounds.width + leftReserve + rightReserve, bounds.height + bottomReserve);
    }

    static List<Point> jmsPerimeterRoute(Rectangle bounds, Point start, Point end, int index) {
        int laneOffset = index * JMS_CONNECTOR_STAGGER;
        int corridorY = bounds.y + bounds.height + JMS_CONNECTOR_GAP_CLEARANCE + laneOffset;
        int approachX = bounds.x - JMS_CONNECTOR_GUTTER_MARGIN - laneOffset;
        int standoffX = Math.max(start.x + JMS_CONNECTOR_STANDOFF,
                bounds.x + bounds.width + JMS_CONNECTOR_GUTTER_MARGIN + laneOffset);
        return List.of(new Point(start), new Point(standoffX, start.y),
                new Point(standoffX, corridorY), new Point(approachX, corridorY),
                new Point(approachX, end.y), new Point(end));
    }

    static List<Point> jmsAdjacentFlowRoute(Rectangle producerFlow, Rectangle consumerFlow,
                                                      Point start, Point end) {
        int corridorY = (producerFlow.y + producerFlow.height + consumerFlow.y) / 2;
        int standoffX = start.x + JMS_CONNECTOR_STANDOFF;
        int approachX = end.x - JMS_CONNECTOR_STANDOFF;
        return List.of(new Point(start), new Point(standoffX, start.y),
                new Point(standoffX, corridorY), new Point(approachX, corridorY),
                new Point(approachX, end.y), new Point(end));
    }

    private void paintElbowConnector(Graphics2D g2d, Point start, Point end,
                                     IkasanFlowViewHandler producerFlow, IkasanFlowViewHandler consumerFlow,
                                     boolean consumerIsNextFlow, int index) {
        List<Point> route;
        if (consumerIsNextFlow) {
            Rectangle producerBounds = new Rectangle(producerFlow.getLeftX(), producerFlow.getTopY(),
                    producerFlow.getWidth(), producerFlow.getHeight());
            Rectangle consumerBounds = new Rectangle(consumerFlow.getLeftX(), consumerFlow.getTopY(),
                    consumerFlow.getWidth(), consumerFlow.getHeight());
            route = jmsAdjacentFlowRoute(producerBounds, consumerBounds, start, end);
        } else {
            route = jmsPerimeterRoute(externalJmsRoutingBounds(), start, end, index);
        }
        Path2D path = new Path2D.Double();
        path.moveTo(route.get(0).x, route.get(0).y);
        for (int i = 1; i < route.size(); i++) {
            path.lineTo(route.get(i).x, route.get(i).y);
        }
        g2d.draw(path);
        paintArrowhead(g2d, end);
    }

    /** A small filled triangle pointing right, into the consumer's left edge - fill isn't affected by the
     * connector's dashed stroke, so no stroke needs saving/restoring around this. */
    private void paintArrowhead(Graphics2D g2d, Point tip) {
        Polygon arrow = new Polygon();
        arrow.addPoint(tip.x, tip.y);
        arrow.addPoint(tip.x - JMS_CONNECTOR_ARROW_SIZE, tip.y - (JMS_CONNECTOR_ARROW_SIZE / 2));
        arrow.addPoint(tip.x - JMS_CONNECTOR_ARROW_SIZE, tip.y + (JMS_CONNECTOR_ARROW_SIZE / 2));
        g2d.fill(arrow);
    }

    private static final int TEST_FTP_SERVER_NODE_WIDTH = 90;
    private static final int TEST_FTP_SERVER_NODE_HEIGHT = 60;
    private static final int TEST_FTP_SERVER_NODE_GAP = JMS_CONNECTOR_GUTTER_MARGIN;
    private static final String TEST_FTP_SERVER_LABEL = "Test FTP Server";

    /**
     * Which side of a flow a Test FTP Server node belongs on. A consumer takes its files FROM the server, so the
     * server sits to the LEFT of the flow feeding in; a producer delivers TO it, so the server sits to the RIGHT
     * being fed. Keeping the two sides as separate nodes is what stops a connector line ever having to run
     * backwards (right-to-left) across the canvas from a right-hand node to a left-hand component.
     */
    private enum TestFtpServerSide { LEFT, RIGHT }

    /**
     * Returns the (topmost, in module order) component the Test FTP Server node at these coordinates was drawn
     * for, on either side of the canvas, or null if no node was hit. The returned element is what the node's
     * context menu acts on - any component sharing that address resolves to the same running server, so the
     * anchor is as good as any (see {@link TestFtpServerLinks}).
     */
    private FlowElement getOwnerForTestFtpServerNodeAtXY(int x, int y) {
        Module module = getIkasanModule();
        if (module == null || module.getFlows() == null) {
            return null;
        }
        TestFtpServerService service = project.getService(TestFtpServerService.class);
        for (TestFtpServerLinks.Link link : effectiveFtpLinks(module)) {
            if (!service.isRunningAt(link.configuration())) {
                continue;
            }
            for (TestFtpServerSide side : TestFtpServerSide.values()) {
                FlowElement anchor = firstByModuleOrder(module, membersOn(link, side));
                Point anchorConnector = endpointConnectorPoint(anchor, side);
                if (anchorConnector == null) {
                    continue;
                }
                if (testFtpServerNodeBounds(anchorConnector, side).contains(x, y)) {
                    return anchor;
                }
            }
        }
        return null;
    }

    /**
     * Draws the shared "Test FTP Server" node(s) for every address Studio's own embedded test FTP server is
     * currently running on - the direct counterpart of {@link #paintTestMailServerNode}, but drawn on whichever
     * side(s) of the flow the address is actually used from: once on the LEFT anchored to the first FTP Consumer
     * reading from it, and/or once on the RIGHT anchored to the first FTP Producer delivering to it. A module
     * with both therefore gets two nodes, one per side, rather than one node with a line reaching backwards
     * across the canvas.
     * -
     * Only drawn while the server is genuinely running (see {@code TestFtpServerService#isRunningAt}), so the
     * nodes and their lines simply vanish when the user stops it - the same "no separate state to go stale"
     * approach as the mail server node.
     * -
     * Module-level, like {@link #paintJmsDestinationConnectors}, since the components sharing one address can be
     * spread across several different flows.
     */
    private void paintTestFtpServerNode(Graphics graphics, Module module) {
        if (module == null || module.getFlows() == null || !(graphics instanceof Graphics2D)) {
            return;
        }
        List<TestFtpServerLinks.Link> links = effectiveFtpLinks(module);
        if (links.isEmpty()) {
            return;
        }
        TestFtpServerService service = project.getService(TestFtpServerService.class);
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            g2d.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (TestFtpServerLinks.Link link : links) {
                if (!service.isRunningAt(link.configuration())) {
                    continue;
                }
                for (TestFtpServerSide side : TestFtpServerSide.values()) {
                    paintTestFileServerSide(graphics, g2d, module, membersOn(link, side), side, TEST_FTP_SERVER_LABEL);
                }
            }
        } finally {
            g2d.dispose();
        }
    }

    private boolean isLocalSftpServerRunning() {
        TestSftpServerService service = project.getService(TestSftpServerService.class);
        return service != null && service.isRunning();
    }

    /** The local server covers every SFTP endpoint, independently of its saved external host. */
    static List<FlowElement> sftpMembers(Module module, boolean consumers) {
        if (module == null || module.getFlows() == null) return List.of();
        return module.getFlows().stream().flatMap(flow -> flow.getFlowElementsNoExternalEndPoints().stream())
                .filter(element -> "SFTP Endpoint".equals(element.getComponentMeta().getEndpointKey()))
                .filter(element -> consumers ? element.getComponentMeta().isConsumer() : element.getComponentMeta().isProducer())
                .toList();
    }

    private List<FlowElement> selectedSftpMembers(Module module, boolean consumers) {
        return sftpMembers(module, consumers).stream()
                .filter(e -> HarnessEndpointSettings.effective(project, e)).toList();
    }

    private void paintTestSftpServerNode(Graphics graphics, Module module) {
        if (!(graphics instanceof Graphics2D) || !isLocalSftpServerRunning()) return;
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            g2d.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            for (TestFtpServerSide side : TestFtpServerSide.values()) {
                paintTestFileServerSide(graphics, g2d, module, selectedSftpMembers(module, side == TestFtpServerSide.LEFT),
                        side, StudioBundle.message("sftpHarness.endpoint"));
            }
        } finally { g2d.dispose(); }
    }

    private FlowElement getOwnerForTestSftpServerNodeAtXY(int x, int y) {
        if (!isLocalSftpServerRunning()) return null;
        Module module = getIkasanModule();
        if (module == null) return null;
        for (TestFtpServerSide side : TestFtpServerSide.values()) {
            FlowElement anchor = firstByModuleOrder(module, selectedSftpMembers(module, side == TestFtpServerSide.LEFT));
            Point connector = endpointConnectorPoint(anchor, side);
            if (connector != null && testFtpServerNodeBounds(connector, side).contains(x, y)) return anchor;
        }
        return null;
    }

    private List<FlowElement> membersOn(TestFtpServerLinks.Link link, TestFtpServerSide side) {
        return side == TestFtpServerSide.LEFT ? link.consumers() : link.producers();
    }

    /**
     * Draws one side's node plus its connector lines: a direct line between the anchor's own endpoint pill and
     * the node, then - for every other component on this same side, which being later in module order always
     * sits lower on the canvas - a branch into one shared vertical trunk hanging from the midpoint of that line.
     * Same shape as the mail server's own trunk (see {@link #paintTestMailServerLink}), so several flows sharing
     * one test server read as a single visible spine rather than a tangle of individual lines.
     */
    private void paintTestFileServerSide(Graphics graphics, Graphics2D g2d, Module module,
                                        List<FlowElement> members, TestFtpServerSide side, String label) {
        FlowElement anchor = firstByModuleOrder(module, members);
        Point anchorConnector = endpointConnectorPoint(anchor, side);
        if (anchorConnector == null) {
            return;
        }
        Rectangle nodeBounds = testFtpServerNodeBounds(anchorConnector, side);
        // The arrow always shows the direction the files travel: into the flow's consumer for a left-hand
        // server, into the server itself for a right-hand one. Neither line ever runs backwards, because each
        // node is drawn on the side its own components live on.
        Point nodeConnector = side == TestFtpServerSide.LEFT
                ? new Point(nodeBounds.x + nodeBounds.width, anchorConnector.y)
                : new Point(nodeBounds.x, anchorConnector.y);
        Point arrowTip = side == TestFtpServerSide.LEFT ? anchorConnector : nodeConnector;
        g2d.drawLine(nodeConnector.x, nodeConnector.y, anchorConnector.x, anchorConnector.y);
        paintArrowhead(g2d, arrowTip);

        int trunkX = (nodeConnector.x + anchorConnector.x) / 2;
        for (FlowElement member : members) {
            if (member == anchor) {
                continue;
            }
            Point memberConnector = endpointConnectorPoint(member, side);
            if (memberConnector == null) {
                continue;
            }
            Path2D path = new Path2D.Double();
            path.moveTo(trunkX, anchorConnector.y);
            path.lineTo(trunkX, memberConnector.y);
            path.lineTo(memberConnector.x, memberConnector.y);
            g2d.draw(path);
        }

        paintExternalSystemCard(g2d, nodeBounds);
        ComponentIconProvider.getFtpServerIcon().paintIcon(this, graphics, nodeBounds.x, nodeBounds.y);
        StudioUIUtils.drawCenteredStringFromTopCentre(graphics, PaintMode.PAINT, label,
                nodeBounds.x + (TEST_FTP_SERVER_NODE_WIDTH / 2),
                nodeBounds.y + TEST_FTP_SERVER_NODE_HEIGHT + TEST_MAIL_SERVER_LABEL_GAP,
                TEST_FTP_SERVER_NODE_WIDTH + 60, StudioUIUtils.getMainFont());
    }

    /**
     * The node's on-canvas bounds for a component's own endpoint connector point, positioned exactly like that
     * component's own endpoint pill would be, one gap further out on {@code side}. Takes the already-resolved
     * connector point (rather than resolving it itself from a FlowElement) purely so callers that also need the
     * point for other purposes - drawing the connector line, computing the arrow tip - resolve it once and reuse
     * it, instead of two independent lookups the compiler can't see always agree.
     */
    private Rectangle testFtpServerNodeBounds(Point connector, TestFtpServerSide side) {
        int left = side == TestFtpServerSide.LEFT
                ? connector.x - TEST_FTP_SERVER_NODE_GAP - TEST_FTP_SERVER_NODE_WIDTH
                : connector.x + TEST_FTP_SERVER_NODE_GAP;
        return new Rectangle(left, connector.y - (TEST_FTP_SERVER_NODE_HEIGHT / 2),
                TEST_FTP_SERVER_NODE_WIDTH, TEST_FTP_SERVER_NODE_HEIGHT);
    }

    /** The point on {@code element}'s external endpoint pill that faces {@code side}, or null if not laid out. */
    private Point endpointConnectorPoint(FlowElement element, TestFtpServerSide side) {
        IkasanFlowViewHandler flowHandler = flowHandlerFor(element);
        IkasanFlowComponentViewHandler endpoint = flowHandler == null ? null : flowHandler.getEndpointViewHandlerFor(element);
        if (endpoint == null) {
            return null;
        }
        return side == TestFtpServerSide.LEFT ? endpoint.getLeftConnectorPoint() : endpoint.getRightConnectorPoint();
    }

    // Gap between the anchor's own real Email Endpoint pill and this node, matching the rhythm of
    // JMS_CONNECTOR_GUTTER_MARGIN rather than inventing a new spacing constant.
    private static final int TEST_MAIL_SERVER_NODE_GAP = JMS_CONNECTOR_GUTTER_MARGIN;
    // Matches mailserver.svg/mailserver_dark.svg's own canvas size (same convention as every other endpoint
    // icon, e.g. Email Endpoint's normal.svg).
    private static final int TEST_MAIL_SERVER_NODE_WIDTH = 90;
    private static final int TEST_MAIL_SERVER_NODE_HEIGHT = 60;
    private static final int TEST_MAIL_SERVER_LABEL_GAP = 4;
    private static final String TEST_MAIL_SERVER_LABEL = "Test Mail Server";

    // Shared "external test infrastructure" card painted behind every harness node's own icon (Test FTP Server,
    // Test Mail Server). Real Ikasan components never get a canvas-drawn background - they render as bare icons
    // whose own SVG supplies the familiar white/black component box - so this soft dashed card is deliberately
    // the one visual real components can never have, marking these nodes as Studio-provided test scaffolding
    // rather than part of the generated flow. testftpserver.svg/mailserver.svg (and their _dark variants) had
    // their own baked-in component-box rect removed to match - painting both would double up the frame.
    private static final JBColor EXTERNAL_SYSTEM_CARD_FILL = new JBColor(Gray._245.withAlpha(200), Gray._60.withAlpha(200));
    private static final JBColor EXTERNAL_SYSTEM_CARD_BORDER = new JBColor(Gray._140, Gray._170);
    private static final int EXTERNAL_SYSTEM_CARD_PADDING = 5;
    private static final int EXTERNAL_SYSTEM_CARD_ARC = 8;

    private void paintExternalSystemCard(Graphics2D graphics, Rectangle iconBounds) {
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            int x = iconBounds.x - EXTERNAL_SYSTEM_CARD_PADDING;
            int y = iconBounds.y - EXTERNAL_SYSTEM_CARD_PADDING;
            int width = iconBounds.width + EXTERNAL_SYSTEM_CARD_PADDING * 2;
            int height = iconBounds.height + EXTERNAL_SYSTEM_CARD_PADDING * 2;
            g2d.setColor(EXTERNAL_SYSTEM_CARD_FILL);
            g2d.fillRoundRect(x, y, width, height, EXTERNAL_SYSTEM_CARD_ARC, EXTERNAL_SYSTEM_CARD_ARC);
            g2d.setColor(EXTERNAL_SYSTEM_CARD_BORDER);
            g2d.setStroke(new BasicStroke(1.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 0, new float[]{4}, 0));
            g2d.drawRoundRect(x, y, width, height, EXTERNAL_SYSTEM_CARD_ARC, EXTERNAL_SYSTEM_CARD_ARC);
        } finally {
            g2d.dispose();
        }
    }

    /**
     * Draws the shared "Test Mail Server" node immediately to the right of the first flow (in module order)
     * that has a matching Email Producer - positioned exactly like that producer's own real Email Endpoint
     * pill would be, one gap further right - with a connector line from every OTHER matching Email Producer
     * elsewhere in the module (which, being later in module order, is always positioned lower on the canvas -
     * see {@code IkasanModuleViewHandler}) routed upward into it. Only for a Link whose address a
     * locally-launched test mail server (MailHog) is actually listening on right now - see
     * {@link TestMailServerLinks#findLinks} (grouping, framework-independent) and
     * {@link TestMailServerSessionService#isListening} (the live, polled state); nothing is drawn at all
     * otherwise, so the node/lines simply vanish the poll tick after the user stops it (see
     * {@code StopTestMailServerAction}) - there is deliberately no separate "was it ever started" state to go
     * stale.
     * -
     * Module-level, like {@link #paintJmsDestinationConnectors} above and for the same reason: the matching
     * Email Producers can be spread across several different flows.
     */
    private void paintTestMailServerNode(Graphics graphics, Module ikasanModule) {
        if (ikasanModule == null || ikasanModule.getFlows() == null || !(graphics instanceof Graphics2D)) {
            return;
        }
        List<TestMailServerLinks.Link> links = effectiveMailLinks(ikasanModule);
        if (links.isEmpty()) {
            return;
        }
        TestMailServerSessionService sessionService = project.getService(TestMailServerSessionService.class);

        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            for (TestMailServerLinks.Link link : links) {
                if (sessionService.isListening(link.host(), link.port())) {
                    paintTestMailServerLink(graphics, g2d, ikasanModule, link);
                }
            }
        } finally {
            g2d.dispose();
        }
    }

    private void paintTestMailServerLink(Graphics graphics, Graphics2D g2d, Module ikasanModule, TestMailServerLinks.Link link) {
        FlowElement anchorProducer = firstByModuleOrder(ikasanModule, link.producers());
        IkasanFlowViewHandler anchorFlowHandler = flowHandlerFor(anchorProducer);
        IkasanFlowComponentViewHandler anchorEndpointHandler = anchorFlowHandler != null ? anchorFlowHandler.getEndpointViewHandlerFor(anchorProducer) : null;
        if (anchorEndpointHandler == null) {
            return;
        }

        Point anchorRight = anchorEndpointHandler.getRightConnectorPoint();
        int nodeLeftX = anchorRight.x + TEST_MAIL_SERVER_NODE_GAP;
        int nodeTopY = anchorRight.y - (TEST_MAIL_SERVER_NODE_HEIGHT / 2);
        Point nodeLeft = new Point(nodeLeftX, anchorRight.y);

        // Deliberately no g2d.setColor() call here, same as drawConnector() above (the plain lines joining
        // ordinary flow components) - both render in whatever the inherited default paint colour is, which is
        // exactly how they end up matching without this needing to guess at and hard-code that colour itself.
        g2d.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2d.drawLine(anchorRight.x, anchorRight.y, nodeLeft.x, nodeLeft.y);
        paintArrowhead(g2d, nodeLeft);

        // Every other matching producer is, by definition of "anchor = first in module order", in a flow
        // positioned lower on the canvas. Rather than the JMS connectors' own per-pair gap-routing (which,
        // sharing the canvas with an existing JMS line, could end up visually overlapping it - see the anchor
        // line above for why this feature draws its own dedicated line instead), every other producer instead
        // branches into one shared vertical trunk hanging straight down from the midpoint of the anchor's own
        // line - simpler, and reads as one visibly distinct spine of "things pointing at this Test Mail
        // Server", however many flows are on it.
        int dropX = (anchorRight.x + nodeLeft.x) / 2;
        for (FlowElement producer : link.producers()) {
            if (producer == anchorProducer) {
                continue;
            }
            IkasanFlowViewHandler otherFlowHandler = flowHandlerFor(producer);
            IkasanFlowComponentViewHandler otherEndpointHandler = otherFlowHandler != null ? otherFlowHandler.getEndpointViewHandlerFor(producer) : null;
            if (otherEndpointHandler == null) {
                continue;
            }
            Point otherRight = otherEndpointHandler.getRightConnectorPoint();
            Path2D path = new Path2D.Double();
            path.moveTo(dropX, anchorRight.y);
            path.lineTo(dropX, otherRight.y);
            path.lineTo(otherRight.x, otherRight.y);
            g2d.draw(path);
        }

        paintTestMailServerIcon(graphics, g2d, nodeLeftX, nodeTopY);
    }

    // Same rhythm/sizing as the Mail/FTP server nodes - see their own constants' comments above.
    private static final int TEST_JMS_HARNESS_NODE_GAP = JMS_CONNECTOR_GUTTER_MARGIN;
    private static final int TEST_JMS_HARNESS_NODE_WIDTH = 90;
    private static final int TEST_JMS_HARNESS_NODE_HEIGHT = 60;
    private static final int TEST_JMS_HARNESS_LABEL_GAP = 4;

    /**
     * Draws one compact "Test JMS harness" node per {@link TestJmsHarnessLinks.Link}, immediately to the right
     * of the Producer it inspects - the same position an Email Producer's Test Mail Server node would use, and
     * for the same reason (a Producer only ever has downstream infrastructure to its right). Unlike the Mail/FTP
     * server nodes there is exactly one Producer per Link (see {@link TestJmsHarnessLinks#findLinks} - each
     * harness flow was created for one specific Producer), so there's no shared-trunk fan-in to draw: just the
     * one connector line and the node itself. The underlying harness Flow (Consumer + Debug + Dev Null sink)
     * still exists and still generates real code - {@link org.ikasan.studio.ui.viewmodel.IkasanModuleViewHandler}
     * simply never gives it a box/route of its own, which is what makes this the flow's only visible
     * representation on the canvas.
     */
    private void paintTestJmsHarnessNode(Graphics graphics, Module ikasanModule) {
        if (ikasanModule == null || ikasanModule.getFlows() == null || !(graphics instanceof Graphics2D)) {
            return;
        }
        List<TestJmsHarnessLinks.Link> links = TestJmsHarnessLinks.findLinks(ikasanModule);
        if (links.isEmpty()) {
            return;
        }
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            for (TestJmsHarnessLinks.Link link : links) {
                paintTestJmsHarnessLink(graphics, g2d, link);
            }
        } finally {
            g2d.dispose();
        }
    }

    private void paintTestJmsHarnessLink(Graphics graphics, Graphics2D g2d, TestJmsHarnessLinks.Link link) {
        if (!HarnessEndpointSettings.effective(project, link.ownerProducer())) return;
        Point anchorRight = jmsHarnessAnchorConnectorPoint(link.ownerProducer());
        if (anchorRight == null) {
            return;
        }
        int nodeLeftX = anchorRight.x + TEST_JMS_HARNESS_NODE_GAP;
        int nodeTopY = anchorRight.y - (TEST_JMS_HARNESS_NODE_HEIGHT / 2);
        Point nodeLeft = new Point(nodeLeftX, anchorRight.y);

        // Deliberately no g2d.setColor() call here - see paintTestMailServerLink's identical comment above.
        g2d.setStroke(new BasicStroke(1.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2d.drawLine(anchorRight.x, anchorRight.y, nodeLeft.x, nodeLeft.y);
        paintArrowhead(g2d, nodeLeft);

        paintExternalSystemCard(g2d, new Rectangle(nodeLeftX, nodeTopY, TEST_JMS_HARNESS_NODE_WIDTH, TEST_JMS_HARNESS_NODE_HEIGHT));
        ComponentIconProvider.getJmsHarnessIcon().paintIcon(this, graphics, nodeLeftX, nodeTopY);
        StudioUIUtils.drawCenteredStringFromTopCentre(graphics, PaintMode.PAINT, link.harnessFlow().getIdentity(),
                nodeLeftX + (TEST_JMS_HARNESS_NODE_WIDTH / 2),
                nodeTopY + TEST_JMS_HARNESS_NODE_HEIGHT + TEST_JMS_HARNESS_LABEL_GAP,
                TEST_JMS_HARNESS_NODE_WIDTH + 60, StudioUIUtils.getMainFont());
        // The compact card represents the hidden harness flow, including its Debug component.
        boolean pausedInHarness = link.harnessFlow().getFlowElementsNoExternalEndPoints().stream()
                .anyMatch(this::isPausedAt);
        boolean restartPendingInHarness = isRestartPendingFor(link.harnessFlow())
                || link.harnessFlow().getFlowElementsNoExternalEndPoints().stream().anyMatch(this::isRestartPendingFor);
        if ((restartPendingInHarness || pausedInHarness) && flowErrorFlashOn) {
            paintHarnessAttentionOutline(g2d, new Rectangle(nodeLeftX, nodeTopY, TEST_JMS_HARNESS_NODE_WIDTH, TEST_JMS_HARNESS_NODE_HEIGHT), pausedInHarness);
        }
    }

    /** Breakpoints use green; pending restarts retain orange. A current pause takes precedence. */
    private void paintHarnessAttentionOutline(Graphics2D g2d, Rectangle bounds, boolean paused) {
        g2d.setColor(paused ? StudioUIUtils.getBreakpointColor() : StudioUIUtils.getAttentionColor());
        g2d.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2d.drawRoundRect(bounds.x - 3, bounds.y - 3, bounds.width + 6, bounds.height + 6, 10, 10);
    }

    /** The owning Producer's own real Channel Endpoint pill's right connector point, or null if not resolvable. */
    private Point jmsHarnessAnchorConnectorPoint(FlowElement producer) {
        IkasanFlowViewHandler producerFlowHandler = flowHandlerFor(producer);
        IkasanFlowComponentViewHandler producerEndpointHandler = producerFlowHandler != null
                ? producerFlowHandler.getEndpointViewHandlerFor(producer) : null;
        return producerEndpointHandler != null ? producerEndpointHandler.getRightConnectorPoint() : null;
    }

    /**
     * Given x,y coords, check whether the click landed on a Test JMS harness node, using the same bounds
     * {@link #paintTestJmsHarnessLink} draws the icon at. Returns the matching Link (owner Producer, harness
     * Flow and its Debug component), or null if no harness node was hit.
     */
    private TestJmsHarnessLinks.Link getJmsHarnessLinkAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        if (ikasanModule == null || ikasanModule.getFlows() == null) {
            return null;
        }
        for (TestJmsHarnessLinks.Link link : TestJmsHarnessLinks.findLinks(ikasanModule)) {
            if (!HarnessEndpointSettings.effective(project, link.ownerProducer())) continue;
            Point anchorRight = jmsHarnessAnchorConnectorPoint(link.ownerProducer());
            if (anchorRight == null) {
                continue;
            }
            int nodeLeftX = anchorRight.x + TEST_JMS_HARNESS_NODE_GAP;
            int nodeTopY = anchorRight.y - (TEST_JMS_HARNESS_NODE_HEIGHT / 2);
            Rectangle nodeBounds = new Rectangle(nodeLeftX, nodeTopY, TEST_JMS_HARNESS_NODE_WIDTH, TEST_JMS_HARNESS_NODE_HEIGHT);
            if (nodeBounds.contains(xpos, ypos)) {
                return link;
            }
        }
        return null;
    }

    /** @return the element of {@code candidates} belonging to the flow that comes first in {@code module.getFlows()}. */
    private FlowElement firstByModuleOrder(Module module, List<FlowElement> candidates) {
        for (Flow flow : module.getFlows()) {
            for (FlowElement candidate : candidates) {
                if (candidate.getContainingFlow() == flow) {
                    return candidate;
                }
            }
        }
        return null;
    }

    private void paintTestMailServerIcon(Graphics graphics, Graphics2D g2d, int nodeLeftX, int nodeTopY) {
        paintExternalSystemCard(g2d, new Rectangle(nodeLeftX, nodeTopY, TEST_MAIL_SERVER_NODE_WIDTH, TEST_MAIL_SERVER_NODE_HEIGHT));
        Icon icon = ComponentIconProvider.getMailServerIcon();
        icon.paintIcon(this, graphics, nodeLeftX, nodeTopY);
        StudioUIUtils.drawCenteredStringFromTopCentre(graphics, PaintMode.PAINT, TEST_MAIL_SERVER_LABEL,
                nodeLeftX + (TEST_MAIL_SERVER_NODE_WIDTH / 2), nodeTopY + TEST_MAIL_SERVER_NODE_HEIGHT + TEST_MAIL_SERVER_LABEL_GAP,
                TEST_MAIL_SERVER_NODE_WIDTH + 60, StudioUIUtils.getMainFont());
    }

    private static final int FLOW_ERROR_FLASH_INTERVAL_MS = 500;

    /**
     * Drives {@link #flowErrorFlashOn} - the 500ms on/off tick consumed by {@code paintFlowTransportControls}'
     * {@code statusLabelColor} to flash the "Stopped in Error" status text red. Used to also draw a matching red
     * outline around the whole flow, but that competed with the status text for attention rather than
     * reinforcing it - the status text is the one thing worth hovering over (it reveals the error detail), so
     * it's now the sole flashing "look here" cue; a flow's error state otherwise only shows via its (static,
     * non-flashing) transport-control status label. The timer still stops itself the poll tick after every
     * flagged flow recovers, same "no separate state to go stale" approach as {@link #paintTestMailServerNode}.
     * -
     * (Re)started/stopped here, on every paint, rather than by the monitor service itself: this keeps the
     * service free of any UI/Swing-timer concerns (it only ever calls {@code canvas.repaint()}), and naturally
     * self-corrects if the canvas is ever repainted for an unrelated reason while the flag is stale.
     */
    private void updateFlowErrorFlashState(Module ikasanModule) {
        if (ikasanModule == null || ikasanModule.getFlows() == null) {
            return;
        }
        FlowErrorStates errorStates = project.getService(FlowErrorMonitorService.class).getErrorStates();
        // The same 500ms tick also drives the "restart required" flash on elements added while the module was
        // running (see UiContext#markRestartPending) - stop it only once neither error flags nor restart-pending
        // elements remain.
        boolean restartPending = project.getService(UiContext.class).hasRestartPendingElements();
        updateFlowErrorFlashTimer(errorStates.hasAnyFlagged() || restartPending
                || project.getService(IkasanDebugSessionService.class).hasPausedLocation());
    }

    /** The shared 500ms on/off tick used by error-status text and restart-pending outlines. */
    public boolean isAttentionFlashOn() {
        return flowErrorFlashOn;
    }

    public boolean isPausedAt(FlowElement element) {
        return project.getService(IkasanDebugSessionService.class).isPausedAt(element);
    }

    public boolean isRestartPendingFor(Flow flow) {
        return flow != null && project.getService(UiContext.class).isRestartPending(UiContext.restartPendingKey(flow));
    }

    public boolean isRestartPendingFor(FlowElement flowElement) {
        return flowElement != null
                && project.getService(UiContext.class).isRestartPending(UiContext.restartPendingKey(flowElement));
    }

    /**
     * Records that {@code flowElement} was added while the module process was still running, so the canvas can
     * flash it and its menus/tooltips can warn that a restart is required. Cleared when the module stops.
     */
    private void markRestartPendingIfModuleRunning(FlowElement flowElement) {
        project.getService(IkasanDebugSessionService.class).markRestartRequired(flowElement);
    }

    private void updateFlowErrorFlashTimer(boolean anyFlagged) {
        if (disposed) {
            return;
        }
        if (anyFlagged) {
            if (flowErrorFlashTimer == null) {
                flowErrorFlashTimer = new Timer(FLOW_ERROR_FLASH_INTERVAL_MS, e -> {
                    flowErrorFlashOn = !flowErrorFlashOn;
                    repaint();
                });
                flowErrorFlashTimer.start();
            }
        } else if (flowErrorFlashTimer != null) {
            flowErrorFlashTimer.stop();
            flowErrorFlashTimer = null;
            flowErrorFlashOn = false;
        }
    }

    /** Releases canvas-owned Swing activity before the editor hierarchy is discarded. */
    public void disposeCanvas() {
        ToolTipManager.sharedInstance().unregisterComponent(this);
        sharedEndpointLines.clear();
        disposed = true;
        emptyStartPanel.setVisible(false);
        if (flowErrorFlashTimer != null) {
            flowErrorFlashTimer.stop();
            flowErrorFlashTimer = null;
        }
        setTransferHandler(null);
    }

    public boolean isDisposed() {
        return disposed;
    }

    private static final int TRANSPORT_BUTTON_SIZE = 14;
    private static final int TRANSPORT_BUTTON_GAP = 3;
    // Fixed left-hand gutter for every flow's transport-control buttons - deliberately NOT computed relative to
    // each flow's own left edge (the original approach): that left the buttons crowding the flow's leftmost
    // endpoint icon instead of reading as a distinct control column. Pinning it here, flush near the canvas's own
    // left edge, keeps the whole column visually separate from the flows regardless of how far right
    // IkasanStudioSettings.getFlowXStartPoint() (user-configurable, see IkasanModuleViewHandler) positions them.
    private static final int TRANSPORT_BUTTONS_LEFT_X = 24;
    private static final int TRANSPORT_STATUS_LABEL_GAP = 6;
    // Deliberately just these 4 - the same set (and order) exposed by IntelliJ's own Run/Debug console for a
    // flow: Start, Pause, Stop, Start-Paused. There's a 5th Ikasan action (plain "resume" from Paused back to
    // Running) that the console doesn't surface as its own button either - see FlowTransportAction#isEnabledFor's
    // javadoc for how Start doubles as "resume" here.
    private static final FlowTransportAction[] TRANSPORT_BUTTON_ORDER = {
            FlowTransportAction.START, FlowTransportAction.PAUSE, FlowTransportAction.STOP, FlowTransportAction.START_PAUSE
    };
    private static final int TRANSPORT_BUTTON_STACK_HEIGHT =
            (TRANSPORT_BUTTON_ORDER.length * TRANSPORT_BUTTON_SIZE) + ((TRANSPORT_BUTTON_ORDER.length - 1) * TRANSPORT_BUTTON_GAP);

    /**
     * Where the button stack (and status label) should start vertically for a given flow - centred on the flow's
     * own vertical midpoint (its title bar included), not pinned to its top edge, so the controls read as
     * belonging to the flow as a whole rather than sitting up near its title. Shared by the paint method and
     * both of its hit-test twins below so the 3 never drift out of sync with each other.
     */
    private int transportButtonsTopY(IkasanFlowViewHandler flowHandler) {
        return flowHandler.getCentrePoint().y - (TRANSPORT_BUTTON_STACK_HEIGHT / 2);
    }

    /**
     * Draws the 4 transport-control buttons (Start/Pause/Stop/Start-Paused) and a status label
     * (Running/Stopped/Paused/Stopped in Error/Unknown) to the left of every flow, sourced from
     * {@link FlowErrorMonitorService#getFlowStatuses()} - the same poll loop that drives
     * {@link #updateFlowErrorFlashState}, just reading the raw per-flow state it already tracks rather than only
     * the error flag. Lets a flow be started/stopped/paused, and its status checked, without ever opening IntelliJ's
     * Run/Debug console. Click handling lives in {@link #getFlowTransportButtonAtXY}, hover tooltips in
     * {@link #mouseMoveAction}.
     */
    private void paintFlowTransportControls(Graphics graphics, Module ikasanModule) {
        if (ikasanModule == null || ikasanModule.getFlows() == null || !(graphics instanceof Graphics2D)
                || project.getService(IkasanDebugSessionService.class).isModuleStopped()) {
            return;
        }
        FlowRuntimeStatuses flowStatuses = project.getService(FlowErrorMonitorService.class).getFlowStatuses();
        Graphics2D g2d = (Graphics2D) graphics.create();
        try {
            for (Flow flow : ikasanModule.getFlows()) {
                if (flow == null) {
                    continue;
                }
                IkasanFlowViewHandler flowHandler = ViewHandlerCache.getFlowViewHandler(project, flow);
                if (flowHandler == null) {
                    continue;
                }
                String rawState = flowStatuses.getRawState(flow.getIdentity());
                if (rawState == null) {
                    // Nothing to show while the module isn't running (or hasn't been reached by a poll yet) -
                    // the buttons/status only have relevance once there's a real state to act on or display; a
                    // permanently-disabled "Unknown" row for every flow before the module is even started was
                    // just noise.
                    continue;
                }
                int buttonLeftX = TRANSPORT_BUTTONS_LEFT_X;
                int buttonsTopY = transportButtonsTopY(flowHandler);

                for (int i = 0; i < TRANSPORT_BUTTON_ORDER.length; i++) {
                    FlowTransportAction action = TRANSPORT_BUTTON_ORDER[i];
                    int buttonTopY = buttonsTopY + i * (TRANSPORT_BUTTON_SIZE + TRANSPORT_BUTTON_GAP);
                    boolean enabled = FlowTransportAction.isEnabledFor(action, rawState);
                    Color buttonColor = enabled ? action.getColor() : ThemeAwareColors.getDisabledTextColor();
                    paintTransportButtonShape(g2d, action, buttonLeftX, buttonTopY, buttonColor);
                }

                String statusLabel = flowStatusDisplayLabel(rawState);
                Font statusFont = StudioUIUtils.getMainFont();
                int labelLeftX = buttonLeftX + TRANSPORT_BUTTON_SIZE + TRANSPORT_STATUS_LABEL_GAP;
                // One word per line - trades the vertical room the button stack already has (4 rows tall) for
                // horizontal room, so "Stopped in Error" wraps to 3 short lines instead of one wide one that
                // either pushes the flow further right or gets clipped/overlapped. Single-word statuses
                // (Running/Stopped/Paused/Unknown/Recovering) just render as their usual single line.
                String[] statusWords = statusLabel.split(" ");
                int lineHeight = StudioUIUtils.getTextHeight(g2d, statusFont);
                int textBlockHeight = statusWords.length * lineHeight;
                int labelTopY = buttonsTopY + (TRANSPORT_BUTTON_STACK_HEIGHT / 2) - (textBlockHeight / 2);
                Color originalColor = g2d.getColor();
                g2d.setColor(statusLabelColor(statusLabel));
                for (int i = 0; i < statusWords.length; i++) {
                    StudioUIUtils.drawStringLeftAlignedFromTopLeft(g2d, statusWords[i], labelLeftX, labelTopY + (i * lineHeight), statusFont);
                }
                g2d.setColor(originalColor);
            }
        } finally {
            g2d.dispose();
        }
    }

    // All 4 shapes are authored on a 16x16 grid (matching the retired flow-*.svg icons they replace) and scaled
    // to TRANSPORT_BUTTON_SIZE below - drawn directly, rather than as static icon files, so the colour can vary
    // per action and per enabled/disabled state (see FlowTransportAction#getColor) without needing a coloured
    // variant of every icon for every state.
    private static final double TRANSPORT_ICON_GRID = 16.0;

    /** Draws one transport-control button's glyph at (x,y), filled with {@code color} - see {@link #paintFlowTransportControls}. */
    private void paintTransportButtonShape(Graphics2D g2d, FlowTransportAction action, int x, int y, Color color) {
        AffineTransform originalTransform = g2d.getTransform();
        Color originalColor = g2d.getColor();
        Object originalAntialiasing = g2d.getRenderingHint(RenderingHints.KEY_ANTIALIASING);
        try {
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2d.translate(x, y);
            g2d.scale(TRANSPORT_BUTTON_SIZE / TRANSPORT_ICON_GRID, TRANSPORT_BUTTON_SIZE / TRANSPORT_ICON_GRID);
            g2d.setColor(color);
            switch (action) {
                case START -> g2d.fill(triangle(4, 2.5, 13, 8, 4, 13.5));
                case STOP -> g2d.fill(new RoundRectangle2D.Double(3, 3, 10, 10, 2, 2));
                case PAUSE -> {
                    g2d.fill(new RoundRectangle2D.Double(3.5, 2.5, 3, 11, 1.5, 1.5));
                    g2d.fill(new RoundRectangle2D.Double(9.5, 2.5, 3, 11, 1.5, 1.5));
                }
                case START_PAUSE -> {
                    g2d.fill(triangle(1.5, 2.5, 8.5, 8, 1.5, 13.5));
                    g2d.fill(new RoundRectangle2D.Double(10.5, 2.5, 2, 11, 1.2, 1.2));
                    g2d.fill(new RoundRectangle2D.Double(13.5, 2.5, 2, 11, 1.2, 1.2));
                }
            }
        } finally {
            g2d.setTransform(originalTransform);
            g2d.setColor(originalColor);
            g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    originalAntialiasing != null ? originalAntialiasing : RenderingHints.VALUE_ANTIALIAS_DEFAULT);
        }
    }

    // SameParameterValue: y1/y2/y3 happen to be 2.5/8/13.5 at both current call sites, but keeping them as
    // parameters (rather than inlining those values into this method) documents what each coordinate means and
    // keeps the method reusable for a differently-shaped triangle, not just today's two icon glyphs.
    @SuppressWarnings("SameParameterValue")
    private static Path2D.Double triangle(double x1, double y1, double x2, double y2, double x3, double y3) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(x1, y1);
        path.lineTo(x2, y2);
        path.lineTo(x3, y3);
        path.closePath();
        return path;
    }

    private static final String UNKNOWN_DISPLAY_LABEL = "Unknown";
    private static final String STOPPED_DISPLAY_LABEL = "Stopped";
    private static final String STOPPED_IN_ERROR_DISPLAY_LABEL = "Stopped in Error";
    private static final String RUNNING_DISPLAY_LABEL = "Running";
    private static final String PAUSED_DISPLAY_LABEL = "Paused";

    /** @return the human-readable status label for a flow's raw Ikasan state - see org.ikasan.spec.flow.Flow's state constants. */
    private String flowStatusDisplayLabel(String rawState) {
        if (rawState == null) {
            return UNKNOWN_DISPLAY_LABEL;
        }
        return switch (rawState) {
            case "running" -> RUNNING_DISPLAY_LABEL;
            case "stopped" -> STOPPED_DISPLAY_LABEL;
            case "paused" -> PAUSED_DISPLAY_LABEL;
            case "stoppedInError" -> STOPPED_IN_ERROR_DISPLAY_LABEL;
            case "recovering" -> "Recovering";
            default -> rawState;
        };
    }

    /**
     * The status label's text colour, per the user's own spec for this feature: grey while Unknown, green while
     * Running, orange while Paused, red while Stopped, and red flashing while Stopped in Error - the flash in
     * lockstep with {@link #updateFlowErrorFlashState}'s own {@link #flowErrorFlashOn} tick (that method always
     * runs earlier in the same paint pass - see the call order in {@code paint()} - so its flash state is already
     * current by the time this reads it). "Recovering" isn't part of the spec - falls back to the default text
     * colour, same as any state that reaches here unrecognised.
     */
    private Color statusLabelColor(String statusLabel) {
        if (UNKNOWN_DISPLAY_LABEL.equals(statusLabel)) {
            return ThemeAwareColors.getDisabledTextColor();
        }
        if (RUNNING_DISPLAY_LABEL.equals(statusLabel)) {
            return ThemeAwareColors.getSuccessColor();
        }
        if (PAUSED_DISPLAY_LABEL.equals(statusLabel)) {
            return FlowTransportAction.pauseOrange();
        }
        if (STOPPED_DISPLAY_LABEL.equals(statusLabel)) {
            return FlowTransportAction.stopRed();
        }
        if (STOPPED_IN_ERROR_DISPLAY_LABEL.equals(statusLabel)) {
            return flowErrorFlashOn ? FlowTransportAction.stopRed() : ThemeAwareColors.getTextColor();
        }
        return ThemeAwareColors.getTextColor();
    }

    /**
     * Given x,y coords, check whether the pointer is over one of a flow's transport-control buttons (see
     * {@link #paintFlowTransportControls}) - purely geometric, regardless of whether that button is currently
     * enabled, so a disabled (dimmed) button still shows its own tooltip in {@link #mouseMoveAction}.
     * {@link #mouseClickAction} additionally checks {@link FlowTransportAction#isEnabledFor} before firing one.
     */
    private MutablePair<Flow, FlowTransportAction> getFlowTransportButtonAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        if (ikasanModule == null || ikasanModule.getFlows() == null
                || project.getService(IkasanDebugSessionService.class).isModuleStopped()) {
            return null;
        }
        FlowRuntimeStatuses flowStatuses = project.getService(FlowErrorMonitorService.class).getFlowStatuses();
        for (Flow flow : ikasanModule.getFlows()) {
            if (flow == null || flowStatuses.getRawState(flow.getIdentity()) == null) {
                continue;
            }
            IkasanFlowViewHandler flowHandler = ViewHandlerCache.getFlowViewHandler(project, flow);
            if (flowHandler == null) {
                continue;
            }
            if (xpos < TRANSPORT_BUTTONS_LEFT_X || xpos > TRANSPORT_BUTTONS_LEFT_X + TRANSPORT_BUTTON_SIZE) {
                continue;
            }
            int buttonsTopY = transportButtonsTopY(flowHandler);
            for (int i = 0; i < TRANSPORT_BUTTON_ORDER.length; i++) {
                int buttonTopY = buttonsTopY + i * (TRANSPORT_BUTTON_SIZE + TRANSPORT_BUTTON_GAP);
                if (ypos >= buttonTopY && ypos <= buttonTopY + TRANSPORT_BUTTON_SIZE) {
                    return new MutablePair<>(flow, TRANSPORT_BUTTON_ORDER[i]);
                }
            }
        }
        return null;
    }

    /**
     * Given x,y coords, check whether the pointer is over a flow's status label (see
     * {@link #paintFlowTransportControls}) - used only to decide whether {@link #mouseMoveAction} should show the
     * flow's latest error as a tooltip, so a hit here doesn't need to distinguish which status is showing.
     */
    private Flow getFlowStatusLabelOwnerAtXY(int xpos, int ypos) {
        Module ikasanModule = getIkasanModule();
        if (ikasanModule == null || ikasanModule.getFlows() == null
                || project.getService(IkasanDebugSessionService.class).isModuleStopped()) {
            return null;
        }
        FlowRuntimeStatuses flowStatuses = project.getService(FlowErrorMonitorService.class).getFlowStatuses();
        for (Flow flow : ikasanModule.getFlows()) {
            if (flow == null || flowStatuses.getRawState(flow.getIdentity()) == null) {
                continue;
            }
            IkasanFlowViewHandler flowHandler = ViewHandlerCache.getFlowViewHandler(project, flow);
            if (flowHandler == null) {
                continue;
            }
            int labelLeftX = TRANSPORT_BUTTONS_LEFT_X + TRANSPORT_BUTTON_SIZE + TRANSPORT_STATUS_LABEL_GAP;
            int buttonsTopY = transportButtonsTopY(flowHandler);
            int labelBottomY = buttonsTopY + TRANSPORT_BUTTON_STACK_HEIGHT;
            // Same value as buttonsTopY, kept as its own variable so the bounds check below reads as
            // "labelLeftX/labelTopY/labelBottomY", not one term suddenly named after buttons.
            @SuppressWarnings("UnnecessaryLocalVariable")
            int labelTopY = buttonsTopY;
            // Match the painted, word-wrapped label instead of reserving an invisible
            // 160 px band that can intercept hover events intended for a nearby harness card.
            FontMetrics metrics = getFontMetrics(StudioUIUtils.getMainFont());
            int labelWidth = Arrays.stream(flowStatusDisplayLabel(flowStatuses.getRawState(flow.getIdentity())).split(" "))
                    .mapToInt(metrics::stringWidth).max().orElse(0);
            if (xpos > labelLeftX && xpos < labelLeftX + labelWidth && ypos >= labelTopY && ypos <= labelBottomY) {
                return flow;
            }
        }
        return null;
    }

    /**
     * The Run/Debug module buttons should only be enabled once the canvas contains at least one complete,
     * valid flow (i.e. we are past the point of hinting what needs adding to the design) - or, once one of the
     * two modes is already running, that same button stays enabled but swaps to a "Restart" icon/tooltip so a
     * second click stops and reruns it, mirroring IntelliJ's own Run/Debug toolbar button and letting the user
     * see from the canvas which mode is actually active (the other mode's button stays disabled meanwhile,
     * since only one module process runs at a time - see LaunchApplicationAction/IkasanDebugSessionService).
     */
    private void updateRunModuleButtonState(Module module) {
        GettingStartedHint hint = getGettingStartedHint(module);
        boolean validModule = hint == GettingStartedHint.READY_TO_RUN || hint == GettingStartedHint.OPEN_CONSOLE;
        IkasanDebugSessionService sessionService = project.getService(IkasanDebugSessionService.class);
        boolean runModuleRunning = sessionService.isRunModuleRunning();
        boolean debugModuleRunning = sessionService.isDebugModuleRunning();
        boolean stopped = sessionService.isModuleStopped();
        CanvasPanel canvasPanel = project.getService(UiContext.class).getCanvasPanel();
        if (canvasPanel != null) {
            canvasPanel.setRunModuleState((validModule && stopped) || runModuleRunning, runModuleRunning);
            canvasPanel.setDebugModuleState((validModule && stopped) || debugModuleRunning, debugModuleRunning);
            canvasPanel.setStopModuleEnabled(sessionService.canStopModule());
        }
    }

    public enum GettingStartedHint {
        NONE,
        NO_FLOWS,
        EMPTY_FLOW,
        ADD_COMPONENTS,
        READY_TO_RUN,
        OPEN_CONSOLE
    }

    static GettingStartedHint getGettingStartedHint(Module module) {
        if (module == null || !module.isInitialised()) {
            return GettingStartedHint.NONE;
        }
        if (module.getFlows() == null || module.getFlows().isEmpty()) {
            return GettingStartedHint.NO_FLOWS;
        }
        boolean flowNeedsConsumer = module.getFlows().stream()
                .anyMatch(flow -> flow != null && !flow.hasConsumer());
        if (flowNeedsConsumer) {
            return GettingStartedHint.EMPTY_FLOW;
        }
        boolean flowIsIncomplete = module.getFlows().stream()
                .anyMatch(flow -> flow != null && !flow.getFlowIntegrityStatus().isBlank());
        return flowIsIncomplete ? GettingStartedHint.ADD_COMPONENTS : GettingStartedHint.READY_TO_RUN;
    }

    private void paintGettingStartedHint(Graphics graphics, Module module) {
        GettingStartedHint moduleHint = getGettingStartedHint(module);
        if (moduleHint == GettingStartedHint.READY_TO_RUN) {
            // Once the flow is valid there's always something to say - either "you can keep adding
            // components" (READY_TO_RUN, despite the name) or, briefly after launch, "open the console".
            // Unlike the other onboarding hints this one is never fully suppressed.
            PropertiesComponent properties = PropertiesComponent.getInstance(project);
            if (properties.getBoolean(MODULE_LAUNCHED_PROPERTY, false) && !properties.getBoolean(CONSOLE_OPENED_PROPERTY, false)) {
                moduleHint = GettingStartedHint.OPEN_CONSOLE;
            }
        }
        if (moduleHint == GettingStartedHint.NONE || moduleHint == GettingStartedHint.NO_FLOWS) {
            return;
        }

        boolean detailed = IkasanStudioSettings.areGettingStartedHintsEnabled();
        if (!detailed) {
            return;
        }

        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            if (moduleHint == GettingStartedHint.EMPTY_FLOW || moduleHint == GettingStartedHint.ADD_COMPONENTS) {
                // Each incomplete flow gets its own hint, positioned under itself, judged independently of
                // its siblings - previously a single global hint category was picked for the whole module and
                // anchored under just the first flow matching it, so with two flows both needing attention
                // (even for different reasons) only one of them ever showed a visible hint at all.
                for (Flow flow : module.getFlows()) {
                    GettingStartedHint flowHint = getFlowHint(flow);
                    if (flowHint == null) {
                        continue;
                    }
                    IkasanFlowViewHandler handler = ViewHandlerCache.getFlowViewHandler(project, flow);
                    if (handler == null) {
                        continue;
                    }
                    int centreX = (handler.getLeftX() + handler.getRightX()) / 2;
                    int centreY = handler.getBottomY() + JBUI.scale(28);
                    drawHintBlock(g, flowHint, centreX, centreY, detailed);
                }
            } else {
                // READY_TO_RUN / OPEN_CONSOLE - a whole-module status once every flow is already complete, so
                // (unlike EMPTY_FLOW/ADD_COMPONENTS above) there's nothing per-flow to say - anchor below
                // whichever flow sits lowest on the canvas (largest bottomY), not just the first one in list
                // order. Anchoring under an arbitrary "first" flow could land the hint in the gap immediately
                // above a second flow stacked closely below it, overlapping that flow's own label/box - picking
                // the lowest flow guarantees nothing else is rendered below the hint to collide with.
                IkasanFlowViewHandler lowestHandler = null;
                for (Flow flow : module.getFlows()) {
                    if (flow == null) {
                        continue;
                    }
                    IkasanFlowViewHandler handler = ViewHandlerCache.getFlowViewHandler(project, flow);
                    if (handler != null && (lowestHandler == null || handler.getBottomY() > lowestHandler.getBottomY())) {
                        lowestHandler = handler;
                    }
                }
                int centreX = getWidth() / 2;
                int centreY = getHeight() / 2;
                if (lowestHandler != null) {
                    centreX = (lowestHandler.getLeftX() + lowestHandler.getRightX()) / 2;
                    centreY = lowestHandler.getBottomY() + JBUI.scale(28);
                }
                drawHintBlock(g, moduleHint, centreX, centreY, detailed);
            }
        } finally {
            g.dispose();
        }
    }

    /**
     * @return this flow's own getting-started hint (EMPTY_FLOW if it has no consumer, ADD_COMPONENTS if it has
     * a consumer but is otherwise incomplete), or null if the flow is already complete. Lets each flow be
     * judged independently, rather than one incomplete flow's category winning for the whole module (see
     * getGettingStartedHint) and masking a sibling flow's own, possibly different, issue.
     */
    public static GettingStartedHint getFlowHint(Flow flow) {
        if (flow == null) {
            return null;
        }
        if (!flow.hasConsumer()) {
            return GettingStartedHint.EMPTY_FLOW;
        }
        if (!flow.getFlowIntegrityStatus().isBlank()) {
            return GettingStartedHint.ADD_COMPONENTS;
        }
        return null;
    }

    private static String headingTextFor(GettingStartedHint hint) {
        return switch (hint) {
            case NO_FLOWS -> StudioBundle.message("label.NoFlowsAdded");
            case EMPTY_FLOW -> StudioBundle.message("label.AddAConsumer");
            case ADD_COMPONENTS -> StudioBundle.message("label.AddAProducer");
            case READY_TO_RUN -> StudioBundle.message("label.AddAComponent");
            case OPEN_CONSOLE -> StudioBundle.message("label.ModuleControls");
            default -> "";
        };
    }

    private static String instructionTextFor(GettingStartedHint hint) {
        return switch (hint) {
            case NO_FLOWS -> StudioBundle.message("message.DragAFlowFromThePaletteOntoTheCanvas");
            case EMPTY_FLOW -> StudioBundle.message("message.DragAConsumerFromThePaletteOntoThisFlow");
            case ADD_COMPONENTS -> StudioBundle.message("message.DragAProducerFromThePaletteOntoThisFlow");
            case READY_TO_RUN -> StudioBundle.message("message.SelectRunModuleOrUseIntellijRunOrDebug");
            case OPEN_CONSOLE -> StudioBundle.message("message.UseCanvasModuleControls");
            default -> "";
        };
    }

    // Text is centred on centreX, so a long single line can run off the left edge of whatever's currently
    // scrolled into view. Wrap onto extra lines instead. Deriving this from the live viewport extent didn't
    // pan out in practice, so a fixed width is used for now. Shared by drawHintBlock and measureHintBlockHeight
    // so a hint's measured height always matches what actually gets drawn. Scaled per-call (not cached), same
    // as every other JBUI.scale(...) call here, so a runtime DPI/scaling change is still picked up live.
    private static int hintMaxTextWidth() {
        return JBUI.scale(420);
    }

    /**
     * Draws one heading (+ instruction, when detailed) block of getting-started hint text centred on centreX,
     * with its heading's top edge at centreY - callers may invoke this multiple times per paint (once per
     * incomplete flow) to show several hints at once, each positioned under the flow it applies to.
     */
    private void drawHintBlock(Graphics2D g, GettingStartedHint hint, int centreX, int centreY, boolean detailed) {
        String heading = headingTextFor(hint);
        String instruction = instructionTextFor(hint);

        // A flow with a consumer but no producer will not run, so make this hint stand out rather than
        // blending in with the other, purely informational, getting-started hints.
        boolean needsProducer = hint == GettingStartedHint.ADD_COMPONENTS;
        // Label.disabledForeground previously used for the instruction line is designed for disabled controls,
        // not body text painted straight onto the canvas background - too low-contrast to read in either theme.
        // The heading's bold weight already gives it enough visual priority over the (regular-weight)
        // instruction line, so both can safely share the same readable, theme-aware text color.
        Color textColor = ThemeAwareColors.getTextColor();
        Color headingColor = needsProducer ? ThemeAwareColors.getWarningColor() : textColor;
        Color instructionColor = needsProducer ? ThemeAwareColors.getWarningColor() : textColor;
        Font headingFont = getFont().deriveFont(Font.BOLD, getFont().getSize2D() + 2f);
        Font instructionFont = getFont();

        g.setColor(headingColor);
        g.setFont(headingFont);
        FontMetrics headingMetrics = g.getFontMetrics(headingFont);
        List<String> headingLines = wrapText(heading, headingMetrics, hintMaxTextWidth());
        int headingLineHeight = headingMetrics.getHeight();
        int headingBaseline = centreY - JBUI.scale(5);
        for (String line : headingLines) {
            g.drawString(line, centreX - headingMetrics.stringWidth(line) / 2, headingBaseline);
            headingBaseline += headingLineHeight;
        }

        if (detailed) {
            g.setColor(instructionColor);
            g.setFont(instructionFont);
            FontMetrics instructionMetrics = g.getFontMetrics(instructionFont);
            List<String> instructionLines = wrapText(instruction, instructionMetrics, hintMaxTextWidth());
            int instructionLineHeight = instructionMetrics.getHeight();
            // headingBaseline has already been advanced past the last heading line drawn above, so this
            // preserves the original ~22px gap after the (possibly multi-line) heading block.
            int instructionBaseline = headingBaseline - headingLineHeight + JBUI.scale(22);
            for (String line : instructionLines) {
                g.drawString(line, centreX - instructionMetrics.stringWidth(line) / 2, instructionBaseline);
                instructionBaseline += instructionLineHeight;
            }
        }
    }

    /**
     * The total vertical space (in px, below a flow's own getBottomY()) that drawHintBlock will actually use to
     * render this hint at that same position - i.e. how far centreY (== bottomY + 28, see
     * paintGettingStartedHint) needs to be from the NEXT flow's own top edge to avoid the two overlapping.
     * Mirrors drawHintBlock's geometry exactly (same fonts/wrapping/gaps) rather than an approximation, so
     * layout (IkasanModuleViewHandler, which reserves this much space) and painting never drift out of sync.
     * @param graphics used only for FontMetrics - never drawn to.
     * @param baseFont the canvas's own (non-bold, non-derived) font - matches what drawHintBlock derives from
     *                  getFont() when actually painting.
     */
    public static int measureHintBlockHeight(Graphics graphics, Font baseFont, GettingStartedHint hint, boolean detailed) {
        if (hint == null || hint == GettingStartedHint.NONE) {
            return 0;
        }
        Font headingFont = baseFont.deriveFont(Font.BOLD, baseFont.getSize2D() + 2f);
        FontMetrics headingMetrics = graphics.getFontMetrics(headingFont);
        List<String> headingLines = wrapText(headingTextFor(hint), headingMetrics, hintMaxTextWidth());
        int headingLineHeight = headingMetrics.getHeight();

        // Offset of the last drawn line's baseline from bottomY, replicating drawHintBlock's own maths:
        // headingBaseline starts at (bottomY + 28) - 5, then advances by headingLineHeight per heading line.
        int offset = JBUI.scale(28) - JBUI.scale(5) + headingLineHeight * Math.max(1, headingLines.size());

        if (detailed) {
            FontMetrics instructionMetrics = graphics.getFontMetrics(baseFont);
            List<String> instructionLines = wrapText(instructionTextFor(hint), instructionMetrics, hintMaxTextWidth());
            int instructionLineHeight = instructionMetrics.getHeight();
            // instructionBaseline starts at headingBaseline - headingLineHeight + 22, then advances per line.
            offset = offset - headingLineHeight + JBUI.scale(22) + instructionLineHeight * Math.max(1, instructionLines.size());
        }
        // Breathing room (covers font descent below the last baseline, plus a visible gap) before whatever's
        // rendered next - without this the next flow's box would start flush against the last line of text.
        return offset + JBUI.scale(15);
    }

    /**
     * Break text into lines, each no wider than maxWidth when rendered with the given metrics, breaking only at
     * word boundaries. A single word wider than maxWidth is kept whole on its own line rather than split.
     */
    private static List<String> wrapText(String text, FontMetrics metrics, int maxWidth) {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }
        StringBuilder currentLine = new StringBuilder();
        for (String word : text.split(" ")) {
            String candidate = currentLine.isEmpty() ? word : currentLine + " " + word;
            if (metrics.stringWidth(candidate) > maxWidth && !currentLine.isEmpty()) {
                lines.add(currentLine.toString());
                currentLine = new StringBuilder(word);
            } else {
                currentLine = new StringBuilder(candidate);
            }
        }
        if (!currentLine.isEmpty()) {
            lines.add(currentLine.toString());
        }
        return lines;
    }

    public static void markModuleLaunched(Project project) {
        PropertiesComponent.getInstance(project).setValue(MODULE_LAUNCHED_PROPERTY, true);
        repaintCanvas(project);
    }

    public static void markConsoleOpened(Project project) {
        PropertiesComponent.getInstance(project).setValue(CONSOLE_OPENED_PROPERTY, true);
        repaintCanvas(project);
    }

    private static void repaintCanvas(Project project) {
        DesignerCanvas canvas = project.getService(UiContext.class).getDesignerCanvas();
        if (canvas != null) {
            canvas.repaint();
        }
    }

    public void setInitialiseAllDimensions(boolean initialiseAllDimensions) {
        this.initialiseAllDimensions = initialiseAllDimensions;
    }

    /** The default "Save image" file name for a module's diagram - also used by ModuleDiagramAutoSaver. */
    public static String moduleDiagramFileName(Module ikasanModule) {
        return "ModuleDiagram-" + ikasanModule.getIdentity() + ".png";
    }

    public void saveAsImage(File file, String imageFormat, boolean transparentBackground) {
        try {
            saveDiagramSilently(file, imageFormat, transparentBackground);
            StudioUIUtils.displayMessage(project, StudioBundle.message("message.SavedFileTo", file.getAbsolutePath()));
        } catch (IOException ioe) {
            StudioUIUtils.displayErrorMessage(project, StudioBundle.message("message.CouldNotSaveImageToFile", file.getAbsolutePath()));
            LOG.warn("STUDIO: Error saving image to file " + file.getAbsolutePath(), ioe);
        }
    }

    /**
     * The rendering/writing core of {@link #saveAsImage}, without any user-facing notification either way -
     * shared with {@code ModuleDiagramAutoSaver}'s silent, best-effort save on project close, which must never
     * pop up a message of its own. Throws IOException when {@link ImageIO#write} reports it couldn't find a
     * writer for {@code imageFormat}, so every failure path is reported the same way to callers that don't
     * want any UI side effect.
     */
    public void saveDiagramSilently(File file, String imageFormat, boolean transparentBackground) throws IOException {
        Dimension originalSize = getSize();
        Module ikasanModule = getIkasanModule();
        AbstractViewHandlerIntellij moduleViewHandler = ikasanModule != null
                ? ViewHandlerCache.getAbstractViewHandler(project, ikasanModule) : null;
        if (moduleViewHandler != null) {
            // Measure the diagram's own tight content bounds - the module title plus every flow, each
            // already padded by IkasanModuleViewHandler's FLOW_X_RIGHT_BUFFER/FLOW_Y_BOTTTOM_BUFFER margin -
            // instead of the canvas's live on-screen size. CanvasPanel adds this (non-Scrollable) canvas to a
            // JViewport, whose default ViewportLayout stretches the view to at least fill the scroll pane's
            // visible area, so a short diagram previously exported as tall as the IDE window happened to be,
            // with a large blank area below the actual flows.
            BufferedImage measuringSurface = ImageUtil.createImage(1, 1, BufferedImage.TYPE_INT_ARGB);
            Graphics measuringGraphics = measuringSurface.getGraphics();
            try {
                moduleViewHandler.initialiseDimensions(measuringGraphics, 0, 0, 0, 0);
            } finally {
                measuringGraphics.dispose();
            }
            setSize(moduleViewHandler.getWidth(), moduleViewHandler.getHeight());
            initialiseAllDimensions = false;
        }
        int imageType = transparentBackground ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB;
        BufferedImage bufferedImage = ImageUtil.createImage(getWidth(), getHeight(), imageType);
        Graphics graphics = bufferedImage.getGraphics();
        if (!transparentBackground) {
            graphics.setColor(getThemeAwareBackgroundColor());
            graphics.fillRect(0, 0, getWidth(), getHeight());
        }
        paint(graphics);
        try {
            if (!ImageIO.write(bufferedImage, imageFormat, file)) {
                throw new IOException("No registered ImageIO writer for format [" + imageFormat + "]");
            }
        } finally {
            // Restore the canvas to its normal on-screen size and force a full re-layout against the live
            // viewport on the next paint, rather than leaving it pinned at the tight export size above.
            setSize(originalSize);
            initialiseAllDimensions = true;
            revalidate();
            repaint();
        }
    }

    // Local-IDE dialog; remote Split Mode requires a frontend UI and RPC service boundary.
    private static final class ErrorDetailsDialog extends StudioDialogWrapper {
        private final String report;
        private final JBTextArea detailsArea;
        private final Action copyAllAction = new AbstractAction(StudioBundle.message("button.CopyAll")) {
            @Override
            public void actionPerformed(ActionEvent event) {
                CopyPasteManager.getInstance().setContents(new StringSelection(report));
            }
        };

        private ErrorDetailsDialog(Project project, String flowName, String report) {
            super(project, false);
            this.report = report;
            this.detailsArea = new JBTextArea(report, 28, 100);
            setModal(false);
            setTitle(StudioBundle.message("dialog.FlowErrorDetails", flowName));
            setOKButtonText(StudioBundle.message("button.Close"));
            init();
        }

        @Override
        protected JComponent createStudioContent() {
            detailsArea.setEditable(false);
            detailsArea.setLineWrap(false);
            detailsArea.setCaretPosition(0);
            detailsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, StudioUIUtils.getMainFont().getSize()));
            detailsArea.getAccessibleContext().setAccessibleName(StudioBundle.message("label.FlowErrorDetails"));
            JBScrollPane scrollPane = new JBScrollPane(detailsArea);
            scrollPane.setPreferredSize(JBUI.size(850, 500));
            return scrollPane;
        }

        // Deliberately not @NotNull-annotated - see CLAUDE.md: this project avoids @NotNull since the IntelliJ
        // Gradle plugin instruments it with a runtime assertion that would surface as an uncaught plugin
        // exception rather than failing gracefully. DialogWrapper#createActions() itself is @NotNull.
        @SuppressWarnings("NullableProblems")
        @Override
        protected Action[] createActions() {
            return new Action[]{copyAllAction, getOKAction()};
        }
    }

    public Module getIkasanModule() {
        return project.getService(UiContext.class).getIkasanModule();
    }
}
