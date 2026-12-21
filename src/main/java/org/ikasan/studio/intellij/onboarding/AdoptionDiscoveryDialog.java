package org.ikasan.studio.intellij.onboarding;

import com.intellij.openapi.project.Project;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import java.awt.Component;
import java.awt.Dimension;
import javax.swing.Action;
import javax.swing.JComponent;
import org.ikasan.studio.core.importer.IkasanRuntimeImport.ObservedComponent;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Builder;
import org.ikasan.studio.core.project.ExistingModuleAdoption.DiscoveredFlow;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Discovery;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Injection;
import org.ikasan.studio.intellij.project.ImportDialogWrapper;
import org.jetbrains.annotations.NotNull;

import static org.ikasan.studio.ui.StudioBundle.message;

/** An inspection has no apply action. Flow ownership review always checks the sources again. */
final class AdoptionDiscoveryDialog extends ImportDialogWrapper {
    private static final int MAX_DISPLAY_CHARS = 128 * 1024;
    private final String report;

    AdoptionDiscoveryDialog(Project project, Component parent, String report) {
        super(project, parent);
        this.report = report;
        setTitle(message("adoption.inspectTitle"));
        setOKButtonText(message("button.Close"));
        init();
    }

    @Override protected Action @NotNull [] createActions() { return new Action[] {getOKAction()}; }

    @Override protected JComponent createStudioContent() {
        JBTextArea text = new JBTextArea(report, 24, 84);
        text.getAccessibleContext().setAccessibleName(message("adoption.inspectTitle"));
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(true);
        text.setCaretPosition(0);
        JBScrollPane scroll = new JBScrollPane(text);
        scroll.setPreferredSize(JBUI.size(780, 510));
        scroll.setMinimumSize(new Dimension(0, 0));
        return scroll;
    }

    static String describe(Discovery discovery) {
        StringBuilder text = new StringBuilder(message("adoption.inventory", discovery.artifact())).append("\n");
        boolean runtime = discovery.runtimeModule() != null;
        text.append(runtime ? message("adoption.observed", discovery.runtimeModule(),
                discovery.ikasanVersion().isBlank() ? message("adoption.unknownVersion") : discovery.ikasanVersion())
                : message("adoption.sourceOnly"));
        for (String launcher : discovery.launchers()) text.append("\n").append(message("adoption.launcher", launcher));
        if (discovery.flows().isEmpty()) text.append("\n\n").append(message("adoption.noFlows"));
        for (DiscoveredFlow flow : discovery.flows()) {
            text.append("\n\n").append(flow.name()).append(" — ");
            if (runtime && flow.components().isEmpty()) text.append(message("adoption.notObserved")).append(" ");
            text.append(message(switch (flow.candidates().size()) {
                case 0 -> "adoption.noBuilder";
                case 1 -> "adoption.oneBuilder";
                default -> "adoption.multipleBuilders";
            }));
            for (Builder builder : flow.candidates()) {
                text.append("\n    ").append(builder.configuration()).append(".").append(builder.bean())
                        .append("()   ").append(builder.location());
            }
            for (ObservedComponent component : flow.components()) {
                text.append("\n    • ").append(component.name()).append("   ").append(component.type())
                        .append("   ").append(component.implementation());
            }
        }
        if (!discovery.injections().isEmpty()) text.append("\n\n").append(message("adoption.injections"));
        for (Injection injection : discovery.injections()) {
            text.append("\n    ").append(injection.type()).append(" ").append(injection.field()).append("   ")
                    .append(injection.location());
        }
        if (text.length() <= MAX_DISPLAY_CHARS) return text.toString();
        // Keep large metadata off the EDT. The CLI still emits the full inventory.
        int end = Math.max(0, text.lastIndexOf("\n", MAX_DISPLAY_CHARS));
        return message("adoption.largeInventory") + "\n\n" + text.substring(0, end);
    }
}
