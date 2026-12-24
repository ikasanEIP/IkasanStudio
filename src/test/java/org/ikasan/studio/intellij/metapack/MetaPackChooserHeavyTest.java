package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.progress.util.ProgressWindow;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.Disposer;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.swing.Action;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JList;
import javax.swing.JTextArea;
import javax.swing.Timer;
import javax.swing.border.Border;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.ikasan.studio.core.metapack.loading.MetaPackStore;
import org.ikasan.studio.ui.StudioBundle;
import org.mockito.MockedStatic;

import static org.mockito.Mockito.*;

public class MetaPackChooserHeavyTest extends HeavyPlatformTestCase {
    public void testToolsMenuOnlyContainsManagerButRetainsInstallAction() {
        ActionManager manager = ActionManager.getInstance();
        AnAction install = manager.getAction("IkasanStudio.InstallMetaPack");
        AnAction manage = manager.getAction("IkasanStudio.ManageMetaPacks");
        assertNotNull(install);
        assertNotNull(manage);
        DefaultActionGroup tools = (DefaultActionGroup) manager.getAction("IkasanStudio.Tools.VersionsMetaPacks");
        assertNotNull(tools);
        List<AnAction> children = Arrays.asList(tools.getChildren(manager));
        assertTrue(children.contains(manage));
        assertFalse(children.contains(install));
    }

