package org.ikasan.studio.intellij.execution;

import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.editor.IkasanStudioEditorService;

import com.intellij.execution.ExecutionListener;
import com.intellij.execution.ExecutionManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.application.ApplicationConfiguration;
import com.intellij.execution.configurations.RunProfile;
import com.intellij.execution.executors.DefaultDebugExecutor;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.util.Alarm;
import com.intellij.xdebugger.XDebugProcess;
import com.intellij.xdebugger.XDebugSession;
import com.intellij.xdebugger.XDebuggerManager;
import com.intellij.xdebugger.XDebuggerManagerListener;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import org.ikasan.studio.core.model.ikasan.instance.BasicElement;
import org.ikasan.studio.core.model.ikasan.instance.Flow;
import org.ikasan.studio.core.model.ikasan.instance.FlowElement;
import org.ikasan.studio.core.model.ikasan.instance.Module;
import org.ikasan.studio.integration.ikasan.ModuleControlClient;
import org.ikasan.studio.intellij.runtime.FlowErrorMonitorService;
import org.ikasan.studio.ui.UiContext;
import org.ikasan.studio.ui.component.canvas.DesignerCanvas;

/** Tracks live Studio module launches for this project, including the debug subset. */
@Service(Service.Level.PROJECT)
public final class IkasanDebugSessionService implements Disposable {
    private static final Logger LOG = Logger.getInstance(IkasanDebugSessionService.class);
    // How often to re-probe the module's own REST interface while waiting for it to come up - see
    // probeModuleReachability(). A plain TCP/HTTP round-trip is cheap enough that 1s is comfortably responsive
    // without hammering a module that's still deep in Spring context startup (which the existing
    // "ModuleNotYetAcceptingConnections" message already notes can take a while, longer still for JMS-backed
    // consumers) - and this alarm chain unconditionally stops the moment the module either answers once or its
    // process terminates, so it never runs for longer than a single debug session actually needs it to.
    private static final int REACHABILITY_PROBE_INTERVAL_MS = 1000;

    private final Project project;
    private final DebugPauseTracker pausedLocations = new DebugPauseTracker(this::pausedLocationChanged);
    private final Set<ProcessHandler> moduleProcesses =
            Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<ProcessHandler> debugProcesses =
            Collections.newSetFromMap(new IdentityHashMap<>());
    // Keyed by handler so restartIfRunning() can hand IntelliJ's own restart mechanism the exact environment
    // (executor, target, settings) the running process was launched with - not populated for a process this
    // service only discovered via registerAlreadyRunningDebugProcesses() (no ExecutionEnvironment available then).
    private final Map<ProcessHandler, ExecutionEnvironment> environments = new IdentityHashMap<>();
    private final Alarm reachabilityAlarm;
    private boolean moduleReachable = false;
    private volatile boolean disposed;

    public IkasanDebugSessionService(Project project) {
        this.project = project;
        this.reachabilityAlarm = new Alarm(Alarm.ThreadToUse.POOLED_THREAD, this);
        project.getMessageBus().connect(this).subscribe(ExecutionManager.EXECUTION_TOPIC, new ExecutionListener() {
            // Deliberately not @NotNull-annotated: this project avoids @NotNull (see CLAUDE.md) because
            // the IntelliJ Gradle plugin instruments it with a runtime assertion that would surface as an
            // uncaught plugin exception rather than failing gracefully.
            @SuppressWarnings("NullableProblems")
            @Override
            public void processStarted(String executorId, ExecutionEnvironment environment,
                                       ProcessHandler handler) {
                if (isStudioModuleExecution(environment)) {
                    updateProcess(handler, environment, true, isStudioDebugExecution(executorId, environment));
                }
            }

            @SuppressWarnings("NullableProblems")
            @Override
            public void processTerminated(String executorId, ExecutionEnvironment environment,
                                          ProcessHandler handler, int exitCode) {
                updateProcess(handler, environment, false, false);
            }
        });
        project.getMessageBus().connect(this).subscribe(XDebuggerManager.TOPIC, new XDebuggerManagerListener() {
            // Follow the same no-@NotNull policy as the execution listener above.
            @SuppressWarnings("NullableProblems")
            @Override
            public void processStarted(XDebugProcess process) {
                trackPausedLocation(process.getSession());
            }

            @SuppressWarnings("NullableProblems")
            @Override
            public void processStopped(XDebugProcess process) {
                pausedLocations.clear(process.getSession(), true);
            }

            @Override
            public void currentSessionChanged(XDebugSession previous, XDebugSession current) {
                if (current != null) trackPausedLocation(current);
            }
        });
        for (XDebugSession session : XDebuggerManager.getInstance(project).getDebugSessions()) {
            trackPausedLocation(session);
        }
        registerAlreadyRunningDebugProcesses();
    }

