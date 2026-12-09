package org.ikasan.studio.intellij.metapack;

import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;

/** Modal platform progress keeps filesystem and template work off the EDT while preserving review ordering. */
final class MetaPackUiTasks {
    private MetaPackUiTasks() { }
    static <T> T run(Project project, String title, Callable<T> work) throws Exception {
        return run(project, title, false, work);
    }
    static <T> T run(Project project, String title, boolean cancellable, Callable<T> work) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        boolean completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try { result.set(work.call()); }
            catch (ProcessCanceledException cancelled) { throw cancelled; }
            catch (Exception e) { failure.set(e); }
        }, title, cancellable, project);
        if (failure.get() != null) throw failure.get();
        // A returned manifest means publication completed, even if cancellation arrived just after it.
        if (!completed && result.get() == null) throw new ProcessCanceledException();
        return result.get();
    }
}
