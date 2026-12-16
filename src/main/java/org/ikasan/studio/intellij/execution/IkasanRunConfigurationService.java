package org.ikasan.studio.intellij.execution;

import com.intellij.execution.ExecutionException;
import com.intellij.execution.Executor;
import com.intellij.execution.RunManager;
import com.intellij.execution.RunManagerListener;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.execution.application.ApplicationConfigurationType;
import com.intellij.execution.configurations.ConfigurationFactory;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.executors.DefaultRunExecutor;
import com.intellij.execution.runners.ExecutionEnvironmentBuilder;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.execution.ParametersListUtil;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.model.analysis.HarnessOverrides.Target;
import org.ikasan.studio.intellij.configuration.HarnessOverridesDialog;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.core.project.ApplicationLayout;
import org.ikasan.studio.ui.StudioBundle;
import org.jetbrains.annotations.NotNull;

/**
 * Creates, selects, and runs the standard IntelliJ Java Application configuration
 * for the generated Ikasan module entry point.
 */
@Service(Service.Level.PROJECT)
public final class IkasanRunConfigurationService implements Disposable {
    static final String MAIN_CLASS_NAME = "org.ikasan.studio.boot.Application";
    static final String STUDIO_DEBUG_PROGRAM_PARAMETERS = "--spring.profiles.active=studio-debug";
    private static final String CONFIGURATION_SET = "--ikasan.studio.configuration-set=";
    private static final String CONFIG_LOCATIONS = "--spring.config.location=";
    private static final String DEFAULT_CONFIG_LOCATIONS =
            ",optional:classpath:/;optional:classpath:/config/,optional:file:./;optional:file:./config/;optional:file:./config/*/";
    private static final String ADDITIONAL_LOCATIONS = "--spring.config.additional-location=";
    private static final Logger LOG = Logger.getInstance(IkasanRunConfigurationService.class);

    private final Project project;

    public IkasanRunConfigurationService(Project project) {
        this.project = project;
    }

    /** Outcome of {@link #selectAndRun(String, boolean, Consumer)}, distinguishing why a launch didn't happen. */
    public enum LaunchOutcome {
        LAUNCHED, APPLICATION_FILE_NOT_FOUND, COULD_NOT_CREATE_RUN_CONFIGURATION, CANCELLED
    }

    /**
     * Resolves the generated application file and picks the Run/Debug executor internally, so the caller never
     * needs to depend on {@code VirtualFile}/{@code Executor} itself (see
     * ArchUnitBoundaryTest#platformHeavyApisRemainBehindKnownAdapters).
     * @param applicationRelativePath of the generated Application.java, relative to the project root
     * @param debug true to launch via the Debug executor (activating the studio-debug Spring profile), false for a plain Run
     * @param completion told which of {@link LaunchOutcome} resulted
     */
    public void selectAndRun(String applicationRelativePath, boolean debug, Consumer<LaunchOutcome> completion) {
        if (project.isDisposed()) return;
        VirtualFile applicationFile = StudioProjectFiles.getVirtualFile(project, applicationRelativePath);
        if (applicationFile == null) {
            LOG.warn("STUDIO: Could not find " + applicationRelativePath + " in " + project);
            completion.accept(LaunchOutcome.APPLICATION_FILE_NOT_FOUND);
            return;
        }
        Executor executor = debug
                ? DefaultDebugExecutor.getDebugExecutorInstance()
                : DefaultRunExecutor.getRunExecutorInstance();
        prepareAndRun(applicationFile, executor, completion);
    }

    /**
     * Resolves the owning IntelliJ module away from the EDT, then creates and launches the
     * configuration on the EDT as required by the execution APIs.
     */
    public void selectAndRun(VirtualFile applicationFile, Executor executor, Consumer<Boolean> completion) {
        prepareAndRun(applicationFile, executor, outcome -> completion.accept(outcome == LaunchOutcome.LAUNCHED));
    }

