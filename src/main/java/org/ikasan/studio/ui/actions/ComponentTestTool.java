package org.ikasan.studio.ui.actions;

import com.intellij.openapi.project.Project;
import java.awt.event.ActionListener;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.analysis.JmsFlowConnections;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.viewmodel.IkasanFlowRouteViewHandler;

/** Component actions shared by the canvas menus and the Harness cog. */
public enum ComponentTestTool {
    SEND("menu.SendTestMessage"),
    SELECT_FILES("menu.TestWithSelectedFiles"),
    TRIGGER("menu.TriggerScheduledConsumer"),
    SCAN("menu.TriggerLocalFileScan"),
    CREATE_READER("menu.CreateTestJmsConsumerFlow");

    private final String labelKey;

    ComponentTestTool(String labelKey) {
        this.labelKey = labelKey;
    }

    public String label() {
        return StudioBundle.message(labelKey);
    }

    public ActionListener action(Project project, FlowElement element) {
        return switch (this) {
            case SEND, SELECT_FILES -> new SendTestMessageAction(project, element);
            case TRIGGER, SCAN -> new TriggerScheduledConsumerAction(project, element);
            case CREATE_READER -> new CreateTestJmsConsumerFlowAction(project, element);
        };
    }

    public static ComponentTestTool consumerTool(FlowElement element) {
        ComponentMeta meta = element.getComponentMeta();
        if (!meta.supportsSendTestMessage()) return null;
        if (IkasanFlowRouteViewHandler.usesTriggerBadge(element)) return TRIGGER;
        return meta.isLocalFileConsumer() ? SELECT_FILES : SEND;
    }

    public static boolean supportsScan(FlowElement element) {
        ComponentMeta meta = element.getComponentMeta();
        return meta.isTimeEventConsumer() && (meta.isLocalFileConsumer()
                || ComponentMeta.FILE_TRANSFER_TEST_PAYLOAD_ADAPTER.equals(meta.getTestPayloadAdapter()));
    }

    public static boolean supportsReader(FlowElement element) {
        return JmsFlowConnections.isJmsProducer(element) && CreateTestJmsConsumerFlowAction.supports(element);
    }

    public static boolean isReader(Flow flow) {
        return !flow.getPropertyValueAsString("testHarnessOwner").isBlank();
    }

    /** Discovery is independent of the running process, selected configuration and installed readers. */
    public static boolean hasTests(Module module) {
        if (module == null || module.getFlows() == null) return false;
        for (Flow flow : module.getFlows()) {
            if (isReader(flow)) continue;
            for (FlowElement element : flow.ftlGetConsumerAndFlowElements()) {
                if (consumerTool(element) != null || supportsScan(element) || supportsReader(element)) return true;
            }
        }
        return false;
    }
}
