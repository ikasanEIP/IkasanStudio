package org.ikasan.studio.intellij.project;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileSystem;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class StudioImportedRootsTest {
    private VirtualFile root(String path) {
        return root(path, true);
    }

    private VirtualFile root(String path, boolean caseSensitive) {
        VirtualFile root = mock(VirtualFile.class);
        when(root.isValid()).thenReturn(true);
        //noinspection UnstableApiUsage
        when(root.isCaseSensitive()).thenReturn(caseSensitive);
        when(root.getPath()).thenReturn(path);
        when(root.toString()).thenReturn("Decorated VirtualFile[" + path + "]");
        return root;
    }

    @Test void applicationPathFallsBackToProjectPathBeforeTheIdeApplicationExists() {
        Project project = mock(Project.class);
        when(project.getBasePath()).thenReturn("/example");
        try (MockedStatic<ApplicationManager> ide = mockStatic(ApplicationManager.class)) {
            //noinspection ResultOfMethodCallIgnored
            ide.when(ApplicationManager::getApplication).thenReturn(null);
            assertThat(StudioProjectFiles.getWorkspaceBaseDir(project)).isNull();
            assertThat(StudioProjectFiles.getApplicationBasePath(project)).isEqualTo("/example");
        }
    }

    @Test void usesVirtualFilePathsAndIgnoresAnotherProjectsGeneratedDirectory() {
        VirtualFile unrelated = root("/other/generated");
        VirtualFile generated = root("/example/generated");
        assertThat(StudioProjectFiles.findGeneratedContentRoot("/example", new VirtualFile[]{unrelated, generated}))
                .isSameAs(generated);
        when(generated.isValid()).thenReturn(false);
        assertThat(StudioProjectFiles.findGeneratedContentRoot("/example", new VirtualFile[]{unrelated, generated})).isNull();
    }

    @Test void acceptsSplitContentRootsBelowTheGeneratedModule() {
        VirtualFile source = root("/example/generated/src/main");
        VirtualFile generated = root("/example/generated");
        VirtualFileSystem fs = mock(VirtualFileSystem.class);
        when(source.getFileSystem()).thenReturn(fs);
        when(fs.findFileByPath("/example/generated")).thenReturn(generated);
        assertThat(StudioProjectFiles.findGeneratedContentRoot("/example", new VirtualFile[]{source})).isSameAs(generated);
    }

    @Test void matchesDifferentPathCasingOnlyOnCaseInsensitiveFileSystems() {
        VirtualFile caseSensitive = root("C:/dev/ik5/generated");
        VirtualFile caseInsensitive = root("C:/dev/ik5/generated", false);
        assertThat(StudioProjectFiles.findGeneratedContentRoot("C:/dev/Ik5", new VirtualFile[]{caseSensitive}))
                .isNull();
        assertThat(StudioProjectFiles.findGeneratedContentRoot("C:/dev/Ik5", new VirtualFile[]{caseInsensitive}))
                .isSameAs(caseInsensitive);
    }

    @Test void usesRegisteredCasingWhenResolvingSplitContentRoots() {
        VirtualFile source = root("C:/dev/ik5/jar/generated/src/main", false);
        VirtualFile generated = root("C:/dev/ik5/jar/generated");
        VirtualFileSystem fs = mock(VirtualFileSystem.class);
        when(source.getFileSystem()).thenReturn(fs);
        when(fs.findFileByPath("C:/dev/ik5/jar/generated")).thenReturn(generated);
        assertThat(StudioProjectFiles.findGeneratedContentRoot("C:/dev/Ik5", new VirtualFile[]{source}))
                .isSameAs(generated);
    }

    @Test void aProjectRootAloneDoesNotPretendThatMavenHasImportedTheGeneratedModule() {
        assertThat(StudioProjectFiles.findGeneratedContentRoot("/example",
                new VirtualFile[]{root("/example"), root("/example/generated-other")})).isNull();
    }
}
