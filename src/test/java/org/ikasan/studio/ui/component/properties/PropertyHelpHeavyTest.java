package org.ikasan.studio.ui.component.properties;

import com.intellij.testFramework.HeavyPlatformTestCase;
import java.awt.Component;
import java.awt.Container;
import javax.swing.*;
import org.ikasan.studio.core.metapack.model.ComponentPropertyMeta;
import org.ikasan.studio.core.model.ikasan.instance.ComponentProperty;
import org.ikasan.studio.ui.StudioBundle;

public class PropertyHelpHeavyTest extends HeavyPlatformTestCase {
    public void testMandatoryFirstTimeFieldRetainsHelpWhenInvalidAndDoesNotChangeDraft() {
        ComponentPropertyMeta meta = ComponentPropertyMeta.builder().propertyName("filterField")
                .mandatory(true).propertyDataType(String.class)
                .helpText("<p>Provide a Boolean expression evaluated against the payload.</p>").build();
        ComponentProperty property = new ComponentProperty(meta);
        ComponentPropertyEditRow row = new ComponentPropertyEditRow(getProject(), property, true);
        JFormattedTextField input = row.getInputField().getPropertyValueField();
        assertFalse(row.doValidateAll().isEmpty());
        assertTrue(input.getToolTipText().contains("Boolean expression"));
        assertTrue(input.getToolTipText().contains("Validation:"));
        assertTrue(row.getPropertyTitleField().getToolTipText().contains("Boolean expression"));
        assertMenu(row.getPropertyTitleField(), "propertyHelp.open", "button.Copy");
        assertMenu(input, "propertyHelp.open", "propertyHelp.cut", "button.Copy", "propertyHelp.paste", "textCopy.selectAll");

        HtmlScrollingDisplayPanel panel = PropertyHelpSupport.createHelpPanel(meta);
        JTextPane help = find(panel, JTextPane.class);
        assertNotNull(help);
        assertFalse(help.isEditable());
        assertFalse("Text height must remain content-driven for scrolling", help.isPreferredSizeSet());
        assertTrue(help.getText().contains("Boolean expression"));
        assertTrue(help.getText().contains("filterField"));
        assertNull(property.getValue());
        assertEquals("", input.getText());
        assertFalse(row.doValidateAll().isEmpty());
    }

    public void testChoiceBooleanAndReadonlyFieldsUseTheSamePropertyHelp() {
        ComponentPropertyMeta bool = ComponentPropertyMeta.builder().propertyName("enabled")
                .propertyDataType(Boolean.class).helpText("Enable the filter.").build();
        ComponentInput booleanInput = new ComponentPropertyEditRow(getProject(), new ComponentProperty(bool), false).getInputField();
        assertMenu(booleanInput.getTrueBox(), "propertyHelp.open");
        assertMenu(booleanInput.getFalseBox(), "propertyHelp.open");
        ComponentPropertyMeta choice = ComponentPropertyMeta.builder().propertyName("mode").choices(java.util.List.of("one", "two"))
                .choicesEditable(true).propertyDataType(String.class).helpText("Select the mode.").build();
        ComponentInput choiceInput = new ComponentPropertyEditRow(getProject(), new ComponentProperty(choice), false).getInputField();
        assertMenu(choiceInput.getPropertyChoiceValueField(), "propertyHelp.open");
        assertMenu((JComponent) choiceInput.getPropertyChoiceValueField().getEditor().getEditorComponent(), "propertyHelp.open", "propertyHelp.paste");
        ComponentPropertyMeta readOnly = ComponentPropertyMeta.builder().propertyName("id").propertyDataType(String.class)
                .readOnlyProperty(true).build();
        JFormattedTextField text = new ComponentPropertyEditRow(getProject(), new ComponentProperty(readOnly, "abc"), false)
                .getInputField().getPropertyValueField();
        assertFalse(text.isEditable());
        assertMenu(text, "propertyHelp.open", "button.Copy");
        JTextPane absent = find(PropertyHelpSupport.createHelpPanel(readOnly), JTextPane.class);
        assertNotNull(absent);
        assertTrue(absent.getText().contains("does not provide a description"));
    }

    public void testClassTypeHelpShowsDeveloperOwnedSourceLocation() {
        ComponentPropertyMeta meta = ComponentPropertyMeta.builder().propertyName("toType")
                .usageDataType(ComponentPropertyMeta.CLASS_LITERAL)
                .helpText("The output type of the converter.").build();
        String tooltip = PropertyHelpSupport.tooltip(meta, "Required");
        assertTrue(tooltip.contains("output type"));
        assertTrue(tooltip.contains("jar/user/src/main/java"));
        assertTrue(tooltip.contains("Choose Class"));
        assertTrue(tooltip.contains("Validation:"));
        JTextPane help = find(PropertyHelpSupport.createHelpPanel(meta), JTextPane.class);
        assertNotNull(help);
        assertTrue(help.getText().contains("jar/user/src/main/java"));
        assertFalse(PropertyHelpSupport.tooltip(ComponentPropertyMeta.builder().propertyName("name")
                .helpText("A name").build(), null).contains("jar/user/src/main/java"));
    }

    public void testExistingPopupActionsArePreserved() {
        JTextField input = new JTextField("draft");
        JPopupMenu existing = new JPopupMenu();
        JMenuItem custom = new JMenuItem("Existing action");
        existing.add(custom);
        input.setComponentPopupMenu(existing);
        PropertyHelpSupport.installInput(input, ComponentPropertyMeta.builder().propertyName("field").helpText("Description").build());
        assertSame(existing, input.getComponentPopupMenu());
        assertSame(custom, existing.getComponent(0));
        assertMenu(input, "propertyHelp.open");
    }

    private static void assertMenu(JComponent component, String... keys) {
        JPopupMenu menu = component.getComponentPopupMenu();
        assertNotNull(menu);
        for (String key : keys) {
            String label = StudioBundle.message(key);
            assertTrue("Missing context menu action " + label, java.util.Arrays.stream(menu.getComponents())
                    .anyMatch(child -> child instanceof JMenuItem item && label.equals(item.getText())));
        }
    }

    private static <T extends Component> T find(Container container, Class<T> type) {
        for (Component child : container.getComponents()) {
            if (type.isInstance(child)) return type.cast(child);
            if (child instanceof Container nested) {
                T result = find(nested, type);
                if (result != null) return result;
            }
        }
        return null;
    }
}
