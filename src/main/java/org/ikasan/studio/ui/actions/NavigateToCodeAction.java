package org.ikasan.studio.ui.actions;

import com.intellij.openapi.project.Project;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.navigation.NavigationTarget;
import org.ikasan.studio.intellij.navigation.StudioNavigator;
import org.ikasan.studio.core.model.ikasan.instance.BasicElement;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.viewmodel.AbstractViewHandlerIntellij;
import org.ikasan.studio.ui.viewmodel.ViewHandlerCache;

import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;

public class NavigateToCodeAction implements ActionListener {
   private final Project project;
   private final BasicElement ikasanBasicElement;
   boolean jumpToLine;

   public NavigateToCodeAction(Project project, BasicElement ikasanBasicElement, boolean jumpToLine) {
      this.project = project;
      this.ikasanBasicElement = ikasanBasicElement;
      this.jumpToLine = jumpToLine;
   }

   @Override
   public void actionPerformed(ActionEvent actionEvent) {
      FlowOwnership.Original original = StudioProjectFiles.originalBuilder(project, ikasanBasicElement);
      if (original != null) {
         StudioNavigator.navigateToOriginalBuilder(project, original);
         return;
      }
      AbstractViewHandlerIntellij viewHandler = ViewHandlerCache.getAbstractViewHandler(project, ikasanBasicElement);
      if (viewHandler != null) {
         NavigationTarget target = viewHandler.getCodeNavigationTarget();
         if (target.offset() != 0 && jumpToLine) {
            StudioUIUtils.displayMessage(project, StudioBundle.message("message.JumpToOffset", target.offset()));
         }
         StudioNavigator.navigateToSource(project, target, jumpToLine);
      }
   }
}
