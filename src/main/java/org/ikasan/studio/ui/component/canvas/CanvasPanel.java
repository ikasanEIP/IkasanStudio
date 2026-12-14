package org.ikasan.studio.ui.component.canvas;

import com.intellij.execution.RunManagerListener;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.openapi.application.ApplicationActivationListener;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.IconLoader;
import com.intellij.openapi.wm.IdeFrame;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.JBColor;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.FlowLayout;
import java.awt.event.ActionListener;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.geom.Arc2D;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.Set;
import javax.swing.*;
import javax.swing.text.DefaultCaret;
import org.ikasan.studio.intellij.configuration.ConfigurationSetDialog;
import org.ikasan.studio.intellij.configuration.HarnessOverridesDialog;
import org.ikasan.studio.intellij.execution.HarnessOverrideService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;
import org.ikasan.studio.intellij.execution.ModuleStartupDiagnostics;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.intellij.testing.FlowTestPropertiesBanner;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.*;
import org.ikasan.studio.ui.actions.HarnessControlActions.HarnessStatus;
import org.ikasan.studio.ui.component.properties.ComponentPropertiesPanel;
import org.ikasan.studio.ui.theme.ThemeAwareColors;
import org.jetbrains.annotations.NotNull;

@SuppressWarnings("rawtypes")
public class CanvasPanel extends JBPanel implements Disposable {
    private static final Icon H2_ICON = IconLoader.getIcon("/studio/icons/h2.svg", CanvasPanel.class);
    private static final Icon CONSOLE_ICON = IconLoader.getIcon("/studio/icons/console.svg", CanvasPanel.class);
    private static final Icon LOAD_ICON = IconLoader.getIcon("/studio/icons/load.svg", CanvasPanel.class);
    private static final Icon REGENERATE_ICON = IconLoader.getIcon("/studio/icons/regenerate-code.svg", CanvasPanel.class);

