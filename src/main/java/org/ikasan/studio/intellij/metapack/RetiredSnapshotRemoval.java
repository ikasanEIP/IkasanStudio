package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import java.nio.file.Path;
import java.util.List;
import org.ikasan.studio.core.metapack.loading.MetaPackStore;
import org.ikasan.studio.core.metapack.loading.MetaPackStore.Entry;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;

/** Focused recovery for the retired, formerly distributed Ikasan 5 snapshot. */
final class RetiredSnapshotRemoval {
    static final String PACK_ID = "V5.0.1-SNAPSHOT";
    private RetiredSnapshotRemoval() { }

    static boolean matchesProblemKey(String key) {
        return PACK_ID.equals(key) || key.replace('\\', '/').endsWith("/" + PACK_ID + ".jar");
    }

    static Entry findInstalled(List<Entry> entries) {
        List<Entry> matches = entries.stream().filter(entry -> PACK_ID.equals(entry.id())).toList();
        return matches.size() == 1 ? matches.get(0) : null;
    }

    static boolean request(Project project) {
        if (project.isDisposed()) return false;
        String title = StudioBundle.message("metaPack.RetiredTitle");
        Path directory = new StudioMetaPackDirectoryProvider().directory();
        try {
            Entry selected = MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Loading"),
                    () -> findInstalled(MetaPackStore.list(directory)));
            if (project.isDisposed()) return false;
            if (selected != null && "remove".equals(selected.pending())) {
                StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("metaPack.RetiredRemovalScheduled"));
                return true;
            }
            if (selected == null || selected.problem() != null || selected.pending() != null || selected.sha256() == null) {
                Messages.showInfoMessage(project, StudioBundle.message("metaPack.RetiredRemovalUnavailable"), title);
                return false;
            }
            if (Messages.showOkCancelDialog(project,
                    StudioBundle.message("metaPack.ConfirmRemove", selected.id(), selected.revision()),
                    title, StudioBundle.message("metaPack.Remove"), StudioBundle.message("button.Cancel"),
                    Messages.getWarningIcon()) != Messages.OK || project.isDisposed()) return false;
            MetaPackUiTasks.run(project, StudioBundle.message("metaPack.Progress"), () -> {
                MetaPackStore.stageRemoval(selected.file(), directory, selected.sha256());
                return null;
            });
            StudioUIUtils.displayIdeaInfoMessage(project, StudioBundle.message("metaPack.RetiredRemovalScheduled"));
            return true;
        } catch (ProcessCanceledException cancelled) { throw cancelled; }
        catch (Exception failure) {
            if (!project.isDisposed()) Messages.showErrorDialog(project,
                    StudioBundle.message("metaPack.RetiredRemovalFailed", failure.getMessage()), title);
            return false;
        }
    }
}