    private void trackPausedLocation(XDebugSession session) {
        // Source matching below already limits highlights to this project's Debug components.
        // A session can also come from Maven or an attached JVM, without an ApplicationConfiguration.
        pausedLocations.attach(session, this);
    }

    public boolean hasPausedLocation() {
        return pausedLocations.hasPausedLocation();
    }

    public long getPauseRevision() {
        return pausedLocations.getPauseRevision();
    }

    public boolean isPausedComponentSource(String path) {
        return pausedLocations.contains(path) && ComponentBreakpointSource.uniqueMatch(StudioProjectFiles.getApplicationBasePath(project),
                project.getService(UiContext.class).getIkasanModule(), path) != null;
    }

    /** Canvas retention and flashing use exactly the same unambiguous component mapping. */
    public boolean isPausedAt(FlowElement element) {
        if (element == null) return false;
        Module module = project.getService(UiContext.class).getIkasanModule();
        return pausedLocations.sourcePaths().stream().anyMatch(source ->
                ComponentBreakpointSource.uniqueMatch(StudioProjectFiles.getApplicationBasePath(project), module, source) == element);
    }

    /** Records model/code changes that the current module process cannot yet contain. */
    public void markRestartRequired(BasicElement changed) {
        recordRestartRequired(project.getService(UiContext.class), changed, !isModuleStopped());
        repaintCanvas();
    }

    static void recordRestartRequired(UiContext context,
            BasicElement changed, boolean running) {
        if (!running || changed == null) return;
        if (changed instanceof FlowElement element) {
            context.markRestartPending(UiContext.restartPendingKey(element));
        } else if (changed instanceof Flow flow) {
            markFlowRestartRequired(context, flow);
        } else if (changed instanceof Module module && module.getFlows() != null) {
            module.getFlows().forEach(flow -> markFlowRestartRequired(context, flow));
        }
    }

    private static void markFlowRestartRequired(UiContext context, Flow flow) {
        context.markRestartPending(UiContext.restartPendingKey(flow));
        flow.getFlowElementsNoExternalEndPoints().forEach(element ->
                context.markRestartPending(UiContext.restartPendingKey(element)));
    }

    public synchronized boolean isDebugModuleRunning() {
        return !debugProcesses.isEmpty();
    }

    /** True if a plain (non-debug) Studio module launch is currently active - the counterpart to {@link #isDebugModuleRunning()}. */
    public synchronized boolean isRunModuleRunning() {
        return activeHandlerFor(false) != null;
    }

    /**
     * True once the debug module has actually answered its own REST interface at least once this session - as
     * opposed to {@link #isDebugModuleRunning()}, which only reflects the JVM process being alive and can stay
     * true for a while before the Spring context has finished starting and the app is genuinely accepting
     * connections. Gates the canvas's Send Test Message / Trigger Now badges (see
     * {@code IkasanFlowRouteViewHandler#paintSendTestMessageBadge}) so they don't appear - and immediately fail
     * if clicked - during that startup window.
     */
    public synchronized boolean isModuleReachable() {
        return moduleReachable;
    }

    /** Every call site wants this in the negative sense (a guard/bail condition), hence the positive-sense antonym name rather than isModuleRunning() + "!" at every use. */
    public synchronized boolean isModuleStopped() {
        return moduleProcesses.isEmpty();
    }

    public synchronized boolean canStopModule() {
        return moduleProcesses.stream()
                .anyMatch(handler -> !handler.isProcessTerminated() && !handler.isProcessTerminating());
    }

    /** Requests termination of the Studio module processes owned by this project. */
    public void stopModule() {
        Set<ProcessHandler> processes;
        synchronized (this) {
            processes = Collections.newSetFromMap(new IdentityHashMap<>());
            processes.addAll(moduleProcesses);
        }
        for (ProcessHandler handler : processes) {
            if (!handler.isProcessTerminated() && !handler.isProcessTerminating()) {
                handler.destroyProcess();
            }
        }
        repaintCanvas();
    }

