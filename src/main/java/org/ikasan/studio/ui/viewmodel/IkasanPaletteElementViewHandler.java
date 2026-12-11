package org.ikasan.studio.ui.viewmodel;

import org.ikasan.studio.ui.icons.ComponentIconProvider;

import com.intellij.openapi.diagnostic.Logger;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.ui.StudioUIUtils;

import javax.swing.*;
import java.awt.*;
import java.util.Arrays;

/**
 * Abstracts away UI details and provides access to appropriate presentation state from the domain model
 */
public class IkasanPaletteElementViewHandler extends AbstractViewHandlerIntellij {
    private static final Logger LOG = Logger.getInstance("#IkasanPaletteElementViewHandler");
    private final ComponentMeta componentMeta;

    /**
     * The model can be null e.g. for a palette item, once dragged onto a canvas, the model would be populated.
     * @param componentMeta for the view handler
     */
    public IkasanPaletteElementViewHandler(ComponentMeta componentMeta) {
        this.componentMeta = componentMeta;
    }

    public int paintComponent(JPanel canvas, Graphics g, int topX, int topY){
        LOG.debug("STUDIO: paintComponent invoked");
        if (getDisplayIcon() != null) {
            getDisplayIcon().paintIcon(canvas, g, getLeftX(), getTopY());
        }
        return getBottomY();
    }

    @Override
    public void initialiseDimensions(Graphics graphics, int x, int y, int width, int height) {
        Thread thread = Thread.currentThread();
        LOG.warn("STUDIO: Call to initialiseDimensions on IkasanPaletteElementViewHandler not expected :" + Arrays.asList(thread.getStackTrace()));
    }

    public String getText() {
        return componentMeta.getDisplayName();
    }
    /**
     * The static component help text, with the component's own name as a heading and a compact "Input:/Output:"
     * type preview prepended - see StudioUIUtils#buildComponentSummaryHtml and ComponentMeta#
     * getEffectiveInputTypeDescriptionPreview/getEffectiveOutputTypeDescriptionPreview. The Input/Output half is
     * a preview only (each property's own declared default, not a live value, since a palette item has no
     * FlowElement instance yet) - compare ComponentPropertiesPanel#getDisplayedHelpTextForSelectedComponent,
     * which shows the same summary for a real, already-configured component once it's on the canvas.
     */
    public String getHelpText() {
        String implementingClassName = componentMeta.isUseImplementingClassInFactory() ? componentMeta.getImplementingClass() : null;
        String helpText = StudioUIUtils.buildComponentSummaryHtml(componentMeta.getDisplayName(), implementingClassName,
                componentMeta.getEffectiveInputTypeDescriptionPreview(), componentMeta.getEffectiveOutputTypeDescriptionPreview(), true)
                + componentMeta.getHelpText();
        String moreInfo = StudioUIUtils.buildMoreInfoLinkHtml(StudioUIUtils.componentWebHelpUrl(componentMeta));
        return moreInfo != null ? helpText + moreInfo : helpText;
    }

    public Icon getDisplayIcon() {
        return ComponentIconProvider.getSmallIcon(componentMeta);
    }

    public ComponentMeta getComponentMeta() {
        return componentMeta;
    }

    @Override
    public String toString() {
        return "IkasanPaletteElementViewHandler{" +
                "componentMeta=" + componentMeta +
                '}';
    }

    /**
     * Perform any tidy up during deletion of this element
     */
    @Override
    public void dispose() {

    }
}
