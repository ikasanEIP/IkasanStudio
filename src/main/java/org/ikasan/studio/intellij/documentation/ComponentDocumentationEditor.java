package org.ikasan.studio.intellij.documentation;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorState;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.UserDataHolderBase;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Image;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.beans.PropertyChangeListener;
import java.io.IOException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Hashtable;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.AbstractAction;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JEditorPane;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.event.HyperlinkEvent;
import javax.swing.text.BadLocationException;
import javax.swing.text.Element;
import javax.swing.text.StyleConstants;
import javax.swing.text.View;
import javax.swing.text.ViewFactory;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLDocument;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.ImageView;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioTextCopySupport;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Native Swing document view with a search field, selected text copying and in-memory images only. */
final class ComponentDocumentationEditor extends UserDataHolderBase implements FileEditor {
    private final ComponentDocumentationFile file;
    private final JPanel content = new JPanel(new BorderLayout());
    private final JEditorPane pane = new JEditorPane();
    private final SearchTextField search = new SearchTextField(false);
    private final JBLabel status = new JBLabel();
    private boolean disposed;

    ComponentDocumentationEditor(Project project, ComponentDocumentationFile file) {
        this.file = file;
        pane.setEditable(false);
        StudioTextCopySupport.install(pane);
        pane.putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true);
        Color background = UIManager.getColor("EditorPane.background");
        Color foreground = UIManager.getColor("EditorPane.foreground");
        if (background == null) background = JBColor.background();
        if (foreground == null) foreground = JBColor.foreground();
        pane.setBackground(background);
        pane.setForeground(foreground);
        MemoryImageKit kit = new MemoryImageKit(file.rendered);
        kit.getStyleSheet().addRule("body { margin: 16px; color: " + DocumentationHtml.css(foreground) + "; }");
        Color codeBackground = file.rendered.codeBackground() == null ? new JBColor(new Color(0xf0f2f4), new Color(0x30343a)) : file.rendered.codeBackground();
        Color codeForeground = file.rendered.codeForeground() == null ? foreground : file.rendered.codeForeground();
        kit.getStyleSheet().addRule("pre { background-color: " + DocumentationHtml.css(codeBackground) + "; color: "
                + DocumentationHtml.css(codeForeground) + "; padding: 8px; }");
        kit.getStyleSheet().addRule("table { border: 1px solid gray; border-spacing: 0; }");
        kit.getStyleSheet().addRule("td, th { border: 1px solid gray; padding: 5px; }");
        pane.setEditorKit(kit);
        HTMLDocument html = (HTMLDocument) kit.createDefaultDocument();
        html.putProperty("imageCache", kit.imageCache);
        pane.setDocument(html);
        pane.setText("<html><body>" + file.rendered.html() + "</body></html>");
        pane.setCaretPosition(0);
        pane.getAccessibleContext().setAccessibleName(StudioBundle.message("componentDoc.Title"));
        pane.addHyperlinkListener(event -> {
            if (event.getEventType() != HyperlinkEvent.EventType.ACTIVATED || project.isDisposed() || disposed) return;
            DocumentationHtml.Link link = file.rendered.links().get(event.getDescription());
            if (link == null) return;
            switch (link.kind()) {
                case EXTERNAL -> BrowserUtil.browse(link.target()); // Explicit user click only.
                case LOCAL -> ComponentDocumentationViewer.openRelative(project, file, link);
                case ANCHOR -> scrollTo(link.target());
            }
        });
        search.getTextEditor().getEmptyText().setText(StudioBundle.message("componentDoc.Search"));
        search.getTextEditor().getAccessibleContext().setAccessibleName(StudioBundle.message("componentDoc.Search"));
        search.getTextEditor().getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { find(true, true); }
            @Override public void removeUpdate(DocumentEvent event) { find(true, true); }
            @Override public void changedUpdate(DocumentEvent event) { find(true, true); }
        });
        search.getTextEditor().addActionListener(event -> find(true, false));
        JButton previous = new JButton(StudioBundle.message("componentDoc.Previous"));
        previous.addActionListener(event -> find(false, false));
        JButton next = new JButton(StudioBundle.message("componentDoc.Next"));
        next.addActionListener(event -> find(true, false));
        JPanel controls = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        controls.setBorder(JBUI.Borders.empty(8));
        controls.add(search, BorderLayout.CENTER);
        JPanel navigation = new JPanel();
        navigation.add(status); navigation.add(previous); navigation.add(next);
        controls.add(navigation, BorderLayout.EAST);
        content.add(controls, BorderLayout.NORTH);
        content.add(new JBScrollPane(pane), BorderLayout.CENTER);
        pane.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_F, java.awt.event.InputEvent.CTRL_DOWN_MASK), "findDocumentation");
        pane.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_F, java.awt.event.InputEvent.META_DOWN_MASK), "findDocumentation");
        pane.getActionMap().put("findDocumentation", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { search.requestFocusInWindow(); search.selectText(); }
        });
        if (file.initialAnchor != null) SwingUtilities.invokeLater(() -> { if (!disposed) scrollTo(file.initialAnchor); });
    }

    void scrollTo(String anchor) { if (!disposed) pane.scrollToReference(anchor); }

    private void find(boolean forward, boolean reset) {
        String query = search.getText();
        if (query.isEmpty()) { status.setText(""); return; }
        try {
            String text = pane.getDocument().getText(0, pane.getDocument().getLength());
            int index = searchIndex(text, query, reset ? 0 : forward ? pane.getSelectionEnd() : pane.getSelectionStart(), forward);
            status.setText(index < 0 ? StudioBundle.message("componentDoc.NoMatches") : "");
            if (index >= 0) {
                pane.setCaretPosition(index);
                pane.moveCaretPosition(index + query.length());
                if (pane.getCaret() != null) pane.getCaret().setSelectionVisible(true);
                java.awt.geom.Rectangle2D rect = pane.modelToView2D(index);
                if (rect != null) pane.scrollRectToVisible(rect.getBounds());
            }
        } catch (BadLocationException ignored) { /* Document is read-only; a disposed view may no longer be displayed. */ }
    }

    static int searchIndex(String text, String query, int start, boolean forward) {
        if (query.isEmpty() || query.length() > 512 || query.length() > text.length()) return -1;
        // regionMatches preserves the original UTF-16 offsets even when case folding changes length.
        if (forward) {
            for (int i = Math.max(0, start); i <= text.length() - query.length(); i++) if (text.regionMatches(true, i, query, 0, query.length())) return i;
            for (int i = 0; i < start && i <= text.length() - query.length(); i++) if (text.regionMatches(true, i, query, 0, query.length())) return i;
        } else {
            for (int i = Math.min(start - 1, text.length() - query.length()); i >= 0; i--) if (text.regionMatches(true, i, query, 0, query.length())) return i;
            for (int i = text.length() - query.length(); i >= start; i--) if (text.regionMatches(true, i, query, 0, query.length())) return i;
        }
        return -1;
    }

    @Override public @NotNull VirtualFile getFile() { return file; }
    @Override public @NotNull JComponent getComponent() { return content; }
    @Override public @Nullable JComponent getPreferredFocusedComponent() { return pane; }
    @Override public @NotNull String getName() { return StudioBundle.message("componentDoc.Title"); }
    @Override public void setState(@NotNull FileEditorState state) { }
    @Override public boolean isModified() { return false; }
    @Override public boolean isValid() { return !disposed; }
    @Override public void addPropertyChangeListener(@NotNull PropertyChangeListener listener) { }
    @Override public void removePropertyChangeListener(@NotNull PropertyChangeListener listener) { }
    @Override public void dispose() { disposed = true; pane.setText(""); }

    /** Swing's HTML ImageView may otherwise fetch any src. Only a pre-decoded image cache is accessible. */
    private static final class MemoryImageKit extends HTMLEditorKit {
        private final Map<String, URL> urls = new LinkedHashMap<>();
        private final Hashtable<URL, Image> imageCache = new Hashtable<>();
        MemoryImageKit(DocumentationHtml.Rendered rendered) {
            rendered.images().forEach((token, image) -> {
                try {
                    URL url = new URL(null, "studio-doc-image:/" + token, new URLStreamHandler() {
                        @Override protected URLConnection openConnection(URL ignored) throws IOException {
                            throw new IOException("Documentation images are available only in memory");
                        }
                    });
                    urls.put(token, url);
                    imageCache.put(url, image);
                } catch (IOException invalid) { throw new IllegalArgumentException("Invalid image token", invalid); }
            });
        }
        @Override public ViewFactory getViewFactory() {
            return new HTMLFactory() {
                @Override public View create(Element element) {
                    if (element.getAttributes().getAttribute(StyleConstants.NameAttribute) == HTML.Tag.IMG) {
                        return new ImageView(element) {
                            @Override public URL getImageURL() {
                                return urls.get(element.getAttributes().getAttribute(HTML.Attribute.SRC));
                            }
                        };
                    }
                    return super.create(element);
                }
            };
        }
    }
}