    private void prepareAndRun(VirtualFile applicationFile, Executor executor, Consumer<LaunchOutcome> completion) {
        if (project.isDisposed()) return;
        ReadAction.nonBlocking(() -> ModuleUtilCore.findModuleForFile(applicationFile, project))
                .inSmartMode(project)
                .expireWith(this)
                .finishOnUiThread(ModalityState.defaultModalityState(), module -> {
                    if (project.isDisposed()) return;
                    if (module == null) {
                        LOG.warn("STUDIO: No IntelliJ module contains " + applicationFile.getPath());
                        completion.accept(LaunchOutcome.COULD_NOT_CREATE_RUN_CONFIGURATION);
                        return;
                    }
                    selectAndRunOnEdt(module, executor, completion);
                })
                .submit(AppExecutorUtil.getAppExecutorService());
    }

    private void selectAndRunOnEdt(Module module, Executor executor, Consumer<LaunchOutcome> completion) {
        boolean debug = DefaultDebugExecutor.EXECUTOR_ID.equals(executor.getId());
        RunnerAndConfigurationSettings selected = RunManager.getInstance(project).getSelectedConfiguration();
        ApplicationConfiguration previous = selected != null
                && selected.getConfiguration() instanceof ApplicationConfiguration configuration
                && MAIN_CLASS_NAME.equals(configuration.getMainClassName())
                && Objects.equals(configuration.getConfigurationModule().getModule(), module) ? configuration : null;
        String parameters = previous == null ? null : previous.getProgramParameters();
        String environment = environmentOf(parameters);
        Set<String> harnessSelection = previous == null ? Set.of()
                : project.getService(HarnessOverrideService.class).selection(previous);
        ConfigurationSet set = previous == null ? preferredLocal() : configurationSetOf(parameters);
        RunnerAndConfigurationSettings settings = set != null
                ? findOrCreateConfigurationSet(module, debug, set, harnessSelection)
                : environment == null ? findOrCreateConfiguration(module, debug, harnessSelection)
                : findOrCreateEnvironmentConfiguration(module, debug, environment, harnessSelection);
        RunManager.getInstance(project).setSelectedConfiguration(settings);
        HarnessOverrideService overrides = project.getService(HarnessOverrideService.class);
        List<Target> targets = overrides.targets();
        if (!harnessSelection.isEmpty() || targets.isEmpty()) {
            execute(settings, executor, completion);
            return;
        }
        List<SftpKey> keys = targets.stream().filter(target -> "SFTP".equals(target.kind()))
                .map(target -> new SftpKey(target.label(), target.element().getPropertyValueAsString("privateKeyFilename")))
                .toList();
        String applicationRoot = StudioProjectFiles.getApplicationBasePath(project);
        ModalityState modality = ModalityState.defaultModalityState();
        AppExecutorUtil.getAppExecutorService().execute(() -> {
            List<String> missing = keys.stream().filter(key -> missingKey(key.path(), applicationRoot))
                    .map(SftpKey::label).toList();
            ApplicationManager.getApplication().invokeLater(() -> {
                if (RunManager.getInstance(project).getSelectedConfiguration() != settings
                        || !overrides.nextSelection().isEmpty()) {
                    completion.accept(LaunchOutcome.CANCELLED);
                    return;
                }
                String message = StudioBundle.message("harnessOverrides.launchPrompt");
                if (!missing.isEmpty()) {
                    message += "\n\n" + StudioBundle.message("harnessOverrides.launchMissingKeys",
                            String.join(", ", missing));
                }
                int choice = Messages.showDialog(project, message, StudioBundle.message("harnessOverrides.title"),
                        new String[]{StudioBundle.message("harnessOverrides.launchOpen"),
                                StudioBundle.message("harnessOverrides.launchContinue")}, 0, Messages.getWarningIcon());
                if (choice == 1) {
                    execute(settings, executor, completion);
                    return;
                }
                if (choice == 0) {
                    HarnessOverridesDialog.show(project);
                }
                completion.accept(LaunchOutcome.CANCELLED);
            }, modality, ignored -> project.isDisposed());
        });
    }

