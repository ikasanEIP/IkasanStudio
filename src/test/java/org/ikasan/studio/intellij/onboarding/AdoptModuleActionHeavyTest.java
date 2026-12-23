package org.ikasan.studio.intellij.onboarding;

import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.util.ui.UIUtil;
import java.nio.file.Path;
import java.util.List;
import javax.swing.JComponent;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Inspection;
import org.ikasan.studio.core.project.ExistingModuleAdoption.Row;
import org.ikasan.studio.core.project.FlowOwnership;
import org.ikasan.studio.ui.StudioBundle;

public class AdoptModuleActionHeavyTest extends HeavyPlatformTestCase {
    public void testSingleTransferPreservesOtherOwnersAndFullReviewAllowsSelection() {
        Inspection inspection = new Inspection("orders", "V4.1.6", "17", List.of(
                retained("Orders"), retained("Invoices"), new Row("Shipping", List.of(), null, true)),
                List.of(), List.of(), List.of(), "snapshot", new ApplicationLayout("orders", true, true));
        Path root = Path.of(getProject().getBasePath());
        AdoptModuleAction.Review transfer = new AdoptModuleAction.Review(getProject(), root, "{}", inspection, "Orders");
        try {
            JComponent single = transfer.createCenterPanel();
            assertTrue(choice(single, "Orders").isSelected());
            assertFalse(choice(single, "Orders").isEnabled());
            assertFalse(choice(single, "Invoices").isSelected());
            assertFalse(choice(single, "Invoices").isEnabled());
            assertTrue(choice(single, "Shipping").isSelected());
            assertFalse(choice(single, "Shipping").isEnabled());
            assertNull(choice(single, StudioBundle.message("adoption.spring")));
        } finally {
            transfer.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
        AdoptModuleAction.Review review = new AdoptModuleAction.Review(getProject(), root, "{}", inspection, null);
        try {
            JComponent all = review.createCenterPanel();
            assertFalse(choice(all, "Orders").isSelected());
            assertTrue(choice(all, "Orders").isEnabled());
            assertTrue(choice(all, "Invoices").isEnabled());
            assertTrue(choice(all, "Shipping").isSelected());
            assertFalse(choice(all, "Shipping").isEnabled());
            assertNotNull(choice(all, StudioBundle.message("adoption.spring")));
        } finally {
            review.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    private static Row retained(String name) {
        FlowOwnership.Original original = new FlowOwnership.Original("example." + name, "build",
                "jar/src/main/java/example/" + name + ".java:6", "0".repeat(64));
        return new Row(name, List.of("Receive", "Send"), original, false);
    }

    private static JBCheckBox choice(JComponent content, String name) {
        return UIUtil.uiTraverser(content).filter(JBCheckBox.class)
                .filter(box -> name.equals(box.getText())).first();
    }
}
