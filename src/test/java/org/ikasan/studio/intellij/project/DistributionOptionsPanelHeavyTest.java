package org.ikasan.studio.intellij.project;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.util.Arrays;
import javax.swing.JComboBox;
import javax.swing.JTextField;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.project.DistributionSettings;
import org.ikasan.studio.ui.StudioBundle;

public class DistributionOptionsPanelHeavyTest extends HeavyPlatformTestCase {
    public void testDistributionActionUsesLocalisedPresentation() {
        AnAction action = ActionManager.getInstance().getAction("IkasanStudio.Distribution");
        assertNotNull(action);
        assertEquals(StudioBundle.message("action.IkasanStudio.Distribution.text"),
                action.getTemplatePresentation().getText());
        assertEquals(StudioBundle.message("action.IkasanStudio.Distribution.description"),
                action.getTemplatePresentation().getDescription());
    }

    public void testOnlyActiveOptionsAreValidatedAndSupportedByTheSelectedPack() throws Exception {
        DistributionOptionsPanel panel = new DistributionOptionsPanel();
        MetaPackManifest pack = ComponentLibrary.getMetaPackManifest("V4.1.6");
        panel.configure(pack, DistributionSettings.defaults(pack, "sample"));
        assertEquals(new DistributionSettings(DistributionProfile.IKASAN_SHELL, "sample", true, true), panel.settings());
        DistributionSettings standalone = new DistributionSettings(DistributionProfile.STUDIO_STANDALONE, "sample", false, false);
        panel.configure(pack, standalone);
        JComboBox<?> profiles = (JComboBox<?>) Arrays.stream(panel.getComponents())
                .filter(JComboBox.class::isInstance).findFirst().orElseThrow();
        JTextField name = (JTextField) Arrays.stream(panel.getComponents())
                .filter(JTextField.class::isInstance).findFirst().orElseThrow();
        assertFalse(name.isVisible());
        profiles.setSelectedItem(DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE);
        assertTrue(name.isVisible());
        name.setText("orders");
        assertEquals(new DistributionSettings(DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE, "orders", true, true),
                panel.settings());
        name.setText("../invalid");
        assertNotNull(panel.validateOptions());
        profiles.setSelectedItem(DistributionProfile.STUDIO_STANDALONE);
        assertNull(panel.validateOptions());
        assertEquals(standalone, panel.settings());
        panel.configure(ComponentLibrary.getMetaPackManifest("V3.3.9"), standalone);
        profiles.setSelectedItem(DistributionProfile.IKASAN_SHELL);
        assertEquals(new DistributionSettings(DistributionProfile.IKASAN_SHELL, "sample", true, false), panel.settings());
    }
}
