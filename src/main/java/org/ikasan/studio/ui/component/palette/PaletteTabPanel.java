package org.ikasan.studio.ui.component.palette;

import com.intellij.openapi.project.Project;
import com.intellij.ui.JBSplitter;
import com.intellij.ui.SearchTextField;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.DocumentAdapter;
import javax.swing.event.DocumentEvent;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import javax.swing.*;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.ui.DesignerUI;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.component.properties.HtmlScrollingDisplayPanel;
import org.ikasan.studio.ui.model.PaletteItem;
import org.ikasan.studio.ui.theme.ThemeAwareColors;

import static org.ikasan.studio.core.model.ikasan.instance.Module.DUMB_MODULE_VERSION;

/**
 * The Palette Tab Panel contains a SplitPane of :
 * ------------------------
 * | icon    component x
 * | icon    component y
 * ------------------------
 * |        Description
 * | description of currently selected component
 * ------------------------
 */
@SuppressWarnings("rawtypes")
public class PaletteTabPanel extends JBPanel {
    private final Project project;
    private final JButton fitWidthButton;
    private final SearchTextField search = new SearchTextField(false);
    private final ComboBox<GroupChoice> groups = new ComboBox<>();
    private JPanel paletteControls;
    private List<ComponentMeta> components = List.of();
    private final Set<String> collapsed = new HashSet<>();
    private final Set<String> searchCollapsed = new HashSet<>();
    private boolean resetting;

    private record GroupChoice(String key, String label) {
        @Override public String toString() { return label; }
    }
    JBScrollPane paletteScrollPane;
    PaletteExportTransferHandler paletteExportTransferHandler;
    JBList<PaletteItem> paletteList;
    final JBSplitter paletteSplitPane;
    @SuppressWarnings("rawtypes")
    JBPanel paletteBodyPanel;
    HtmlScrollingDisplayPanel htmlScrollingDisplayPanel = new HtmlScrollingDisplayPanel(StudioBundle.message("componentDoc.Summary"), null);


    /**
     * Convenience wrapper for cleaner code in this class.
     * Delegates to centralized ThemeAwareColors utility.
     */
    private static Color getThemeAwareBackgroundColor() {
        return ThemeAwareColors.getBackgroundColor();
    }