    private final LaunchH2Action h2Action;
    private final Project project;
    private boolean disposed;
    JButton h2Button = new JButton(StudioBundle.message("button.H2Start"), H2_ICON);
    JButton runModuleButton = new JButton(AllIcons.Actions.Execute);
    JButton debugModuleButton = new JButton(AllIcons.Actions.StartDebugger);
    JButton regenerateCodeButton = new JButton(REGENERATE_ICON);
    JButton stopModuleButton = new JButton(AllIcons.Actions.Suspend);
    // The icon the Run/Debug buttons swap to once that mode is already running - see setRunModuleState/
    // setDebugModuleState, which replicate IntelliJ's own toolbar "Restart" affordance here. Deliberately a
    // custom-painted icon rather than AllIcons.Actions.Restart: that platform icon bakes in a grey "stop"
    // square alongside its green arrow (see its own SVG source), which reads as mostly disabled-grey at
    // toolbar-button size. This project already hit and fixed the same class of problem for the canvas's flow
    // transport-control buttons - see FlowTransportAction's fixed-colour comment: a clickable control needs to
    // read as unambiguously coloured. RestartIcon paints itself straight from the button's own enabled state,
    // so it never depends on IconLoader's disabled-icon derivation of a baked two-tone icon.
    private static final Icon RESTART_ICON = new RestartIcon();
    private static final Icon RUNNING_HARNESS_ICON = harnessBadge(ThemeAwareColors.getSuccessColor());
    private static final Icon SHARED_HARNESS_ICON = harnessBadge(new JBColor(new Color(184, 116, 0), new Color(235, 180, 65)));
    private static Icon harnessBadge(Color color) { return new Icon() {
        @Override public int getIconWidth() { return AllIcons.Actions.Execute.getIconWidth(); }
        @Override public int getIconHeight() { return AllIcons.Actions.Execute.getIconHeight(); }
        @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
            AllIcons.Actions.Execute.paintIcon(component, graphics, x, y);
            Graphics2D copy = (Graphics2D) graphics.create();
            try {
                copy.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                int size = JBUI.scale(6);
                int left = x + getIconWidth() - size;
                copy.setColor(component.getBackground());
                copy.fillOval(left - JBUI.scale(1), y, size + JBUI.scale(2), size + JBUI.scale(2));
                copy.setColor(color);
                copy.fillOval(left, y + JBUI.scale(1), size, size);
            } finally {
                copy.dispose();
            }
        }
    }; }

    static void updateHarnessState(JButton start, JButton stop, List<String> running) {
        updateHarnessState(start, stop, new HarnessControlActions.HarnessStatus(running, List.of()));
    }

    static String harnessTitle(HarnessControlActions.HarnessStatus state) {
        return StudioBundle.message(!state.owned().isEmpty() ? "label.HarnessRunningHere"
                : !state.shared().isEmpty() ? "label.HarnessSharedOnly" : "label.HarnessStoppedHere");
    }

    static void updateHarnessState(JButton start, JButton stop, HarnessControlActions.HarnessStatus state) {
        stop.setIcon(AllIcons.Actions.Suspend);
        stop.setDisabledIcon(IconLoader.getDisabledIcon(AllIcons.Actions.Suspend));
        stop.setEnabled(!state.owned().isEmpty());
        List<String> running = state.available();
        boolean active = !running.isEmpty();
        start.setIcon(!state.owned().isEmpty() ? RUNNING_HARNESS_ICON : active ? SHARED_HARNESS_ICON : AllIcons.Actions.Execute);
        String status = active ? StudioBundle.message("tooltip.HarnessesRunning", String.join(", ", running)) : "";
        start.setToolTipText(StudioBundle.message("tooltip.StartHarnesses") + status);
        stop.setToolTipText((state.owned().isEmpty() ? StudioBundle.message("tooltip.NoOwnedHarnessesRunning")
                : StudioBundle.message("tooltip.StopHarnesses")) + status);
        start.getAccessibleContext().setAccessibleDescription(start.getToolTipText());
        stop.getAccessibleContext().setAccessibleDescription(stop.getToolTipText());
    }

    /** See the RESTART_ICON field comment for why this exists instead of AllIcons.Actions.Restart. */
    private static final class RestartIcon implements Icon {
        private static final int SIZE = 16;

        @Override
        public void paintIcon(Component component, Graphics g, int x, int y) {
            Graphics2D g2d = (Graphics2D) g.create();
            try {
                g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2d.translate(x, y);
                g2d.setColor(component.isEnabled() ? ThemeAwareColors.getSuccessColor() : ThemeAwareColors.getDisabledTextColor());
                g2d.setStroke(new BasicStroke(2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND));
                double cx = 8, cy = 8.5, radius = 5.2, startDeg = -50, extentDeg = 300;
                g2d.draw(new Arc2D.Double(cx - radius, cy - radius, radius * 2, radius * 2, startDeg, extentDeg, Arc2D.OPEN));

                // Arrowhead at the trailing end of the arc, pointing in the arc's direction of travel.
                double endRad = Math.toRadians(startDeg + extentDeg);
                double tipX = cx + radius * Math.cos(endRad);
                double tipY = cy - radius * Math.sin(endRad);
                double travelRad = endRad - Math.PI / 2;
                double back = 3.6, half = 2.4;
                double baseX = tipX - back * Math.cos(travelRad);
                double baseY = tipY + back * Math.sin(travelRad);
                double normal = travelRad + Math.PI / 2;
                Path2D.Double arrow = new Path2D.Double();
                arrow.moveTo(tipX, tipY);
                arrow.lineTo(baseX + half * Math.cos(normal), baseY - half * Math.sin(normal));
                arrow.lineTo(baseX - half * Math.cos(normal), baseY + half * Math.sin(normal));
                arrow.closePath();
                g2d.fill(arrow);
            } finally {
                g2d.dispose();
            }
        }

        @Override public int getIconWidth() { return SIZE; }
        @Override public int getIconHeight() { return SIZE; }
    }
    // Independent, always-enabled Start/Stop buttons rather than one context-sensitive toggle - see
    // HarnessControlActions javadoc for why (a toggle that infers "already running" can end up hiding the one
    // option - Stop - the developer actually needs, if that inference is wrong).
    JButton startHarnessButton = new JButton(AllIcons.Actions.Execute);
    JButton stopHarnessButton = new JButton(AllIcons.Actions.Suspend);
    private final JBPanel harnessGroupPanel;
    private final JBLabel harnessLabel = new JBLabel(StudioBundle.message("label.Harness"));
    private final Timer harnessRefreshTimer;
    private final EditorNotificationPanel startupBanner = new EditorNotificationPanel();
    private final JButton harnessOverridesButton = new JButton(AllIcons.General.GearPlain);
    private final DesignerCanvas designerCanvas;
    // These are the less commonly needed controls, gated behind the "Show advanced controls" setting (see
    // IkasanStudioSettings) rather than removed outright, since each is still a legitimate escape hatch:
    // H2 console and Blue console are secondary debugging aids, and Load is only for manually reloading
    // model.json from disk after an external change, which most users never need day to day.
    JButton loadModuleButton = new JButton(StudioBundle.message("label.Load"), LOAD_ICON);
    JButton consoleButton = new JButton(StudioBundle.message("label.Console"), CONSOLE_ICON);
    JTextArea canvasTextArea;
    public CanvasPanel(Project project) {
        super();
        this.project = project;
        designerCanvas = new DesignerCanvas(project);
        UiContext uiContext = project.getService(UiContext.class);
        uiContext.setDesignerCanvas(designerCanvas);

        @SuppressWarnings("rawtypes")
        JBPanel canvasHeaderButtonPanel = new JBPanel(new FlowLayout(FlowLayout.CENTER, JBUI.scale(6), JBUI.scale(4))) {
            @Override public Dimension getPreferredSize() {
                Dimension size = super.getPreferredSize();
                int available = CanvasPanel.this.getWidth();
                Component sidebar = ((BorderLayout) headerPanel.getLayout()).getLayoutComponent(BorderLayout.EAST);
                if (sidebar != null && sidebar.isVisible()) available -= sidebar.getPreferredSize().width;
                if (available > 0) {
                    size.height = toolbarHeight(this, available);
                }
                return size;
            }
        };
        addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent event) {
                headerPanel.revalidate();
            }
        });
        canvasHeaderButtonPanel.setBorder(null);

        setRunModuleState(false, false);
        setDebugModuleState(false, false);
        stopModuleButton.setEnabled(false);
        stopModuleButton.setDisabledIcon(IconLoader.getDisabledIcon(stopModuleButton.getIcon()));
        runModuleButton.getAccessibleContext().setAccessibleName(StudioBundle.message("button.RunModule"));
        debugModuleButton.getAccessibleContext().setAccessibleName(StudioBundle.message("button.DebugModule"));
        stopModuleButton.getAccessibleContext().setAccessibleName(StudioBundle.message("button.StopModule"));
        h2Action = new LaunchH2Action(project, h2Button);
        h2Action.listen(this);
        addButtonsToPanel(canvasHeaderButtonPanel, h2Button, h2Action, StudioBundle.message("h2.independent.hint"));

        // Harness is placed left of Module because a harness (e.g. the test FTP server) needs to be started
        // before the module that depends on it, matching the order the user actually has to click them in.
        HarnessControlActions harnessActions = new HarnessControlActions(project);
        harnessGroupPanel = new JBPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0));
        harnessGroupPanel.setBorder(BorderFactory.createCompoundBorder(
                JBUI.Borders.customLine(ThemeAwareColors.getBorderColor(), 0, 0, 0, 1),
                JBUI.Borders.emptyRight(4)));
        harnessGroupPanel.add(harnessLabel);
        compactIconButton(startHarnessButton);
        compactIconButton(stopHarnessButton);
        compactIconButton(harnessOverridesButton);
        addButtonsToPanel(harnessGroupPanel, startHarnessButton, harnessActions.startAction(), StudioBundle.message("tooltip.StartHarnesses"));
        addButtonsToPanel(harnessGroupPanel, stopHarnessButton, harnessActions.stopAction(), StudioBundle.message("tooltip.StopHarnesses"));
        startHarnessButton.getAccessibleContext().setAccessibleName(StudioBundle.message("accessible.StartHarnesses"));
        stopHarnessButton.getAccessibleContext().setAccessibleName(StudioBundle.message("accessible.StopHarnesses"));
        addButtonsToPanel(harnessGroupPanel, harnessOverridesButton, event ->
                HarnessOverridesDialog.show(project),
                StudioBundle.message("harnessOverrides.manage"));
        harnessOverridesButton.getAccessibleContext().setAccessibleName(StudioBundle.message("harnessOverrides.manage"));
        harnessGroupPanel.setVisible(harnessActions.isAvailable());
        canvasHeaderButtonPanel.add(harnessGroupPanel);

        JBPanel moduleGroupPanel = new JBPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0));
        moduleGroupPanel.add(new JBLabel(StudioBundle.message("label.Module")));
        moduleGroupPanel.add(configurationSetSelector());
        compactIconButton(runModuleButton);
        compactIconButton(debugModuleButton);
        compactIconButton(stopModuleButton);
        compactIconButton(regenerateCodeButton);
        addButtonsToPanel(moduleGroupPanel, runModuleButton, new LaunchApplicationAction(project), StudioBundle.message("tooltip.RunThisModuleUsingTheSelectedRunConfiguration"));
        addButtonsToPanel(moduleGroupPanel, debugModuleButton, new LaunchApplicationAction(project, true), StudioBundle.message("tooltip.DebugThisModuleUsingTheSelectedRunConfiguration"));
        addButtonsToPanel(moduleGroupPanel, stopModuleButton, new StopApplicationAction(project), StudioBundle.message("tooltip.StopModule"));
        regenerateCodeButton.getAccessibleContext().setAccessibleName(StudioBundle.message("button.RegenerateCode"));
        regenerateCodeButton.setDisabledIcon(IconLoader.getDisabledIcon(REGENERATE_ICON));
        addButtonsToPanel(moduleGroupPanel, regenerateCodeButton, new ModelRebuildAction(project),
                StudioBundle.message("tooltip.RegenerateTheCodeFromTheInMemoryModuleDefinition"));
        canvasHeaderButtonPanel.add(moduleGroupPanel);

        addButtonsToPanel(canvasHeaderButtonPanel, consoleButton, new LaunchBlueAction(project), StudioBundle.message("tooltip.AfterModuleStartupCompletesOpenBlueConsole"));
        addButtonsToPanel(canvasHeaderButtonPanel, loadModuleButton, new ModelLoadAction(project), StudioBundle.message("tooltip.LoadTheModuleFromDisk"));
        refreshAdvancedControlsVisibility();

        // This may be redundant now we have Intellij Messaging
        canvasTextArea = new JBTextArea();
        uiContext.setCanvasTextArea(canvasTextArea);
        canvasTextArea.setLineWrap(true);
        canvasTextArea.setWrapStyleWord(true);
        add(canvasTextArea, BorderLayout.SOUTH);

        setLayout(new BorderLayout());
        headerPanel.add(canvasHeaderButtonPanel, BorderLayout.CENTER);
        testPropertiesBanner = new FlowTestPropertiesBanner(project);
        JPanel top = new JPanel(new BorderLayout());
        top.add(headerPanel, BorderLayout.NORTH);
        startupBanner.icon(AllIcons.General.Error);
        startupBanner.createActionLabel(StudioBundle.message("startup.output"), () ->
                project.getService(ModuleStartupDiagnostics.class).showOutput());
        startupBanner.setVisible(false);
        JPanel banners = new JPanel();
        banners.setLayout(new BoxLayout(banners, BoxLayout.Y_AXIS));
        banners.add(startupBanner);
        banners.add(testPropertiesBanner);
        top.add(banners, BorderLayout.SOUTH);
        add(top, BorderLayout.NORTH);
        installToolbarContextMenu(headerPanel, new DefaultActionGroup(new AdvancedControlsAction()));

        JBScrollPane canvasScrollPane = new JBScrollPane();
        canvasScrollPane.setBorder(JBUI.Borders.empty());
        canvasScrollPane.getViewport().add(designerCanvas);
        canvasScrollPane.getVerticalScrollBar().setUnitIncrement(16);

        add(canvasScrollPane, BorderLayout.CENTER);

        harnessRefreshTimer = new Timer(1000, event -> refreshHarnessGroupVisibility(harnessActions));
        harnessRefreshTimer.setRepeats(true);
        harnessRefreshTimer.start();

        ApplicationManager.getApplication().getMessageBus().connect(this).subscribe(
                ApplicationActivationListener.TOPIC,
                new ApplicationActivationListener() {
                    // Deliberately not @NotNull-annotated: this project avoids @NotNull (see CLAUDE.md)
                    // because the IntelliJ Gradle plugin instruments it with a runtime assertion that
                    // would surface as an uncaught plugin exception rather than failing gracefully.
                    @SuppressWarnings("NullableProblems")
                    @Override
                    public void applicationActivated(IdeFrame ideFrame) {
                        designerCanvas.notifyApplicationReactivated();
                    }
                });
    }

    private record ConfigurationSetOption(String name, String label) {
        @Override public String toString() { return label; }
    }

    private JComponent configurationSetSelector() {
        IkasanRunConfigurationService service = project.getService(IkasanRunConfigurationService.class);
        ComboBox<ConfigurationSetOption> selector = new ComboBox<>();
        String label = StudioBundle.message("configurationSet.selector");
        selector.getAccessibleContext().setAccessibleName(label);
        selector.setToolTipText(label);
        selector.setPrototypeDisplayValue(new ConfigurationSetOption(null,
                StudioBundle.message("configurationSet.defaults")));
        JButton edit = new JButton();
        compactIconButton(edit);
        edit.addActionListener(event -> {
            if (selector.getSelectedItem() instanceof ConfigurationSetOption option) {
                ConfigurationSetDialog.showForProject(project, option.name());
            }
        });
        Runnable updateEditButton = () -> {
            boolean editing = selector.getSelectedItem() instanceof ConfigurationSetOption option && option.name() != null;
            edit.setIcon(editing ? AllIcons.Actions.Edit : AllIcons.General.Add);
            String actionLabel = StudioBundle.message(editing ? "configurationSet.edit" : "configurationSet.create");
            edit.setToolTipText(actionLabel);
            edit.getAccessibleContext().setAccessibleName(actionLabel);
        };
        JPanel controls = new JPanel(new BorderLayout(JBUI.scale(2), 0));
        controls.setOpaque(false);
        controls.add(selector, BorderLayout.CENTER);
        controls.add(edit, BorderLayout.EAST);
        ActionListener select = event -> {
            if (selector.getSelectedItem() instanceof ConfigurationSetOption option) {
                updateEditButton.run();
                service.selectConfigurationSet(option.name());
            }
        };
        Runnable refresh = () -> {
            List<ConfigurationSet> sets = service.configurationSets();
            String selected = service.selectedConfigurationSetName();
            DefaultComboBoxModel<ConfigurationSetOption> model = new DefaultComboBoxModel<>();
            model.addElement(new ConfigurationSetOption(null, StudioBundle.message("configurationSet.defaults")));
            for (ConfigurationSet set : sets) {
                ConfigurationSetOption option = new ConfigurationSetOption(set.name(), set.name());
                model.addElement(option);
                if (set.name().equals(selected)) model.setSelectedItem(option);
            }
            selector.removeActionListener(select);
            selector.setModel(model);
            selector.setEnabled(!sets.isEmpty());
            headerPanel.revalidate();
            headerPanel.repaint();
            updateEditButton.run();
            selector.addActionListener(select);
        };
        project.getMessageBus().connect(this).subscribe(RunManagerListener.TOPIC, new RunManagerListener() {
            private void refreshLater() {
                ApplicationManager.getApplication().invokeLater(refresh,
                        ignored -> project.isDisposed() || disposed);
            }

            @Override public void runConfigurationAdded(@NotNull RunnerAndConfigurationSettings settings) { refreshLater(); }
            @Override public void runConfigurationRemoved(@NotNull RunnerAndConfigurationSettings settings) { refreshLater(); }
            @Override public void runConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings) { refreshLater(); }
            @Override public void runConfigurationSelected(RunnerAndConfigurationSettings settings) { refreshLater(); }
        });
        refresh.run();
        return controls;
    }

    private final FlowTestPropertiesBanner testPropertiesBanner;

    public void refreshTestPropertyWarning() {
        if (testPropertiesBanner != null) testPropertiesBanner.requestCheck();
    }

    static int toolbarHeight(Container toolbar, int availableWidth) {
        FlowLayout layout = (FlowLayout) toolbar.getLayout();
        Insets insets = toolbar.getInsets();
        int horizontalGap = layout.getHgap();
        int verticalGap = layout.getVgap();
        int rowLimit = availableWidth - insets.left - insets.right - 2 * horizontalGap;
        int height = insets.top + insets.bottom + 2 * verticalGap;
        int rowWidth = 0;
        int rowHeight = 0;
        for (Component component : toolbar.getComponents()) {
            if (!component.isVisible()) continue;
            Dimension size = component.getPreferredSize();
            if (rowWidth > 0 && rowWidth + size.width > rowLimit) {
                height += rowHeight + verticalGap;
                rowWidth = 0;
                rowHeight = 0;
            }
            rowWidth += size.width + horizontalGap;
            rowHeight = Math.max(rowHeight, size.height);
        }
        return height + rowHeight;
    }

    private final JPanel headerPanel = new JPanel(new BorderLayout());

    public void setSidebarToggle(JButton button) {
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        controls.add(button);
        headerPanel.add(controls, BorderLayout.EAST);
        installToolbarContextMenu(controls, new DefaultActionGroup(new AdvancedControlsAction()));
    }

    @SuppressWarnings("rawtypes")
    private void addButtonsToPanel(JBPanel canvasHeaderButtonPanel, JButton newButton, ActionListener al, String tooltip) {
        newButton.addActionListener(al);
        newButton.setToolTipText(tooltip);
        canvasHeaderButtonPanel.add(newButton);
    }

    private static void compactIconButton(JButton button) {
        button.setMargin(JBUI.emptyInsets());
        button.setPreferredSize(JBUI.size(28, 28));
    }

    /**
     * The harness group's own Start/Stop buttons are deliberately always enabled (see HarnessControlActions) -
     * refresh visibility and cached running indicators without changing the available actions.
     */
    private void refreshHarnessGroupVisibility(HarnessControlActions harnessActions) {
        if (project.isDisposed()) return;
        ModuleStartupDiagnostics diagnostics = project.getService(ModuleStartupDiagnostics.class);
        String startupProblem = diagnostics.message();
        startupBanner.setText(diagnostics.bannerMessage());
        startupBanner.setToolTipText(startupProblem);
        startupBanner.setVisible(startupProblem != null);
        HarnessOverrideService overrides = project.getService(HarnessOverrideService.class);
        if (overrides != null) {
            Set<String> selected = overrides.nextSelection();
            String next = overrides.describe(selected);
            String active = overrides.describe(overrides.activeSelection());
            String summary = overrides.hasRunningLaunches()
                    ? StudioBundle.message("harnessOverrides.runningSummary", overrides.activeSelection().size(), selected.size())
                    : StudioBundle.message("harnessOverrides.summary", selected.size());
            harnessOverridesButton.setToolTipText(summary + " " + StudioBundle.message("harnessOverrides.summaryHelp",
                    next.isEmpty() ? StudioBundle.message("harnessOverrides.none") : next,
                    active.isEmpty() ? StudioBundle.message("harnessOverrides.none") : active));
            harnessOverridesButton.getAccessibleContext().setAccessibleName(harnessOverridesButton.getToolTipText());
            harnessOverridesButton.setVisible(!overrides.targets().isEmpty());
            ComponentPropertiesPanel properties = project.getService(UiContext.class).getPropertiesPanel();
            if (properties != null) properties.refreshHarnessOverrideStatus();
        }
        HarnessStatus harnessState = harnessActions.status();
        updateHarnessState(startHarnessButton, stopHarnessButton, harnessState);
        String harnessStatus = harnessTitle(harnessState);
        if (!harnessStatus.equals(harnessLabel.getText())) {
            harnessLabel.setText(harnessStatus);
            headerPanel.revalidate();
        }
        boolean hasServerControls = harnessActions.isAvailable();
        startHarnessButton.setVisible(hasServerControls);
        stopHarnessButton.setVisible(hasServerControls);
        boolean available = hasServerControls || overrides != null && !overrides.targets().isEmpty();
        if (harnessGroupPanel.isVisible() != available) {
            harnessGroupPanel.setVisible(available);
            harnessGroupPanel.getParent().revalidate();
            harnessGroupPanel.getParent().repaint();
        }
    }

    @Override
    public void dispose() {
        disposed = true;
        harnessRefreshTimer.stop();
        Disposer.dispose(testPropertiesBanner);
        designerCanvas.disposeCanvas();
        if (canvasTextArea.getCaret() instanceof DefaultCaret caret) {
            caret.setBlinkRate(0);
        }
    }

    /**
     * There are conditions where starting H2 is not appropriate
     * @param flag, if true will enable the button, otherwise disable it.
     */
    public void disableH2Button(boolean flag) {
        h2Action.refreshPresentation(flag);
    }

    /**
     * The Run module button is enabled either when the canvas has a complete, valid flow and nothing is
     * currently running, or when a plain (non-debug) run is the one currently active - in which case it swaps
     * to the "Restart" icon/tooltip, mirroring IntelliJ's own Run toolbar button once its configuration is
     * already running (clicking it then stops and reruns - see LaunchApplicationAction).
     * @param enabled whether the button should be enabled at all
     * @param running true if a plain run is the mode currently active, false for the normal "not yet started" look
     */
    public void setRunModuleState(boolean enabled, boolean running) {
        runModuleButton.setEnabled(enabled);
        if (running) {
            // RESTART_ICON paints itself from the button's own isEnabled() at paint time (see its class
            // comment), so the same instance covers both the icon and disabledIcon slots correctly.
            runModuleButton.setIcon(RESTART_ICON);
            runModuleButton.setDisabledIcon(RESTART_ICON);
        } else {
            runModuleButton.setIcon(AllIcons.Actions.Execute);
            runModuleButton.setDisabledIcon(IconLoader.getDisabledIcon(AllIcons.Actions.Execute));
        }
        runModuleButton.setToolTipText(running
                ? StudioBundle.message("tooltip.RestartThisModuleUsingTheSelectedRunConfiguration")
                : StudioBundle.message("tooltip.RunThisModuleUsingTheSelectedRunConfiguration"));
    }

    /**
     * The Debug module button's counterpart to {@link #setRunModuleState} - swaps to "Restart" once a debug
     * session is the mode currently active.
     * @param enabled whether the button should be enabled at all
     * @param running true if a debug session is the mode currently active, false for the normal "not yet started" look
     */
    public void setDebugModuleState(boolean enabled, boolean running) {
        debugModuleButton.setEnabled(enabled);
        if (running) {
            debugModuleButton.setIcon(RESTART_ICON);
            debugModuleButton.setDisabledIcon(RESTART_ICON);
        } else {
            debugModuleButton.setIcon(AllIcons.Actions.StartDebugger);
            debugModuleButton.setDisabledIcon(IconLoader.getDisabledIcon(AllIcons.Actions.StartDebugger));
        }
        debugModuleButton.setToolTipText(running
                ? StudioBundle.message("tooltip.RestartThisModuleInDebugModeUsingTheSelectedRunConfiguration")
                : StudioBundle.message("tooltip.DebugThisModuleUsingTheSelectedRunConfiguration"));
    }

    public void setStopModuleEnabled(boolean flag) {
        stopModuleButton.setEnabled(flag);
    }

    // Install on the buttons and group panels too: Swing mouse events do not bubble to the header.
    private static void installToolbarContextMenu(JComponent component, DefaultActionGroup actions) {
        PopupHandler.installPopupMenu(component, actions, "IkasanStudio.ToolbarContextMenu");
        for (Component child : component.getComponents()) {
            if (child instanceof JComponent swingChild) installToolbarContextMenu(swingChild, actions);
        }
    }

    private static final class AdvancedControlsAction extends ToggleAction implements DumbAware {
        private AdvancedControlsAction() {
            super(StudioBundle.message("checkbox.ShowAdvancedControls"));
        }

        @Override public @NotNull ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.EDT; }

        @Override public boolean isSelected(@NotNull AnActionEvent event) {
            return IkasanStudioSettings.isShowAdvancedControlsEnabled();
        }

        @Override public void setSelected(@NotNull AnActionEvent event, boolean selected) {
            IkasanStudioSettings.setShowAdvancedControls(selected);
            for (Project project : ProjectManager.getInstance().getOpenProjects()) {
                if (project.isDisposed()) continue;
                UiContext context = project.getService(UiContext.class);
                if (context != null && context.getCanvasPanel() != null) {
                    context.getCanvasPanel().refreshAdvancedControlsVisibility();
                }
            }
        }
    }

    /**
     * Re-applies the "Show advanced controls" setting to whichever controls it currently gates (H2 start,
     * Console and Load). Called once at construction and again from IkasanStudioSettingsConfigurable when
     * the user changes the setting on an already-open canvas.
     */
    public void refreshAdvancedControlsVisibility() {
        boolean showAdvancedControls = IkasanStudioSettings.isShowAdvancedControlsEnabled();
        h2Button.setVisible(showAdvancedControls);
        consoleButton.setVisible(showAdvancedControls);
        loadModuleButton.setVisible(showAdvancedControls);
        headerPanel.revalidate();
        headerPanel.repaint();
    }
}
