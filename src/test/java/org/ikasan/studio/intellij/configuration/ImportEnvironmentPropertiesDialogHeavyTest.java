package org.ikasan.studio.intellij.configuration;

import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.application.WriteAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.awt.Component;
import java.awt.Container;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.*;
import javax.swing.JButton;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.configuration.GeneratedPropertiesComparison.Property;
import org.ikasan.studio.core.importer.SourceModuleImport.PropertyFile;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class ImportEnvironmentPropertiesDialogHeavyTest extends HeavyPlatformTestCase {
    public void testGeneratedComparisonIncludesNewKeysAndLetsDeveloperEditAnOverride() throws Exception {
        GeneratedPropertiesComparisonDialog dialog = new GeneratedPropertiesComparisonDialog(getProject(), null, List.of(
                new Property("custom.key", "original", null),
                new Property("same", "value", "value"),
                new Property("server.port", "10002", "8080")));
        try {
            JTable table = (JTable) field(dialog, "table");
            assertEquals(Map.of("custom.key", "original"), dialog.selectedValues());
            table.getModel().setValueAt("9090", 2, 1);
            table.getModel().setValueAt(Boolean.FALSE, 0, 4);
            assertEquals(Map.of("server.port", "9090"), dialog.selectedValues());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testDiscoveredPropertiesShowOriginalAndDeveloperOwnedDestinationWithoutWriting() throws Exception {
        PropertyFile discovered = new PropertyFile(
                "src/main/resources/application-int.properties", "custom.value=${SERVICE_VALUE}", "int");
        ImportEnvironmentPropertiesDialog dialog = new ImportEnvironmentPropertiesDialog(getProject(), List.of(discovered));
        try (MockedStatic<StudioProjectFiles> projectFiles = Mockito.mockStatic(StudioProjectFiles.class)) {
            JComponent panel = Objects.requireNonNull(dialog.createCenterPanel());
            assertNull(findButton(panel, StudioBundle.message("configurationSet.title")));
            assertEquals(discovered.text(), contents(dialog).getText());
            assertEquals(StudioBundle.message("environment.contents", discovered.source()), sourceLabel(dialog).getText());
            assertNotNull(findButton(panel, StudioBundle.message("environment.copyAll")));
            assertNotNull(findButton(panel, StudioBundle.message("environment.selectiveCopy")));
            assertNotNull(dialog.doValidate());
            SimpleDiffRequest diff = dialog.comparison();
            assertNotNull(diff);
            assertEquals(discovered.text(), ((DocumentContent) diff.getContents().get(0)).getDocument().getText());
            assertFalse(((DocumentContent) diff.getContents().get(0)).getDocument().isWritable());
            assertNull(field(dialog, "pending"));
            projectFiles.verify(() -> StudioProjectFiles.refreshConfigurationDirectory(getProject()), Mockito.never());
        } finally { dialog.close(DialogWrapper.CANCEL_EXIT_CODE); }
    }

    public void testSuggestedReactorPropertiesAreLoadedWithoutStagingAWrite() throws Exception {
        PropertyFile other = new PropertyFile("config/other.properties", "custom.other=1", "");
        PropertyFile suggested = new PropertyFile("config/orders.properties", "module.name=Orders\ncustom.setting=value", "");
        ImportEnvironmentPropertiesDialog dialog = new ImportEnvironmentPropertiesDialog(
                getProject(), List.of(other, suggested), suggested);
        try {
            assertEquals(suggested.text(), contents(dialog).getText());
            assertEquals(StudioBundle.message("environment.contents", suggested.source()), sourceLabel(dialog).getText());
            contents(dialog).setText("custom.setting=edited");
            assertEquals(StudioBundle.message("environment.contents",
                    StudioBundle.message("environment.editedSource", suggested.source())), sourceLabel(dialog).getText());
            assertNull(field(dialog, "pending"));
            JComboBox<?> sources = (JComboBox<?>) field(dialog, "sources");
            sources.setSelectedItem(other.source());
            assertEquals(other.text(), contents(dialog).getText());
            assertEquals(StudioBundle.message("environment.contents", other.source()), sourceLabel(dialog).getText());
            sources.setSelectedItem(suggested.source());
            assertEquals(suggested.text(), contents(dialog).getText());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testDiscoveredSuggestionCanBeAddedAsBaseInDedicatedManager() throws Exception {
        Path root = Path.of(Objects.requireNonNull(getProject().getBasePath()));
        Path other = root.resolve("original/config/other.properties");
        Path suggested = root.resolve("original/config/orders.properties");
        IkasanRunConfigurationService service = getProject().getService(IkasanRunConfigurationService.class);
        service.rememberDiscoveredConfigurationFiles(List.of(other, suggested), suggested);
        ConfigurationSetDialog dialog = new ConfigurationSetDialog(getProject(), root, null);
        try {
            JComponent panel = Objects.requireNonNull(dialog.createCenterPanel());
            JButton add = findButton(panel, StudioBundle.message("configurationSet.addDiscovered"));
            assertNotNull(add);
            DefaultListModel<?> base = (DefaultListModel<?>) field(dialog, "baseModel");
            assertTrue(base.isEmpty());
            add.doClick();
            assertEquals(1, base.size());
            assertEquals(suggested, base.get(0));
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            service.rememberDiscoveredConfigurationFiles(List.of(), null);
        }
    }

    public void testCopyRevertAndInputEditsRequireFreshExplicitSelectionAndCancelWritesNothing() throws Exception {
        Path root = Files.createTempDirectory("studio-properties-copy");
        Path target = root.resolve(EnvironmentProperties.USER_CONFIGURATION);
        Files.createDirectories(target.getParent());
        Files.writeString(target, "custom.value=destination\nkeep=true\n");
        ImportEnvironmentPropertiesDialog dialog = new ImportEnvironmentPropertiesDialog(getProject(), root);
        try (MockedStatic<StudioProjectFiles> projectFiles = Mockito.mockStatic(StudioProjectFiles.class)) {
            contents(dialog).setText("custom.value=original-secret\n");
            ((JButton) field(dialog, "copyAllButton")).doClick();
            assertNull(dialog.doValidate());
            assertEquals("custom.value=original-secret\n", field(dialog, "pending"));
            assertEquals("custom.value=original-secret\n", contents(dialog).getText());
            SimpleDiffRequest diff = dialog.comparison();
            assertNotNull(diff);
            Document pendingDocument = ((DocumentContent) diff.getContents().get(1)).getDocument();
            assertEquals("custom.value=original-secret\n", pendingDocument.getText());
            ((JButton) field(dialog, "revertButton")).doClick();
            assertNotNull(dialog.doValidate());
            assertFalse(pendingDocument.isWritable());
            ((JButton) field(dialog, "copyAllButton")).doClick();
            contents(dialog).setText("custom.value=revised\n");
            assertNotNull(dialog.doValidate());
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            assertEquals("custom.value=destination\nkeep=true\n", Files.readString(target));
            assertFalse(Files.exists(root.resolve(".gitignore")));
            assertFalse(Files.exists(root.resolve("config")));
            projectFiles.verify(() -> StudioProjectFiles.refreshConfigurationDirectory(getProject()), Mockito.never());
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            FileUtil.delete(root.toFile());
        }
    }

    public void testPartialPreviewPreservesOriginalAndDestinationUntilImport() throws Exception {
        Path root = Files.createTempDirectory("studio-properties-merge");
        Path target = root.resolve(EnvironmentProperties.USER_CONFIGURATION);
        Files.createDirectories(target.getParent());
        Files.writeString(target, "host=destination\r\nkeep=true\r\n");
        ImportEnvironmentPropertiesDialog dialog = new ImportEnvironmentPropertiesDialog(getProject(), root);
        try (MockedStatic<StudioProjectFiles> projectFiles = Mockito.mockStatic(StudioProjectFiles.class)) {
            String original = "host=original\nextra=not-selected\n";
            contents(dialog).setText(original);
            SimpleDiffRequest diff = dialog.comparison();
            assertNotNull(diff);
            assertEquals(original, ((DocumentContent) diff.getContents().get(0)).getDocument().getText());
            Document right = ((DocumentContent) diff.getContents().get(1)).getDocument();
            assertEquals("host=destination\nkeep=true\n", right.getText());
            WriteAction.run(() -> right.setText("host=original\nkeep=true\n"));
            dialog.acceptComparison();
            assertNull(dialog.doValidate());
            assertEquals("host=original\r\nkeep=true\r\n", field(dialog, "pending"));
            assertEquals(original, contents(dialog).getText());
            assertEquals("host=destination\r\nkeep=true\r\n", Files.readString(target));
            projectFiles.verify(() -> StudioProjectFiles.refreshConfigurationDirectory(getProject()), Mockito.never());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            FileUtil.delete(root.toFile());
        }
    }

    private JButton findButton(Container parent, String text) {
        for (Component component : parent.getComponents()) {
            if (component instanceof JButton button && text.equals(button.getText())) return button;
            if (component instanceof Container child) {
                JButton found = findButton(child, text);
                if (found != null) return found;
            }
        }
        return null;
    }

    private JTextArea contents(ImportEnvironmentPropertiesDialog dialog) throws Exception { return (JTextArea) field(dialog, "contents"); }
    private JLabel sourceLabel(ImportEnvironmentPropertiesDialog dialog) throws Exception { return (JLabel) field(dialog, "sourceLabel"); }
    private Object field(Object owner, String name) throws Exception {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(owner);
    }
}
