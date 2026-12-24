package org.ikasan.studio.core.model.ikasan.instance;

import lombok.Builder;
import lombok.Getter;
import lombok.Setter;
import lombok.ToString;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;

import javax.lang.model.SourceVersion;
import java.util.Map;

@Getter
@Setter
@ToString
public class ExceptionResolution extends BasicElement {
    String exceptionsCaught;
    String theAction;
    private String causeClass;
    private boolean directCauseOnly;

    public ExceptionResolution(String metapackVersion) throws StudioBuildException {
        super(ComponentLibrary.getExceptionResolverMetaMandatory(metapackVersion), null);
    }

    public ExceptionResolution(String metapackVersion, String exceptionsCaught, String theAction, Map<String, ComponentProperty> componentProperties) throws StudioBuildException {
        this(metapackVersion, exceptionsCaught, theAction, componentProperties, null, false);
    }

    @Builder(builderMethodName = "exceptionResolutionBuilder")
    private ExceptionResolution(String metapackVersion, String exceptionsCaught, String theAction,
                                Map<String, ComponentProperty> componentProperties, String causeClass,
                                boolean directCauseOnly) throws StudioBuildException {
        super(ComponentLibrary.getExceptionResolverMetaMandatory(metapackVersion), null);
        this.exceptionsCaught = exceptionsCaught;
        this.theAction = theAction;
        this.componentProperties = componentProperties;
        if (causeClass != null || directCauseOnly) {
            if (!ComponentLibrary.getExceptionResolverMetaMandatory(metapackVersion).isSupportsExceptionCauses()) {
                throw new StudioBuildException("Meta-pack " + metapackVersion + " does not support exception cause rules.");
            }
            if (!isClassLiteral(exceptionsCaught) || !isClassLiteral(causeClass)) {
                throw new StudioBuildException("An exception cause rule needs valid exception and cause class literals.");
            }
            this.causeClass = causeClass;
            this.directCauseOnly = directCauseOnly;
        }
    }

    public static boolean isClassLiteral(String value) {
        return value != null && value.endsWith(".class")
                && SourceVersion.isName(value.substring(0, value.length() - ".class".length()));
    }

    /** Preserve class-only keys and allow ordered cause rules for the same outer exception. */
    public static String ruleKey(String exception, String cause, boolean directOnly) {
        return cause == null ? exception : exception + (directOnly ? "#direct:" : "#cause:") + cause;
    }

    public String getRuleKey() {
        return ruleKey(exceptionsCaught, causeClass, directCauseOnly);
    }

    /**
     * For ExceptionResolution, the meta belongs to the ExceptionResolver, but the values belong to the resolution
     * In this case alone, set the properties directly
     * @param key of the property
     * @param value of the property
     */
    public void setPropertyValue(ComponentPropertyMeta componentPropertyMeta, String key, Object value) {
        componentProperties.put(key, new ComponentProperty(componentPropertyMeta, value));
    }
}
