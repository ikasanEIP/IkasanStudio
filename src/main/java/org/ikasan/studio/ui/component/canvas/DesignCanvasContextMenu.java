package org.ikasan.studio.ui.component.canvas;

import org.ikasan.studio.intellij.documentation.ComponentDocumentationViewer;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionPopupMenu;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.DumbAwareToggleAction;
import com.intellij.openapi.project.Project;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import com.intellij.openapi.ui.Messages;
import java.awt.Component;
import java.awt.event.MouseEvent;
import java.util.List;
import javax.swing.*;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.analysis.JmsFlowConnections;
import org.ikasan.studio.core.model.analysis.TestJmsHarnessLinks;
import org.ikasan.studio.core.model.ikasan.instance.BasicElement;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_POSITION;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_TYPE;
import org.ikasan.studio.intellij.ai.StudioImplementationReadiness;
import org.ikasan.studio.intellij.execution.IkasanDebugSessionService;
import org.ikasan.studio.intellij.migration.MigrationController;
import org.ikasan.studio.intellij.project.ModelImporter;
import org.ikasan.studio.intellij.runtime.HarnessEndpointSettings;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.intellij.testing.GenerateFlowTestAction;
import org.ikasan.studio.intellij.testing.NavigateToFlowTestAction;
import org.ikasan.studio.intellij.testing.RunFlowTestAction;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.*;
import org.ikasan.studio.ui.actions.ReplaceReferencesAction;
import org.ikasan.studio.ui.viewmodel.AbstractViewHandlerIntellij;
import org.ikasan.studio.ui.viewmodel.IkasanFlowRouteViewHandler;
import org.jetbrains.annotations.NotNull;

public class DesignCanvasContextMenu {
    public static final Logger LOG = Logger.getInstance("DesignCanvasContextMenu");

    // Enforce as utility clASS
    private DesignCanvasContextMenu () {
    }

    public static void showPopupAndNavigateMenu(Project project, DesignerCanvas designerCanvas, MouseEvent mouseEvent, BasicElement ikasanBasicElement) {
        JPopupMenu menu = createCanvasMenu(project, mouseEvent, ikasanBasicElement);
        ActionPopupMenu popup = ActionManager.getInstance().createActionPopupMenu(
                "IkasanStudio.CanvasContextMenu", canvasActions(menu));
        popup.setTargetComponent(designerCanvas);
        popup.getComponent().show(designerCanvas, mouseEvent.getX(), mouseEvent.getY());
    }

    static DefaultActionGroup canvasActions(JPopupMenu menu) {
        DefaultActionGroup actions = new DefaultActionGroup();
        for (Component component : menu.getComponents()) {
            if (component instanceof JSeparator) actions.addSeparator();
            else if (component instanceof JMenuItem item) actions.add(canvasAction(item));
        }
        if (ActionManager.getInstance().getAction("IkasanStudio.Tools") instanceof ActionGroup tools) {
            DefaultActionGroup submenu = new DefaultActionGroup(StudioBundle.message("menu.IkasanStudioTools"), true);
            submenu.getTemplatePresentation().setIcon(tools.getTemplatePresentation().getIcon());
            submenu.addAll(tools);
            actions.addSeparator();
            actions.add(submenu);
        }
        return actions;
    }

