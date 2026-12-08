package org.ikasan.studio.ui.component.properties;

import com.intellij.ide.BrowserUtil;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import org.ikasan.studio.ui.Styling;

import javax.swing.*;
import javax.swing.event.HyperlinkEvent;
import java.awt.*;

/**
 * Used to display html context e.g. the description for a component
 */
@SuppressWarnings("rawtypes")
public class HtmlScrollingDisplayPanel extends JBPanel {
    private final JTextPane paletteHelpTextArea;

    /**
     * Create HtmlScrollingDisplayPanel
     *
     * @param title to be displayed or null if no title.
     * @param dimension of the initial text area, or null if to be controlled by container.
     */
    public HtmlScrollingDisplayPanel(String title, Dimension dimension) {
        super();
        setLayout(new BorderLayout());
        JBPanel helpDescriptionHeaderPanel = new JBPanel();
        helpDescriptionHeaderPanel.setBorder(null);
        if (title != null) {
            JLabel descriptionLabel = new JLabel(title);
            descriptionLabel.setFont(new Font(getFont().getFontName(), Font.BOLD, getFont().getSize()));
            descriptionLabel.setForeground(Styling.IKASAN_ORANGE);
            helpDescriptionHeaderPanel.add(descriptionLabel);
            add(helpDescriptionHeaderPanel, BorderLayout.NORTH);
        }
        paletteHelpTextArea = new JTextPane();
        paletteHelpTextArea.setBorder(null);
        paletteHelpTextArea.setContentType("text/html");
        // This panel is display-only (never meant to accept typed edits) - non-editable is also required for
        // Swing to fire HyperlinkEvents at all, which is what makes a "More info" link (see
        // StudioUIUtils#buildMoreInfoLinkHtml) actually clickable rather than just blue, underlined text.
        paletteHelpTextArea.setEditable(false);
        paletteHelpTextArea.addHyperlinkListener(event -> {
            if (event.getEventType() == HyperlinkEvent.EventType.ACTIVATED) {
                BrowserUtil.browse(event.getURL() != null ? event.getURL().toString() : event.getDescription());
            }
        });

        if (dimension != null) {
            paletteHelpTextArea.setPreferredSize(JBUI.size(dimension.width, dimension.height));
        }
        JBScrollPane helpTextScrollPane = new JBScrollPane(paletteHelpTextArea);
        helpTextScrollPane.setBorder(JBUI.Borders.empty(5));
        add(helpTextScrollPane, BorderLayout.CENTER);
    }

    public void setText(String text) {
        // By saving the caret position, once the text is added we can present the scroll box as it was.
        int caretPosition = paletteHelpTextArea.getCaretPosition();
        paletteHelpTextArea.setText(text);
        paletteHelpTextArea.setCaretPosition(Math.min(caretPosition, paletteHelpTextArea.getDocument().getLength()));
    }
}
