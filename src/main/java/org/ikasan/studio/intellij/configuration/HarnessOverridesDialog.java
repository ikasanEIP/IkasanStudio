package org.ikasan.studio.intellij.configuration;

import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.panels.VerticalLayout;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.event.ActionEvent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.swing.Action;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import org.ikasan.studio.core.model.analysis.HarnessOverrides.Target;
import org.ikasan.studio.core.model.analysis.JmsFlowConnections;
import org.ikasan.studio.core.model.analysis.TestJmsHarnessLinks;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.execution.HarnessOverrideService;
import org.ikasan.studio.intellij.execution.IkasanDebugSessionService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.project.ImportDialogWrapper;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.ComponentTestTool;
import org.ikasan.studio.ui.component.ScrollableGridbagPanel;
import org.jetbrains.annotations.NotNull;

/** Launch overrides are optional. Component tests are also available before the first launch. */
public final class HarnessOverridesDialog extends ImportDialogWrapper {
    private final Project project;
    private final ApplicationConfiguration configuration;
    private final List<Target> targets;
    private final Set<String> initialSelection;
    private final Map<String, JBCheckBox> choices = new LinkedHashMap<>();

    HarnessOverridesDialog(Project project) {
        super(project, project.getService(UiContext.class).getDesignerCanvas());
        this.project = project;
        HarnessOverrideService service = project.getService(HarnessOverrideService.class);
        targets = service.targets();
        configuration = service.selectedConfiguration();
        initialSelection = configuration == null || targets.isEmpty() ? Set.of() : service.selection(configuration);
        setTitle(StudioBundle.message("harnessTools.title"));
        if (canApply()) setOKButtonText(StudioBundle.message("harnessOverrides.apply"));
        else setCancelButtonText(StudioBundle.message("button.Close"));
        init();
    }

    private boolean canApply() {
        return configuration != null && !targets.isEmpty();
    }

    @Override protected Action @NotNull [] createActions() {
        return canApply() ? super.createActions() : new Action[]{getCancelAction()};
    }

    public static void show(Project project) {
        HarnessOverrideService service = project.getService(HarnessOverrideService.class);
        if (service.selectedConfiguration() == null && !service.targets().isEmpty()) {
            project.getService(IkasanRunConfigurationService.class)
                    .prepareEnvironments(List.of(""), ready -> {
                        if (!project.isDisposed()) new HarnessOverridesDialog(project).show();
                    });
        } else new HarnessOverridesDialog(project).show();
    }

    @Override protected JComponent createStudioContent() {
        JPanel rows = new JPanel(new VerticalLayout(JBUI.scale(6), VerticalLayout.FILL));
        rows.setBorder(JBUI.Borders.empty(8));
        if (!targets.isEmpty()) {
            rows.add(new TitledSeparator(StudioBundle.message("harnessOverrides.title")));
            if (configuration == null) {
                rows.add(help(StudioBundle.message("harnessOverrides.noConfiguration")));
            } else {
                if (targets.stream().anyMatch(target -> !"JMS".equals(target.kind()))) {
                    rows.add(help(StudioBundle.message("harnessOverrides.help")));
                }
                if (targets.stream().anyMatch(target -> "JMS".equals(target.kind()))) {
                    rows.add(help(StudioBundle.message("harnessTools.jmsOverrideHelp")));
                }
            }
        }
        for (Target target : targets) {
            JBCheckBox choice = new JBCheckBox(target.label(), initialSelection.contains(target.id()));
            choice.setToolTipText(StudioBundle.message("harnessOverrides.toggleHelp"));
            choice.setEnabled(configuration != null);
            choices.put(target.id(), choice);
            rows.add(choice);
        }
        addTests(rows, project.getService(UiContext.class).getIkasanModule());
        if (rows.getComponentCount() == 0) rows.add(help(StudioBundle.message("harnessTools.empty")));
        JBScrollPane scroll = new JBScrollPane(new ScrollableGridbagPanel(rows));
        int borderHeight = scroll.getInsets().top + scroll.getInsets().bottom;
        scroll.setPreferredSize(new Dimension(JBUI.scale(650),
                Math.min(rows.getPreferredSize().height + borderHeight, JBUI.scale(410))));
        scroll.setMinimumSize(new Dimension(0, 0));
        return scroll;
    }

