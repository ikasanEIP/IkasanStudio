package org.ikasan.studio.intellij.navigation;

import com.intellij.ide.projectView.ProjectView;
import com.intellij.ide.projectView.ProjectViewNode;
import com.intellij.ide.projectView.impl.AbstractProjectViewPane;
import com.intellij.openapi.wm.ToolWindow;
import com.intellij.openapi.wm.ToolWindowId;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.util.ui.tree.TreeUtil;
import javax.swing.JTree;
import javax.swing.tree.TreePath;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.intellij.project.StudioProjectInitialisationService;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Supplier;

public final class StudioNavigator {
    private static final Logger LOG = Logger.getInstance("#Navigator");
    private StudioNavigator () {}

    /** First-use orientation: reveal developer sources without stealing focus from the designer. */
    public static void revealUserJavaSources(Project project) {
        ReadAction.nonBlocking(() -> userSourceDirectory(StudioProjectFiles.getProjectBaseDir(project)))
                .expireWith(project.getService(StudioProjectInitialisationService.class))
                .finishOnUiThread(ModalityState.nonModal(), target -> {
                    if (project.isDisposed() || target == null || !target.isValid()) return;
                    ToolWindowManager manager = ToolWindowManager.getInstance(project);
                    manager.invokeLater(() -> {
                        if (project.isDisposed() || !target.isValid()) return;
                        ToolWindow window = manager.getToolWindow(ToolWindowId.PROJECT_VIEW);
                        Runnable reveal = () -> {
                            if (!project.isDisposed() && target.isValid())
                                expandSelectedDirectory(ProjectView.getInstance(project), target);
                        };
                        if (window != null && !window.isVisible()) window.show(reveal);
                        else reveal.run();
                    });
                })
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    static VirtualFile userSourceDirectory(VirtualFile applicationRoot) {
        if (applicationRoot == null) return null;
        String root = StudioProjectFiles.common(applicationRoot) ? "jar" : "user";
        VirtualFile source = applicationRoot.findFileByRelativePath(root + "/src/main/java");
        if (source != null && source.isDirectory()) return source;
        VirtualFile user = applicationRoot.findChild(root);
        return user != null && user.isDirectory() ? user : null;
    }

    static void expandSelectedDirectory(ProjectView view, VirtualFile target) {
        view.selectCB(null, target, false).doWhenDone(() -> {
            AbstractProjectViewPane pane = view.getCurrentProjectViewPane();
            if (pane == null) return;
            JTree tree = pane.getTree();
            if (tree == null) return;
            TreePath path = tree.getSelectionPath();
            ProjectViewNode<?> node = TreeUtil.getLastUserObject(ProjectViewNode.class, path);
            if (node != null && target.equals(node.getVirtualFile())) tree.expandPath(path);
        });
    }

    /**
     * Resolves an arbitrary on-disk file (not necessarily inside a project content root, e.g. the embedded
     * test FTP server's seed file) to the IntelliJ VFS and opens it in an editor tab - callers never need to
     * depend on {@code VirtualFile}/{@code LocalFileSystem} themselves (see
     * ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters). Safe to call off the EDT; the actual
     * navigation is deferred via invokeLater.
     * @param path of the file to open, may be null
     * @return true if the file was found and an open was scheduled, false if it could not be resolved
     */
    public static boolean openFileByNioPath(Project project, Path path) {
        return openFileByNioPath(project, path, 1);
    }

    /** Open a reported source location; line numbers are one-based. */
    public static boolean openFileByNioPath(Project project, Path path, int line) {
        VirtualFile virtualFile = path == null ? null : LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (virtualFile == null) {
            return false;
        }
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) new OpenFileDescriptor(project, virtualFile, Math.max(0, line - 1), 0).navigate(true);
        });
        return true;
    }

    /**
     * Resolves an arbitrary on-disk directory (e.g. the embedded test FTP server's root) to the IntelliJ VFS
     * and selects it in the Project view - same rationale/threading as {@link #openFileByNioPath}.
     * @param path of the directory to select, may be null
     * @return true if the directory was found and a selection was scheduled, false if it could not be resolved
     */
    public static boolean selectInProjectView(Project project, Path path) {
        VirtualFile virtualFile = path == null ? null : LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path);
        if (virtualFile == null) {
            return false;
        }
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) ProjectView.getInstance(project).selectCB(null, virtualFile, true);
        });
        return true;
    }

    /**
     * Navigates to a {@link NavigationTarget} resolved by a view handler - lets callers outside the
     * {@code intellij} package (e.g. NavigateToCodeAction/NavigateToPropertiesAction) trigger navigation without
     * themselves depending on {@code com.intellij.psi.*} (see
     * ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters).
     * @param target to navigate to; a no-op if null or {@link NavigationTarget#isPresent()} is false
     * @param preferOffset true to navigate to {@link NavigationTarget#offset()} when the target has a non-zero
     *                     one, false to always navigate to the top of the resolved element
     */
    public static void navigateToSource(Project project, NavigationTarget target, boolean preferOffset) {
        if (target == null || !target.isPresent()) {
            return;
        }
        navigateToSourceAsync(project, target::elementToNavigateTo,
                preferOffset && target.offset() != 0 ? target.offset() : null, null);
    }

    public static void navigateToOriginalBuilder(Project project, FlowOwnership.Original original) {
        navigateToSourceAsync(project, () -> originalBuilderMethod(project, original), null,
                StudioBundle.message("adoption.builderMissing", original.configuration(), original.bean()));
    }

    // Resolve the current method in the reviewed source file. The line saved at adoption can drift.
    static PsiMethod originalBuilderMethod(Project project, FlowOwnership.Original original) {
        String location = original.location();
        if (project.getBasePath() == null || location == null || !location.matches("jar/src/main/java/.+\\.java:[0-9]+")) return null;
        String relative = location.substring(0, location.lastIndexOf(':'));
        if (relative.contains("..") || relative.contains("\\")) return null;
        try {
            Path path = EnvironmentProperties.safePath(Path.of(project.getBasePath()), relative);
            VirtualFile file = LocalFileSystem.getInstance().findFileByNioFile(path);
            if (file == null || !(PsiManager.getInstance(project).findFile(file) instanceof PsiJavaFile java)) return null;
            for (PsiClass type : java.getClasses()) {
                if (original.configuration().equals(type.getQualifiedName())) {
                    PsiMethod[] methods = type.findMethodsByName(original.bean(), false);
                    return methods.length == 1 ? methods[0] : null;
                }
            }
        } catch (IOException | IllegalArgumentException failure) {
            LOG.debug("Cannot resolve original flow source", failure);
        }
        return null;
    }

    private record ResolvedNavigation(VirtualFile virtualFile, int offset) {}

    /**
     * Every caller here (a canvas double-click, a "Jump to code" menu item) reaches this already running on the
     * EDT - {@code PsiElement#isValid()}/{@code getContainingFile()} touch the stub index, which IntelliJ
     * 2024.3+ hard-refuses to do synchronously there ("Slow operations are prohibited on EDT" - see
     * SlowOperations.assertSlowOperationsAreAllowed). {@link ReadAction#nonBlocking} runs that PSI resolution on
     * a pooled thread under a read action, then hops back to the EDT - at the default modality, since callers
     * here are plain canvas actions, not a modal dialog with its own modality to match (contrast
     * StudioPsiUtils's callers) - to do the actual editor open/navigate, which itself must stay on the EDT.
     * The Studio project service cancels the read action on project close or plugin unload.
     * @param offset null to navigate to the resolved element's own text offset, otherwise navigate to this
     *               specific offset instead (both still resolved off the EDT, since PsiElement#getTextOffset()
     *               is itself PSI access).
     */
    private static void navigateToSourceAsync(Project project, Supplier<PsiElement> resolve, Integer offset, String missingMessage) {
        ReadAction.nonBlocking(() -> {
                    PsiElement classToNavigateTo = resolve.get();
                    if (classToNavigateTo == null || !classToNavigateTo.isValid()) {
                        return null;
                    }
                    PsiFile containingFile = classToNavigateTo.getContainingFile();
                    VirtualFile virtualFile = containingFile != null ? containingFile.getVirtualFile() : null;
                    if (virtualFile == null || !containingFile.isValid()) {
                        return null;
                    }
                    int resolvedOffset = offset != null ? offset : classToNavigateTo.getTextOffset();
                    return new ResolvedNavigation(virtualFile, resolvedOffset);
                })
                .expireWith(project.getService(StudioProjectInitialisationService.class))
                .finishOnUiThread(ModalityState.defaultModalityState(), resolved -> {
                    if (resolved == null) {
                        LOG.debug("STUDIO: Navigation source is no longer available");
                        if (missingMessage != null && !project.isDisposed())
                            StudioUIUtils.displayIdeaWarnMessage(project, missingMessage);
                        return;
                    }
                    if (!project.isDisposed() && resolved.virtualFile().isValid()) {
                        new OpenFileDescriptor(project, resolved.virtualFile(), resolved.offset()).navigate(true);
                    }
                })
                .submit(AppExecutorUtil.getAppExecutorService());
    }
}