    /** @return a still-alive handler in {@code debug}'s pool (moduleProcesses minus debugProcesses for plain Run), or null. Caller must hold this instance's monitor. */
    private ProcessHandler activeHandlerFor(boolean debug) {
        for (ProcessHandler handler : moduleProcesses) {
            if (debugProcesses.contains(handler) != debug) {
                continue;
            }
            if (!handler.isProcessTerminated() && !handler.isProcessTerminating()) {
                return handler;
            }
        }
        return null;
    }

    /**
     * Restarts the currently running module process for {@code debug}'s mode using IntelliJ's own "stop and
     * rerun" mechanism ({@link ExecutionManager#restartRunProfile}) - the same code path the platform's own
     * Run/Debug toolbar button uses once its configuration is already running (see the button it replaces on
     * the canvas toolbar - {@code CanvasPanel#setRunModuleState}/{@code #setDebugModuleState}), so the old
     * process is properly terminated before the new one starts rather than the two racing.
     * @return true if a running process for that mode was found and a restart was issued, false if nothing is
     * currently running in that mode - the caller should fall back to a fresh launch
     */
    public boolean restartIfRunning(boolean debug) {
        ProcessHandler handler;
        ExecutionEnvironment environment;
        synchronized (this) {
            handler = activeHandlerFor(debug);
            environment = handler == null ? null : environments.get(handler);
        }
        if (handler == null) {
            return false;
        }
        if (environment == null) {
            // Recovered via registerAlreadyRunningDebugProcesses() (a prior IDE/plugin session), so there is no
            // ExecutionEnvironment to restart via - terminate it directly and let the caller launch fresh rather
            // than leaving it running alongside a new process.
            if (!handler.isProcessTerminated() && !handler.isProcessTerminating()) {
                handler.destroyProcess();
            }
            return false;
        }
        ExecutionManager.getInstance(project).restartRunProfile(project, environment.getExecutor(),
                environment.getExecutionTarget(), environment.getRunnerAndConfigurationSettings(), handler);
        return true;
    }

    static boolean isStudioModuleExecution(ExecutionEnvironment environment) {
        if (environment == null) {
            return false;
        }
        RunnerAndConfigurationSettings settings = environment.getRunnerAndConfigurationSettings();
        return settings != null && isStudioModuleConfiguration(settings.getConfiguration());
    }

    static boolean isStudioDebugExecution(String executorId, ExecutionEnvironment environment) {
        if (!DefaultDebugExecutor.EXECUTOR_ID.equals(executorId) || environment == null) {
            return false;
        }
        // The executor identifies the launch mode. Program arguments can include additional
        // profiles and harness overrides, or come from an edited Application configuration.
        return isStudioModuleExecution(environment);
    }

    private static boolean isStudioModuleConfiguration(RunProfile runProfile) {
        if (!(runProfile instanceof ApplicationConfiguration configuration)) {
            return false;
        }
        return IkasanRunConfigurationService.MAIN_CLASS_NAME.equals(configuration.getMainClassName())
                && configuration.getConfigurationModule().getModule() != null;
    }

    /**
     * Find debug sessions already running when this service is created (e.g. the IDE was restarted, or the
     * plugin was reloaded, while a "Debug module" launch was still active). Uses XDebuggerManager rather than
     * ExecutionManager.getRunningDescriptors/getExecutors - those are marked @ApiStatus.Internal, whereas
     * XDebuggerManager's session list is public API and already scoped to sessions using the Debug executor.
     */
    private void registerAlreadyRunningDebugProcesses() {
        boolean debugAlreadyRunning = false;
        for (XDebugSession session : XDebuggerManager.getInstance(project).getDebugSessions()) {
            if (isStudioModuleConfiguration(session.getRunProfile())) {
                ProcessHandler handler = session.getDebugProcess().getProcessHandler();
                if (!handler.isProcessTerminated()) {
                    moduleProcesses.add(handler);
                    debugProcesses.add(handler);
                    debugAlreadyRunning = true;
                }
            }
        }
        // The IDE (or just this plugin) may have restarted mid-session while a debug launch was still active -
        // no processStarted event will ever fire for it, so the reachability probe needs starting here too,
        // otherwise the Send Test Message badge would simply never appear for the rest of that debug session.
        if (debugAlreadyRunning) {
            project.getService(FlowErrorMonitorService.class).moduleProcessStarted();
            scheduleReachabilityProbe();
        }
    }