    private static JBLabel help(String text) {
        return new JBLabel("<html><body style='width: " + JBUI.scale(590) + "px'>"
                + StringUtil.escapeXmlEntities(text) + "</body></html>");
    }

    private void addTests(JPanel rows, Module module) {
        if (module == null || module.getFlows() == null) return;
        boolean debugging = project.getService(IkasanDebugSessionService.class).isDebugModuleRunning();
        List<TestJmsHarnessLinks.Link> links = TestJmsHarnessLinks.findLinks(module);
        JPanel tests = new JPanel(new VerticalLayout(JBUI.scale(4), VerticalLayout.FILL));
        boolean needsDebug = false;
        boolean offersReader = false;
        for (Flow flow : module.getFlows()) {
            if (ComponentTestTool.isReader(flow)) continue;
            for (FlowElement element : flow.ftlGetConsumerAndFlowElements()) {
                String name = flow.getIdentity() + " / " + element.getIdentity();
                Box tools = Box.createHorizontalBox();
                ComponentTestTool consumer = ComponentTestTool.consumerTool(element);
                if (consumer != null) {
                    tools.add(button(consumer, element, name, debugging));
                    needsDebug |= !debugging;
                }
                if (ComponentTestTool.supportsScan(element)) {
                    tools.add(button(ComponentTestTool.SCAN, element, name, debugging));
                    needsDebug |= !debugging;
                }
                if (JmsFlowConnections.isJmsProducer(element)) {
                    if (links.stream().anyMatch(link -> link.ownerProducer() == element)) {
                        tools.add(new JBLabel(StudioBundle.message("menu.TestJmsConsumerAlreadyExists")));
                    } else if (ComponentTestTool.supportsReader(element)) {
                        tools.add(button(ComponentTestTool.CREATE_READER, element, name, true));
                        offersReader = true;
                    } else {
                        tools.add(new JBLabel(StudioBundle.message("harnessTools.requiresActiveMq")));
                    }
                } else if (element.getComponentMeta().isProducer() && element.getComponentMeta().isGeneric()) {
                    tools.add(new JBLabel(StudioBundle.message("harnessTools.customProducer")));
                }
                if (tools.getComponentCount() == 0) continue;
                JPanel row = new JPanel(new BorderLayout(JBUI.scale(8), 0));
                JBLabel label = new JBLabel(name);
                label.setToolTipText(name);
                row.add(label, BorderLayout.CENTER);
                row.add(tools, BorderLayout.EAST);
                tests.add(row);
            }
        }
        if (tests.getComponentCount() == 0) return;
        rows.add(new TitledSeparator(StudioBundle.message("harnessTools.tests")));
        if (needsDebug) rows.add(help(StudioBundle.message("harnessTools.debug")));
        if (offersReader) rows.add(help(StudioBundle.message("harnessTools.diversion")));
        rows.add(tests);
    }

    private JButton button(ComponentTestTool tool, FlowElement element, String name, boolean enabled) {
        JButton button = new JButton(tool.label());
        button.setEnabled(enabled);
        button.getAccessibleContext().setAccessibleName(name + " — " + button.getText());
        if (!enabled) button.setToolTipText(StudioBundle.message("harnessTools.debug"));
        button.addActionListener(event -> runTest(tool, element, event));
        return button;
    }

    private void runTest(ComponentTestTool tool, FlowElement element, ActionEvent event) {
        // Component actions may open their own dialog or regenerate the module. Resolve pending
        // edits before handing control back to the canvas, leaving unchanged launch defaults alone.
        boolean edited = choices.entrySet().stream().anyMatch(entry ->
                entry.getValue().isSelected() != initialSelection.contains(entry.getKey()));
        if (edited) {
            if (Messages.showOkCancelDialog((Component) event.getSource(), StudioBundle.message("harnessTools.pending"),
                    tool.label(), StudioBundle.message("harnessOverrides.apply"), Messages.getCancelButton(),
                    Messages.getQuestionIcon()) != Messages.OK) return;
            doOKAction();
        } else {
            doCancelAction();
        }
        tool.action(project, element).actionPerformed(event);
    }

    @Override protected void doOKAction() {
        if (!canApply()) return;
        Set<String> selected = choices.entrySet().stream().filter(e -> e.getValue().isSelected()).map(Map.Entry::getKey)
                .collect(Collectors.toSet());
        project.getService(HarnessOverrideService.class).saveSelection(configuration, selected);
        super.doOKAction();
    }
}
