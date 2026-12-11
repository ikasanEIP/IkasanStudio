package org.ikasan.studio.intellij.documentation;

import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.util.concurrent.Callable;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation.Document;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.jetbrains.annotations.NotNull;

/** Opens the exact installed pack's documentation, without network or project file writes. */
public final class ComponentDocumentationViewer {
    private ComponentDocumentationViewer() { }

    public static boolean available(ComponentMeta component) {
        return component != null && component.getDocumentation() != null && !component.getDocumentation().isBlank();
    }

    public static void open(Project project, ComponentMeta component) {
        if (project == null || project.isDisposed() || !available(component)) return;
        try {
            String directory = component.getIconResourceDirectory();
            if (directory == null) throw new IOException("Missing component resource directory");
            String[] parts = directory.split("/", 4);
            if (parts.length != 4) throw new IOException("Invalid component resource directory");
            String packId = parts[2];
            String path = ComponentDocumentation.path(packId, component);
            open(project, component.getDisplayName(), path, null, () -> ComponentDocumentation.load(packId, component));
        } catch (IOException invalid) { warn(project, invalid); }
    }

    static void openRelative(Project project, ComponentDocumentationFile current, DocumentationHtml.Link link) {
        try {
            String path = current.document.resolveRelative(link.target());
            open(project, current.componentName, path, link.anchor(), () -> current.document.openRelative(link.target()));
        } catch (IOException invalid) { warn(project, invalid); }
    }

    private static void open(Project project, String component, String path, String anchor, Callable<Document> load) {
        if (project.isDisposed() || focusExisting(project, path, anchor)) return;
        EditorColorsScheme scheme = EditorColorsManager.getInstance().getGlobalScheme();
        ProgressManager.getInstance().run(new Task.Backgroundable(project, StudioBundle.message("componentDoc.Loading"), true) {
            private ComponentDocumentationFile file;
            @Override public void run(@NotNull ProgressIndicator indicator) {
                try {
                    indicator.checkCanceled();
                    Document document = load.call();
                    DocumentationHtml.Rendered rendered = DocumentationHtml.render(document, scheme);
                    indicator.checkCanceled();
                    file = new ComponentDocumentationFile(component, document, rendered, anchor);
                } catch (RuntimeException failure) { throw failure; }
                catch (Exception failure) { throw new IllegalStateException(failure.getMessage(), failure); }
            }
            @Override public void onSuccess() {
                if (!project.isDisposed() && file != null && !focusExisting(project, path, anchor)) {
                    FileEditorManager.getInstance(project).openFile(file, true);
                }
            }
            @Override public void onThrowable(@NotNull Throwable failure) {
                if (!project.isDisposed()) warn(project, failure);
            }
        });
    }

    private static boolean focusExisting(Project project, String path, String anchor) {
        FileEditorManager manager = FileEditorManager.getInstance(project);
        for (VirtualFile file : manager.getOpenFiles()) {
            if (file instanceof ComponentDocumentationFile doc && doc.document.resourcePath().equals(path)) {
                for (FileEditor editor : manager.openFile(file, true)) {
                    if (editor instanceof ComponentDocumentationEditor documentation && anchor != null) documentation.scrollTo(anchor);
                }
                return true;
            }
        }
        return false;
    }

    private static void warn(Project project, Throwable failure) {
        StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("componentDoc.LoadFailed", failure.getMessage()));
    }
}
