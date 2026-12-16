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
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview;
import org.ikasan.studio.core.importer.SourceModuleImport.PropertyFile;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

public class ImportEnvironmentPropertiesDialogHeavyTest extends HeavyPlatformTestCase {
    public void testPlaceholderReviewUsesTheSelectedDestinationAndCancellingFinalReviewWritesNothing() throws Exception {
        Path root = Files.createTempDirectory("studio-placeholder-import");
        Path target = root.resolve(EnvironmentProperties.USER_CONFIGURATION);
        Path generated = root.resolve(EnvironmentProperties.APPLICATION_CONFIGURATION);
        Files.createDirectories(target.getParent());
        Files.createDirectories(generated.getParent());
        Files.writeString(target, "debug.flag=false\n");
        Files.writeString(generated, "module.name=Orders\n");
        ImportEnvironmentPropertiesDialog dialog = new ImportEnvironmentPropertiesDialog(getProject(), root);
        try (MockedStatic<StudioProjectFiles> projectFiles = Mockito.mockStatic(StudioProjectFiles.class);
             MockedConstruction<PropertyPlaceholderReviewDialog> reviews =
                     Mockito.mockConstruction(PropertyPlaceholderReviewDialog.class)) {
            String source = "producer.debug=${debug.flag}\nname=${module.name}\n";
            contents(dialog).setText(source);
            JButton review = (JButton) field(dialog, "placeholdersButton");
            assertFalse(review.isVisible());
            ((JButton) field(dialog, "copyAllButton")).doClick();
            assertTrue(review.isVisible() && review.isEnabled());
            assertTrue(dialog.needsPlaceholderReview());
            assertEquals(1L, ((PropertyPlaceholderReview) field(dialog, "placeholders")).outstanding());
            dialog.doOKAction();
            assertEquals(1, reviews.constructed().size());
            Mockito.verify(reviews.constructed().get(0)).showAndGet();
            assertFalse(dialog.isDisposed());
            assertEquals(source, field(dialog, "pending"));
            assertEquals("debug.flag=false\n", Files.readString(target));
            assertEquals("module.name=Orders\n", Files.readString(generated));
            SimpleDiffRequest diff = Objects.requireNonNull(dialog.comparison());
            Document right = ((DocumentContent) diff.getContents().get(1)).getDocument();
            WriteAction.run(() -> right.setText(source + "debug.flag=false\n"));
            dialog.acceptComparison();
            assertFalse(dialog.needsPlaceholderReview());
            assertTrue(review.isEnabled());
            assertEquals(source, contents(dialog).getText());
            ((JButton) field(dialog, "revertButton")).doClick();
            assertNull(field(dialog, "placeholders"));
            assertFalse(review.isVisible());
            projectFiles.verify(() -> StudioProjectFiles.refreshConfigurationDirectory(getProject()), Mockito.never());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            FileUtil.delete(root.toFile());
        }
    }

    public void testReviewChangesStayInPreviewAndDeferralIsSpecificToThatPreview() throws Exception {
        Path root = Files.createTempDirectory("studio-placeholder-review");
        ImportEnvironmentPropertiesDialog dialog = new ImportEnvironmentPropertiesDialog(getProject(), root);
        String source = "debug=${debug.flag}\nurl=${endpoint}\n";
        String updated = source + "debug.flag=false\n";
        PropertyPlaceholderReview review = PropertyPlaceholderReview.inspect(updated, null);
        try (MockedStatic<StudioProjectFiles> projectFiles = Mockito.mockStatic(StudioProjectFiles.class);
             MockedConstruction<PropertyPlaceholderReviewDialog> reviews =
                     Mockito.mockConstruction(PropertyPlaceholderReviewDialog.class, (child, context) -> {
                         Mockito.when(child.showAndGet()).thenReturn(true);
                         Mockito.when(child.text()).thenReturn(updated);
                         Mockito.when(child.review()).thenReturn(review);
                         Mockito.when(child.leaveForRuntime()).thenReturn(true);
                     })) {
            contents(dialog).setText(source);
            ((JButton) field(dialog, "copyAllButton")).doClick();
            ((JButton) field(dialog, "placeholdersButton")).doClick();
            assertEquals(1, reviews.constructed().size());
            assertFalse(dialog.needsPlaceholderReview());
            assertEquals(source, contents(dialog).getText());
            SimpleDiffRequest diff = Objects.requireNonNull(dialog.comparison());
            Document right = ((DocumentContent) diff.getContents().get(1)).getDocument();
            assertEquals(updated, right.getText());
            WriteAction.run(() -> right.setText(updated + "name=${new.value}\n"));
            dialog.acceptComparison();
            assertTrue(dialog.needsPlaceholderReview());
            assertEquals(2L, ((PropertyPlaceholderReview) field(dialog, "placeholders")).outstanding());
            assertFalse(Files.exists(root.resolve(EnvironmentProperties.USER_CONFIGURATION)));
            projectFiles.verify(() -> StudioProjectFiles.refreshConfigurationDirectory(getProject()), Mockito.never());
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
            FileUtil.delete(root.toFile());
        }
    }

