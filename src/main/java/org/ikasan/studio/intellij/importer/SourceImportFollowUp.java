package org.ikasan.studio.intellij.importer;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.ikasan.studio.core.configuration.LocalConfigurationImport.Candidate;
import org.ikasan.studio.core.importer.SourceConfigurationDiscovery;
import org.ikasan.studio.core.importer.SourceModuleImport;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.importer.SourceModuleImport.BeanRequirement;
import org.ikasan.studio.core.importer.SourceModuleImport.InlineFactoryCall;
import org.ikasan.studio.core.importer.SourceModuleImport.ReviewAction;
import org.ikasan.studio.core.importer.SourceModuleImport.SpringRegistration;
import org.ikasan.studio.intellij.migration.MigrationMavenSync;
import org.ikasan.studio.intellij.psi.StudioPsiUtils;
import org.ikasan.studio.intellij.psi.StudioPsiUtils.FactoryProblem;
import org.ikasan.studio.intellij.psi.StudioPsiUtils.FactoryResolution;
import org.ikasan.studio.ui.StudioBundle;
import org.jetbrains.idea.maven.project.MavenProjectsManager;

/** A continuation of a committed transfer. Never reconstruct selections from the original checkout. */
final class SourceImportFollowUp {
    private static final String PENDING = "ikasan.studio.sourceImport.pending";
    private SourceImportFollowUp() { }

    @FunctionalInterface
    interface MavenSync {
        void start(Project project, Runnable imported, Runnable failed);
    }

    static void reload(Project project, Runnable imported, Runnable failed) {
        project.getService(MigrationMavenSync.class).syncProject(MavenProjectsManager.getInstance(project),
                "Ikasan Studio source import", imported, failed);
    }

