package org.ikasan.studio.intellij.execution;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.openapi.vfs.LocalFileSystem;
import java.nio.file.Files;
import java.util.List;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import java.util.Set;
import java.nio.file.Path;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;

public class EnvironmentRunConfigurationHeavyTest extends HeavyPlatformTestCase {
    public void testSuggestLocalOverridesInOrderAndRespectSavedLocalSet() throws Exception {
        IkasanRunConfigurationService service = getProject().getService(IkasanRunConfigurationService.class);
        Path root = Path.of(getProject().getBasePath());
        ApplicationLayout layout = new ApplicationLayout("orders");
        Path marker = root.resolve(StudioProjectLayout.COMMON);
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, layout.marker());
        for (String file : layout.localOverrides()) {
            Path path = root.resolve(file);
            Files.createDirectories(path.getParent());
            Files.writeString(path, "key=example");
            assertNotNull(LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path));
        }
        StudioProjectFiles.loadLayout(getProject(), root);
        assertTrue(service.savedConfigurationSets().isEmpty());
        assertEquals("local", service.selectedConfigurationSetName());
        ConfigurationSet suggestion = service.configurationSets().get(0);
        assertEquals(List.of(root.resolve("jar/src/test/resources/orders-override.properties"),
                root.resolve("config/local/local-execution-overrides.properties")), suggestion.overrideFiles());
        ConfigurationSet custom = new ConfigurationSet("local", List.of(root.resolve("other.properties")));
        RunnerAndConfigurationSettings run = service.findOrCreateConfigurationSet(myModule, false, custom, Set.of());
        try {
            assertEquals(List.of(custom), service.configurationSets());
            assertEquals(List.of(custom), service.savedConfigurationSets());
        } finally {
            RunManager.getInstance(getProject()).removeConfiguration(run);
        }
    }

    public void testConfigurationSetsHaveSeparateLocalRunAndDebugLaunchers() {
        IkasanRunConfigurationService service = getProject().getService(IkasanRunConfigurationService.class);
        Path root = Path.of(getProject().getBasePath());
        ConfigurationSet dev = new ConfigurationSet("Dev", List.of(root.resolve("base.properties"), root.resolve("dev.properties")));
        ConfigurationSet integration = new ConfigurationSet("Integration",
                List.of(root.resolve("base.properties"), root.resolve("int.properties")));
        RunnerAndConfigurationSettings run = service.findOrCreateConfigurationSet(myModule, false, dev, Set.of());
        RunnerAndConfigurationSettings debug = service.findOrCreateConfigurationSet(myModule, true, dev, Set.of());
        RunnerAndConfigurationSettings other = service.findOrCreateConfigurationSet(myModule, false, integration, Set.of());
        try {
            assertNotSame(run, debug);
            assertNotSame(run, other);
            assertSame(run, service.findOrCreateConfigurationSet(myModule, false, dev, Set.of()));
            assertSame(debug, service.findOrCreateConfigurationSet(myModule, true, dev, Set.of()));
            assertFalse(run.isShared());
            assertFalse(debug.isShared());
            assertEquals(Set.of(dev, integration), Set.copyOf(service.configurationSets()));
            assertFalse(IkasanRunConfigurationService.matches((ApplicationConfiguration) run.getConfiguration(), myModule, false));
        } finally {
            RunManager manager = RunManager.getInstance(getProject());
            for (RunnerAndConfigurationSettings settings : List.of(run, debug, other)) manager.removeConfiguration(settings);
        }
    }

    public void testSelectSavedSetAndReturnToProjectDefaults() {
        IkasanRunConfigurationService service = getProject().getService(IkasanRunConfigurationService.class);
        RunManager manager = RunManager.getInstance(getProject());
        Path root = Path.of(getProject().getBasePath());
        ConfigurationSet dev = new ConfigurationSet("Dev", List.of(root.resolve("dev.properties")));
        ConfigurationSet integration = new ConfigurationSet("Integration", List.of(root.resolve("int.properties")));
        List<RunnerAndConfigurationSettings> original = List.copyOf(manager.getAllSettings());
        try {
            service.saveConfigurationSet(myModule, dev);
            assertEquals("Dev", service.selectedConfigurationSetName());
            service.saveConfigurationSet(myModule, integration);
            assertEquals("Integration", service.selectedConfigurationSetName());
            service.selectConfigurationSet("Dev");
            assertEquals("Dev", service.selectedConfigurationSetName());
            service.selectConfigurationSet(null);
            assertNull(service.selectedConfigurationSetName());
            assertTrue(IkasanRunConfigurationService.matches(
                    (ApplicationConfiguration) manager.getSelectedConfiguration().getConfiguration(), myModule, false));
        } finally {
            for (RunnerAndConfigurationSettings settings : manager.getAllSettings()) {
                if (!original.contains(settings)) manager.removeConfiguration(settings);
            }
        }
    }

    public void testEnvironmentsAndDebugHaveIndependentReusableLocalConfigurations() {
        IkasanRunConfigurationService service = getProject().getService(IkasanRunConfigurationService.class);
        RunnerAndConfigurationSettings dev = service.findOrCreateEnvironmentConfiguration(myModule, false, "dev");
        RunnerAndConfigurationSettings debug = service.findOrCreateEnvironmentConfiguration(myModule, true, "dev");
        RunnerAndConfigurationSettings integration = service.findOrCreateEnvironmentConfiguration(myModule, false, "int");
        RunnerAndConfigurationSettings shared = service.findOrCreateEnvironmentConfiguration(myModule, false, "");
        try {
            assertNotSame(dev, debug);
            assertNotSame(dev, integration);
            assertNotSame(dev, shared);
            assertSame(dev, service.findOrCreateEnvironmentConfiguration(myModule, false, "dev"));
            assertSame(debug, service.findOrCreateEnvironmentConfiguration(myModule, true, "dev"));
            ApplicationConfiguration app = (ApplicationConfiguration) dev.getConfiguration();
            assertEquals(IkasanRunConfigurationService.MAIN_CLASS_NAME, app.getMainClassName());
            assertSame(myModule, app.getConfigurationModule().getModule());
            assertEquals(getProject().getBasePath(), app.getWorkingDirectory());
            assertFalse(dev.isShared());
            assertFalse(debug.isShared());
            String runParameters = app.getProgramParameters();
            String debugParameters = ((ApplicationConfiguration) debug.getConfiguration()).getProgramParameters();
            assertNotNull(runParameters);
            assertNotNull(debugParameters);
            assertFalse(runParameters.contains("studio-debug"));
            assertTrue(debugParameters.contains("dev,studio-debug"));
            assertFalse(IkasanRunConfigurationService.matches(app, myModule, false));
        } finally {
            RunManager manager = RunManager.getInstance(getProject());
            for (RunnerAndConfigurationSettings settings : List.of(dev, debug, integration, shared)) manager.removeConfiguration(settings);
        }
    }
}