    public void testPlaceholderReviewAddsOnlySelectedFileMatchesAndTypedValues() throws Exception {
        String source = "producer.debug=${debug.flag}\nservice=${host}:${port}\nname=${module.name}\n";
        String generated = "module.name=Orders\n";
        PropertyPlaceholderReviewDialog dialog = new PropertyPlaceholderReviewDialog(getProject(), null, source,
                generated, PropertyPlaceholderReview.inspect(source, generated), false, false);
        try {
            JTable table = (JTable) field(dialog, "table");
            assertEquals(3, table.getRowCount());
            assertEquals("debug.flag", table.getValueAt(0, 0));
            assertTrue(((JTextArea) field(dialog, "locations")).getText().contains("studio-local.properties:1   producer.debug"));
            assertFalse(table.isCellEditable(0, 3));
            table.setValueAt("localhost", 1, 2);
            dialog.loadValues("defaults.properties", "host=other\ndebug.flag=false\nport=8000\nunrelated=private\n");
            assertEquals("", table.getValueAt(0, 2));
            assertTrue(table.isCellEditable(0, 3));
            assertFalse(table.isCellEditable(1, 3));
            table.setValueAt(Boolean.TRUE, 0, 3);
            assertEquals("false", table.getValueAt(0, 2));
            ((JCheckBox) field(dialog, "showAll")).doClick();
            assertEquals(4, table.getRowCount());
            assertFalse(table.isCellEditable(3, 2));
            ((JCheckBox) field(dialog, "runtime")).setSelected(true);
            dialog.doOKAction();
            assertTrue(dialog.isOK());
            assertEquals(source + "debug.flag=false\nhost=localhost\n", dialog.text());
            assertEquals(1L, dialog.review().outstanding());
            assertTrue(dialog.leaveForRuntime());
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

    public void testNewPlaceholderFromSupplementalFileRequiresFreshReviewBeforeImport() throws Exception {
        String source = "service=${host}\n";
        PropertyPlaceholderReviewDialog dialog = new PropertyPlaceholderReviewDialog(getProject(), null, source,
                null, PropertyPlaceholderReview.inspect(source, null), true, false);
        try {
            JTable table = (JTable) field(dialog, "table");
            dialog.loadValues("defaults.properties", "host=${service.host}\n");
            table.setValueAt(Boolean.TRUE, 0, 3);
            ((JCheckBox) field(dialog, "runtime")).setSelected(true);
            dialog.doOKAction();
            assertFalse(dialog.isDisposed());
            assertFalse(dialog.leaveForRuntime());
            assertEquals("service.host", table.getValueAt(0, 0));
            table.setValueAt("localhost", 0, 2);
            dialog.doOKAction();
            assertTrue(dialog.isOK());
            assertEquals(source + "host=${service.host}\nservice.host=localhost\n", dialog.text());
            assertEquals(0L, dialog.review().outstanding());
        } finally {
            if (!dialog.isDisposed()) dialog.close(DialogWrapper.CANCEL_EXIT_CODE);
        }
    }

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