    private static AnAction canvasAction(JMenuItem item) {
        if (item instanceof JCheckBoxMenuItem checkbox) {
            return new DumbAwareToggleAction(item.getText(), item.getToolTipText(), item.getIcon()) {
                @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
                @Override public boolean isSelected(@NotNull AnActionEvent event) { return checkbox.isSelected(); }
                @Override public void setSelected(@NotNull AnActionEvent event, boolean selected) { checkbox.doClick(0); }
                @Override public void update(@NotNull AnActionEvent event) {
                    super.update(event);
                    event.getPresentation().setEnabled(checkbox.isEnabled());
                }
            };
        }
        return new DumbAwareAction(item.getText(), item.getToolTipText(), item.getIcon()) {
            @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }
            @Override public void update(@NotNull AnActionEvent event) {
                event.getPresentation().setEnabled(item.isEnabled());
            }
            @Override public void actionPerformed(@NotNull AnActionEvent event) { item.doClick(0); }
        };
    }

    static JPopupMenu createCanvasMenu(Project project, MouseEvent mouseEvent, BasicElement ikasanBasicElement) {
        JPopupMenu menu = new JPopupMenu();
        DesignerCanvas canvas = project.getService(UiContext.class).getDesignerCanvas();
        if (ikasanBasicElement instanceof Flow flow) {
            menu.add(createDeleteComponentMenuItem(project, ikasanBasicElement));
            menu.add(createEditComponentMenuItem(project, ikasanBasicElement));
            menu.addSeparator();
            addMoveFlowMenuItemsIfApplicable(menu, project, flow);
            if (canvas != null) {
                menu.add(canvas.getFlowClipboardActions().copyItem(flow));
                menu.add(canvas.getFlowClipboardActions().pasteItem());
            }
            JMenuItem flowTest = new JMenuItem(StudioBundle.message("flowTest.title"));
            flowTest.addActionListener(e -> GenerateFlowTestAction.open(project, flow.getIdentity()));
            menu.add(flowTest);
            menu.addSeparator();

            JMenuItem wiretaps = new JMenuItem(StudioBundle.message("wiretapEvents.action"));
            wiretaps.addActionListener(e -> WiretapEventsDialog.open(project, flow.getIdentity(), null));
            menu.add(wiretaps);
            JMenuItem exclusions = new JMenuItem(StudioBundle.message("exclusions.action"));
            exclusions.addActionListener(e -> ExcludedEventsDialog.open(project, flow.getIdentity()));
            menu.add(exclusions);
            menu.addSeparator();

            if (ComponentNavigationAvailability.forComponent(project, ikasanBasicElement).code()) {
                menu.add(createNavigateToCode(project, ikasanBasicElement, false));
            }
            JMenuItem jumpToTest = new JMenuItem(StudioBundle.message("menu.JumpToFlowTest"));
            jumpToTest.addActionListener(e -> NavigateToFlowTestAction.open(project, flow));
            menu.add(jumpToTest);
            JMenuItem runTest = new JMenuItem(StudioBundle.message("menu.RunFlowTest"));
            runTest.addActionListener(e -> RunFlowTestAction.run(project, flow));
            menu.add(runTest);
            addNavigateToPropertiesMenuItemIfAvailable(menu, project, ikasanBasicElement);

        } else if (ikasanBasicElement instanceof FlowElement flowElement) {
            if (project.getService(UiContext.class).isRestartPending(UiContext.restartPendingKey(flowElement))) {
                menu.add(createModuleRestartRequiredMenuItem(project));
                menu.addSeparator();
            }
            menu.add(createDeleteComponentMenuItem(project, ikasanBasicElement));
            menu.add(createEditComponentMenuItem(project, ikasanBasicElement));
            menu.addSeparator();
            if (!flowElement.getComponentMeta().isProducer() && !flowElement.getComponentMeta().isDebug()) {
                menu.add(createDebugComponentMenuItem(project, ikasanBasicElement));
                Module module = project.getService(UiContext.class).getIkasanModule();
                if (module != null && hasFlowEventDebug(module.getMetaVersion())) {
                    JMenuItem debugEvent = new JMenuItem(StudioBundle.message("menu.AddDebugFlowEventAfter"));
                    debugEvent.addActionListener(new DebugComponentAction(project, flowElement, ComponentMeta.DEBUG_FLOW_EVENT_KEY));
                    menu.add(debugEvent);
                }
            }
            addDecoratorMenuItem(menu, project, flowElement, DECORATOR_TYPE.Wiretap,
                    DECORATOR_POSITION.BEFORE, "menu.AddWiretapBefore", "menu.DeleteWiretapBefore");
            addDecoratorMenuItem(menu, project, flowElement, DECORATOR_TYPE.Wiretap,
                    DECORATOR_POSITION.AFTER, "menu.AddWiretapAfter", "menu.DeleteWiretapAfter");
            addDecoratorMenuItem(menu, project, flowElement, DECORATOR_TYPE.LogWiretap,
                    DECORATOR_POSITION.BEFORE, "menu.AddLoggingBefore", "menu.DeleteLoggingBefore");
            addDecoratorMenuItem(menu, project, flowElement, DECORATOR_TYPE.LogWiretap,
                    DECORATOR_POSITION.AFTER, "menu.AddLoggingAfter", "menu.DeleteLoggingAfter");

            menu.addSeparator();
            int checksStart = menu.getComponentCount();
            if (flowElement.getComponentMeta().supportsSendTestMessage()
                    && project.getService(IkasanDebugSessionService.class).isDebugModuleRunning()) {
                menu.add(IkasanFlowRouteViewHandler.usesTriggerBadge(flowElement)
                        ? createTriggerScheduledConsumerMenuItem(project, ikasanBasicElement)
                        : createSendTestMessageMenuItem(project, ikasanBasicElement));
            }
            if (flowElement.getComponentMeta().isTimeEventConsumer()
                    && (flowElement.getComponentMeta().isLocalFileConsumer()
                    || ComponentMeta.FILE_TRANSFER_TEST_PAYLOAD_ADAPTER
                    .equals(flowElement.getComponentMeta().getTestPayloadAdapter()))) {
                JMenuItem scan = new JMenuItem(StudioBundle.message("menu.TriggerLocalFileScan"));
                scan.addActionListener(new TriggerScheduledConsumerAction(project, flowElement));
                menu.add(scan);
                menu.add(createTriggerNowLimitationsMenuItem(project));
            }
            if (flowElement.getComponentMeta().isLocalFileConsumer()) {
                JMenuItem directory = new JMenuItem(StudioBundle.message("menu.ShowLocalFileScanDirectory"));
                directory.addActionListener(new ShowLocalFileScanDirectoryAction(project, flowElement));
                menu.add(directory);
            }
            if (menu.getComponentCount() > checksStart) menu.addSeparator();

            JMenuItem wiretaps = new JMenuItem(StudioBundle.message("wiretapEvents.action"));
            wiretaps.addActionListener(e -> {
                Flow owner = flowElement.getContainingFlow();
                WiretapEventsDialog.open(project, owner == null ? null : owner.getIdentity(), flowElement.getIdentity());
            });
            menu.add(wiretaps);
            ComponentMeta meta = flowElement.getComponentMeta();
            addRemoteFilesMenuItem(menu, project, flowElement, false);
            if ("SFTP Endpoint".equals(meta.getEndpointKey())) {
                JMenuItem harness = new JMenuItem(StudioBundle.message("sftpHarness.title"));
                harness.addActionListener(e -> SftpHarnessAction.choose(project));
                menu.add(harness);
                if (HarnessEndpointSettings.effective(project, flowElement)) {
                    JMenuItem files = new JMenuItem(StudioBundle.message("sftpHarness.files"));
                    files.addActionListener(e -> SftpHarnessAction.showFiles(project));
                    menu.add(files);
                }
            }
            if (meta.isConsumer() && ("FTP Endpoint".equals(meta.getEndpointKey())
                    || "SFTP Endpoint".equals(meta.getEndpointKey()))) {
                JMenuItem fileHistory = new JMenuItem(StudioBundle.message("fileHistory.action"));
                fileHistory.addActionListener(e -> FileDuplicateHistoryDialog.open(project,
                        flowElement.getPropertyValueAsString("clientID")));
                menu.add(fileHistory);
            }
            if (JmsFlowConnections.isJmsProducer(flowElement)
                    && CreateTestJmsConsumerFlowAction.supports(flowElement)) {
                menu.addSeparator();
                menu.add(createTestJmsConsumerFlowMenuItem(project, flowElement));
            }
            if (flowElement.getComponentMeta().supportsTestMailServer()) {
                menu.addSeparator();
                menu.add(createStartTestMailServerMenuItem(project, ikasanBasicElement));
                menu.add(createStopTestMailServerMenuItem(project, ikasanBasicElement));
            }
            if (flowElement.getComponentMeta().supportsTestFtpServer()) {
                menu.addSeparator();
                menu.add(createStartTestFtpServerMenuItem(project, ikasanBasicElement));
                menu.add(createStopTestFtpServerMenuItem(project, ikasanBasicElement));
                menu.add(createShowTestFtpOverwriteLimitationMenuItem(project));
            }

            menu.addSeparator();
            if (ComponentNavigationAvailability.forComponent(project, ikasanBasicElement).code()) {
                menu.add(createNavigateToCode(project, ikasanBasicElement, true));
            }
            addNavigateToPropertiesMenuItemIfAvailable(menu, project, ikasanBasicElement);
        }
        if (ikasanBasicElement instanceof Module module) {
            JMenuItem readiness = new JMenuItem(StudioBundle.message("readiness.action"));
            readiness.addActionListener(e -> StudioImplementationReadiness.check(project, true));
            menu.add(readiness);
            JMenuItem verification = new JMenuItem(StudioBundle.message("verification.title"));
            verification.setEnabled(module.isInitialised());
            verification.addActionListener(e -> GenerateFlowTestAction.openVerification(project));
            menu.add(verification);
            JMenuItem flowTests = new JMenuItem(StudioBundle.message("flowTest.batchTitle"));
            flowTests.setEnabled(module.isInitialised());
            flowTests.addActionListener(e -> GenerateFlowTestAction.openAll(project));
            menu.add(flowTests);

            JCheckBoxMenuItem keepCanvas = new JCheckBoxMenuItem(
                    StudioBundle.message("checkbox.KeepCanvasSelectedAtDebugBreakpoints"),
                    IkasanStudioSettings.isKeepCanvasSelectedAtDebugBreakpoints());
            keepCanvas.setToolTipText(StudioBundle.message("tooltip.KeepCanvasSelectedAtDebugBreakpointsMenu"));
            keepCanvas.addActionListener(event -> IkasanStudioSettings
                    .setKeepCanvasSelectedAtDebugBreakpoints(keepCanvas.isSelected()));
            menu.add(keepCanvas);
            menu.addSeparator();

            JMenuItem wiretaps = new JMenuItem(StudioBundle.message("wiretapEvents.action"));
            wiretaps.addActionListener(e -> WiretapEventsDialog.open(project, null, null));
            menu.add(wiretaps);
            JMenuItem exclusions = new JMenuItem(StudioBundle.message("exclusions.action"));
            exclusions.addActionListener(e -> ExcludedEventsDialog.open(project, null));
            menu.add(exclusions);
            JMenuItem fileHistory = new JMenuItem(StudioBundle.message("fileHistory.action"));
            fileHistory.addActionListener(e -> FileDuplicateHistoryDialog.open(project));
            menu.add(fileHistory);
            menu.addSeparator();

            JMenuItem importModel = new JMenuItem(StudioBundle.message("button.ImportModelJson"));
            importModel.setToolTipText(StudioBundle.message("tooltip.ImportModelJson"));
            importModel.addActionListener(event ->
                    ModelImporter.openImportDialog(project, canvas));
            menu.add(importModel);
            JMenuItem migrate = new JMenuItem(StudioBundle.message("action.IkasanStudio.MigrateVersion.text"));
            migrate.setToolTipText(StudioBundle.message("action.IkasanStudio.MigrateVersion.description"));
            migrate.setEnabled(module.isInitialised());
            migrate.addActionListener(event -> MigrationController.open(project, false));
            menu.add(migrate);
            JMenuItem changePack = new JMenuItem(StudioBundle.message("action.IkasanStudio.ChangeMetaPack.text"));
            changePack.setToolTipText(StudioBundle.message("action.IkasanStudio.ChangeMetaPack.description"));
            changePack.setEnabled(module.isInitialised());
            changePack.addActionListener(event -> MigrationController.openPackChange(project));
            menu.add(changePack);
            menu.addSeparator();

            menu.add(createLaunchBlueConsoleMenuItem(project));
            menu.add(createLaunchH2MenuItem(project));
            menu.add(createDebugMenuItem(project));
            menu.addSeparator();

            menu.add(createSaveAsMenuItem(project));
            menu.add(createLoadMenuItem(project));
            JMenuItem replaceReferences = new JMenuItem(StudioBundle.message("action.IkasanStudio.ReplaceReferences.text"));
            replaceReferences.setEnabled(module.isInitialised());
            replaceReferences.addActionListener(event -> ReplaceReferencesAction.open(project));
            menu.add(replaceReferences);
            if (canvas != null) menu.add(canvas.getFlowClipboardActions().pasteItem());
        }
        // Keep help last for all model elements, including module-level canvas actions.
        if (ikasanBasicElement instanceof Module || ikasanBasicElement instanceof Flow
                || ikasanBasicElement instanceof FlowElement) {
            if (menu.getComponentCount() > 0
                    && !(menu.getComponent(menu.getComponentCount() - 1) instanceof JSeparator)) {
                menu.addSeparator();
            }
            if (ComponentDocumentationViewer.available(ikasanBasicElement.getComponentMeta())) {
                JMenuItem documentation = new JMenuItem(StudioBundle.message("componentDoc.Open"));
                documentation.addActionListener(event -> ComponentDocumentationViewer.open(project, ikasanBasicElement.getComponentMeta()));
                menu.add(documentation);
            }
            menu.add(createHelpTextItem(project, ikasanBasicElement, mouseEvent));
            if (!ComponentDocumentationViewer.available(ikasanBasicElement.getComponentMeta())
                    || !StudioUIUtils.componentWebHelpUrl(ikasanBasicElement.getComponentMeta()).isBlank()) {
                menu.add(createWebHelpTextItem(project, ikasanBasicElement, mouseEvent));
            }
        }
        return menu;
    }

    /**
     * Minimal popup for a right-click directly on the shared "Test Mail Server" canvas node (see
     * {@code DesignerCanvas#paintTestMailServerNode}) - deliberately just the one Stop item, not the full
     * producer menu {@link #showPopupAndNavigateMenu} would show for {@code ikasanBasicElement} itself (Delete
     * Component, Edit Component, etc. would act on the underlying Email Producer, which isn't what's visually
     * being pointed at here). No Start item either: this node is only ever painted while its address is
     * actually listening. The popup exposes its connection details and the applicable Stop action.
     */
    public static void showStopTestMailServerMenu(Project project, DesignerCanvas designerCanvas, MouseEvent mouseEvent, BasicElement ikasanBasicElement) {
        JPopupMenu menu = createTestMailServerMenu(project, ikasanBasicElement);
        menu.show(designerCanvas, mouseEvent.getX(), mouseEvent.getY());
    }

    static JPopupMenu createTestSftpServerMenu(Project project) {
        JPopupMenu menu = new JPopupMenu();
        JMenuItem files = new JMenuItem(StudioBundle.message("sftpHarness.files"));
        files.addActionListener(event -> SftpHarnessAction.showFiles(project));
        menu.add(files);
        JMenuItem mode = new JMenuItem(StudioBundle.message("sftpHarness.title"));
        mode.addActionListener(event -> SftpHarnessAction.choose(project));
        menu.add(mode);
        menu.addSeparator();
        JMenuItem stop = new JMenuItem(StudioBundle.message("sftpHarness.stop"));
        stop.addActionListener(event -> SftpHarnessAction.stop(project));
        menu.add(stop);
        return menu;
    }

    public static void showStopTestFtpServerMenu(Project project, DesignerCanvas canvas, MouseEvent event, BasicElement element) {
        JPopupMenu menu = createTestFtpServerMenu(project, element);
        menu.show(canvas, event.getX(), event.getY());
    }

    /**
     * Minimal popup for a right-click on the compact "Test JMS harness" canvas node (see
     * {@code DesignerCanvas#paintTestJmsHarnessNode}) - the consumption warning, "Jump to Debug Component" (the
     * same navigation a double-click on the node already performs - see {@code DesignerCanvas#mouseClickAction}
     * - given a right-click entry point too, since it's otherwise not discoverable), and Remove. Removing
     * deletes the hidden harness Flow itself (Consumer + Debug + Dev Null sink) via the normal
     * {@link DeleteComponentAction} whole-flow path, including its generated Debug class and Undo support - the
     * harness node is the only on-canvas handle to that flow once it's hidden from normal rendering, so it
     * needs its own delete entry point here.
     */
    public static void showRemoveJmsHarnessMenu(Project project, DesignerCanvas canvas, MouseEvent event, TestJmsHarnessLinks.Link link) {
        JPopupMenu menu = new JPopupMenu();
        if (project.getService(UiContext.class).isRestartPending(UiContext.restartPendingKey(link.harnessFlow()))) {
            menu.add(createModuleRestartRequiredMenuItem(project));
            menu.addSeparator();
        }
        menu.add(createShowJmsHarnessConsumptionWarningMenuItem(project));
        menu.addSeparator();
        menu.add(createJumpToJmsHarnessDebugMenuItem(project, link));
        menu.addSeparator();
        menu.add(createRemoveJmsHarnessMenuItem(project, link.harnessFlow()));
        menu.show(canvas, event.getX(), event.getY());
    }

    /**
     * Same "attention-coloured item, click for the full warning dialog" pattern as
     * {@link #createShowTestFtpOverwriteLimitationMenuItem} - shown every time the harness node's menu opens,
     * not just once at creation, since this is exactly the kind of consequence a developer targeting the wrong
     * (real, production) destination would otherwise only discover after messages had already gone missing.
     */
    private static JMenuItem createShowJmsHarnessConsumptionWarningMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ShowJmsHarnessConsumptionWarning"));
        item.setForeground(StudioUIUtils.getAttentionColor());
        item.addActionListener(event -> Messages.showWarningDialog(project,
                "<html>" + StudioBundle.message("message.JmsHarnessConsumptionWarning") + "</html>",
                StudioBundle.message("menu.ShowJmsHarnessConsumptionWarning").replace("...", "")));
        return item;
    }

    private static JMenuItem createRemoveJmsHarnessMenuItem(Project project, Flow harnessFlow) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.RemoveTestJmsHarness"));
        item.addActionListener(new DeleteComponentAction(project, harnessFlow));
        return item;
    }

    /**
     * Attention-coloured "Restart required" warning item shown when an element (a Test JMS harness flow, or a
     * Debug component) was added while the module was still running - the running instance cannot contain it
     * until the next launch.
     */
    private static JMenuItem createModuleRestartRequiredMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ModuleRestartRequired"));
        item.setForeground(StudioUIUtils.getAttentionColor());
        item.addActionListener(event -> Messages.showWarningDialog(project,
                StudioBundle.message("message.ModuleRestartRequired"),
                StudioBundle.message("menu.ModuleRestartRequired").replace("...", "")));
        return item;
    }

    /**
     * Same navigation a double-click on the harness node performs (see
     * {@code DesignerCanvas#mouseClickAction}) - given a right-click entry point too, since double-click isn't
     * otherwise discoverable from the menu alone. Disabled, rather than omitted, when the harness flow's own
     * Debug component can't be resolved (e.g. it was since deleted), so the option is still visible but explains
     * why it doesn't work instead of silently disappearing.
     */
    private static JMenuItem createJumpToJmsHarnessDebugMenuItem(Project project, TestJmsHarnessLinks.Link link) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.JumpToDebugComponent"));
        FlowElement debugComponent = link.debugComponent();
        if (debugComponent == null) {
            item.setEnabled(false);
            item.setToolTipText(StudioBundle.message("message.CouldNotNavigateToDebugComponentForJmsHarness"));
        } else {
            item.addActionListener(new NavigateToCodeAction(project, debugComponent, true));
        }
        return item;
    }

    /**
     * Right-click on a component's own external endpoint pill (see
     * {@code IkasanFlowRouteViewHandler#displayExternalEndpointIfExists}) - a click there resolves back to the
     * same owning FlowElement {@link #showPopupAndNavigateMenu} would act on for a click on the component's own
     * icon box, but showing that full menu here duplicated every structural item (Delete, Edit, Add Debug,
     * Wiretap/Logging, Help, Jump to code/properties) on a target that visually reads as "the external system
     * this wire connects to", not "this step in the flow". This popup instead includes only the items that
     * actually relate to that external system: testing/triggering it, and starting or stopping the local test
     * server standing in for it - exactly the same conditions {@link #showPopupAndNavigateMenu} already used
     * for those same items, just relocated here and left out of the component's own menu. Shows nothing at all
     * (rather than an empty popup) when none of those conditions apply, e.g. a Generic Producer's endpoint.
     */
    public static void showEndpointMenu(Project project, DesignerCanvas designerCanvas, MouseEvent mouseEvent, FlowElement flowElement) {
        JPopupMenu menu = createEndpointMenu(project, flowElement);
        if (menu.getComponentCount() > 0) {
            menu.show(designerCanvas, mouseEvent.getX(), mouseEvent.getY());
        }
    }

    static JPopupMenu createEndpointMenu(Project project, FlowElement flowElement) {
        JPopupMenu menu = new JPopupMenu();
        if (flowElement.getComponentMeta().supportsSendTestMessage()
                && project.getService(IkasanDebugSessionService.class).isDebugModuleRunning()) {
            menu.add(IkasanFlowRouteViewHandler.usesTriggerBadge(flowElement)
                    ? createTriggerScheduledConsumerMenuItem(project, flowElement)
                    : createSendTestMessageMenuItem(project, flowElement));
        }
        if (flowElement.getComponentMeta().isTimeEventConsumer()
                && (flowElement.getComponentMeta().isLocalFileConsumer()
                || ComponentMeta.FILE_TRANSFER_TEST_PAYLOAD_ADAPTER
                .equals(flowElement.getComponentMeta().getTestPayloadAdapter()))) {
            JMenuItem scan = new JMenuItem(StudioBundle.message("menu.TriggerLocalFileScan"));
            scan.addActionListener(new TriggerScheduledConsumerAction(project, flowElement));
            menu.add(scan);
            menu.add(createTriggerNowLimitationsMenuItem(project));
        }
        if (flowElement.getComponentMeta().isLocalFileConsumer()) {
            JMenuItem directory = new JMenuItem(StudioBundle.message("menu.ShowLocalFileScanDirectory"));
            directory.addActionListener(new ShowLocalFileScanDirectoryAction(project, flowElement));
            menu.add(directory);
        }
        addRemoteFilesMenuItem(menu, project, flowElement, true);
        if (JmsFlowConnections.isJmsProducer(flowElement)
                && CreateTestJmsConsumerFlowAction.supports(flowElement)) {
            addSeparatorIfNotEmpty(menu);
            menu.add(createTestJmsConsumerFlowMenuItem(project, flowElement));
        }
        if (flowElement.getComponentMeta().supportsTestMailServer()) {
            addSeparatorIfNotEmpty(menu);
            menu.add(createStartTestMailServerMenuItem(project, flowElement));
            menu.add(createStopTestMailServerMenuItem(project, flowElement));
        }
        if (flowElement.getComponentMeta().supportsTestFtpServer()) {
            addSeparatorIfNotEmpty(menu);
            menu.add(createStartTestFtpServerMenuItem(project, flowElement));
            menu.add(createStopTestFtpServerMenuItem(project, flowElement));
            menu.add(createShowTestFtpOverwriteLimitationMenuItem(project));
        }
        return menu;
    }

    private static void addRemoteFilesMenuItem(JPopupMenu menu, Project project, FlowElement element, boolean separateGroup) {
        ComponentMeta meta = element.getComponentMeta();
        if ("SFTP Endpoint".equals(meta.getEndpointKey()) && (meta.isConsumer() || meta.isProducer())) {
            if (separateGroup) addSeparatorIfNotEmpty(menu);
            JMenuItem remoteFiles = new JMenuItem(StudioBundle.message("sftpBrowser.action"));
            remoteFiles.addActionListener(e -> SftpFilesDialog.open(project, element));
            menu.add(remoteFiles);
        }
    }

    private static void addSeparatorIfNotEmpty(JPopupMenu menu) {
        if (menu.getComponentCount() > 0) {
            menu.addSeparator();
        }
    }

    static JPopupMenu createTestMailServerMenu(Project project, BasicElement element) {
        JPopupMenu menu = new JPopupMenu();
        menu.add(createShowTestMailServerDetailsMenuItem(project, element));
        menu.addSeparator();
        menu.add(createStopTestMailServerMenuItem(project, element));
        return menu;
    }

    static JPopupMenu createTestFtpServerMenu(Project project, BasicElement element) {
        JPopupMenu menu = new JPopupMenu();
        menu.add(createShowTestFtpServerDetailsMenuItem(project, element));
        menu.add(createShowTestFtpOverwriteLimitationMenuItem(project));
        menu.add(createOpenTestFtpFileMenuItem(project, element));
        menu.add(createShowTestFtpDirectoryMenuItem(project, element));
        menu.addSeparator();
        menu.add(createStopTestFtpServerMenuItem(project, element));
        return menu;
    }

    private static JMenuItem createDeleteComponentMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.DeleteComponent"));
        item.addActionListener(new DeleteComponentAction(project, ikasanBasicElement));
        return item;
    }

    private static JMenuItem createSendTestMessageMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message(ikasanBasicElement instanceof FlowElement element
                && element.getComponentMeta().isLocalFileConsumer() ? "menu.TestWithSelectedFiles" : "menu.SendTestMessage"));
        item.addActionListener(new SendTestMessageAction(project, ikasanBasicElement));
        return item;
    }

    private static JMenuItem createTriggerScheduledConsumerMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.TriggerScheduledConsumer"));
        item.addActionListener(new TriggerScheduledConsumerAction(project, ikasanBasicElement));
        return item;
    }

    private static JMenuItem createTestJmsConsumerFlowMenuItem(Project project, FlowElement producer) {
        if (TestJmsHarnessLinks.findLinks(project.getService(UiContext.class).getIkasanModule())
                .stream().anyMatch(link -> link.ownerProducer() == producer)) {
            JMenuItem unavailable = new JMenuItem(StudioBundle.message("menu.TestJmsConsumerAlreadyExists"));
            unavailable.setEnabled(false);
            unavailable.setToolTipText(StudioBundle.message("tooltip.TestJmsConsumerAlreadyExists"));
            return unavailable;
        }
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.CreateTestJmsConsumerFlow"));
        item.addActionListener(new CreateTestJmsConsumerFlowAction(project, producer));
        return item;
    }

    private static JMenuItem createStartTestMailServerMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.StartTestMailServer"));
        item.addActionListener(new StartTestMailServerAction(project, ikasanBasicElement));
        return item;
    }

    private static JMenuItem createShowTestMailServerDetailsMenuItem(Project project, BasicElement element) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ShowTestMailServerDetails"));
        item.addActionListener(new ShowTestMailServerDetailsAction(project, element));
        return item;
    }

    private static JMenuItem createStopTestMailServerMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.StopTestMailServer"));
        item.addActionListener(new StopTestMailServerAction(project, ikasanBasicElement));
        return item;
    }

    private static JMenuItem createStartTestFtpServerMenuItem(Project project, BasicElement element) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.StartTestFtpServer"));
        item.addActionListener(new StartTestFtpServerAction(project, element));
        return item;
    }

    private static JMenuItem createOpenTestFtpFileMenuItem(Project project, BasicElement element) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.OpenTestFtpFile"));
        item.addActionListener(new OpenTestFtpFileAction(project, element));
        return item;
    }

    private static JMenuItem createShowTestFtpDirectoryMenuItem(Project project, BasicElement element) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ShowTestFtpDirectory"));
        item.addActionListener(new ShowTestFtpDirectoryAction(project, element));
        return item;
    }

    private static JMenuItem createShowTestFtpOverwriteLimitationMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ShowTestFtpOverwriteLimitation"));
        item.setForeground(StudioUIUtils.getAttentionColor());
        item.addActionListener(event -> Messages.showWarningDialog(project,
                "<html>" + StudioBundle.message("message.TestFtpServerOverwriteLimitation") + "</html>",
                StudioBundle.message("menu.ShowTestFtpOverwriteLimitation").replace("...", "")));
        return item;
    }

    /**
     * Explains, from the context menu itself, why a Check for files click can deliver nothing: the real scan is
     * still subject to the consumer's own acquisition rules (minimum file age, duplicate detection on name +
     * last-modified, and the filename pattern). Shown directly under Check for files, mirroring the FTP overwrite
     * limitation item's attention-coloured menu entry.
     */
    private static JMenuItem createTriggerNowLimitationsMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.TriggerNowLimitations"));
        item.setForeground(StudioUIUtils.getAttentionColor());
        item.addActionListener(event -> Messages.showWarningDialog(project,
                StudioBundle.message("message.TriggerNowLimitations"),
                StudioBundle.message("menu.TriggerNowLimitations").replace("...", "")));
        return item;
    }

    private static JMenuItem createShowTestFtpServerDetailsMenuItem(Project project, BasicElement element) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ShowTestFtpServerDetails"));
        item.addActionListener(new ShowTestFtpServerDetailsAction(project, element));
        return item;
    }

    private static JMenuItem createStopTestFtpServerMenuItem(Project project, BasicElement element) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.StopTestFtpServer"));
        item.addActionListener(new StopTestFtpServerAction(project, element));
        return item;
    }

    private static boolean hasFlowEventDebug(String pack) {
        try {
            return ComponentLibrary.getIkasanComponents(pack)
                    .values().stream().anyMatch(ComponentMeta::isFlowEventDebug);
        } catch (StudioBuildException unavailable) {
            return false;
        }
    }

    private static JMenuItem createDebugComponentMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.AddDebugToComponent"));
        item.addActionListener(new DebugComponentAction(project, ikasanBasicElement));
        return item;
    }

    private static JMenuItem createEditComponentMenuItem(Project project, BasicElement ikasanBasicElement) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.EditComponent"));
        item.addActionListener(new EditComponentAction(project, ikasanBasicElement));
        return item;
    }

    private static void addDecoratorMenuItem(JPopupMenu menu, Project project, FlowElement flowElement,
                                             DECORATOR_TYPE type, DECORATOR_POSITION position,
                                             String addLabelKey, String deleteLabelKey) {
        boolean present = flowElement.getDecorators() != null && flowElement.getDecorators().stream()
                .anyMatch(existing -> type.equals(existing.getType()) && position.equals(existing.getPosition()));
        menu.add(present
                ? removeDecoratorItem(project, StudioBundle.message(deleteLabelKey), flowElement, type, position)
                : createDecoratorItem(project, StudioBundle.message(addLabelKey), flowElement, type, position));
    }

    private static JMenuItem removeDecoratorItem(Project project, String label, BasicElement ikasanBasicElement, DECORATOR_TYPE decoratorType, DECORATOR_POSITION decoratorPosition) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(new DecoratorComponentAction(project, ikasanBasicElement, false, decoratorType, decoratorPosition));
        return item;
    }
    private static JMenuItem createDecoratorItem(Project project, String label, BasicElement ikasanBasicElement, DECORATOR_TYPE decoratorType, DECORATOR_POSITION decoratorPosition) {
        JMenuItem item = new JMenuItem(label);
        item.addActionListener(new DecoratorComponentAction(project, ikasanBasicElement, true, decoratorType, decoratorPosition));
        return item;
    }
    private static JMenuItem createHelpTextItem(Project project, BasicElement ikasanBasicElement, MouseEvent mouseEvent) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.DescribeComponent"));
        item.addActionListener(new PopupHelpAction(project, ikasanBasicElement, mouseEvent, false));
        return item;
    }

    private static JMenuItem createWebHelpTextItem(Project project, BasicElement ikasanBasicElement, MouseEvent mouseEvent) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.ComponentWebHelp"));
        item.addActionListener(new PopupHelpAction(project, ikasanBasicElement, mouseEvent, true));
        return item;
    }

    private static JMenuItem createSaveAsMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.SaveImage"));
        item.addActionListener(new SaveAction(project));
        return item;
    }

    private static JMenuItem createLoadMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("label.Load"));
        item.addActionListener(new ModelLoadAction(project));
        return item;
    }

    private static JMenuItem createLaunchBlueConsoleMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.BlueConsole"));
        item.addActionListener(new LaunchBlueAction(project));
        return item;
    }

    private static JMenuItem createLaunchH2MenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.LaunchH2"));
        item.addActionListener(new LaunchH2Action(project, item));
        return item;
    }

    /**
     * "Move Flow Up"/"Move Flow Down" - lets the user manually order flows exactly as they like (e.g. to sit a
     * JMS-connected pair adjacent to one another), rather than any automatic heuristic guessing on their
     * behalf. Only added when applicable: the first flow can only move down, the last only up.
     */
    private static void addMoveFlowMenuItemsIfApplicable(JPopupMenu menu, Project project, Flow flow) {
        Module ikasanModule = project.getService(UiContext.class).getIkasanModule();
        if (ikasanModule == null || ikasanModule.getFlows() == null) {
            return;
        }
        List<Flow> flows = ikasanModule.getFlows();
        int index = flows.indexOf(flow);
        if (index < 0) {
            return;
        }
        if (index > 0) {
            JMenuItem moveUpItem = new JMenuItem(StudioBundle.message("menu.MoveFlowUp"));
            moveUpItem.addActionListener(new MoveFlowAction(project, flow, true));
            menu.add(moveUpItem);
        }
        if (index < flows.size() - 1) {
            JMenuItem moveDownItem = new JMenuItem(StudioBundle.message("menu.MoveFlowDown"));
            moveDownItem.addActionListener(new MoveFlowAction(project, flow, false));
            menu.add(moveDownItem);
        }
    }

    private static JMenuItem createDebugMenuItem(Project project) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.DebugModuleToLogs"));
        item.addActionListener(new DebugAction(project));
        return item;
    }

    private static JMenuItem createNavigateToCode(Project project, BasicElement ikasanBasicElement, boolean jumpToLine) {
        JMenuItem item = new JMenuItem(StudioBundle.message("menu.JumpToCode"));
        item.addActionListener(new NavigateToCodeAction(project, ikasanBasicElement, jumpToLine));
        return item;
    }

    /**
     * Unlike "Jump to code", not every component has properties externalized into application.properties (only
     * ones with a propertyConfigFileLabel and a value ever appear there), so this item is only added when a
     * target was actually found for this component - see {@link AbstractViewHandlerIntellij#hasPropertiesNavigationTarget()}.
     */
    private static void addNavigateToPropertiesMenuItemIfAvailable(JPopupMenu menu, Project project, BasicElement ikasanBasicElement) {
        if (ComponentNavigationAvailability.forComponent(project, ikasanBasicElement).properties()) {
            JMenuItem item = new JMenuItem(StudioBundle.message("menu.JumpToProperties"));
            item.addActionListener(new NavigateToPropertiesAction(project, ikasanBasicElement));
            menu.add(item);
        }
    }
}
