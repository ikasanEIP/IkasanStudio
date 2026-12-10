package org.ikasan.studio.ui.component.properties;

import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.ui.JBSplitter;
import com.intellij.util.ui.JBUI;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTextPane;
import org.ikasan.studio.ui.StudioBundle;

public class SummaryResizeHeavyTest extends HeavyPlatformTestCase {
    public void testExpandFitsWrappedTextAndRestoreReturnsToManualPosition() {
        HtmlScrollingDisplayPanel summary = new HtmlScrollingDisplayPanel("Summary", null);
        JBSplitter splitter = splitter(summary);
        summary.setText("<p>" + "A component summary contains useful guidance. ".repeat(24) + "</p>");
        splitter.setProportion(0.82f);
        layout(splitter);
        JButton expand = button(summary, "componentDoc.ExpandSummary");
        JButton restore = button(summary, "componentDoc.RestoreSummary");
        assertNotNull(expand.getIcon());
        assertNotNull(restore.getIcon());
        assertTrue(expand.isEnabled());
        assertFalse(restore.isEnabled());
        int beforeHeight = summary.getHeight();
        JTextPane text = find(summary, JTextPane.class);
        assertNotNull(text);
        assertTrue(text.getPreferredSize().height > text.getParent().getHeight());

        expand.doClick();
        layout(splitter);
        assertTrue(summary.getHeight() > beforeHeight);
        assertTrue("Wrapped content should fit after expansion", text.getPreferredSize().height <= text.getParent().getHeight());
        assertTrue(restore.isEnabled());
        restore.doClick();
        layout(splitter);
        assertEquals(0.82f, splitter.getProportion(), 0.0001f);
        assertEquals(beforeHeight, summary.getHeight());
        assertFalse(restore.isEnabled());
    }

    public void testOversizedSummaryRetainsUpperPaneAndSelectionResetClearsRestore() {
        HtmlScrollingDisplayPanel summary = new HtmlScrollingDisplayPanel("Summary", null);
        JBSplitter splitter = splitter(summary);
        summary.setText("<p>" + "Long guidance. ".repeat(400) + "</p>");
        layout(splitter);
        button(summary, "componentDoc.ExpandSummary").doClick();
        layout(splitter);
        assertTrue(splitter.getFirstComponent().getHeight() >= JBUI.scale(72));
        assertTrue(button(summary, "componentDoc.RestoreSummary").isEnabled());
        summary.resetSummarySize(0.8f);
        assertFalse(button(summary, "componentDoc.RestoreSummary").isEnabled());
        assertEquals(0.8f, splitter.getProportion(), 0.0001f);
        summary.setText("");
        assertFalse(button(summary, "componentDoc.ExpandSummary").isEnabled());
    }

    public void testStandaloneHelpPopupDoesNotHaveSplitterControls() {
        HtmlScrollingDisplayPanel popup = new HtmlScrollingDisplayPanel(null, new Dimension(200, 100));
        assertNull(findButton(popup, StudioBundle.message("componentDoc.ExpandSummary")));
        assertNull(findButton(popup, StudioBundle.message("componentDoc.RestoreSummary")));
    }

    private static JBSplitter splitter(HtmlScrollingDisplayPanel summary) {
        JBSplitter splitter = new JBSplitter(true, 0.8f, 0.0f, 1.0f);
        JPanel top = new JPanel();
        top.setMinimumSize(JBUI.size(0, 72));
        splitter.setFirstComponent(top);
        splitter.setSecondComponent(summary);
        splitter.setDividerWidth(JBUI.scale(3));
        summary.attachSummarySplitter(splitter);
        splitter.setSize(JBUI.size(420, 650));
        return splitter;
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents())
            if (child instanceof Container nested) layout(nested);
    }

    private static JButton button(Container root, String key) {
        JButton button = findButton(root, StudioBundle.message(key));
        assertNotNull(button);
        assertEquals(StudioBundle.message(key), button.getAccessibleContext().getAccessibleName());
        return button;
    }

    private static JButton findButton(Container root, String tooltip) {
        for (Component child : root.getComponents()) {
            if (child instanceof JButton button && tooltip.equals(button.getToolTipText())) return button;
            if (child instanceof Container nested) {
                JButton button = findButton(nested, tooltip);
                if (button != null) return button;
            }
        }
        return null;
    }

    private static <T extends Component> T find(Container root, Class<T> type) {
        for (Component child : root.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T found = find(nested, type);
                if (found != null) return found;
            }
        }
        return null;
    }
}
