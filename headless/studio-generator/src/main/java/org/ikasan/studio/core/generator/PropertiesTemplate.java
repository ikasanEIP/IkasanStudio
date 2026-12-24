package org.ikasan.studio.core.generator;

import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.core.model.ikasan.instance.Module.LogTrigger;
import org.ikasan.studio.core.model.ikasan.instance.decorator.Decorator;

import java.util.LinkedHashMap;
import java.util.Map;

public class PropertiesTemplate extends Generator {
    public static final String MODULE_PROPERTIES_FILENAME = "application";

    private static final String MODULE_PROPERTIES_FTL = "propertiesTemplate_en.ftl";

    public static String create(Module ikasanModule) throws StudioGeneratorException {
        return generateContents(ikasanModule);
    }

    //@todo it might be more efficient to have 1 properties file per flow
    protected static String generateContents(Module ikasanModule) throws StudioGeneratorException {
        Map<String, Object> configs = getBasicTemplateConfigs();
        configs.put(MODULE_TAG, ikasanModule);
        String properties = FreemarkerUtils.generateFromTemplate(ikasanModule.getMetaVersion(), MODULE_PROPERTIES_FTL, configs)
                + "\n# Harness settings are inert until enabled for an IntelliJ launch.\nspring.config.import=optional:classpath:studio-harness.properties,optional:classpath:studio-local.properties\n";
        // Keep the main document and its imports unconditional. Only the last document is profile specific.
        if (ikasanModule.getComponentMeta().isNativeLogTriggers()) {
            Map<LogTrigger, String> triggers = logTriggers(ikasanModule);
            if (!triggers.isEmpty()) {
                configs.put("logTriggers", triggers);
                properties += FreemarkerUtils.generateFromTemplate(ikasanModule.getMetaVersion(), "logTriggersTemplate_en.ftl", configs);
            }
        }
        return properties;
    }

    private static Map<LogTrigger, String> logTriggers(Module module) throws StudioGeneratorException {
        Map<LogTrigger, String> triggers = new LinkedHashMap<>();
        for (LogTrigger removed : module.getRemovedLogTriggers()) triggers.put(removed, "DELETE");
        if (module.getFlows() != null) {
            for (Flow flow : module.getFlows()) {
                for (FlowElement element : flow.ftlGetAllFlowElementsInAnyRouteNoEndpoints()) {
                    for (Decorator log : element.getLogWiretaps()) {
                        triggers.put(new LogTrigger(flow.getIdentity(), log.getPosition(), element.getComponentName()), "INSERT");
                    }
                }
            }
        }
        for (LogTrigger trigger : triggers.keySet()) {
            if (trigger.flow().contains(",") || trigger.component().contains(",")) {
                throw new StudioGeneratorException("Ikasan log trigger names cannot contain a comma. Check flow "
                        + trigger.flow() + " and component " + trigger.component() + ".");
            }
        }
        return triggers;
    }
}