    private record SftpKey(String label, String path) {}

    static boolean missingKey(String value, String applicationRoot) {
        if (value == null || value.isBlank() || value.contains("${") || value.startsWith("~")) return false;
        try {
            Path path = Path.of(value);
            if (!path.isAbsolute()) {
                if (applicationRoot == null || !value.startsWith("/")) return false;
                // On Windows a saved Unix path starts at the root of the application's drive.
                path = Path.of(applicationRoot).resolve(path);
            }
            return Files.notExists(path);
        } catch (InvalidPathException | SecurityException ignored) {
            return false;
        }
    }

    private void execute(RunnerAndConfigurationSettings settings, Executor executor, Consumer<LaunchOutcome> completion) {
        try {
            boolean debug = DefaultDebugExecutor.EXECUTOR_ID.equals(executor.getId());
            if (!project.getService(IkasanDebugSessionService.class).restartIfRunning(debug, settings)) {
                ExecutionEnvironmentBuilder.create(executor, settings).buildAndExecute();
            }
            completion.accept(LaunchOutcome.LAUNCHED);
        } catch (ExecutionException e) {
            LOG.warn("STUDIO: Could not execute run configuration " + settings.getName(), e);
            completion.accept(LaunchOutcome.COULD_NOT_CREATE_RUN_CONFIGURATION);
        }
    }

    /**
     * Run and Debug are kept as separate, independently-cached configurations (rather than one shared
     * configuration launched with different executors) because Debug needs the "studio-debug" Spring profile
     * active - see {@link #STUDIO_DEBUG_PROGRAM_PARAMETERS} - so the generated app's /rest/studio/inject endpoint
     * is only reachable when launched via the Debug button, never via a plain Run or a real deployment.
     */
    RunnerAndConfigurationSettings findOrCreateConfiguration(Module module, boolean debug, Set<String> harnessSelection) {
        RunManager runManager = RunManager.getInstance(project);
        RunnerAndConfigurationSettings existing = runManager.getAllSettings().stream()
                .filter(settings -> settings.getConfiguration() instanceof ApplicationConfiguration)
                .filter(settings -> matches(
                        (ApplicationConfiguration) settings.getConfiguration(), module, debug))
                .filter(settings -> Objects.equals(harnessSelection, HarnessOverrideService.explicitSelection(
                        ((ApplicationConfiguration) settings.getConfiguration()).getVMParameters())))
                .findFirst()
                .orElse(null);
        if (existing != null) {
            runManager.setSelectedConfiguration(existing);
            return existing;
        }

        ApplicationConfigurationType type = ApplicationConfigurationType.getInstance();
        ConfigurationFactory factory = type.getConfigurationFactories()[0];
        String configurationName = runManager.suggestUniqueName(
                "Ikasan: " + project.getName() + (debug ? " (Debug)" : ""), type);
        RunnerAndConfigurationSettings settings =
                runManager.createConfiguration(configurationName, factory);
        ApplicationConfiguration configuration =
                (ApplicationConfiguration) settings.getConfiguration();
        configuration.setMainClassName(MAIN_CLASS_NAME);
        configuration.getConfigurationModule().setModule(module);
        if (StudioProjectFiles.getApplicationBasePath(project) != null) {
            configuration.setWorkingDirectory(StudioProjectFiles.getApplicationBasePath(project));
        }
        if (debug) {
            configuration.setProgramParameters(STUDIO_DEBUG_PROGRAM_PARAMETERS);
        }

        if (harnessSelection != null) configuration.setVMParameters(
                HarnessOverrideService.withSelection(configuration.getVMParameters(), harnessSelection));
        settings.storeInLocalWorkspace();
        runManager.addConfiguration(settings);
        runManager.setSelectedConfiguration(settings);
        return settings;
    }

