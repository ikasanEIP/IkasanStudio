package org.ikasan.studio.ui.component.properties;

import com.intellij.ide.BrowserUtil;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.IconLoader;
import com.intellij.ui.JBSplitter;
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
    private final JBScrollPane helpTextScrollPane;
    private final JPanel headerActions = new JBPanel<>(new FlowLayout(FlowLayout.TRAILING, JBUI.scale(3), 0));
    private JBSplitter summarySplitter;
    private JButton expandSummary;
    private JButton restoreSummary;
    private Float previousProportion;
    private boolean hasContent;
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
        headerActions.add(documentationLink);
        helpDescriptionHeaderPanel.add(headerActions, BorderLayout.EAST);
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
        helpTextScrollPane = new JBScrollPane(paletteHelpTextArea);
        helpTextScrollPane.setBorder(JBUI.Borders.empty(5));
        add(helpTextScrollPane, BorderLayout.CENTER);
    }

    /** Install compact controls only for a Summary hosted in the vertical sidebar splitter. */
    public void attachSummarySplitter(JBSplitter splitter) {
        if (summarySplitter != null) throw new IllegalStateException("Summary splitter already attached");
        summarySplitter = splitter;
        expandSummary = resizeButton("summary-expand-up.svg", "componentDoc.ExpandSummary", this::expandToFit);
        restoreSummary = resizeButton("summary-restore-down.svg", "componentDoc.RestoreSummary", this::restorePreviousSize);
        headerActions.add(expandSummary);
        headerActions.add(restoreSummary);
        updateResizeButtons();
    }

    private static JButton resizeButton(String icon, String labelKey, Runnable action) {
        JButton button = new JButton(IconLoader.getIcon("/studio/icons/" + icon, HtmlScrollingDisplayPanel.class));
        String label = StudioBundle.message(labelKey);
        button.setToolTipText(label);
        button.getAccessibleContext().setAccessibleName(label);
        button.setMargin(JBUI.insets(2));
        button.setPreferredSize(JBUI.size(26, 24));
        button.addActionListener(event -> action.run());
        return button;
    }

    /** The owner resets the normal size when selection changes; do not carry stale restore state across items. */
    public void resetSummarySize(float proportion) {
        previousProportion = null;
        if (summarySplitter != null) summarySplitter.setProportion(proportion);
        updateResizeButtons();
    }

    private void expandToFit() {
        if (summarySplitter == null || !hasContent || summarySplitter.getFirstComponent() == null) return;
        Insets splitterInsets = summarySplitter.getInsets();
        int available = summarySplitter.getHeight() - splitterInsets.top - splitterInsets.bottom
                - summarySplitter.getDividerWidth();
        if (available <= 0 || helpTextScrollPane.getViewport().getWidth() <= 0) return;

        // Use the text pane's laid-out preferred height at the current viewport width, including wrapping.
        Insets panelInsets = getInsets();
        Insets scrollInsets = helpTextScrollPane.getInsets();
        Insets viewportInsets = helpTextScrollPane.getViewportBorder() == null ? new Insets(0, 0, 0, 0)
                : helpTextScrollPane.getViewportBorder().getBorderInsets(helpTextScrollPane);
        int required = paletteHelpTextArea.getPreferredSize().height
                + helpDescriptionHeaderPanel.getPreferredSize().height + panelInsets.top + panelInsets.bottom
                + scrollInsets.top + scrollInsets.bottom + viewportInsets.top + viewportInsets.bottom;
        if (helpTextScrollPane.getHorizontalScrollBar().isVisible())
            required += helpTextScrollPane.getHorizontalScrollBar().getPreferredSize().height;

        // Preserve enough of the upper pane to navigate/edit; the remainder stays scrollable for large summaries.
        int upperMinimum = Math.max(JBUI.scale(72), summarySplitter.getFirstComponent().getMinimumSize().height);
        int target = Math.min(required, available - upperMinimum);
        if (target <= getHeight()) return;
        if (previousProportion == null) previousProportion = summarySplitter.getProportion();
        summarySplitter.setProportion(1.0f - (float) target / available);
        updateResizeButtons();
    }

    private void restorePreviousSize() {
        if (previousProportion == null || summarySplitter == null) return;
        float restore = previousProportion;
        previousProportion = null;
        summarySplitter.setProportion(restore);
        updateResizeButtons();
    }

    private void updateResizeButtons() {
        if (expandSummary == null || restoreSummary == null) return;
        expandSummary.setEnabled(hasContent);
        restoreSummary.setEnabled(hasContent && previousProportion != null);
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
        hasContent = text != null && !text.isBlank();
        if (!hasContent) previousProportion = null;
        updateResizeButtons();
        paletteHelpTextArea.setCaretPosition(Math.min(caretPosition, paletteHelpTextArea.getDocument().getLength()));
    }
}