    /** Only a locator and identity evidence go into the IDE workspace. No Java, properties or binary approvals. */
    record Checkpoint(Path checkout, Path destination, String module, String identity, String report,
                      boolean reload, boolean properties) {
        static Checkpoint committed(Analysis transfer, Path report, boolean dependenciesChanged, boolean properties) {
            return new Checkpoint(transfer.sourceRoot(), transfer.destinationRoot(),
                    transfer.identity().candidate().directory(), identityOf(transfer), report.getFileName().toString(),
                    dependenciesChanged || !transfer.inlineFactoryCalls().isEmpty(), properties);
        }

        private static String identityOf(Analysis analysis) {
            String evidence = analysis.identity().expected() + "\n" + analysis.identity().candidate()
                    + "\n" + analysis.identity().inspection().sourceInputs();
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(evidence.getBytes(StandardCharsets.UTF_8)));
            } catch (java.security.NoSuchAlgorithmException impossible) {
                throw new IllegalStateException(impossible);
            }
        }

        void remember(Project project) {
            PropertiesComponent.getInstance(project).setList(PENDING, List.of(checkout.toString(), destination.toString(),
                    "." + module, identity, report, Boolean.toString(reload), Boolean.toString(properties)));
        }

        static Checkpoint pending(Project project) {
            List<String> values = PropertiesComponent.getInstance(project).getList(PENDING);
            if (values == null || values.size() != 7 || !values.get(2).startsWith(".")
                    || !values.get(4).matches("[a-f0-9-]{36}\\.md")) return null;
            try {
                return new Checkpoint(Path.of(values.get(0)), Path.of(values.get(1)), values.get(2).substring(1),
                        values.get(3), values.get(4), Boolean.parseBoolean(values.get(5)), Boolean.parseBoolean(values.get(6)));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }

        void forget(Project project) {
            if (equals(pending(project))) PropertiesComponent.getInstance(project).setList(PENDING, List.of());
        }

        Analysis read() throws Exception {
            Analysis result = SourceModuleImport.analyse(checkout, destination, module, () -> {
                if (Thread.currentThread().isInterrupted()) throw new ProcessCanceledException();
            });
            if (!identity.equals(identityOf(result)) || !checkout.equals(result.sourceRoot())
                    || !destination.equals(result.destinationRoot())) {
                throw new IOException(StudioBundle.message("sourceImport.session.identityChanged"));
            }
            return result;
        }
    }

    /** A review is tied to the exact analysis and resolved APIs that produced its preview. */
    record Review(Analysis saved, Map<BeanRequirement, FactoryResolution> resolutions, SpringRegistration registration,
                  List<ReviewAction> remaining, List<ReviewAction> withoutRegistration, boolean mavenFailed,
                  Map<String, List<Candidate>> overrides) {
        List<ReviewAction> findings(boolean include) {
            return include ? remaining : withoutRegistration;
        }

        String details(boolean include) {
            List<String> lines = new ArrayList<>();
            if (mavenFailed) lines.add(StudioBundle.message("sourceImport.session.mavenFailed"));
            for (ReviewAction action : findings(include)) {
                String message = StudioBundle.message("sourceImport.reviewAction." + action.kind().name(), action.subject());
                lines.add(message + (action.evidence().isEmpty() ? "" : "\n" + String.join("\n", action.evidence())));
            }
            return lines.isEmpty() ? StudioBundle.message("sourceImport.session.noFindings") : String.join("\n\n", lines);
        }

        Path finish(Project project, Checkpoint checkpoint, boolean include) throws Exception {
            Analysis now = checkpoint.read();
            if (!saved.originalPom().equals(now.originalPom()) || !saved.generatedInputs().equals(now.generatedInputs())
                    || !saved.supportInputs().equals(now.supportInputs()) || !saved.identity().equals(now.identity())
                    || !saved.files().equals(now.files()) || !saved.managedFiles().equals(now.managedFiles())
                    || !saved.inlineWiring().equals(now.inlineWiring()) || !saved.beans().equals(now.beans())
                    || !saved.notes().equals(now.notes()) || (!mavenFailed && !resolutions.equals(inspect(project, now)))) {
                throw new IOException(StudioBundle.message("sourceImport.session.stale"));
            }
            String report = "# " + StudioBundle.message("sourceImport.session.final") + "\n\n"
                    + "[" + StudioBundle.message("sourceImport.session.transfer") + "](" + checkpoint.report() + ")\n\n"
                    + details(include) + "\n\n" + StudioBundle.message("sourceImport.session.verify") + "\n";
            return SourceModuleImport.finishReview(saved, saved.identity().requiresApproval(), include ? registration : null, report);
        }
    }

    static Review review(Project project, Checkpoint checkpoint, String syncedPom, boolean mavenFailed) throws Exception {
        Analysis saved = checkpoint.read();
        if (!Objects.equals(saved.originalPom(), syncedPom)) throw new IOException(StudioBundle.message("sourceImport.session.stale"));
        Map<BeanRequirement, FactoryResolution> results = mavenFailed ? Map.of() : inspect(project, saved);
        Map<BeanRequirement, String> resolved = new HashMap<>(), problems = new HashMap<>();
        for (InlineFactoryCall call : saved.inlineFactoryCalls()) {
            FactoryResolution result = results.get(call.bean());
            if (mavenFailed) problems.put(call.bean(), StudioBundle.message("sourceImport.session.unchecked", call.factoryClass()));
            else if (result != null && result.problem() != null) {
                problems.put(call.bean(), StudioBundle.message("sourceImport.factory." + result.problem().name(),
                        call.factoryClass(), call.bean().type()));
            } else if (result != null) resolved.put(call.bean(), result.beanName());
        }
        Analysis reviewed = saved.withLibraryReview(resolved, problems);
        SpringRegistration registration = mavenFailed ? null : SourceModuleImport.previewInlineRegistration(reviewed);
        List<ReviewAction> without = SourceModuleImport.remainingActions(reviewed, null);
        return new Review(reviewed, results, registration,
                registration == null ? without : SourceModuleImport.remainingActions(reviewed, registration), without, mavenFailed,
                SourceConfigurationDiscovery.overrides(reviewed));
    }

    private static Map<BeanRequirement, FactoryResolution> inspect(Project project, Analysis saved) {
        Map<BeanRequirement, FactoryResolution> results = new HashMap<>();
        for (InlineFactoryCall call : saved.inlineFactoryCalls()) {
            if (call.factoryType() == null || call.arguments().size() != 2
                    || call.arguments().stream().anyMatch(Objects::isNull)) continue;
            try {
                VirtualFile flow = LocalFileSystem.getInstance().findFileByNioFile(saved.destinationRoot().resolve(call.bean().generatedFile()));
                results.put(call.bean(), StudioPsiUtils.inspectSpringFactory(project, flow, call.factoryClass(),
                        call.factoryType().endsWith("<java.lang.String>"), call.bean().type(), saved.copiedFactorySource(call)));
            } catch (ProcessCanceledException cancelled) {
                throw cancelled;
            } catch (RuntimeException failure) {
                Logger.getInstance(SourceImportFollowUp.class).warn("Could not inspect " + call.factoryClass(), failure);
                results.put(call.bean(), FactoryResolution.unavailable(FactoryProblem.LOOKUP));
            }
        }
        return Map.copyOf(results);
    }
}
