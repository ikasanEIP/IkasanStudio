package org.ikasan.studio.ui.actions;

import com.intellij.openapi.project.Project;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import org.ikasan.studio.core.generation.GenerationRequest;
import org.ikasan.studio.core.model.ikasan.instance.BasicElement;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_POSITION;
import org.ikasan.studio.core.model.ikasan.instance.decorator.DECORATOR_TYPE;
import org.ikasan.studio.core.model.ikasan.instance.decorator.Decorator;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;
import org.ikasan.studio.ui.UiContext;

public class DecoratorComponentAction implements ActionListener {
   private final Project project;
   private final BasicElement ikasanBasicElement;
   private final DECORATOR_TYPE decoratorType;
   private final DECORATOR_POSITION beforeOrAfter;
   private final boolean isAdd;

   public DecoratorComponentAction(Project project, BasicElement ikasanBasicElement, boolean isAdd, DECORATOR_TYPE decoratorType, DECORATOR_POSITION beforeOrAfter) {
      this.project = project;
      this.ikasanBasicElement = ikasanBasicElement;
      this.decoratorType = decoratorType;
      this.beforeOrAfter = beforeOrAfter;
      this.isAdd = isAdd;
   }
   /**
    * doDelete for component under mouse
    * @param actionEvent the event to be processed
    */
   @Override
   public void actionPerformed(ActionEvent actionEvent) {
      if (StudioProjectFiles.isJavaManaged(project, ikasanBasicElement)) return;
      if (ikasanBasicElement instanceof FlowElement ikasanFlowComponent &&
         !(ikasanBasicElement.getComponentMeta().isDebug())) {

         Module module = project.getService(UiContext.class).getIkasanModule();
         boolean nativeLogging = decoratorType == DECORATOR_TYPE.LogWiretap && module.getComponentMeta().isNativeLogTriggers();
         if (decoratorType == DECORATOR_TYPE.Wiretap) {
            module.setWiretapManagementEnabled(true);
         } else if (nativeLogging) {
            String flow = ikasanFlowComponent.getContainingFlow().getIdentity();
            String component = ikasanFlowComponent.getComponentName();
            if (flow.contains(",") || component.contains(",")) {
               StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.LogTriggerComma"));
               return;
            }
            Module.LogTrigger trigger = new Module.LogTrigger(flow, beforeOrAfter, component);
            if (isAdd) module.getRemovedLogTriggers().remove(trigger);
            else module.getRemovedLogTriggers().add(trigger);
         }

         if (isAdd) {
            ikasanFlowComponent.addDecorator(
                    Decorator.decoratorBuilder()
                            .type(decoratorType.toString())
                            .name(beforeOrAfter.toString() + " " + ikasanFlowComponent.getIdentity())
                            .configurationId("0")
                            .configurable(false)
                            .timeToLive(decoratorType == DECORATOR_TYPE.Wiretap
                                    ? Decorator.DEFAULT_WIRETAP_TIME_TO_LIVE : null)
                            .build()
            );
         } else {
            ikasanFlowComponent.removeDecorator(decoratorType, beforeOrAfter);
         }
         StudioProjectFiles.refreshCodeFromModelAndCauseRedraw(project,
                 decoratorType == DECORATOR_TYPE.Wiretap || nativeLogging
                         ? GenerationRequest.properties()
                         : GenerationRequest.moduleStructure(ikasanFlowComponent.getContainingFlow()));
      } else {
         StudioUIUtils.displayIdeaWarnMessage(project, StudioBundle.message("message.WiretapCanOnlyBeAddedToANonDebugFlowElements"));
      }
   }
}
