package org.ikasan.studio.intellij.metapack;

import com.intellij.notification.NotificationAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.Project;
import com.intellij.testFramework.HeavyPlatformTestCase;
import org.ikasan.studio.ui.StudioBundle;
import static org.mockito.Mockito.*;
import com.intellij.notification.Notification;
import java.util.List;
import java.util.Map;

public class MetaPackNotificationsHeavyTest extends HeavyPlatformTestCase {
    public void testRecoveryGuidancePrecedesEscapedValidationDetailsAndOffersManager() {
        Notification notification = MetaPackNotifications.unavailable(getProject(), "broken-pack: invalid <rule> & value");
        try {
            assertEquals(StudioBundle.message("metaPack.UnavailableTitle"), notification.getTitle());
            String content = notification.getContent();
            String manager = StudioBundle.message("metaPack.Manage");
            assertTrue(content.contains(manager));
            assertTrue(content.contains("ikasan-studio/meta-packs"));
            assertTrue(content.indexOf(manager) < content.indexOf("broken-pack"));
            assertTrue(content.contains("&lt;rule&gt; &amp; value"));
            assertFalse(content.contains("invalid <rule>"));
            assertEquals(1, notification.getActions().size());
            assertEquals(StudioBundle.message("metaPack.Manage"),
                    notification.getActions().get(0).getTemplatePresentation().getText());
        } finally { notification.expire(); }
    }

    public void testRetiredSnapshotOffersOnlyFocusedRemovalRatherThanMaintenance() {
        List<Notification> notifications = MetaPackNotifications.notifications(getProject(),
                Map.of("V5.0.1-SNAPSHOT", "old <revision>"));
        try {
            assertEquals(1, notifications.size());
            Notification notification = notifications.get(0);
            assertEquals(StudioBundle.message("metaPack.RetiredTitle"), notification.getTitle());
            assertTrue(notification.getContent().contains("V5.1.0"));
            assertTrue(notification.getContent().contains("&lt;revision&gt;"));
            assertEquals(1, notification.getActions().size());
            assertEquals(StudioBundle.message("metaPack.Remove"),
                    notification.getActions().get(0).getTemplatePresentation().getText());
        } finally { notifications.forEach(Notification::expire); }
    }

    public void testOtherUnavailablePacksStillHaveSeparateMaintenanceGuidance() {
        List<Notification> notifications = MetaPackNotifications.notifications(getProject(),
                Map.of("C:\\settings\\meta-packs\\V5.0.1-SNAPSHOT.jar", "old snapshot", "CustomPack", "invalid"));
        try {
            assertEquals(2, notifications.size());
            assertEquals(StudioBundle.message("metaPack.Remove"), notifications.get(0).getActions().get(0).getTemplatePresentation().getText());
            assertEquals(StudioBundle.message("metaPack.Manage"), notifications.get(1).getActions().get(0).getTemplatePresentation().getText());
            assertFalse(notifications.get(0).getContent().contains("CustomPack"));
            assertFalse(notifications.get(1).getContent().contains("old snapshot"));
        } finally { notifications.forEach(Notification::expire); }
    }

    public void testRetiredRemovalActionDoesNothingForDisposedProject() {
        Project project = mock(Project.class);
        when(project.isDisposed()).thenReturn(true);
        Notification notification = MetaPackNotifications.retiredSnapshot(project, "retired");
        try {
            ((NotificationAction) notification.getActions().get(0)).actionPerformed(mock(AnActionEvent.class), notification);
            verify(project).isDisposed();
            verifyNoMoreInteractions(project);
        } finally { notification.expire(); }
    }

    public void testManagerActionDoesNotReopenADisposedProject() {
        Project project = mock(Project.class);
        when(project.isDisposed()).thenReturn(true);
        Notification notification = MetaPackNotifications.unavailable(project, "broken-pack");
        try {
            ((NotificationAction) notification.getActions().get(0)).actionPerformed(mock(AnActionEvent.class), notification);
            verify(project).isDisposed();
            verifyNoMoreInteractions(project);
        } finally { notification.expire(); }
    }
}
