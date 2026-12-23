package org.ikasan.studio.ui.component.canvas;

import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.UIUtil;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.event.MouseEvent;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import javax.swing.JFormattedTextField;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JTextArea;
import javax.swing.UIManager;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.ikasan.instance.BasicElement;
import org.ikasan.studio.core.model.ikasan.instance.ExceptionResolver;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowRoute;
import org.ikasan.studio.core.model.ikasan.instance.IkasanComponent;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_POSITION;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_TYPE;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.actions.DecoratorComponentAction;
import org.ikasan.studio.ui.actions.DeleteComponentAction;
import org.ikasan.studio.ui.actions.MoveFlowAction;
import org.ikasan.studio.ui.component.properties.ComponentPropertiesPanel;
import org.ikasan.studio.ui.component.properties.ComponentPropertiesTabPanel;
import org.ikasan.studio.ui.viewmodel.IkasanFlowViewHandler;
import org.ikasan.studio.ui.viewmodel.ViewHandlerCache;

import static org.assertj.core.api.Assertions.assertThat;

public class JavaManagedFlowHeavyTest extends HeavyPlatformTestCase {
    private static final String PACK = "V4.1.6";
    private Path root;
    private Flow original;
    private Flow editable;
    private Module module;

    @Override protected void setUp() throws Exception {
        super.setUp();
        root = createTempDirectory().toPath();
        Files.writeString(root.resolve(StudioProjectLayout.COMMON), new ApplicationLayout("orders", true, true).marker());
        original = flow("Orders");
        editable = flow("New flow");
        module = TestFixtures.getMyFirstModuleIkasanModule(PACK, new ArrayList<>(List.of(original, editable)));
        UiContext context = getProject().getService(UiContext.class);
        context.setIkasanModule(module);
        context.setViewHandlerFactory(new ViewHandlerCache(getProject()));
        loadOwnership(Map.of("Orders", new FlowOwnership.Original("example.Orders", "orders",
                "jar/src/main/java/example/Orders.java:6", "0".repeat(64))));
    }

    private void loadOwnership(Map<String, FlowOwnership.Original> retained) throws Exception {
        Files.writeString(root.resolve(StudioProjectLayout.ADOPTION), new FlowOwnership("co.uk.test", retained).document());
        StudioProjectFiles.loadLayout(getProject(), root);
    }

    private static Flow flow(String name) throws Exception {
        FlowElement consumer = TestFixtures.getEventGeneratingConsumer(PACK);
        Flow flow = TestFixtures.getUnbuiltFlow(PACK).name(name).consumer(consumer).build();
        flow.setFlowRoute(FlowRoute.flowRouteBuilder().flow(flow).flowElements(new ArrayList<>()).build());
        consumer.setContainingFlow(flow);
        consumer.setContainingFlowRoute(flow.getFlowRoute());
        return flow;
    }

    public void testCanvasRejectsDropsAndActionsOnlyForRetainedFlow() throws Exception {
        class Canvas extends DesignerCanvas {
            IkasanComponent target;
            Canvas() { super(JavaManagedFlowHeavyTest.this.getProject()); }
            @Override public IkasanComponent getComponentAtXY(int x, int y) { return target; }
        }
        Canvas canvas = new Canvas();
        try {
            String before = ComponentIO.toJson(original);
            FlowElement producer = TestFixtures.getDevNullProducer(PACK);
            canvas.target = module;
            assertFalse(canvas.componentDraggedToFlowAction(5, 5, producer));
            for (IkasanComponent target : List.of(original, original.getConsumer(), original.getFlowRoute())) {
                canvas.target = target;
                assertFalse(canvas.componentDraggedToFlowAction(10, 20, producer));
                assertEquals(text("adoption.readOnly"), ViewHandlerCache.getFlowViewHandler(getProject(), original).getWarningText());
                assertFalse(canvas.requestToAddComponent(10, 20, producer.getComponentMeta()));
            }
            assertNull(canvas.insertDebugComponentAfter(original.getConsumer(), ComponentMeta.DEBUG_KEY));
            new DecoratorComponentAction(getProject(), original.getConsumer(), true, DECORATOR_TYPE.Wiretap,
                    DECORATOR_POSITION.AFTER).actionPerformed(null);
            new DeleteComponentAction(getProject(), original.getConsumer()).actionPerformed(null);
            new DeleteComponentAction(getProject(), original).actionPerformed(null);
            new MoveFlowAction(getProject(), original, false).actionPerformed(null);
            new MoveFlowAction(getProject(), editable, true).actionPerformed(null);
            assertThat(module.getFlows()).containsExactly(original, editable);
            assertEquals(before, ComponentIO.toJson(original));
            assertNull(DesignerCanvas.getFlowHint(getProject(), original));
            assertEquals(DesignerCanvas.GettingStartedHint.ADD_COMPONENTS, DesignerCanvas.getFlowHint(getProject(), editable));

            canvas.target = editable;
            assertTrue(canvas.componentDraggedToFlowAction(10, 20, producer));
            canvas.target = module;
            assertTrue(canvas.componentDraggedToFlowAction(10, 20, flow("Another")));
            canvas.target = original;
            loadOwnership(Map.of());
            assertTrue(canvas.componentDraggedToFlowAction(10, 20, producer));
        } finally {
            canvas.disposeCanvas();
        }
    }

