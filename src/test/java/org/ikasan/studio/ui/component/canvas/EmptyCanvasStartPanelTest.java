package org.ikasan.studio.ui.component.canvas;

import com.intellij.openapi.project.Project;
import java.awt.Component;
import java.awt.Container;
import java.awt.Point;
import java.awt.Rectangle;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.swing.JButton;
import javax.swing.SwingUtilities;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.intellij.importer.ImportModuleWizardAction;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.state.StudioSessionOptions;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EmptyCanvasStartPanelTest {
    @Test void choicesAreNativeFocusableButtonsAndStackOnNarrowCanvases() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger creates = new AtomicInteger();
            AtomicInteger imports = new AtomicInteger();
            EmptyCanvasStartPanel panel = new EmptyCanvasStartPanel(creates::incrementAndGet, imports::incrementAndGet);
            panel.setVisible(true);
            JButton create = button(panel, "canvas.start.create");
            JButton importModule = button(panel, "canvas.start.import");
            assertThat(create.isFocusable()).isTrue();
            assertThat(importModule.isFocusable()).isTrue();
            assertThat(create.getAccessibleContext().getAccessibleDescription()).isNotBlank();
            assertThat(importModule.getAccessibleContext().getAccessibleDescription()).isNotBlank();
            panel.layoutWithin(new Rectangle(20, 10, 1200, 500));
            Point createWide = SwingUtilities.convertPoint(create.getParent(), create.getLocation(), panel);
            Point importWide = SwingUtilities.convertPoint(importModule.getParent(), importModule.getLocation(), panel);
            assertThat(createWide.y).isEqualTo(importWide.y);
            assertThat(createWide.x).isLessThan(importWide.x);
            Rectangle narrow = new Rectangle(10, 20, 340, 500);
            panel.layoutWithin(narrow);
            Point createNarrow = SwingUtilities.convertPoint(create.getParent(), create.getLocation(), panel);
            Point importNarrow = SwingUtilities.convertPoint(importModule.getParent(), importModule.getLocation(), panel);
            assertThat(narrow.contains(panel.getBounds())).isTrue();
            assertThat(createNarrow.y).isLessThan(importNarrow.y);
            assertThat(createNarrow.x).isEqualTo(importNarrow.x);
            create.doClick();
            importModule.doClick();
            assertThat(creates.get()).isEqualTo(1);
            assertThat(imports.get()).isEqualTo(1);
        });
    }

    @Test void configuredEmptyCanvasInvokesFullWizardAndHidesChoicesWhenFlowExists() throws Exception {
        Project project = mock(Project.class);
        UiContext context = mock(UiContext.class);
        Module module = mock(Module.class);
        when(project.getService(UiContext.class)).thenReturn(context);
        when(context.getOptions()).thenReturn(new StudioSessionOptions());
        when(context.getIkasanModule()).thenReturn(module);
        when(module.isInitialised()).thenReturn(true);
        when(module.getFlows()).thenReturn(List.of());
        SwingUtilities.invokeAndWait(() -> {
            try (MockedStatic<IkasanStudioSettings> settings = Mockito.mockStatic(IkasanStudioSettings.class);
                 MockedStatic<ImportModuleWizardAction> wizard = Mockito.mockStatic(ImportModuleWizardAction.class)) {
                settings.when(IkasanStudioSettings::areGettingStartedHintsEnabled).thenReturn(false);
                DesignerCanvas canvas = new DesignerCanvas(project);
                try {
                    canvas.setSize(900, 500);
                    EmptyCanvasStartPanel panel = java.util.Arrays.stream(canvas.getComponents())
                            .filter(EmptyCanvasStartPanel.class::isInstance).map(EmptyCanvasStartPanel.class::cast).findFirst().orElseThrow();
                    canvas.syncEmptyCanvasStart(module);
                    assertThat(panel.isVisible()).isTrue();
                    // Hiding optional onboarding hints must not hide these primary entry points.
                    button(panel, "canvas.start.import").doClick();
                    wizard.verify(() -> ImportModuleWizardAction.open(project, canvas));
                    when(module.getFlows()).thenReturn(List.of(mock(Flow.class)));
                    canvas.syncEmptyCanvasStart(module);
                    assertThat(panel.isVisible()).isFalse();
                    button(panel, "canvas.start.import").doClick();
                    wizard.verifyNoMoreInteractions();
                    when(module.getFlows()).thenReturn(List.of());
                    when(context.isModelPersistenceBlocked()).thenReturn(true);
                    canvas.syncEmptyCanvasStart(module);
                    assertThat(panel.isVisible()).isFalse();
                    when(context.isModelPersistenceBlocked()).thenReturn(false);
                    when(module.isInitialised()).thenReturn(false);
                    canvas.syncEmptyCanvasStart(module);
                    assertThat(panel.isVisible()).isFalse();
                } finally { canvas.disposeCanvas(); }
            }
        });
    }

    private static JButton button(Container container, String key) {
        String text = StudioBundle.message(key);
        for (Component component : container.getComponents()) {
            if (component instanceof JButton button && text.equals(button.getText())) return button;
            if (component instanceof Container child) {
                JButton result = findButton(child, text);
                if (result != null) return result;
            }
        }
        throw new AssertionError("Missing button: " + text);
    }

    private static JButton findButton(Container container, String text) {
        for (Component component : container.getComponents()) {
            if (component instanceof JButton button && text.equals(button.getText())) return button;
            if (component instanceof Container child) {
                JButton result = findButton(child, text);
                if (result != null) return result;
            }
        }
        return null;
    }
}