    static boolean matches(ApplicationConfiguration configuration, Module module, boolean debug) {
        boolean hasDebugProfile = STUDIO_DEBUG_PROGRAM_PARAMETERS.equals(configuration.getProgramParameters());
        return MAIN_CLASS_NAME.equals(configuration.getMainClassName())
                && Objects.equals(configuration.getConfigurationModule().getModule(), module)
                && configurationSetOf(configuration.getProgramParameters()) == null
                && environmentOf(configuration.getProgramParameters()) == null
                && hasDebugProfile == debug;
    }

    /** Creates local workspace Run/Debug configurations without starting the application. */
    public void prepareEnvironments(List<String> environments, Consumer<Boolean> completion) {
        prepareConfigurations(environments, true, completion);
    }

    /** Standard classpath-based launches for developer-owned imported resources. */
    public void prepareLocalConfiguration(Consumer<Boolean> completion) {
        prepareConfigurations(List.of(""), false, completion);
    }

    private void prepareConfigurations(List<String> environments, boolean externalLocations, Consumer<Boolean> completion) {
        if (project.isDisposed()) return;
        if (environments.isEmpty()) { completion.accept(false); return; }
        HarnessOverrideService overrides = project.getService(HarnessOverrideService.class);
        ApplicationConfiguration selected = overrides.selectedConfiguration();
        Set<String> selection = selected == null ? Set.of() : overrides.selection(selected);
        VirtualFile file = StudioProjectFiles.getVirtualFile(project,
                "generated/src/main/java/org/ikasan/studio/boot/Application.java");
        if (file == null) { completion.accept(false); return; }
        ReadAction.nonBlocking(() -> ModuleUtilCore.findModuleForFile(file, project))
                .inSmartMode(project).expireWith(this)
                .finishOnUiThread(ModalityState.nonModal(), module -> {
                    if (project.isDisposed()) return;
                    if (module == null) { completion.accept(false); return; }
                    ConfigurationSet local = externalLocations ? null : preferredLocal();
                    if (local != null) {
                        findOrCreateConfigurationSet(module, true, local, selection);
                        RunManager.getInstance(project).setSelectedConfiguration(
                                findOrCreateConfigurationSet(module, false, local, selection));
                        completion.accept(true);
                        return;
                    }
                    for (String environment : environments) {
                        if (externalLocations) {
                            findOrCreateEnvironmentConfiguration(module, false, environment, selection);
                            findOrCreateEnvironmentConfiguration(module, true, environment, selection);
                        } else {
                            findOrCreateConfiguration(module, false, selection);
                            findOrCreateConfiguration(module, true, selection);
                        }
                    }
                    RunManager.getInstance(project).setSelectedConfiguration(
                            externalLocations ? findOrCreateEnvironmentConfiguration(module, false, environments.get(0), selection)
                                    : findOrCreateConfiguration(module, false, selection));
                    completion.accept(true);
                }).submit(AppExecutorUtil.getAppExecutorService());
    }

    RunnerAndConfigurationSettings findOrCreateEnvironmentConfiguration(Module module, boolean debug, String environment) {
        return findOrCreateEnvironmentConfiguration(module, debug, environment, Set.of());
    }

