package org.ikasan.studio.intellij.navigation;

import com.intellij.ide.projectView.ProjectView;
import com.intellij.ide.projectView.ProjectViewNode;
import com.intellij.ide.projectView.impl.AbstractProjectViewPane;
import com.intellij.openapi.util.ActionCallback;
import com.intellij.openapi.vfs.VirtualFile;
import javax.swing.JTree;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.TreePath;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StudioUserSourceTreeTest {
    @Test
    void selectsJavaSourceRootOrFallsBackToUserModule() {
        VirtualFile application = mock(VirtualFile.class);
        VirtualFile java = mock(VirtualFile.class);
        VirtualFile user = mock(VirtualFile.class);
        when(java.isDirectory()).thenReturn(true);
        when(user.isDirectory()).thenReturn(true);
        when(application.findChild("user")).thenReturn(user);
        when(application.findFileByRelativePath("user/src/main/java")).thenReturn(java);
        assertSame(java, StudioNavigator.userSourceDirectory(application));
        when(application.findFileByRelativePath("user/src/main/java")).thenReturn(null);
        assertSame(user, StudioNavigator.userSourceDirectory(application));
        assertNull(StudioNavigator.userSourceDirectory(null));
    }

    @Test
    void expandsSelectedDirectoryWithoutRequestingFocus() {
        ProjectView view = mock(ProjectView.class);
        VirtualFile directory = mock(VirtualFile.class);
        AbstractProjectViewPane pane = mock(AbstractProjectViewPane.class);
        JTree tree = mock(JTree.class);
        ProjectViewNode<?> node = mock(ProjectViewNode.class);
        TreePath path = new TreePath(new DefaultMutableTreeNode(node));
        when(node.getVirtualFile()).thenReturn(directory);
        when(view.getCurrentProjectViewPane()).thenReturn(pane);
        when(pane.getTree()).thenReturn(tree);
        when(tree.getSelectionPath()).thenReturn(path);
        when(view.selectCB(null, directory, false)).thenReturn(ActionCallback.DONE);
        StudioNavigator.expandSelectedDirectory(view, directory);
        verify(tree).expandPath(path);
        verify(view).selectCB(null, directory, false);
        clearInvocations(tree);
        when(node.getVirtualFile()).thenReturn(mock(VirtualFile.class));
        StudioNavigator.expandSelectedDirectory(view, directory);
        verify(tree, never()).expandPath(any());
    }
}
