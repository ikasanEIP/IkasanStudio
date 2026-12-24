package org.ikasan.studio.intellij.migration;

import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.testFramework.HeavyPlatformTestCase;
import org.ikasan.studio.core.TestFixtures;
import org.ikasan.studio.ui.StudioBundle;

import java.util.List;

public class ChangeMetaPackDialogHeavyTest extends HeavyPlatformTestCase {
    public void testChangePackActionAndChooserDoNotOfferImportRewriting() {
        assertInstanceOf(ActionManager.getInstance().getAction("IkasanStudio.ChangeMetaPack"), ChangeMetaPackAction.class);
        MigrationTargetDialog chooser = new MigrationTargetDialog(getProject(), "V5.1.0", new String[]{"CustomV5"}, true);
        try {
            assertEquals(StudioBundle.message("dialog.ChangeMetaPack"), chooser.getTitle());
            assertEquals("CustomV5", chooser.targetVersion());
            assertFalse(chooser.updateUserImports());
            assertInstanceOf(chooser.getPreferredFocusedComponent(), ComboBox.class);
        } finally { chooser.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testUpdateIsAdvertisedOnlyOnTheEarlierRelease() throws Exception {
        assertEquals(StudioBundle.message("migration.updateAvailable", "V5.2.1"),
                MigrateIkasanVersionAction.actionText(TestFixtures.getMyFirstModuleIkasanModule("V5.1.0", List.of())));
        assertEquals(StudioBundle.message("action.IkasanStudio.MigrateVersion.text"),
                MigrateIkasanVersionAction.actionText(TestFixtures.getMyFirstModuleIkasanModule("V5.2.1", List.of())));
    }

    public void testMinorUpdateKeepsDeveloperImports() {
        MigrationTargetDialog chooser = new MigrationTargetDialog(getProject(), "V5.1.0", new String[]{"V5.2.1"}, false);
        try {
            assertEquals("V5.2.1", chooser.targetVersion());
            assertFalse(chooser.updateUserImports());
        } finally { chooser.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testRuntimeMigrationStillOffersRecommendedImportRewriting() {
        MigrationTargetDialog chooser = new MigrationTargetDialog(getProject(), "V3.3.9", new String[]{"V4.1.6"}, false);
        try {
            assertEquals(StudioBundle.message("dialog.MigrateIkasanVersion"), chooser.getTitle());
            assertEquals("V4.1.6", chooser.targetVersion());
            assertTrue(chooser.updateUserImports());
        } finally { chooser.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }
}