    RunnerAndConfigurationSettings findOrCreateEnvironmentConfiguration(Module module, boolean debug, String environment,
                                                                       Set<String> harnessSelection) {
        String parameters = environmentParameters(Objects.requireNonNull(StudioProjectFiles.getApplicationBasePath(project), "Environment configurations require a project directory"), environment, debug);
        RunManager manager = RunManager.getInstance(project);
        Optional<RunnerAndConfigurationSettings> existing = manager.getAllSettings().stream()
                .filter(s -> s.getConfiguration() instanceof ApplicationConfiguration c
                        && MAIN_CLASS_NAME.equals(c.getMainClassName())
                        && Objects.equals(c.getConfigurationModule().getModule(), module)
                        && parameters.equals(c.getProgramParameters())
                        && Objects.equals(harnessSelection, HarnessOverrideService.explicitSelection(c.getVMParameters())))
                .findFirst();
        if (existing.isPresent()) return existing.get();
        ApplicationConfigurationType type = ApplicationConfigurationType.getInstance();
        RunnerAndConfigurationSettings settings = manager.createConfiguration(manager.suggestUniqueName("Ikasan: " + project.getName()
                + " — " + (environment.isEmpty() ? "Local" : environment) + (debug ? " (Debug)" : ""), type),
                type.getConfigurationFactories()[0]);
        ApplicationConfiguration configuration = (ApplicationConfiguration) settings.getConfiguration();
        configuration.setMainClassName(MAIN_CLASS_NAME);
        configuration.getConfigurationModule().setModule(module);
        configuration.setWorkingDirectory(StudioProjectFiles.getApplicationBasePath(project));
        configuration.setProgramParameters(parameters);
        if (harnessSelection != null) configuration.setVMParameters(
                HarnessOverrideService.withSelection(configuration.getVMParameters(), harnessSelection));
        settings.storeInLocalWorkspace();
        manager.addConfiguration(settings);
        return settings;
    }

    public record DiscoveredConfigurationFiles(List<Path> files, Path suggested, List<Path> overrides) {
        public DiscoveredConfigurationFiles(List<Path> files, Path suggested) {
            this(files, suggested, List.of());
        }

        public DiscoveredConfigurationFiles {
            files = List.copyOf(files);
            overrides = List.copyOf(overrides);
        }
    }

    private DiscoveredConfigurationFiles discoveredConfigurationFiles = new DiscoveredConfigurationFiles(List.of(), null);

    public void rememberDiscoveredConfigurationFiles(List<Path> files, Path suggested) {
        rememberDiscoveredConfigurationFiles(files, suggested, List.of());
    }

    public void rememberDiscoveredConfigurationFiles(List<Path> files, Path suggested, List<Path> overrides) {
        discoveredConfigurationFiles = new DiscoveredConfigurationFiles(files, suggested, overrides);
    }

    public DiscoveredConfigurationFiles discoveredConfigurationFiles() {
        return discoveredConfigurationFiles;
    }

    public record ConfigurationSet(String name, List<Path> baseFiles, List<Path> overrideFiles) {
        public ConfigurationSet(String name, List<Path> files) {
            this(name, List.of(), files);
        }

        public List<Path> files() {
            List<Path> files = new ArrayList<>(baseFiles);
            files.addAll(overrideFiles);
            return List.copyOf(files);
        }

        public ConfigurationSet {
            name = name.strip();
            if (name.isEmpty() || name.codePoints().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException("Enter a configuration set name.");
            baseFiles = List.copyOf(baseFiles);
            overrideFiles = List.copyOf(overrideFiles);
            if ((baseFiles.isEmpty() && overrideFiles.isEmpty())
                    || baseFiles.stream().anyMatch(path -> !path.isAbsolute())
                    || overrideFiles.stream().anyMatch(path -> !path.isAbsolute()))
                throw new IllegalArgumentException("Select at least one configuration file.");
        }
    }

    public void onConfigurationSetsChanged(Disposable owner, Runnable refresh) {
        project.getMessageBus().connect(owner).subscribe(RunManagerListener.TOPIC, new RunManagerListener() {
            @Override public void runConfigurationAdded(@NotNull RunnerAndConfigurationSettings settings) { refresh.run(); }
            @Override public void runConfigurationRemoved(@NotNull RunnerAndConfigurationSettings settings) { refresh.run(); }
            @Override public void runConfigurationChanged(@NotNull RunnerAndConfigurationSettings settings) { refresh.run(); }
            @Override public void runConfigurationSelected(RunnerAndConfigurationSettings settings) { refresh.run(); }
        });
    }

