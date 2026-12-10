package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.AnAction;
import java.util.Arrays;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.impl.LaterInvocator;
import com.intellij.openapi.fileChooser.FileChooser;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.testFramework.PlatformTestUtil;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.DefaultListModel;
import javax.swing.Action;
import javax.swing.JButton;
import javax.swing.JList;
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
        ActionGroup tools = (ActionGroup) manager.getAction("IkasanStudio.Tools.VersionsMetaPacks");
        assertNotNull(tools);
        assertTrue(Arrays.asList(tools.getChildren(null)).contains(manage));
        assertFalse(Arrays.asList(tools.getChildren(null)).contains(install));
    }

    @SuppressWarnings("unchecked")
    public void testManagerOffersRestartOnlyWhenChangesArePending() throws Exception {
        MetaPackManagerDialog dialog = new MetaPackManagerDialog(getProject());
        JButton restartButton = null;
        Timer activeTimer = null;
        Border original = null;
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

            DefaultListModel<Entry> model = (DefaultListModel<Entry>) field(dialog, "model");
            JList<?> packs = (JList<?>) field(dialog, "packs");
            model.addElement(new Entry("Updating", "1.0.0", Path.of("custom.jar"), "update", null, "hash"));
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
            model.addElement(new Entry("Removing", "1.0.0", Path.of("custom.jar"), "remove", null, "hash"));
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
            DefaultListModel<Entry> model = (DefaultListModel<MetaPackStore.Entry>) field(dialog, "model");
            model.addElement(new MetaPackStore.Entry("CustomPack", "1.0.0", Path.of("custom.jar"), null, null, "hash"));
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
        AtomicReference<FileChooserDescriptor> captured = new AtomicReference<>();
        Object marker = new Object();
        try (MockedStatic<FileChooser> chooser = mockStatic(FileChooser.class, invocation -> {
            if (invocation.getMethod().getName().equals("chooseFiles")) {
                assertTrue(ApplicationManager.getApplication().isDispatchThread());
                captured.set(invocation.getArgument(0));
            }
            return null; // No selection: never perform an installation or update.
        })) {
            LaterInvocator.enterModal(marker);
            try {
                open.run();
                PlatformTestUtil.waitWithEventsDispatching("Warmed meta-pack chooser did not open in modal context",
                        () -> captured.get() != null, 10);
                assertFalse(captured.get().isChooseMultiple());
                assertEquals(StudioBundle.message(titleKey), captured.get().getTitle());
            } finally { LaterInvocator.leaveModal(marker); }
        }
    }

    private Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
