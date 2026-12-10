package org.ikasan.studio.intellij.editor;

import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.vfs.VirtualFile;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/** Bounded, deferred canvas restoration at a matched component pause. EDT only. */
final class DebugCanvasSelection {
    // Newer debugger implementations navigate asynchronously; selection may precede the pause
    // notification, or a second automatic navigation may follow the first restoration.
    private static final long LATE_PAUSE_WINDOW = TimeUnit.SECONDS.toNanos(2);
    private static final long FOLLOW_UP_WINDOW = TimeUnit.MILLISECONDS.toNanos(750);
    private static final int MAX_RETURNS_PER_PAUSE = 2;

    private final FileEditorManager editors;
    private final BooleanSupplier enabled;
    private final BooleanSupplier disposed;
    private final Predicate<String> pausedDebugSource;
    private final LongSupplier pauseRevision;
    private final Consumer<Runnable> later;
    private final LongSupplier nanoTime;
    private long selectionRevision;
    private long restoredPause = -1;
    private long suppressedPause = -1;
    private long firstReturnTime;
    private int returns;
    private Navigation pending;

    private record Navigation(VirtualFile canvas, VirtualFile source, long selection, long observedPause, long time) { }

    DebugCanvasSelection(FileEditorManager editors, BooleanSupplier enabled, BooleanSupplier disposed,
                         Predicate<String> pausedDebugSource, LongSupplier pauseRevision, Consumer<Runnable> later) {
        this(editors, enabled, disposed, pausedDebugSource, pauseRevision, later, System::nanoTime);
    }

    DebugCanvasSelection(FileEditorManager editors, BooleanSupplier enabled, BooleanSupplier disposed,
                         Predicate<String> pausedDebugSource, LongSupplier pauseRevision, Consumer<Runnable> later,
                         LongSupplier nanoTime) {
        this.editors = editors;
        this.enabled = enabled;
        this.disposed = disposed;
        this.pausedDebugSource = pausedDebugSource;
        this.pauseRevision = pauseRevision;
        this.later = later;
        this.nanoTime = nanoTime;
    }

    void selectionChanged(VirtualFile previous, VirtualFile selected, boolean userInput) {
        long selection = ++selectionRevision;
        pending = null; // Any subsequent navigation invalidates an earlier candidate.
        if (disposed.getAsBoolean() || !enabled.getAsBoolean()) return;
        if (userInput) {
            suppressedPause = pauseRevision.getAsLong();
            return;
        }
        if (!(previous instanceof IkasanStudioVirtualFile) || selected == null || previous.equals(selected)) return;
        long pause = pauseRevision.getAsLong();
        Navigation navigation = new Navigation(previous, selected, selection, pause, nanoTime.getAsLong());
        if (pausedDebugSource.test(selected.getPath())) {
            scheduleReturn(navigation, pause);
        } else {
            // Do not guess that navigation is a breakpoint. Correlate only with a newly resolved
            // pause of this exact source, within a short window and with no intervening selection.
            pending = navigation;
        }
    }

    void pauseLocationChanged() {
        Navigation navigation = pending;
        if (navigation == null) return;
        if (disposed.getAsBoolean() || !enabled.getAsBoolean()
                || navigation.selection() != selectionRevision
                || nanoTime.getAsLong() - navigation.time() > LATE_PAUSE_WINDOW
                || !editors.isFileOpen(navigation.canvas()) || !isSelected(navigation.source())) {
            pending = null;
            return;
        }
        long pause = pauseRevision.getAsLong();
        if (pause != navigation.observedPause() && pausedDebugSource.test(navigation.source().getPath())) {
            pending = null;
            scheduleReturn(navigation, pause);
        }
    }

    private boolean canReturn(long pause) {
        return pause != suppressedPause && (pause != restoredPause
                || returns < MAX_RETURNS_PER_PAUSE && nanoTime.getAsLong() - firstReturnTime <= FOLLOW_UP_WINDOW);
    }

    private boolean isSelected(VirtualFile file) {
        return Arrays.stream(editors.getSelectedFiles()).anyMatch(file::equals);
    }

    private void scheduleReturn(Navigation navigation, long pause) {
        if (!canReturn(pause)) return;
        later.accept(() -> {
            if (disposed.getAsBoolean() || !enabled.getAsBoolean() || navigation.selection() != selectionRevision
                    || pause != pauseRevision.getAsLong() || !canReturn(pause)
                    || !editors.isFileOpen(navigation.canvas()) || !pausedDebugSource.test(navigation.source().getPath())
                    || !isSelected(navigation.source())) return;
            if (pause != restoredPause) {
                restoredPause = pause;
                firstReturnTime = nanoTime.getAsLong();
                returns = 0;
            }
            returns++;
            // Preserve debugger tool-window focus and reuse the existing Studio editor.
            editors.openFile(navigation.canvas(), false);
        });
    }
}
