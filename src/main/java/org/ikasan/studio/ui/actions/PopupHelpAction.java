package org.ikasan.studio.ui.actions;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.awt.RelativePoint;
import org.ikasan.studio.core.model.ikasan.instance.BasicElement;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.component.canvas.DesignerCanvas;
import org.ikasan.studio.ui.component.properties.HtmlScrollingDisplayPanel;

import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;

public class PopupHelpAction implements ActionListener {
    private final Project project;
    private final BasicElement ikasanBasicElement;
    private final MouseEvent mouseEvent;
    private final boolean webHelp;

    public PopupHelpAction(Project project, BasicElement ikasanBasicElement, MouseEvent mouseEvent, boolean webHelp) {
        this.project = project;
        this.ikasanBasicElement = ikasanBasicElement;
        this.mouseEvent = mouseEvent;
        this.webHelp = webHelp;
    }

    @Override
    public void actionPerformed(ActionEvent actionEvent) {
        if (webHelp) {
            String webURL = StudioUIUtils.componentWebHelpUrl(ikasanBasicElement.getComponentMeta());
            if (!webURL.isEmpty()) {
                StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("message.CheckYourDefaultBrowserTheHelpInformation"));
                BrowserUtil.browse(webURL);
            }
        } else {
            String helpText = ikasanBasicElement.getComponentMeta().getHelpText();
            if (!helpText.isEmpty()) {
                UiContext uiContext = project.getService(UiContext.class);
                DesignerCanvas designerCanvas = uiContext.getDesignerCanvas();
                int minWidth = Math.max(designerCanvas.getWidth() > 0 ? designerCanvas.getWidth() / 3 : 200, 200);
                int minHeight = Math.max(designerCanvas.getHeight() > 0 ? designerCanvas.getHeight() / 5 : 200, 200);

                HtmlScrollingDisplayPanel htmlScrollingDisplayPanel = new HtmlScrollingDisplayPanel(null, new Dimension(minWidth, minHeight));
                htmlScrollingDisplayPanel.setText(helpText);
                htmlScrollingDisplayPanel.setComponentDocumentation(project, ikasanBasicElement.getComponentMeta());
                JBPopupFactory.getInstance().createComponentPopupBuilder(htmlScrollingDisplayPanel, htmlScrollingDisplayPanel)
                        .setTitle(StudioBundle.message("componentDoc.Summary"))
                        .setResizable(true)
                        .setMovable(true)
                        .createPopup()
                        .show(new RelativePoint(mouseEvent));
            }
        }
    }
}
