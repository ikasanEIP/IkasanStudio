package org.ikasan.studio.intellij;

import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.Separator;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.util.Arrays;
import java.util.List;
import org.ikasan.studio.ui.StudioBundle;

/** Verifies the actual platform-registered menus, not just the plugin.xml text. */
public class StudioToolsMenuHeavyTest extends HeavyPlatformTestCase {
    private static final String PREFIX = "IkasanStudio.";
    private static final String TOOLS = PREFIX + "Tools";

    public void testToolsMenuKeepsPrimaryActionsAndGroupsRelatedActionsInOrder() {
        assertChildren(TOOLS, "OpenEditor", "SetupProject", "AdoptModule", "ManageConfigurationSets", "Distribution", "Tools.ImportExport", "Tools.Testing",
                "Tools.VersionsMetaPacks", "Tools.AIAssistance", "Tools.ModelTools", "Tools.Diagnostics");
        assertChildren(TOOLS + ".ImportExport", "ImportModuleWizard", "ImportSourceModule", "ImportEnvironmentProperties", "ExportModule", "ExportModelDocuments");
        assertChildren(TOOLS + ".Testing", "GenerateVerification", "GenerateFlowTest");
        assertChildren(TOOLS + ".VersionsMetaPacks", "ManageMetaPacks", "ChangeMetaPack", "AdoptMetaPackRevision",
                "MigrateVersion", "RestoreMigration", "ExportOfflineTools");
        assertChildren(TOOLS + ".AIAssistance", "ConnectAI", "ImportAIProposal", "ReviewLatestAIProposal");
        assertChildren(TOOLS + ".ModelTools", "ReplaceReferences", "RepairModel");
        assertChildren(TOOLS + ".Diagnostics", "ImportReport", "CollectDiagnostics");
        // Still available via Find Action and existing keymaps, but not a Tools menu entry.
        assertNotNull(ActionManager.getInstance().getAction(PREFIX + "InstallMetaPack"));
    }

    private static void assertChildren(String groupId, String... expected) {
        ActionManager manager = ActionManager.getInstance();
        AnAction action = manager.getAction(groupId);
        assertInstanceOf(action, DefaultActionGroup.class);
        DefaultActionGroup group = (DefaultActionGroup) action;
        assertTrue(group.isPopup());
        assertEquals(StudioBundle.message("group." + groupId + ".text").replace("&&", "&"), group.getTemplatePresentation().getText());
        List<String> actual = Arrays.stream(group.getChildren(manager)).filter(child -> !(child instanceof Separator))
                .map(manager::getId).toList();
        assertEquals(Arrays.stream(expected).map(id -> PREFIX + id).toList(), actual);
    }
}
