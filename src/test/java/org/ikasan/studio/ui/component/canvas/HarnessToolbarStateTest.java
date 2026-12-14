package org.ikasan.studio.ui.component.canvas;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.IconLoader;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.List;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.actions.HarnessControlActions.HarnessStatus;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class HarnessToolbarStateTest {
    @Test
    void keepsModuleControlsVisibleWhenToolbarWraps() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEADING));
            JPanel harness = new JPanel();
            harness.setPreferredSize(new Dimension(240, 48));
            JPanel module = new JPanel();
            module.setPreferredSize(new Dimension(500, 48));
            toolbar.add(harness);
            toolbar.add(module);

            int narrowWidth = 600;
            toolbar.setSize(narrowWidth, CanvasPanel.toolbarHeight(toolbar, narrowWidth));
            toolbar.doLayout();
            assertThat(module.getY()).isGreaterThan(harness.getY());
            assertThat(module.getY() + module.getHeight()).isLessThanOrEqualTo(toolbar.getHeight());

            int wideWidth = 800;
            toolbar.setSize(wideWidth, CanvasPanel.toolbarHeight(toolbar, wideWidth));
            toolbar.doLayout();
            assertThat(module.getY()).isEqualTo(harness.getY());
        });
    }

    @Test
    void showsRunningServicesAndRestoresIdlePresentationWithoutHidingRecoveryActions() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            // Standalone JUnit tests may start before the IDE activates its icon loader.
            // On that path getDisabledIcon deliberately returns the original icon. Exercise
            // real IDE icon derivation, without leaving global icon activation changed.
            boolean activateHere = IconLoader.getDisabledIcon(AllIcons.Actions.Suspend) == AllIcons.Actions.Suspend;
            if (activateHere) IconLoader.activate();
            try {
                JButton start = new JButton();
                JButton stop = new JButton();
                CanvasPanel.updateHarnessState(start, stop, List.of());
                assertThat(stop.isEnabled()).isFalse();
                assertThat(stop.getDisabledIcon()).isNotNull().isNotSameAs(stop.getIcon());
                assertThat(start.getIcon()).isSameAs(AllIcons.Actions.Execute);
                assertThat(start.getToolTipText()).isEqualTo(StudioBundle.message("tooltip.StartHarnesses"));

                CanvasPanel.updateHarnessState(start, stop, List.of("FTP", "SMTP"));
                assertThat(start.getIcon()).isNotSameAs(AllIcons.Actions.Execute);
                assertThat(start.getToolTipText()).contains("FTP, SMTP");
                assertThat(stop.getToolTipText()).contains("FTP, SMTP");
                assertThat(start.getAccessibleContext().getAccessibleDescription()).isEqualTo(start.getToolTipText());
                assertThat(start.isEnabled()).isTrue();
                assertThat(stop.isEnabled()).isTrue();
                BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = image.createGraphics();
                try { start.getIcon().paintIcon(start, graphics, 0, 0); }
                finally { graphics.dispose(); }

                Icon ownedIcon = start.getIcon();
                HarnessStatus shared = new HarnessStatus(List.of(), List.of(StudioBundle.message("harness.smtp.sharedAvailable")));
                CanvasPanel.updateHarnessState(start, stop, shared);
                assertThat(start.getIcon()).isNotSameAs(AllIcons.Actions.Execute).isNotSameAs(ownedIcon);
                assertThat(stop.isEnabled()).isFalse();
                assertThat(CanvasPanel.harnessTitle(shared)).isEqualTo(StudioBundle.message("label.HarnessSharedOnly"));
                assertThat(stop.getToolTipText()).startsWith(StudioBundle.message("tooltip.NoOwnedHarnessesRunning"));
                assertThat(start.getToolTipText()).contains(StudioBundle.message("harness.smtp.sharedAvailable"));
                CanvasPanel.updateHarnessState(start, stop, List.of());
                assertThat(stop.isEnabled()).isFalse();
                assertThat(stop.getDisabledIcon()).isNotNull().isNotSameAs(stop.getIcon());
                assertThat(start.getIcon()).isSameAs(AllIcons.Actions.Execute);
                assertThat(stop.getToolTipText()).isEqualTo(StudioBundle.message("tooltip.NoOwnedHarnessesRunning"));
            } finally {
                if (activateHere) IconLoader.deactivate();
            }
        });
    }
}