    private ConfigurationSet defaultLocal() {
        ApplicationLayout layout = StudioProjectFiles.layout(project);
        if (layout == null || project.getBasePath() == null) return null;
        Path root = Path.of(project.getBasePath());
        List<Path> files = layout.localOverrides().stream()
                .filter(path -> StudioProjectFiles.hasConfigurationFile(project, path)).map(root::resolve).toList();
        return files.isEmpty() ? null : new ConfigurationSet("local", files);
    }

    public String selectedConfigurationSetName() {
        RunnerAndConfigurationSettings selected = RunManager.getInstance(project).getSelectedConfiguration();
        if (selected != null && selected.getConfiguration() instanceof ApplicationConfiguration configuration
                && MAIN_CLASS_NAME.equals(configuration.getMainClassName())) {
            ConfigurationSet set = configurationSetOf(configuration.getProgramParameters());
            return set == null ? null : set.name();
        }
        ConfigurationSet defaults = defaultLocal();
        return defaults == null ? null : defaults.name();
    }

    public void selectConfigurationSet(String name) {
        RunManager manager = RunManager.getInstance(project);
        HarnessOverrideService overrides = project.getService(HarnessOverrideService.class);
        ApplicationConfiguration selected = overrides.selectedConfiguration();
        if (name == null) {
            if (selected != null && selected.getConfigurationModule().getModule() != null) {
                findOrCreateConfiguration(selected.getConfigurationModule().getModule(), false,
                        overrides.selection(selected));
            }
            return;
        }
        for (RunnerAndConfigurationSettings settings : manager.getAllSettings()) {
            if (settings.getConfiguration() instanceof ApplicationConfiguration configuration
                    && MAIN_CLASS_NAME.equals(configuration.getMainClassName())) {
                ConfigurationSet set = configurationSetOf(configuration.getProgramParameters());
                Module module = configuration.getConfigurationModule().getModule();
                if (set != null && set.name().equals(name) && module != null) {
                    Set<String> harness = overrides.selection(selected == null ? configuration : selected);
                    manager.setSelectedConfiguration(findOrCreateConfigurationSet(module, false, set, harness));
                    return;
                }
            }
        }
        ConfigurationSet defaults = defaultLocal();
        if (defaults != null && defaults.name().equals(name)) {
            ReadAction.nonBlocking(this::findConfigurationSetModule).inSmartMode(project)
                    .finishOnUiThread(ModalityState.defaultModalityState(), module -> {
                        if (module != null) saveConfigurationSet(module, defaults);
                    }).submit(AppExecutorUtil.getAppExecutorService());
        }
    }

    private ConfigurationSet preferredLocal() {
        ConfigurationSet defaults = defaultLocal();
        if (defaults == null) return null;
        return savedConfigurationSets().stream().filter(set -> set.name().equals(defaults.name()))
                .findFirst().orElse(defaults);
    }

    public List<ConfigurationSet> configurationSets() {
        List<ConfigurationSet> sets = new ArrayList<>(savedConfigurationSets());
        ConfigurationSet defaults = defaultLocal();
        if (defaults != null && sets.stream().noneMatch(set -> defaults.name().equals(set.name()))) sets.add(defaults);
        return List.copyOf(sets);
    }

    public List<ConfigurationSet> savedConfigurationSets() {
        Map<String, ConfigurationSet> sets = new LinkedHashMap<>();
        for (RunnerAndConfigurationSettings settings : RunManager.getInstance(project).getAllSettings()) {
            if (settings.getConfiguration() instanceof ApplicationConfiguration configuration
                    && MAIN_CLASS_NAME.equals(configuration.getMainClassName())) {
                ConfigurationSet set = configurationSetOf(configuration.getProgramParameters());
                if (set != null) sets.putIfAbsent(set.name(), set);
            }
        }
        return List.copyOf(sets.values());
    }

