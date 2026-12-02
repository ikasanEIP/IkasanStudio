package org.ikasan.studio.intellij.project;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.ikasan.studio.ui.StudioBundle;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

import java.util.List;

/** Link the workspace reactor explicitly if IntelliJ has not registered its root POM. */
public final class StudioMavenImport {
    private StudioMavenImport() { }

    public static void request(Project project) {
        VirtualFile workspace = StudioProjectFiles.getWorkspaceBaseDir(project);
        VirtualFile pom = workspace == null ? null : workspace.findChild("pom.xml");
        if (pom == null || !pom.isValid() || pom.isDirectory()) {
            throw new IllegalStateException(StudioBundle.message("initialisation.MavenRootMissing"));
        }
        MavenProjectsManager manager = MavenProjectsManager.getInstance(project);
        if (manager.isManagedFile(pom)) {
            manager.forceUpdateAllProjectsOrFindAllAvailablePomFiles();
        } else {
            // Maven's generic reload only discovers new POMs when the IDE is not already Mavenized.
            // An unlinked workspace POM must be added explicitly; never link child POMs separately.
            manager.addManagedFiles(List.of(pom));
        }
    }
}
