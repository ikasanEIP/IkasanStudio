package org.ikasan.studio.intellij.execution;

import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.execution.configurations.JavaRunConfigurationModule;
import com.intellij.openapi.module.Module;
import com.intellij.util.execution.ParametersListUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class IkasanRunConfigurationServiceTest {

    @Test
    void warnsOnlyForConfirmedMissingLiteralKeyPaths(@TempDir Path directory) throws Exception {
        Path key = Files.createFile(directory.resolve("existing-key"));

        assertThat(IkasanRunConfigurationService.missingKey(directory.resolve("missing-key").toString(),
                directory.toString())).isTrue();
        assertThat(IkasanRunConfigurationService.missingKey(key.toString(), directory.toString())).isFalse();
        assertThat(IkasanRunConfigurationService.missingKey("${sftp.private-key}", directory.toString())).isFalse();
        assertThat(IkasanRunConfigurationService.missingKey("relative-key", directory.toString())).isFalse();
    }

    @Test
    void environmentLaunchArgumentsRoundTripWithSpacesAndKeepDebugProfile() {
        String run = IkasanRunConfigurationService.environmentParameters("/tmp/my project", "dev", false);
        String debug = IkasanRunConfigurationService.environmentParameters("/tmp/my project", "dev", true);
        assertThat(ParametersListUtil.parse(run)).containsExactly(
                "--spring.config.additional-location=optional:file:/tmp/my project/config/,optional:file:/tmp/my project/config/local/",
                "--spring.profiles.active=dev");
        assertThat(ParametersListUtil.parse(debug)).contains("--spring.profiles.active=dev,studio-debug");
        assertThat(IkasanRunConfigurationService.environmentOf(run)).isEqualTo("dev");
        assertThat(IkasanRunConfigurationService.environmentOf(debug)).isEqualTo("dev");
        assertThat(IkasanRunConfigurationService.environmentOf(
                IkasanRunConfigurationService.environmentParameters("/tmp/project", "", true))).isEmpty();
        assertThat(IkasanRunConfigurationService.environmentOf(IkasanRunConfigurationService.STUDIO_DEBUG_PROGRAM_PARAMETERS)).isNull();
    }

    @Test
    void configurationSetRoundTripsOrderedFileUrisAndDoesNotActivateItsNameAsAProfile() {
        List<Path> files = List.of(Path.of("folder with spaces", "base,common.properties").toAbsolutePath(),
                Path.of("local", "values;int.properties").toAbsolutePath());
        ConfigurationSet set = new ConfigurationSet("Integration Environment", files);
        String run = IkasanRunConfigurationService.configurationSetParameters(set, false);
        String debug = IkasanRunConfigurationService.configurationSetParameters(set, true);
        assertThat(IkasanRunConfigurationService.configurationSetOf(run)).isEqualTo(set);
        assertThat(IkasanRunConfigurationService.configurationSetOf(debug)).isEqualTo(set);
        assertThat(ParametersListUtil.parse(run)).noneMatch(arg -> arg.startsWith("--spring.profiles.active="));
        assertThat(ParametersListUtil.parse(debug)).contains(IkasanRunConfigurationService.STUDIO_DEBUG_PROGRAM_PARAMETERS);
    }

    @Test
    void baseFilesPrecedeSpringDefaultsAndOnlyOverridesUseAdditionalLocations() {
        Path base = Path.of("central,config", "application.properties").toAbsolutePath();
        Path override = Path.of("local", "dev.properties").toAbsolutePath();
        ConfigurationSet set = new ConfigurationSet("Dev", List.of(base), List.of(override));
        String arguments = IkasanRunConfigurationService.configurationSetParameters(set, false);

        assertThat(IkasanRunConfigurationService.configurationSetOf(arguments)).isEqualTo(set);
        assertThat(ParametersListUtil.parse(arguments)).contains(
                "--spring.config.location=" + base.toUri().toASCIIString().replace(",", "%2C")
                        + ",optional:classpath:/;optional:classpath:/config/,optional:file:./;optional:file:./config/;optional:file:./config/*/",
                "--spring.config.additional-location=" + override.toUri().toASCIIString());

        ConfigurationSet baseOnly = new ConfigurationSet("Base", List.of(base), List.of());
        String baseArguments = IkasanRunConfigurationService.configurationSetParameters(baseOnly, true);
        assertThat(IkasanRunConfigurationService.configurationSetOf(baseArguments)).isEqualTo(baseOnly);
        assertThat(ParametersListUtil.parse(baseArguments)).noneMatch(arg -> arg.startsWith("--spring.config.additional-location="));

        String legacy = ParametersListUtil.join("--ikasan.studio.configuration-set=Dev",
                "--spring.config.additional-location=" + override.toUri().toASCIIString());
        assertThat(IkasanRunConfigurationService.configurationSetOf(legacy))
                .isEqualTo(new ConfigurationSet("Dev", List.of(), List.of(override)));
    }

    @Test
    void defaultLaunchDoesNotAccidentallyReuseAnEnvironmentConfiguration() {
        Module module = mock(Module.class);
        JavaRunConfigurationModule configurationModule = mock(JavaRunConfigurationModule.class);
        ApplicationConfiguration configuration = mock(ApplicationConfiguration.class);
        when(configuration.getMainClassName()).thenReturn(IkasanRunConfigurationService.MAIN_CLASS_NAME);
        when(configuration.getConfigurationModule()).thenReturn(configurationModule);
        when(configurationModule.getModule()).thenReturn(module);
        when(configuration.getProgramParameters()).thenReturn(
                IkasanRunConfigurationService.environmentParameters("/tmp/project", "int", false));
        assertThat(IkasanRunConfigurationService.matches(configuration, module, false)).isFalse();
        assertThat(IkasanRunConfigurationService.matches(configuration, module, true)).isFalse();
    }

    @Test
    void matchesOnlyTheGeneratedApplicationInTheSameIntellijModule() {
        Module targetModule = mock(Module.class);
        Module otherModule = mock(Module.class);
        JavaRunConfigurationModule configurationModule = mock(JavaRunConfigurationModule.class);
        ApplicationConfiguration configuration = mock(ApplicationConfiguration.class);

        when(configuration.getMainClassName())
                .thenReturn(IkasanRunConfigurationService.MAIN_CLASS_NAME);
        when(configuration.getConfigurationModule()).thenReturn(configurationModule);
        when(configurationModule.getModule()).thenReturn(targetModule);

        assertThat(IkasanRunConfigurationService.matches(configuration, targetModule, false)).isTrue();
        assertThat(IkasanRunConfigurationService.matches(configuration, otherModule, false)).isFalse();
        assertThat(IkasanRunConfigurationService.matches(configuration, targetModule, true)).isFalse();
    }

    @Test
    void doesNotReuseAnUnrelatedApplicationConfiguration() {
        Module module = mock(Module.class);
        JavaRunConfigurationModule configurationModule = mock(JavaRunConfigurationModule.class);
        ApplicationConfiguration configuration = mock(ApplicationConfiguration.class);

        when(configuration.getMainClassName()).thenReturn("org.example.OtherApplication");
        when(configuration.getConfigurationModule()).thenReturn(configurationModule);
        when(configurationModule.getModule()).thenReturn(module);

        assertThat(IkasanRunConfigurationService.matches(configuration, module, false)).isFalse();
    }

    @Test
    void matchesTheDebugVariantOnlyWhenItsProgramParametersActivateTheStudioDebugProfile() {
        Module module = mock(Module.class);
        JavaRunConfigurationModule configurationModule = mock(JavaRunConfigurationModule.class);
        ApplicationConfiguration configuration = mock(ApplicationConfiguration.class);

        when(configuration.getMainClassName()).thenReturn(IkasanRunConfigurationService.MAIN_CLASS_NAME);
        when(configuration.getConfigurationModule()).thenReturn(configurationModule);
        when(configurationModule.getModule()).thenReturn(module);
        when(configuration.getProgramParameters())
                .thenReturn(IkasanRunConfigurationService.STUDIO_DEBUG_PROGRAM_PARAMETERS);

        assertThat(IkasanRunConfigurationService.matches(configuration, module, true)).isTrue();
        assertThat(IkasanRunConfigurationService.matches(configuration, module, false)).isFalse();
    }
}
