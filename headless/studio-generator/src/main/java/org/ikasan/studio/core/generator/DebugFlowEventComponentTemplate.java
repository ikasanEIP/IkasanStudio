package org.ikasan.studio.core.generator;

import java.util.Map;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.model.ikasan.instance.Module;

/** Renders the shared base for packs using the short flow-event breakpoint stub. */
public final class DebugFlowEventComponentTemplate extends Generator {
    public static final String PACKAGE = "org.ikasan.studio.component";
    public static final String CLASS_NAME = "DebugFlowEventComponent";

    private DebugFlowEventComponentTemplate() { }

    public static boolean isRequired(Module module) {
        return module != null && module.getFlows().stream().flatMap(flow -> flow.getFlowElementsNoExternalEndPoints().stream())
                .anyMatch(component -> component.getComponentMeta().isFlowEventDebug()
                        && "debugFlowEventProbeTemplate.ftl".equals(component.getComponentMeta()
                                .getMetadata(ComponentPropertyMeta.USER_IMPLEMENTED_CLASS_NAME).getUserImplementClassFtlTemplate()));
    }

    public static String create(Module module) throws StudioGeneratorException {
        Map<String, Object> configs = getBasicTemplateConfigs();
        configs.put(STUDIO_PACKAGE_TAG, PACKAGE);
        configs.put(CLASS_NAME_TAG, CLASS_NAME);
        return FreemarkerUtils.generateFromTemplate(module.getMetaVersion(), "debugFlowEventComponentTemplate_en.ftl", configs);
    }
}
