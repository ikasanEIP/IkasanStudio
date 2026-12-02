package org.ikasan.studio.intellij.metapack;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.stream.Collectors;
import org.ikasan.studio.core.diagnostics.StudioDiagnosticEvent.Event;
import org.ikasan.studio.core.diagnostics.StudioDiagnosticEvent;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;

/** Unavailable-pack recovery guidance with access to the existing external-pack manager. */
public final class MetaPackNotifications {
    private static final Logger LOG =
            Logger.getInstance(MetaPackNotifications.class);
    private MetaPackNotifications() { }

    public static void showUnavailable(Project project, Map<String, String> problems) {
        if (project.isDisposed()) return;
        LOG.warn(StudioDiagnosticEvent.format(
                Event.NOTIFICATION_WARNING,
                null, null, null, null));
        for (Notification notification : notifications(project, problems)) notification.notify(project);
    }

    static List<Notification> notifications(Project project, Map<String, String> problems) {
        Map<String, String> remaining = new LinkedHashMap<>(problems);
        Map<String, String> retired = new LinkedHashMap<>();
        remaining.entrySet().removeIf(entry -> {
            if (!RetiredSnapshotRemoval.matchesProblemKey(entry.getKey())) return false;
            retired.put(entry.getKey(), entry.getValue());
            return true;
        });
        List<Notification> result = new ArrayList<>();
        if (!retired.isEmpty()) result.add(retiredSnapshot(project, details(retired)));
        if (!remaining.isEmpty()) result.add(unavailable(project, details(remaining)));
        return List.copyOf(result);
    }

    private static String details(Map<String, String> problems) {
        return problems.entrySet().stream().map(entry -> entry.getKey() + ": " + entry.getValue())
                .collect(Collectors.joining("\n"));
    }

    static Notification retiredSnapshot(Project project, String details) {
        String content = StringUtil.escapeXmlEntities(StudioBundle.message("metaPack.RetiredWarning", details))
                .replace("\n", "<br/>");
        Notification notification = NotificationGroupManager.getInstance().getNotificationGroup(StudioUIUtils.NOTIFICATION_GROUP_ID)
                .createNotification(StudioBundle.message("metaPack.RetiredTitle"), content, NotificationType.WARNING);
        notification.addAction(NotificationAction.createSimple(StudioBundle.message("metaPack.Remove"), () -> {
            if (RetiredSnapshotRemoval.request(project)) notification.expire();
        }));
        return notification;
    }

    static Notification unavailable(Project project, String details) {
        // Guidance comes first so a collapsed balloon does not hide the recovery steps.
        // External pack diagnostics are plain text, never notification HTML or links.
        String content = StringUtil.escapeXmlEntities(StudioBundle.message("metaPack.Unavailable", details))
                .replace("\n", "<br/>");
        return NotificationGroupManager.getInstance().getNotificationGroup(StudioUIUtils.NOTIFICATION_GROUP_ID)
                .createNotification(StudioBundle.message("metaPack.UnavailableTitle"), content, NotificationType.WARNING)
                .addAction(NotificationAction.createSimple(StudioBundle.message("metaPack.Manage"),
                        () -> ManageMetaPacksAction.open(project)));
    }
}
