package org.ikasan.studio.ui.component.properties;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.util.ui.JBUI;
import java.awt.datatransfer.StringSelection;
import javax.swing.*;
import javax.swing.event.PopupMenuEvent;
import javax.swing.event.PopupMenuListener;
import javax.swing.text.JTextComponent;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioTextCopySupport;
import org.ikasan.studio.ui.StudioUIUtils;
import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;

/** Property-specific help remains available independently of the current validation state. EDT only. */
final class PropertyHelpSupport {
    private PropertyHelpSupport() { }

    static void installLabel(JLabel label, ComponentPropertyMeta meta) {
        JPopupMenu menu = helpMenu(label, meta);
        JMenuItem copy = new JMenuItem(StudioBundle.message("button.Copy"));
        copy.addActionListener(event -> copy(label.getText()));
        menu.addSeparator();
        menu.add(copy);
    }

    static void installInput(JComponent input, ComponentPropertyMeta meta) {
        if (input == null) return;
        boolean existingMenu = ownPopupMenu(input) != null;
        JPopupMenu menu = helpMenu(input, meta);
        // Preserve a control's own installed actions. Supply standard edit actions where a plain
        // Swing text field has no explicit context menu; keep its native keyboard shortcuts.
        if (!existingMenu && input instanceof JTextComponent text && !(text instanceof JPasswordField)) {
            menu.addSeparator();
            JMenuItem cut = item(menu, "propertyHelp.cut", text::cut);
            JMenuItem copy = item(menu, "button.Copy", () -> {
                if (text.getSelectedText() != null) text.copy();
                else if (!text.isEditable()) copy(text.getText());
            });
            JMenuItem paste = item(menu, "propertyHelp.paste", text::paste);
            JMenuItem select = item(menu, "textCopy.selectAll", () -> {
                text.requestFocusInWindow();
                text.selectAll();
            });
            menu.addPopupMenuListener(new PopupMenuListener() {
                @Override public void popupMenuWillBecomeVisible(PopupMenuEvent event) {
                    boolean editable = text.isEnabled() && text.isEditable();
                    boolean selected = text.getSelectedText() != null;
                    cut.setEnabled(editable && selected);
                    copy.setEnabled(selected || !text.isEditable() && text.getDocument().getLength() > 0);
                    paste.setEnabled(editable);
                    select.setEnabled(text.getDocument().getLength() > 0);
                }
                @Override public void popupMenuWillBecomeInvisible(PopupMenuEvent event) { }
                @Override public void popupMenuCanceled(PopupMenuEvent event) { }
            });
        }
        input.setToolTipText(tooltip(meta, null));
    }

    private static JMenuItem item(JPopupMenu menu, String key, Runnable action) {
        JMenuItem item = new JMenuItem(StudioBundle.message(key));
        item.addActionListener(event -> action.run());
        menu.add(item);
        return item;
    }

    /** An editable combo's editor can inherit the combo's menu; never modify a parent's menu. */
    private static JPopupMenu ownPopupMenu(JComponent control) {
        if (!control.getInheritsPopupMenu()) return control.getComponentPopupMenu();
        control.setInheritsPopupMenu(false);
        try { return control.getComponentPopupMenu(); }
        finally { control.setInheritsPopupMenu(true); }
    }

    private static JPopupMenu helpMenu(JComponent control, ComponentPropertyMeta meta) {
        JPopupMenu menu = ownPopupMenu(control);
        if (menu == null) {
            menu = new JPopupMenu();
            control.setComponentPopupMenu(menu);
        } else if (menu.getComponentCount() > 0) {
            menu.addSeparator();
        }
        JMenuItem help = new JMenuItem(StudioBundle.message("propertyHelp.open"), AllIcons.Actions.Help);
        help.addActionListener(event -> show(control, meta));
        menu.add(help);
        return menu;
    }

    private static void copy(String value) {
        if (value != null) CopyPasteManager.getInstance().setContents(new StringSelection(value));
    }

    private static String description(ComponentPropertyMeta meta) {
        String help = meta.getHelpText();
        if (!ComponentPropertyMeta.CLASS_LITERAL.equals(meta.getUsageDataType())) return help;
        String guidance = "<p>" + StudioUIUtils.escapeHtml(StudioBundle.message("propertyHelp.userClassLocation")) + "</p>";
        return (help == null ? "" : help) + guidance;
    }

    static String tooltip(ComponentPropertyMeta meta, String validation) {
        String help = StudioUIUtils.buildPropertyTooltipHtml(meta.getPropertyName(), meta.getDisplayLabel(), description(meta));
        if (validation == null || validation.isBlank()) return help;
        String error = "<p><b>" + StudioBundle.message("propertyHelp.validation") + "</b> "
                + StudioUIUtils.escapeHtml(validation) + "</p>";
        if (help != null && help.endsWith("</html>"))
            return help.substring(0, help.length() - "</html>".length()) + error + "</html>";
        return "<html>" + (help == null ? "" : help) + error + "</html>";
    }

    static HtmlScrollingDisplayPanel createHelpPanel(ComponentPropertyMeta meta) {
        HtmlScrollingDisplayPanel panel = new HtmlScrollingDisplayPanel(null, null);
        // Size the popup, not the text view, so longer metadata remains scrollable.
        panel.setPreferredSize(JBUI.size(440, 180));
        String description = description(meta);
        if (description == null || description.isBlank()) description = StudioBundle.message("propertyHelp.noDescription");
        String html = StudioUIUtils.buildPropertyTooltipHtml(meta.getPropertyName(), meta.getDisplayLabel(), description);
        // Property metadata may contain formatted prose. Render only inert formatting, not embedded
        // resources or active content; opening contextual help never retrieves external files.
        Safelist formatting = new Safelist().addTags("b", "strong", "i", "em", "p", "br", "code",
                "pre", "ul", "ol", "li", "table", "thead", "tbody", "tr", "th", "td", "blockquote");
        panel.setText(Jsoup.clean(html == null ? "" : html, formatting));
        StudioTextCopySupport.install(panel);
        return panel;
    }

    // Local-IDE popup; remote Split Mode requires a separate frontend UI and RPC boundary.
    @SuppressWarnings("SplitModeApiUsage")
    private static void show(JComponent anchor, ComponentPropertyMeta meta) {
        HtmlScrollingDisplayPanel panel = createHelpPanel(meta);
        JBPopupFactory.getInstance().createComponentPopupBuilder(panel, panel)
                .setTitle(StudioBundle.message("propertyHelp.title", meta.getPropertyName()))
                .setResizable(true).setMovable(true).setRequestFocus(true).createPopup()
                .showUnderneathOf(anchor);
    }
}