    public PaletteTabPanel(Project project) {
        super();
        this.project = project;
        this.setLayout(new BorderLayout());
        htmlScrollingDisplayPanel.setBorder(null);
        paletteExportTransferHandler = new PaletteExportTransferHandler(project);

        paletteSplitPane = new JBSplitter(true, 1.0f, 0.0f, 1.0f);
        paletteSplitPane.setBorder(JBUI.Borders.empty());
        paletteSplitPane.setDividerWidth(JBUI.scale(3));
        htmlScrollingDisplayPanel.attachSummarySplitter(paletteSplitPane);

        setPaletteList();

        paletteSplitPane.setSecondComponent(htmlScrollingDisplayPanel);
        paletteBodyPanel = new JBPanel();
        paletteBodyPanel.setBorder(null);
        paletteBodyPanel.setLayout(new BorderLayout());
        paletteBodyPanel.add(paletteSplitPane, BorderLayout.CENTER);
        paletteBodyPanel.setBackground(getThemeAwareBackgroundColor());
        add(paletteBodyPanel, BorderLayout.CENTER);

        fitWidthButton = new JButton(StudioBundle.message("button.FitPaletteWidth"));
        fitWidthButton.setToolTipText(StudioBundle.message("tooltip.FitPaletteWidth"));
        fitWidthButton.addActionListener(event -> {
            if (project.isDisposed()) return;
            DesignerUI designer = project.getService(UiContext.class).getDesignerUI();
            if (designer != null) designer.fitPalettePanelWidth();
        });
        JPanel widthControl = new JBPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(4), JBUI.scale(4)));
        widthControl.add(fitWidthButton);
        search.getTextEditor().getEmptyText().setText(StudioBundle.message("palette.Search"));
        search.getTextEditor().getAccessibleContext().setAccessibleName(StudioBundle.message("palette.Search"));
        groups.getAccessibleContext().setAccessibleName(StudioBundle.message("palette.Group"));
        search.addDocumentListener(new DocumentAdapter() {
            @Override protected void textChanged(DocumentEvent event) {
                searchCollapsed.clear();
                if (!resetting) refreshRows();
            }
        });
        groups.addActionListener(event -> { if (!resetting) refreshRows(); });
        JPanel filters = new JBPanel(new BorderLayout(JBUI.scale(4), JBUI.scale(4)));
        filters.setBorder(JBUI.Borders.empty(0, 5, 4, 5));
        filters.add(search, BorderLayout.CENTER);
        filters.add(groups, BorderLayout.SOUTH);
        paletteControls = new JBPanel(new BorderLayout());
        paletteControls.add(widthControl, BorderLayout.NORTH);
        paletteControls.add(filters, BorderLayout.CENTER);
        add(paletteControls, BorderLayout.NORTH);
    }

    public void setRestoreWidthAvailable(boolean restore) {
        fitWidthButton.setText(StudioBundle.message(restore ? "button.RestorePanelWidth" : "button.FitPaletteWidth"));
        fitWidthButton.setToolTipText(StudioBundle.message(restore ? "tooltip.RestorePanelWidth" : "tooltip.FitPaletteWidth"));
    }

    public void setPaletteList() {
        resetting = true;
        components = loadComponents(project);
        collapsed.clear();
        searchCollapsed.clear();
        search.setText("");
        groups.removeAllItems();
        groups.addItem(new GroupChoice(null, StudioBundle.message("palette.All")));
        for (String group : PaletteContents.groups(components)) {
            groups.addItem(new GroupChoice(group, PaletteContents.CORE.equals(group) ? StudioBundle.message("palette.Core") : group));
        }
        groups.setSelectedIndex(0);
        groups.setVisible(groups.getItemCount() > 2);
        paletteList = new JBList<>();
        resetting = false;
        refreshRows();
        paletteList.getAccessibleContext().setAccessibleName(StudioBundle.message("accessible.ComponentPalette"));
        paletteList.getAccessibleContext().setAccessibleDescription(StudioBundle.message("accessible.ComponentPaletteDescription"));
        paletteList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        paletteList.setCellRenderer(new PaletteListCellRenderer());
        paletteList.setDragEnabled(true);
        paletteList.setTransferHandler(paletteExportTransferHandler);

        paletteScrollPane = new JBScrollPane();
        paletteScrollPane.setBorder(JBUI.Borders.empty(5));
        paletteScrollPane.getViewport().add(paletteList);

        paletteList.addListSelectionListener(listSelectionEvent -> {
            if (paletteList.getSelectedValue() != null && !paletteList.getSelectedValue().isCategory()) {
                PaletteItem paletteItem = paletteList.getSelectedValue();
                htmlScrollingDisplayPanel.resetSummarySize(0.8f);
                htmlScrollingDisplayPanel.setText(paletteItem.getIkasanPaletteElementViewHandler().getHelpText());
                htmlScrollingDisplayPanel.setComponentDocumentation(project, paletteItem.getIkasanPaletteElementViewHandler().getComponentMeta());
            } else {
                htmlScrollingDisplayPanel.setText("");
                htmlScrollingDisplayPanel.setComponentDocumentation(project, null);
                htmlScrollingDisplayPanel.resetSummarySize(1.0f);
            }
        });

        paletteList.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent me) {
                int index = paletteList.locationToIndex(me.getPoint());
                if (!SwingUtilities.isLeftMouseButton(me) || index < 0
                        || !paletteList.getCellBounds(index, index).contains(me.getPoint())) return;
                PaletteItem item = paletteList.getModel().getElementAt(index);
                if (item.isCategory()) return;
                paletteList.setSelectedIndex(index);
                JComponent comp = (JComponent) me.getSource();
                TransferHandler handler = comp.getTransferHandler();
                handler.exportAsDrag(comp, me, TransferHandler.COPY);
            }
        });
        paletteList.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int index = paletteList.locationToIndex(event.getPoint());
                if (SwingUtilities.isLeftMouseButton(event) && event.getClickCount() == 1 && index >= 0
                        && paletteList.getCellBounds(index, index).contains(event.getPoint())) toggleCategory(index);
            }
        });
        paletteList.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "toggleCategory");
        paletteList.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0), "toggleCategory");
        paletteList.getActionMap().put("toggleCategory", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) { toggleCategory(paletteList.getSelectedIndex()); }
        });
        paletteSplitPane.setFirstComponent(paletteScrollPane);
        htmlScrollingDisplayPanel.resetSummarySize(1.0f);
    }

    public int getPaletteScrollPanePreferredWidth() {
        if (paletteList == null || paletteScrollPane == null) return 0;
        // JScrollPane.getPreferredSize() uses JList.getPreferredScrollableViewportSize(),
        // which returns a fixed 256px width regardless of cell content.
        // paletteList.getPreferredSize() uses BasicListUI which iterates every cell via
        // the cell renderer and returns the actual max content width.
        Insets insets = paletteScrollPane.getInsets();
        int scrollBarWidth = paletteScrollPane.getVerticalScrollBar().getPreferredSize().width;
        int listWidth = paletteList.getPreferredSize().width + insets.left + insets.right + scrollBarWidth;
        return Math.max(listWidth, paletteControls == null ? 0 : paletteControls.getPreferredSize().width);
    }

    public void resetPallette() {
        setPaletteList();
        UiContext uiContext = project.getService(UiContext.class);
        uiContext.setRightTabbedPaneFocus(UiContext.PALETTE_TAB_INDEX);
        // The panel was originally sized against an empty Palette (no module configured yet), so
        // now that the Palette has real content, re-size the panel to fit it.
        if (uiContext.getDesignerUI() != null) {
            uiContext.getDesignerUI().resizeRightPanelToContent();
        }
    }


    private Set<String> currentCollapsed() {
        return search.getText().isBlank() ? collapsed : searchCollapsed;
    }

    private void refreshRows() {
        GroupChoice selected = (GroupChoice) groups.getSelectedItem();
        DefaultListModel<PaletteItem> model = new DefaultListModel<>();
        PaletteContents.rows(components, search.getText(), selected == null ? null : selected.key(), currentCollapsed())
                .forEach(model::addElement);
        paletteList.setModel(model);
        paletteList.getEmptyText().setText(StudioBundle.message("palette.NoMatches"));
        htmlScrollingDisplayPanel.setText("");
        htmlScrollingDisplayPanel.setComponentDocumentation(project, null);
        htmlScrollingDisplayPanel.resetSummarySize(1.0f);
    }

    private void toggleCategory(int index) {
        if (index < 0) return;
        PaletteItem item = paletteList.getModel().getElementAt(index);
        if (!item.isCategory()) return;
        String category = item.getIkasanPaletteElementViewHandler().getComponentMeta().getName();
        Set<String> state = currentCollapsed();
        if (!state.remove(category)) state.add(category);
        refreshRows();
        for (int row = 0; row < paletteList.getModel().getSize(); row++) {
            PaletteItem candidate = paletteList.getModel().getElementAt(row);
            if (candidate.isCategory() && candidate.getIkasanPaletteElementViewHandler().getComponentMeta().getName().equals(category)) {
                paletteList.setSelectedIndex(row);
                paletteList.ensureIndexIsVisible(row);
                break;
            }
        }
    }

    private List<ComponentMeta> loadComponents(Project project) {
        Module module = project.getService(UiContext.class).getIkasanModule();
        if (module == null || module.getMetaVersion() == null || DUMB_MODULE_VERSION.equals(module.getMetaVersion())) return List.of();
        try {
            return ComponentLibrary.getPaletteComponentList(module.getMetaVersion()).stream().filter(meta -> !meta.isModule()).toList();
        } catch (StudioBuildException e) {
            StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.AProblemOccurredTryingToGetTheMetaPackInformation", e.getMessage()));
            return List.of();
        }
    }
}