    @SuppressWarnings("unchecked")
    public void testManagerOffersRestartOnlyWhenChangesArePending() throws Exception {
        MetaPackManagerDialog dialog = new MetaPackManagerDialog(getProject());
        JButton restartButton;
        Timer activeTimer;
        Border original;
        String pulseProperty = "ikasan.studio.attentionPulseTimer";
        try {
            Action restart = (Action) field(dialog, "restartAction");
            assertTrue(Arrays.asList(dialog.createActions()).contains(restart));
            assertEquals(StudioBundle.message("metaPack.RestartNow"), restart.getValue(Action.NAME));
            assertFalse(restart.isEnabled());
            Method getButton = DialogWrapper.class.getDeclaredMethod("getButton", Action.class);
            getButton.setAccessible(true);
            restartButton = (JButton) getButton.invoke(dialog, restart);
            assertNotNull(restartButton);
            original = restartButton.getBorder();
            assertNull(restartButton.getClientProperty(pulseProperty));

            DefaultListModel<MetaPackManagerDialog.PackRow> model = (DefaultListModel<MetaPackManagerDialog.PackRow>) field(dialog, "model");
            JList<?> packs = (JList<?>) field(dialog, "packs");
            model.addElement(new MetaPackManagerDialog.PackRow(new Entry("Updating", "1.0.0", Path.of("custom.jar"), "update", null, "hash")));
            packs.setSelectedIndex(0);
            boolean supported = ApplicationManager.getApplication().isRestartCapable();
            assertEquals(supported, restart.isEnabled());
            Timer firstTimer = (Timer) restartButton.getClientProperty(pulseProperty);
            assertEquals(supported, firstTimer != null && firstTimer.isRunning());
            model.clear();
            assertFalse(restart.isEnabled());
            assertNull(restartButton.getClientProperty(pulseProperty));
            assertSame(original, restartButton.getBorder());
            if (firstTimer != null) assertFalse(firstTimer.isRunning());

            // A new pending removal re-arms attention; closing the manager must stop it.
            model.addElement(new MetaPackManagerDialog.PackRow(new Entry("Removing", "1.0.0", Path.of("custom.jar"), "remove", null, "hash")));
            packs.setSelectedIndex(0);
            activeTimer = (Timer) restartButton.getClientProperty(pulseProperty);
            assertEquals(supported, activeTimer != null && activeTimer.isRunning());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
        assertNotNull(restartButton);
        assertNull(restartButton.getClientProperty(pulseProperty));
        assertSame(original, restartButton.getBorder());
        if (activeTimer != null) assertFalse(activeTimer.isRunning());
    }

    public void testInstallUsesWarmedChooserWhileModal() {
        AnActionEvent event = mock(AnActionEvent.class);
        when(event.getProject()).thenReturn(getProject());
        assertWarmedChooser(() -> new InstallMetaPackAction().actionPerformed(event), "metaPack.ChooseJar");
    }

    @SuppressWarnings("unchecked")
    public void testManagerListsBundledRevisionsWithoutExternalLifecycleActions() throws Exception {
        MetaPackManagerDialog dialog = new MetaPackManagerDialog(getProject());
        try {
            dialog.reload();
            JList<MetaPackManagerDialog.PackRow> packs = (JList<MetaPackManagerDialog.PackRow>) field(dialog, "packs");
            for (String id : List.of("V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1")) {
                int index = -1;
                for (int row = 0; row < packs.getModel().getSize(); row++) {
                    if (packs.getModel().getElementAt(row).id().equals(id)) {
                        index = row;
                        break;
                    }
                }
                assertTrue("Expected bundled meta-pack " + id, index >= 0);
                packs.setSelectedIndex(index);
                MetaPackManagerDialog.PackRow selected = packs.getSelectedValue();
                assertNull(selected.external());
                assertFalse(selected.revision().isBlank());
                assertEquals(StudioBundle.message("metaPack.ManageBundledNote"),
                        ((JTextArea) field(dialog, "note")).getText());
                for (String action : List.of("update", "remove", "history", "restore", "cancelPending")) {
                    assertFalse(action + " should be disabled for bundled packs", ((JButton) field(dialog, action)).isEnabled());
                }
                assertTrue(((JButton) field(dialog, "install")).isEnabled());
            }
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testManagerInstallIsEnabledWithoutSelectionAndUsesWarmedChooser() throws Exception {
        MetaPackManagerDialog dialog = new MetaPackManagerDialog(getProject());
        try {
            JButton install = (JButton) field(dialog, "install");
            assertTrue(install.isEnabled());
            assertFalse(((JButton) field(dialog, "update")).isEnabled());
            assertWarmedChooser(install::doClick, "metaPack.ChooseJar");
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    @SuppressWarnings("unchecked")
    public void testUpdateUsesWarmedChooserWhileManagerIsModal() throws Exception {
        MetaPackManagerDialog dialog = new MetaPackManagerDialog(getProject());
        try {
            DefaultListModel<MetaPackManagerDialog.PackRow> model = (DefaultListModel<MetaPackManagerDialog.PackRow>) field(dialog, "model");
            model.addElement(new MetaPackManagerDialog.PackRow(new MetaPackStore.Entry("CustomPack", "1.0.0", Path.of("custom.jar"), null, null, "hash")));
            ((JList<?>) field(dialog, "packs")).setSelectedIndex(0);
            Method choose = MetaPackManagerDialog.class.getDeclaredMethod("chooseUpdate");
            choose.setAccessible(true);
            assertWarmedChooser(() -> {
                try { choose.invoke(dialog); }
                catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            }, "metaPack.Update");
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    private void assertWarmedChooser(Runnable open, String titleKey) {
        CompletableFuture<FileChooserDescriptor> opened = new CompletableFuture<>();
        ProgressWindow modal = new ProgressWindow(false, getProject());
        try (MockedStatic<FileChooser> chooser = mockStatic(FileChooser.class)) {
            chooser.when(() -> FileChooser.chooseFiles(any(), eq(getProject()), any(), any(), any()))
                    .thenAnswer(invocation -> {
                        assertTrue(ApplicationManager.getApplication().isDispatchThread());
                        assertNotSame(ModalityState.nonModal(), ModalityState.current());
                        opened.complete(invocation.getArgument(0));
                        return null; // No selection, so no installation or update.
                    });
            modal.startBlocking(open, opened.completeOnTimeout(null, 10, TimeUnit.SECONDS));
            FileChooserDescriptor descriptor = opened.join();
            assertNotNull("Warmed meta-pack chooser did not open in modal context", descriptor);
            assertFalse(descriptor.isChooseMultiple());
            assertEquals(StudioBundle.message(titleKey), descriptor.getTitle());
        } finally {
            Disposer.dispose(modal);
        }
    }

    private Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
