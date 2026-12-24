<#assign StudioBuildUtils=statics['org.ikasan.studio.core.StudioBuildUtils']>
#---
spring.config.activate.on-profile=studio-debug | debug
# Debug launches update these persistent module triggers. Payloads are logged at INFO.
<#list logTriggers as trigger, action>
ikasan.module.activator.wiretap.logTriggers[${trigger?index?c}]=${StudioBuildUtils.escapeSpringPropertiesValue(trigger.flow())},${trigger.position()?lower_case},${StudioBuildUtils.escapeSpringPropertiesValue(trigger.component())},${action}
</#list>