    public void testExistingComponentsCannotMoveIntoOrOutOfTheRetainedFlow() throws Exception {
        for (Flow source : List.of(original, editable)) {
            FlowElement filter = TestFixtures.getMessageFilter(PACK);
            filter.setContainingFlow(source);
            filter.setContainingFlowRoute(source.getFlowRoute());
            source.getFlowRoute().getFlowElements().add(filter);
            Flow target = source == original ? editable : original;
            DesignerCanvas canvas = new DesignerCanvas(getProject()) {
                @Override public IkasanComponent getComponentAtXY(int x, int y) { return x < 100 ? filter : target; }
                @Override public void editComponent(BasicElement element) { }
            };
            try {
                canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_PRESSED, 1,
                        MouseEvent.BUTTON1_DOWN_MASK, 50, 50, 1, false, MouseEvent.BUTTON1));
                canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_DRAGGED, 2,
                        MouseEvent.BUTTON1_DOWN_MASK, 150, 50, 0, false, MouseEvent.NOBUTTON));
                String warning = ViewHandlerCache.getFlowViewHandler(getProject(), target).getWarningText();
                assertEquals(source == original ? "" : text("adoption.readOnly"), warning);
                canvas.dispatchEvent(new MouseEvent(canvas, MouseEvent.MOUSE_RELEASED, 3,
                        0, 150, 50, 1, false, MouseEvent.BUTTON1));
                assertThat(source.getFlowRoute().getFlowElements()).contains(filter);
                assertThat(target.getFlowRoute().getFlowElements()).doesNotContain(filter);
            } finally {
                canvas.disposeCanvas();
            }
        }
    }

    public void testMenusAndPropertiesFollowSelectionAndOwnershipReload() throws Exception {
        String before = ComponentIO.toJson(original);
        ComponentPropertiesPanel panel = new ComponentPropertiesPanel(getProject(), false);
        try {
            for (BasicElement element : List.of(original, original.getConsumer())) {
                assertThat(menu(element)).contains(text("adoption.viewProperties"), text("adoption.openBuilder"),
                        text("adoption.transfer")).doesNotContain(text("menu.EditComponent"), text("menu.DeleteComponent"),
                        text("menu.AddDebugToComponent"), text("menu.AddWiretapBefore"), text("menu.MoveFlowDown"));
                panel.updateTargetComponent(element);
                assertTrue(panel.getPropertiesPanelTitle().endsWith(StudioBundle.message("adoption.readOnlyTitle", "").trim()));
                JFormattedTextField name = panel.getComponentPropertyEditBoxList().get(0).getOverridingInputField();
                assertFalse(name.isEditable());
                name.setText("Rejected rename");
                assertFalse(panel.dataHasChangedAndOKToProcess());
                panel.updateComponentsWithNewValues();
                assertEquals(before, ComponentIO.toJson(original));
            }
            assertThat(menu(editable.getConsumer())).contains(text("menu.EditComponent"), text("menu.AddDebugToComponent"))
                    .doesNotContain(text("adoption.transfer"));
            panel.updateTargetComponent(editable);
            assertTrue(panel.getComponentPropertyEditBoxList().get(0).getOverridingInputField().isEditable());
            loadOwnership(Map.of());
            assertThat(menu(original)).contains(text("menu.MoveFlowDown")).doesNotContain(text("adoption.transfer"));
            panel.updateTargetComponent(original);
            assertTrue(panel.getComponentPropertyEditBoxList().get(0).getOverridingInputField().isEditable());
        } finally {
            panel.dispose();
        }
    }

    public void testOriginalExceptionRulesRemainInspectable() throws Exception {
        ExceptionResolver resolver = new ExceptionResolver(PACK, original, TestFixtures.getExceptionResolutionMap(PACK));
        original.setExceptionResolver(resolver);
        String before = ComponentIO.toJson(original);
        ComponentPropertiesPanel panel = new ComponentPropertiesPanel(getProject(), false);
        try {
            ComponentPropertiesTabPanel tab = new ComponentPropertiesTabPanel(panel);
            tab.updateTargetComponent(resolver);
            String rule = resolver.getExceptionResolutionList().get(0).getExceptionsCaught();
            assertTrue(UIUtil.uiTraverser(tab).filter(JTextArea.class)
                    .toList().stream().anyMatch(area -> !area.isEditable() && area.getText().contains(rule)));
            assertFalse(panel.dataHasChangedAndOKToProcess());
            assertThat(menu(resolver)).contains(text("adoption.openBuilder")).doesNotContain(text("menu.EditComponent"));
            assertEquals(before, ComponentIO.toJson(original));
        } finally {
            panel.dispose();
        }
    }

    public void testNarrowFlowRendersTheLockWithoutOverlappingComponents() throws Exception {
        IkasanFlowViewHandler handler = ViewHandlerCache.getFlowViewHandler(getProject(), original);
        Graphics2D graphics = new BufferedImage(800, 400, BufferedImage.TYPE_INT_ARGB).createGraphics();
        try {
            int bottom = handler.paintComponent(new JPanel(), graphics, 50, 20);
            int consumerY = ViewHandlerCache.getAbstractViewHandler(getProject(), original.getConsumer()).getTopY();
            loadOwnership(Map.of());
            int normalBottom = handler.paintComponent(new JPanel(), graphics, 50, 20);
            int normalY = ViewHandlerCache.getAbstractViewHandler(getProject(), original.getConsumer()).getTopY();
            assertTrue(consumerY > normalY);
            assertEquals(consumerY - normalY, bottom - normalBottom);
        } finally {
            graphics.dispose();
        }
    }

    public void testJavaAndStudioFlowBordersInLightAndDarkThemes() throws Exception {
        Flow flow = TestFixtures.getEventGeneratingConsumerCustomConverterDevNullProducerFlow(PACK);
        flow.setName(original.getIdentity());
        IkasanFlowViewHandler handler = ViewHandlerCache.getFlowViewHandler(getProject(), flow);
        IkasanFlowViewHandler other = ViewHandlerCache.getFlowViewHandler(getProject(), editable);
        boolean wasDark = !JBColor.isBright();
        Object background = UIManager.put("EditorPane.background", null);
        try {
            for (boolean dark : List.of(false, true)) {
                JBColor.setDark(dark);
                Color paper = dark ? new Color(0x2B2D30) : new Color(0xF7F8FA);
                UIManager.put("EditorPane.background", paper);
                JPanel canvas = new JPanel();
                canvas.setSize(660, 470);
                BufferedImage image = new BufferedImage(canvas.getWidth(), canvas.getHeight(), BufferedImage.TYPE_INT_RGB);
                Graphics2D graphics = image.createGraphics();
                try {
                    graphics.setColor(paper);
                    graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
                    graphics.setColor(dark ? Color.WHITE : Color.BLACK);
                    handler.initialiseDimensions(graphics, 150, 15, canvas.getWidth(), canvas.getHeight());
                    handler.paintComponent(canvas, graphics, 150, 15);
                    other.initialiseDimensions(graphics, 150, handler.getBottomY() + 20, canvas.getWidth(), canvas.getHeight());
                    other.paintComponent(canvas, graphics, 150, handler.getBottomY() + 20);
                    int border = image.getRGB(handler.getLeftX() + 40, handler.getTopY());
                    assertTrue(border != paper.getRGB());
                    assertTrue(border != image.getRGB(other.getLeftX() + 40, other.getTopY()));
                } finally {
                    graphics.dispose();
                }
            }
        } finally {
            UIManager.put("EditorPane.background", background);
            JBColor.setDark(wasDark);
        }
    }

    private List<String> menu(BasicElement element) {
        JPopupMenu menu = DesignCanvasContextMenu.createCanvasMenu(getProject(), null, element);
        return Arrays.stream(menu.getComponents()).filter(JMenuItem.class::isInstance)
                .map(JMenuItem.class::cast).map(JMenuItem::getText).toList();
    }

    private static String text(String key) {
        return StudioBundle.message(key);
    }
}
