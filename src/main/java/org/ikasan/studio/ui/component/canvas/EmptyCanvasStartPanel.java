package org.ikasan.studio.ui.component.canvas;

import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPanel;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Rectangle;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import org.ikasan.studio.ui.StudioBundle;

/** Native, focusable entry points for a configured module that has no flows. */
final class EmptyCanvasStartPanel extends JBPanel<EmptyCanvasStartPanel> {
    private final JPanel choices = new JPanel();
    private final GridLayout choiceLayout = new GridLayout(1, 2, JBUI.scale(12), JBUI.scale(12));
    private final JPanel createCard;
    private final JPanel importCard;
    private final JBLabel dragHint = new JBLabel(StudioBundle.message("canvas.start.dragHelp"), SwingConstants.CENTER);

    EmptyCanvasStartPanel(Runnable createFlow, Runnable importModule) {
        setLayout(new BorderLayout(0, JBUI.scale(12)));
        setOpaque(false);
        setBorder(JBUI.Borders.empty(8));
        JBLabel heading = new JBLabel(StudioBundle.message("canvas.start.welcome"), SwingConstants.CENTER);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, heading.getFont().getSize2D() + 2));
        add(heading, BorderLayout.NORTH);
        choices.setLayout(choiceLayout);
        choices.setOpaque(false);
        createCard = choice("canvas.start.create", "canvas.start.createHelp", createFlow);
        importCard = choice("canvas.start.import", "canvas.start.importHelp", importModule);
        choices.add(createCard);
        choices.add(importCard);
        add(choices, BorderLayout.CENTER);
        add(dragHint, BorderLayout.SOUTH);
        setVisible(false);
    }

    private static JPanel choice(String buttonKey, String helpKey, Runnable action) {
        JPanel card = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        card.setOpaque(false);
        card.setBorder(JBUI.Borders.merge(JBUI.Borders.customLine(JBColor.border()), JBUI.Borders.empty(14), true));
        JButton button = new JButton(StudioBundle.message(buttonKey));
        button.addActionListener(event -> action.run());
        String help = StudioBundle.message(helpKey);
        button.getAccessibleContext().setAccessibleDescription(help);
        card.add(button, BorderLayout.NORTH);
        card.add(new JBLabel(help, SwingConstants.CENTER), BorderLayout.CENTER);
        return card;
    }

    void setDetailedHints(boolean detailed) {
        dragHint.setVisible(detailed);
    }

    /** Keep the choices inside the actual viewport, stacking them on a narrow canvas. */
    void layoutWithin(Rectangle viewport) {
        if (viewport.width <= 0 || viewport.height <= 0) return;
        int twoCardWidth = Math.max(createCard.getPreferredSize().width, importCard.getPreferredSize().width) * 2
                + JBUI.scale(12) + getInsets().left + getInsets().right;
        boolean sideBySide = viewport.width >= twoCardWidth;
        int rows = sideBySide ? 1 : 2;
        if (choiceLayout.getRows() != rows) {
            choiceLayout.setRows(rows);
            choiceLayout.setColumns(sideBySide ? 2 : 1);
        }
        Dimension preferred = getPreferredSize();
        int width = Math.min(viewport.width, preferred.width);
        int height = preferred.height;
        setBounds(viewport.x + (viewport.width - width) / 2,
                viewport.y + Math.max(0, (viewport.height - height) / 2), width, height);
        doLayout();
        choices.doLayout();
        createCard.doLayout();
        importCard.doLayout();
    }
}
