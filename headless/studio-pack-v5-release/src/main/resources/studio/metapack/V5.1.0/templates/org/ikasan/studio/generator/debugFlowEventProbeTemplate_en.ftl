<#assign StudioBuildUtils=statics['org.ikasan.studio.core.StudioBuildUtils']>
<#assign className=StudioBuildUtils.substitutePlaceholderInPascalCase(module, flow, flowElement, flowElement.getPropertyValue('userImplementedClassName'))>
package ${studioPackageTag};

import org.ikasan.studio.component.DebugFlowEventComponent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component("${studioPackageTag}.${className}")
public final class ${className} extends DebugFlowEventComponent {
    private static final Logger LOGGER = LoggerFactory.getLogger(${className}.class);

    @Override
    protected void debug(EventSnapshot snapshot) {
        // Set a breakpoint on the next line to inspect the event snapshot.
        LOGGER.debug("Flow event probe invoked for payload type {}", snapshot.payload().type());
    }
}
