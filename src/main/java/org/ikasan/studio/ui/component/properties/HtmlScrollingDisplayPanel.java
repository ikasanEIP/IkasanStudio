package org.ikasan.studio.ui.component.properties;

import com.intellij.ide.BrowserUtil;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.ui.components.ActionLink;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.intellij.documentation.ComponentDocumentationViewer;
import org.ikasan.studio.ui.StudioBundle;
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
    private final JPanel helpDescriptionHeaderPanel = new JBPanel<>(new BorderLayout(JBUI.scale(4), 0));
    private final ActionLink documentationLink = new ActionLink(StudioBundle.message("componentDoc.Open"));
    private final boolean hasTitle;
    private Runnable openDocumentation = () -> { };

    /**
     * Create HtmlScrollingDisplayPanel
     *
     * @param title to be displayed or null if no title.
     * @param dimension of the initial text area, or null if to be controlled by container.
     */
    public HtmlScrollingDisplayPanel(String title, Dimension dimension) {
        super();
        setLayout(new BorderLayout());
        hasTitle = title != null;
        helpDescriptionHeaderPanel.setBorder(JBUI.Borders.empty(2, 4));
        if (title != null) {
            JLabel descriptionLabel = new JLabel(title);
            descriptionLabel.setFont(new Font(getFont().getFontName(), Font.BOLD, getFont().getSize()));
            descriptionLabel.setForeground(Styling.IKASAN_ORANGE);
            descriptionLabel.setHorizontalAlignment(SwingConstants.LEADING);
            helpDescriptionHeaderPanel.add(descriptionLabel, BorderLayout.CENTER);
        }
        // The primary in-IDE help action should stand out from the external web reference.
        documentationLink.setFont(documentationLink.getFont().deriveFont(Font.BOLD));
        documentationLink.setIcon(AllIcons.Actions.Help);
        documentationLink.setIconTextGap(JBUI.scale(4));
        documentationLink.setToolTipText(StudioBundle.message("componentDoc.OpenTooltip"));
        documentationLink.setVisible(false);
        documentationLink.addActionListener(event -> openDocumentation.run());
        helpDescriptionHeaderPanel.add(documentationLink, BorderLayout.EAST);
        helpDescriptionHeaderPanel.setVisible(hasTitle);
        add(helpDescriptionHeaderPanel, BorderLayout.NORTH);
        paletteHelpTextArea = new JTextPane();
        paletteHelpTextArea.setBorder(null);
        paletteHelpTextArea.setContentType("text/html");
        // This panel is display-only (never meant to accept typed edits) - non-editable is also required for
        // Swing to fire HyperlinkEvents at all, which is what makes a "Web link" (see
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

    /** Update alongside the selected component. No metadata/resource IO occurs until the user opens the link. */
    public void setComponentDocumentation(Project project, ComponentMeta component) {
        boolean available = ComponentDocumentationViewer.available(component);
        openDocumentation = available ? () -> ComponentDocumentationViewer.open(project, component) : () -> { };
        documentationLink.setVisible(available);
        helpDescriptionHeaderPanel.setVisible(hasTitle || available);
        revalidate();
        repaint();
    }

    public void setText(String text) {
        // By saving the caret position, once the text is added we can present the scroll box as it was.
        int caretPosition = paletteHelpTextArea.getCaretPosition();
        paletteHelpTextArea.setText(text);
        paletteHelpTextArea.setCaretPosition(Math.min(caretPosition, paletteHelpTextArea.getDocument().getLength()));
    }
}
