package org.ikasan.studio.ui.component.properties;

import com.intellij.testFramework.HeavyPlatformTestCase;
import java.util.List;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.model.ikasan.instance.ExceptionResolution;

public class ExceptionCauseHeavyTest extends HeavyPlatformTestCase {
    public void testOptionalCauseDistinguishesRulesForTheSameWrapper() throws Exception {
        String pack = "V5.2.1";
        String wrapper = "java.lang.IllegalStateException.class";
        String cause = "java.io.IOException.class";
        ExceptionResolutionPanel panel = new ExceptionResolutionPanel(
                List.of(wrapper, ExceptionResolution.ruleKey(wrapper, cause, false)), getProject(), true);
        ExceptionResolution rule = new ExceptionResolution(pack);
        ExceptionResolutionEditBox box = new ExceptionResolutionEditBox(getProject(),
                ComponentLibrary.getExceptionResolverMetaMandatory(pack), panel, rule, true);
        box.getExceptionJComboBox().getEditor().setItem("java.lang.IllegalStateException");
        assertFalse(box.getDirectCauseOnly().isEnabled());
        assertFalse(box.doValidateAll().isEmpty());
        box.getCauseField().setText("invalid();");
        assertFalse(box.doValidateAll().isEmpty());
        box.getCauseField().setText(" java.io.IOException ");
        assertTrue(box.getDirectCauseOnly().isEnabled());
        assertFalse(box.doValidateAll().isEmpty());
        box.getDirectCauseOnly().setSelected(true);
        assertEmpty(box.doValidateAll());
        box.updateValueObjectWithEnteredValues();
        assertEquals(wrapper, rule.getExceptionsCaught());
        assertEquals(cause, rule.getCauseClass());
        assertTrue(rule.isDirectCauseOnly());
        assertEquals("ignoreException", rule.getTheAction());
        box.getCauseField().setText("");
        assertFalse(box.getDirectCauseOnly().isEnabled());
        assertFalse(box.doValidateAll().isEmpty());
    }
}
