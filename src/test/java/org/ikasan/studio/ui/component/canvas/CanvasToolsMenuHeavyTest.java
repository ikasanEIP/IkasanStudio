package org.ikasan.studio.ui.component.canvas;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.openapi.actionSystem.ToggleAction;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.util.Arrays;
import java.util.List;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import org.ikasan.studio.ui.StudioBundle;

public class CanvasToolsMenuHeavyTest extends HeavyPlatformTestCase {
    public void testCanvasMenuAppendsRegisteredToolsAfterTheExistingActions() {
        JPopupMenu canvas = new JPopupMenu();
        canvas.add(new JMenuItem("Existing canvas action"));
        canvas.add(new JCheckBoxMenuItem("Existing canvas toggle", true));

        ActionManager manager = ActionManager.getInstance();
        DefaultActionGroup registered = (DefaultActionGroup) manager.getAction("IkasanStudio.Tools");
        DefaultActionGroup popup = DesignCanvasContextMenu.canvasActions(canvas);
        List<AnAction> children = Arrays.stream(popup.getChildren(manager))
                .filter(action -> !(action instanceof Separator)).toList();

        assertEquals(3, children.size());
        assertEquals("Existing canvas action", children.get(0).getTemplatePresentation().getText());
        assertInstanceOf(children.get(1), ToggleAction.class);
        assertInstanceOf(children.get(2), DefaultActionGroup.class);
        DefaultActionGroup submenu = (DefaultActionGroup) children.get(2);
        assertTrue(submenu.isPopup());
        assertEquals(StudioBundle.message("menu.IkasanStudioTools"), submenu.getTemplatePresentation().getText());
        assertEquals(List.of(registered.getChildren(manager)), List.of(submenu.getChildren(manager)));
    }
}
