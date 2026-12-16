package org.ikasan.studio.intellij.configuration;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.execution.application.ApplicationConfigurationType;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.TestDialog;
import com.intellij.openapi.ui.TestDialogManager;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.model.analysis.HarnessOverrides;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.intellij.execution.HarnessOverrideService;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;

public class HarnessOverridesDialogHeavyTest extends HeavyPlatformTestCase {
    private ApplicationConfiguration selectConfiguration() {
        RunManager manager = RunManager.getInstance(getProject());
        RunnerAndConfigurationSettings settings = manager.createConfiguration("Harness dialog",
                ApplicationConfigurationType.getInstance().getConfigurationFactories()[0]);
        ApplicationConfiguration app = (ApplicationConfiguration) settings.getConfiguration();
        app.setMainClassName("org.ikasan.studio.boot.Application");
        manager.addConfiguration(settings);
        manager.setSelectedConfiguration(settings);
        return app;
    }

    public void testDialogFitsSmallListsAndCapsLongLists() throws Exception {
        selectConfiguration();
        int smallHeight = panelHeight(1);
        int largeHeight = panelHeight(40);
        assertTrue("A short list should fit its contents", smallHeight < JBUI.scale(300));
        assertTrue("Additional rows should grow the dialog", largeHeight > smallHeight);
        assertTrue("Long lists should scroll within a bounded dialog", largeHeight < JBUI.scale(550));
    }

    public void testTestsExplainUnsupportedProducersAndProtectPendingOverrides() throws Exception {
        ApplicationConfiguration app = selectConfiguration();
        String version = TestFixtures.META_IKASAN_PACK_4_1_6;
        FlowElement mail = TestFixtures.getEmailProducer(version);
        FlowElement local = TestFixtures.getJmsProducer(version);
        local.setPropertyValue("connectionFactoryJndiPropertyFactoryInitial", "org.apache.activemq.jndi.ActiveMQInitialContextFactory");
        local.setPropertyValue("connectionFactoryJndiPropertyProviderUrl", "vm://embedded");
        List<Flow> flows = new ArrayList<>();
        for (FlowElement producer : List.of(mail, local, TestFixtures.getJmsProducer(version), TestFixtures.getGenericProducer(version))) {
            Flow flow = new Flow(version);
            flow.setName("Orders " + flows.size());
            producer.setContainingFlow(flow);
            producer.setContainingFlowRoute(flow.getFlowRoute());
            flow.getFlowRoute().getFlowElements().add(producer);
            flows.add(flow);
        }
        getProject().getService(UiContext.class).setIkasanModule(TestFixtures.getMyFirstModuleIkasanModule(version, flows));
        HarnessOverridesDialog dialog = new HarnessOverridesDialog(getProject());
        TestDialog previous = TestDialogManager.setTestDialog(message -> {
            assertEquals(StudioBundle.message("harnessTools.pending"), message);
            return Messages.CANCEL;
        });
        try {
            JComponent content = dialog.createCenterPanel();
            List<String> labels = UIUtil.uiTraverser(content).filter(JLabel.class).map(JLabel::getText).toList();
            assertContainsElements(labels, StudioBundle.message("harnessTools.requiresActiveMq"),
                    StudioBundle.message("harnessTools.customProducer"));
            List<JButton> create = UIUtil.uiTraverser(content).filter(JButton.class)
                    .filter(b -> StudioBundle.message("menu.CreateTestJmsConsumerFlow").equals(b.getText())).toList();
            assertEquals(1, create.size());
            JCheckBox choice = UIUtil.uiTraverser(content).filter(JCheckBox.class).first();
            assertNotNull(choice);
            choice.setSelected(true);
            create.get(0).doClick(0);
            assertTrue(choice.isSelected());
            assertNull(HarnessOverrideService.explicitSelection(app.getVMParameters()));
            assertEquals(4, flows.size());
            dialog.doOKAction();
            assertEquals(Set.of(HarnessOverrides.id(mail)), HarnessOverrideService.explicitSelection(app.getVMParameters()));
        } finally {
            TestDialogManager.setTestDialog(previous);
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    private int panelHeight(int components) throws Exception {
        Flow flow = new Flow("V4.1.6");
        flow.setName("Orders");
        for (int index = 0; index < components; index++) {
            FlowElement producer = TestFixtures.getEmailProducer("V4.1.6");
            producer.setComponentName("Email " + index);
            producer.setContainingFlow(flow);
            producer.setContainingFlowRoute(flow.getFlowRoute());
            flow.getFlowRoute().getFlowElements().add(producer);
        }
        getProject().getService(UiContext.class).setIkasanModule(
                TestFixtures.getMyFirstModuleIkasanModule("V4.1.6", new ArrayList<>(List.of(flow))));
        HarnessOverridesDialog dialog = new HarnessOverridesDialog(getProject());
        try {
            JComponent content = dialog.createCenterPanel();
            assertNotNull(content);
            return content.getPreferredSize().height;
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }
}
