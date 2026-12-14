package org.ikasan.studio.intellij.execution;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.testFramework.HeavyPlatformTestCase;
import java.util.List;
import java.util.Set;
import java.nio.file.Path;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;

public class EnvironmentRunConfigurationHeavyTest extends HeavyPlatformTestCase {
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