    public Module findConfigurationSetModule() {
        return ReadAction.compute(() -> {
            VirtualFile file = StudioProjectFiles.getVirtualFile(project,
                    "generated/src/main/java/org/ikasan/studio/boot/Application.java");
            return file == null ? null : ModuleUtilCore.findModuleForFile(file, project);
        });
    }

    /** Save both local launchers and select Run for the newly saved set. */
    public void saveConfigurationSet(Module module, ConfigurationSet set) {
        HarnessOverrideService overrides = project.getService(HarnessOverrideService.class);
        ApplicationConfiguration selected = overrides.selectedConfiguration();
        Set<String> harness = selected == null ? Set.of() : overrides.selection(selected);
        RunManager manager = RunManager.getInstance(project);
        for (RunnerAndConfigurationSettings settings : manager.getAllSettings()) {
            if (!(settings.getConfiguration() instanceof ApplicationConfiguration configuration)
                    || !MAIN_CLASS_NAME.equals(configuration.getMainClassName())
                    || !Objects.equals(configuration.getConfigurationModule().getModule(), module)) continue;
            String previous = configuration.getProgramParameters();
            ConfigurationSet existing = configurationSetOf(previous);
            if (existing != null && existing.name().equals(set.name())) {
                List<String> arguments = new ArrayList<>(ParametersListUtil.parse(previous));
                arguments.removeIf(arg -> arg.startsWith(CONFIGURATION_SET) || arg.startsWith(ADDITIONAL_LOCATIONS)
                        || arg.startsWith(CONFIG_LOCATIONS) && (arg.endsWith(DEFAULT_CONFIG_LOCATIONS) || !set.baseFiles().isEmpty()));
                arguments.addAll(ParametersListUtil.parse(configurationSetParameters(set, false)));
                configuration.setProgramParameters(ParametersListUtil.join(arguments));
            }
        }
        findOrCreateConfigurationSet(module, true, set, harness);
        manager.setSelectedConfiguration(findOrCreateConfigurationSet(module, false, set, harness));
    }

    RunnerAndConfigurationSettings findOrCreateConfigurationSet(Module module, boolean debug, ConfigurationSet set,
                                                                 Set<String> harnessSelection) {
        String parameters = configurationSetParameters(set, debug);
        RunManager manager = RunManager.getInstance(project);
        for (RunnerAndConfigurationSettings settings : manager.getAllSettings()) {
            if (settings.getConfiguration() instanceof ApplicationConfiguration configuration
                    && MAIN_CLASS_NAME.equals(configuration.getMainClassName())
                    && Objects.equals(configuration.getConfigurationModule().getModule(), module)
                    && set.equals(configurationSetOf(configuration.getProgramParameters()))
                    && ParametersListUtil.parse(configuration.getProgramParameters()).contains(STUDIO_DEBUG_PROGRAM_PARAMETERS) == debug
                    && Objects.equals(harnessSelection, HarnessOverrideService.explicitSelection(configuration.getVMParameters())))
                return settings;
        }
        ApplicationConfigurationType type = ApplicationConfigurationType.getInstance();
        RunnerAndConfigurationSettings settings = manager.createConfiguration(manager.suggestUniqueName(
                "Ikasan: " + project.getName() + " — " + set.name() + (debug ? " (Debug)" : ""), type),
                type.getConfigurationFactories()[0]);
        ApplicationConfiguration configuration = (ApplicationConfiguration) settings.getConfiguration();
        configuration.setMainClassName(MAIN_CLASS_NAME);
        configuration.getConfigurationModule().setModule(module);
        configuration.setWorkingDirectory(StudioProjectFiles.getApplicationBasePath(project));
        configuration.setProgramParameters(parameters);
        configuration.setVMParameters(HarnessOverrideService.withSelection(configuration.getVMParameters(), harnessSelection));
        settings.storeInLocalWorkspace();
        manager.addConfiguration(settings);
        return settings;
    }

