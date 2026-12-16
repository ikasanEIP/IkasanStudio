package org.ikasan.studio.intellij.configuration;

import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.util.ui.UIUtil;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.generation.GenerationRequest;
import org.ikasan.studio.core.generator.ModelTemplate;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.model.analysis.HarnessOverrides;
import org.ikasan.studio.core.model.analysis.TestJmsHarnessLinks;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowElementFactory;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.project.GeneratedProjectSynchronizer;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.CreateTestJmsConsumerFlowAction;
import org.ikasan.studio.ui.component.canvas.CanvasPanel;
import org.ikasan.studio.ui.viewmodel.ViewHandlerCache;
import org.mockito.Mockito;

import static org.junit.Assert.assertNotEquals;

public class JmsReaderCreationHeavyTest extends HeavyPlatformTestCase {
    public void testReaderForDynamicQueueSurvivesModelSave() throws Exception {
        String version = TestFixtures.META_IKASAN_PACK_4_1_6;
        Flow flow = new Flow(version);
        flow.setName("Order Import Flow");
        FlowElement consumer = endpoint(version, flow, "Spring JMS Consumer", "Input");
        flow.setConsumer(consumer);
        FlowElement producer = endpoint(version, flow, "Spring JMS Producer", "Order Publisher");
        String destination = "dynamicQueues/orders.instrument.publisher";
        producer.setPropertyValue("destinationJndiName", destination);
        producer.setPropertyValue("configurationId", "orders-import-publisher");
        producer.setPropertyValue("connectionFactoryJndiPropertyProviderUrl", "vm://embedded-broker");
        producer.setPropertyValue("connectionFactoryJndiPropertyFactoryInitial", "org.apache.activemq.jndi.ActiveMQInitialContextFactory");
        flow.getFlowRoute().getFlowElements().add(producer);
        Module original = TestFixtures.getMyFirstModuleIkasanModule(version, new ArrayList<>(List.of(flow)));
        Module module = ComponentIO.validatePersistedModuleJson(ModelTemplate.create(original), "imported module", false);
        FlowElement owner = module.getFlows().get(0).getFlowRoute().getFlowElements().get(0);
        assertTrue(CreateTestJmsConsumerFlowAction.supports(owner));
        UiContext context = getProject().getService(UiContext.class);
        context.setViewHandlerFactory(new ViewHandlerCache(getProject()));
        context.setIkasanModule(module);
        CanvasPanel canvas = new CanvasPanel(getProject());
        Disposer.register(getTestRootDisposable(), canvas);
        assertTrue(HarnessOverrides.targets(module).isEmpty());
        JButton cog = UIUtil.uiTraverser(canvas).filter(JButton.class)
                .filter(button -> StudioBundle.message("harnessOverrides.manage").equals(button.getToolTipText())).first();
        assertNotNull(cog);
        assertTrue(cog.isVisible());
        assertTrue(cog.getParent().isVisible());
        assertEquals(1, UIUtil.uiTraverser(cog.getParent()).filter(JButton.class).filter(JButton::isVisible).size());
        GeneratedProjectSynchronizer synchronizer = Mockito.mock(GeneratedProjectSynchronizer.class);
        context.setPipsiIkasanModel(synchronizer);
        List<String> saves = new ArrayList<>();
        Mockito.doThrow(new IllegalStateException("Save rejected")).doAnswer(call -> {
            saves.add(ModelTemplate.create(module));
            return null;
        }).when(synchronizer).saveModelJsonToDisk();
        clickCreateReader();
        assertEquals(1, module.getFlows().size());
        assertTrue(TestJmsHarnessLinks.findLinks(module).isEmpty());
        Mockito.verify(synchronizer, Mockito.never()).asynchGenerateSourceFromModelJsonInstanceAndSaveToDisk(Mockito.any());
        clickCreateReader();
        assertEquals(1, saves.size());
        Mockito.verify(synchronizer).asynchGenerateSourceFromModelJsonInstanceAndSaveToDisk(GenerationRequest.full());
        Module saved = ComponentIO.validatePersistedModuleJson(saves.get(0), "module with reader", false);
        assertEquals(1, HarnessOverrides.targets(saved).size());
        TestJmsHarnessLinks.Link link = TestJmsHarnessLinks.findLinks(saved).get(0);
        assertNotNull(link.debugComponent());
        assertEquals("orders-import-publisher", link.ownerProducer().getPropertyValue("configurationId"));
        assertNotEquals("orders-import-publisher", link.harnessFlow().getConsumer().getPropertyValue("configurationId"));
        assertEquals(destination, link.ownerProducer().getPropertyValue("destinationJndiName"));
        assertNotEquals(destination, link.harnessFlow().getConsumer().getPropertyValue("destinationJndiName"));

        context.setIkasanModule(saved);
        HarnessOverridesDialog dialog = new HarnessOverridesDialog(getProject());
        try {
            JComponent content = dialog.createCenterPanel();
            assertNull(button(content, "menu.CreateTestJmsConsumerFlow"));
            assertEquals(1, UIUtil.uiTraverser(content).filter(JButton.class)
                    .filter(b -> StudioBundle.message("menu.SendTestMessage").equals(b.getText())).size());
            assertNotNull(UIUtil.uiTraverser(content).filter(JLabel.class).filter(label ->
                    StudioBundle.message("menu.TestJmsConsumerAlreadyExists").equals(label.getText())).first());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    private void clickCreateReader() {
        HarnessOverridesDialog dialog = new HarnessOverridesDialog(getProject());
        JComponent content = dialog.createCenterPanel();
        JButton send = button(content, "menu.SendTestMessage");
        assertNotNull(send);
        assertFalse(send.isEnabled());
        assertEquals(StudioBundle.message("harnessTools.debug"), send.getToolTipText());
        JButton reader = button(content, "menu.CreateTestJmsConsumerFlow");
        assertNotNull(reader);
        assertTrue(reader.isEnabled());
        assertTrue(reader.getAccessibleContext().getAccessibleName().contains("Order Publisher"));
        reader.doClick(0);
    }

    private static JButton button(JComponent content, String key) {
        return UIUtil.uiTraverser(content).filter(JButton.class)
                .filter(b -> StudioBundle.message(key).equals(b.getText())).first();
    }

    private static FlowElement endpoint(String version, Flow flow, String type, String name) throws Exception {
        FlowElement element = FlowElementFactory.createFlowElement(version,
                ComponentLibrary.getIkasanComponentByKeyMandatory(version, type), flow, flow.getFlowRoute(), name);
        element.defaultUnsetMandatoryProperties();
        return element;
    }
}