    private void updateProcess(ProcessHandler handler, ExecutionEnvironment environment, boolean running, boolean debug) {
        boolean visibilityChanged;
        boolean moduleStopped;
        boolean moduleStarted;
        boolean debugStarted;
        boolean debugStopped;
        synchronized (this) {
            boolean wasModuleRunning = !moduleProcesses.isEmpty();
            boolean wasDebugRunning = !debugProcesses.isEmpty();
            if (running) {
                moduleProcesses.add(handler);
                environments.put(handler, environment);
                if (debug) {
                    debugProcesses.add(handler);
                }
            } else {
                moduleProcesses.remove(handler);
                debugProcesses.remove(handler);
                environments.remove(handler);
            }
            boolean isDebugRunningNow = !debugProcesses.isEmpty();
            boolean isModuleRunningNow = !moduleProcesses.isEmpty();
            moduleStopped = wasModuleRunning && !isModuleRunningNow;
            moduleStarted = !wasModuleRunning && isModuleRunningNow;
            visibilityChanged = wasModuleRunning != isModuleRunningNow || wasDebugRunning != isDebugRunningNow;
            debugStarted = !wasDebugRunning && isDebugRunningNow;
            debugStopped = wasDebugRunning && !isDebugRunningNow;
            if (debugStopped) {
                moduleReachable = false;
            }
        }
        if (debugStopped) {
            reachabilityAlarm.cancelAllRequests();
        } else if (debugStarted) {
            scheduleReachabilityProbe();
        }
        if (moduleStarted) {
            project.getService(FlowErrorMonitorService.class).moduleProcessStarted();
        } else if (moduleStopped) {
            project.getService(FlowErrorMonitorService.class).moduleProcessStopped();
            // Elements added while the module was running are part of the model now, so the next launch will
            // include them - clear the canvas "restart required" flash/tooltip/menu state (see UiContext).
            project.getService(UiContext.class).clearRestartPendingElements();
        }
        if (visibilityChanged) {
            repaintCanvas();
        }
    }

    private void scheduleReachabilityProbe() {
        if (!disposed && !reachabilityAlarm.isDisposed()) {
            reachabilityAlarm.addRequest(this::probeModuleReachability, REACHABILITY_PROBE_INTERVAL_MS);
        }
    }

    /**
     * One reachability check, on the alarm's pooled thread - stops rescheduling itself the moment either the
     * module answers (success - {@link #moduleReachable} flips true, badge appears on the next repaint) or the
     * debug process is no longer running (see {@link #updateProcess}, which cancels this alarm directly on
     * process termination - the isDebugModuleRunning() re-check here is a second guard against a probe that was
     * already in flight when that cancellation happened).
     */
    private void probeModuleReachability() {
        if (disposed || !isDebugModuleRunning() || project.isDisposed()) {
            return;
        }
        Module module = project.getService(UiContext.class).getIkasanModule();
        if (module == null || module.getIdentity() == null || module.getPort() == null) {
            scheduleReachabilityProbe();
            return;
        }
        try {
            ModuleControlClient.fetchFlowStates(module);
        } catch (Exception e) {
            // Expected throughout the module's startup window - not worth logging above debug, see CLAUDE.md's
            // "never log above warn" rule and ModuleControlClient's own identical reasoning.
            LOG.debug("STUDIO: module not yet reachable via its REST interface: " + e);
            scheduleReachabilityProbe();
            return;
        }
        synchronized (this) {
            moduleReachable = true;
        }
        repaintCanvas();
    }

    private void pausedLocationChanged() {
        Runnable update = () -> {
            if (disposed || project.isDisposed()) return;
            repaintCanvas();
            // Do not construct an editor service just because a debugger is running.
            IkasanStudioEditorService editor = project.getServiceIfCreated(IkasanStudioEditorService.class);
            if (editor != null) editor.debugPauseLocationChanged();
        };
        if (ApplicationManager.getApplication().isDispatchThread()) update.run();
        else ApplicationManager.getApplication().invokeLater(update);
    }

    private void repaintCanvas() {
        Runnable repaint = () -> {
            if (!disposed && !project.isDisposed()) {
                DesignerCanvas canvas = project.getService(UiContext.class).getDesignerCanvas();
                if (canvas != null && !canvas.isDisposed()) {
                    canvas.repaint();
                }
            }
        };
        if (ApplicationManager.getApplication().isDispatchThread()) {
            repaint.run();
        } else {
            ApplicationManager.getApplication().invokeLater(repaint);
        }
    }

    @Override
    public synchronized void dispose() {
        disposed = true;
        pausedLocations.dispose();
        reachabilityAlarm.cancelAllRequests();
        moduleProcesses.clear();
        debugProcesses.clear();
        environments.clear();
    }
}