    static String configurationSetParameters(ConfigurationSet set, boolean debug) {
        List<String> args = new ArrayList<>();
        args.add(CONFIGURATION_SET + set.name());
        if (!set.baseFiles().isEmpty()) {
            args.add(CONFIG_LOCATIONS + fileLocations(set.baseFiles()) + DEFAULT_CONFIG_LOCATIONS);
        }
        if (!set.overrideFiles().isEmpty()) {
            args.add(ADDITIONAL_LOCATIONS + fileLocations(set.overrideFiles()));
        }
        if (debug) args.add(STUDIO_DEBUG_PROGRAM_PARAMETERS);
        return ParametersListUtil.join(args);
    }

    private static String fileLocations(List<Path> files) {
        return String.join(",", files.stream()
                .map(path -> path.toUri().toASCIIString().replace(",", "%2C").replace(";", "%3B")).toList());
    }

    static ConfigurationSet configurationSetOf(String parameters) {
        if (parameters == null || !parameters.contains(CONFIGURATION_SET)) return null;
        List<String> args = ParametersListUtil.parse(parameters);
        String name = args.stream().filter(arg -> arg.startsWith(CONFIGURATION_SET))
                .map(arg -> arg.substring(CONFIGURATION_SET.length())).findFirst().orElse("");
        String base = args.stream().filter(arg -> arg.startsWith(CONFIG_LOCATIONS) && arg.endsWith(DEFAULT_CONFIG_LOCATIONS))
                .map(arg -> arg.substring(CONFIG_LOCATIONS.length(), arg.length() - DEFAULT_CONFIG_LOCATIONS.length()))
                .findFirst().orElse("");
        String overrides = args.stream().filter(arg -> arg.startsWith(ADDITIONAL_LOCATIONS))
                .map(arg -> arg.substring(ADDITIONAL_LOCATIONS.length())).findFirst().orElse("");
        try {
            return new ConfigurationSet(name, parseFileLocations(base), parseFileLocations(overrides));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static List<Path> parseFileLocations(String locations) {
        return locations.isEmpty() ? List.of() : Arrays.stream(locations.split(","))
                .map(location -> Path.of(URI.create(location))).toList();
    }

    static String environmentParameters(String basePath, String environment, boolean debug) {
        // Validate even when called independently of the import UI.
        environment = new EnvironmentProperties.Selection("", environment, false).environment();
        String base = basePath.replace('\\', '/');
        List<String> arguments = new ArrayList<>();
        arguments.add("--spring.config.additional-location=optional:file:" + base + "/config/,optional:file:" + base + "/config/local/");
        String profiles = environment + (debug ? (environment.isEmpty() ? "" : ",") + "studio-debug" : "");
        if (!profiles.isEmpty()) arguments.add("--spring.profiles.active=" + profiles);
        return ParametersListUtil.join(arguments);
    }

    /** Recognizes only configurations carrying our explicit external configuration argument. */
    static String environmentOf(String parameters) {
        if (parameters == null) return null;
        List<String> arguments = ParametersListUtil.parse(parameters);
        if (arguments.stream().noneMatch(p -> p.startsWith("--spring.config.additional-location=optional:file:")
                && p.contains("/config/,optional:file:") && p.endsWith("/config/local/"))) return null;
        String profiles = arguments.stream().filter(p -> p.startsWith("--spring.profiles.active="))
                .map(p -> p.substring("--spring.profiles.active=".length())).findFirst().orElse("");
        return Arrays.stream(profiles.split(",")).filter(p -> !p.equals("studio-debug"))
                .findFirst().orElse("");
    }

    @Override
    public void dispose() {
        // Disposed automatically by the platform when the project closes; nothing to release here
        // beyond expiring any in-flight read action via expireWith(this).
    }
}
