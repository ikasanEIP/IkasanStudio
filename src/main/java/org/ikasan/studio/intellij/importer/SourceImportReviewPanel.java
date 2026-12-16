package org.ikasan.studio.intellij.importer;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.project.DumbService;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import javax.swing.JButton;
import javax.swing.JPanel;
import org.ikasan.studio.core.generator.ProjectArtifactRenderer;
import org.ikasan.studio.core.project.StudioProjectLayout;
import org.ikasan.studio.core.importer.SourceModuleImport;
import org.ikasan.studio.intellij.importer.SourceImportFollowUp.Checkpoint;
import org.ikasan.studio.intellij.importer.SourceImportFollowUp.MavenSync;
import org.ikasan.studio.intellij.importer.SourceImportFollowUp.Review;
import org.ikasan.studio.intellij.navigation.StudioNavigator;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.intellij.psi.StudioPsiUtils.FactoryProblem;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioUIUtils;

/** Second page of the same modeless import window. Only Finish may write a proposed registration. */
final class SourceImportReviewPanel extends JPanel {
    private enum Phase { TRANSFER, REFRESH, MAVEN, INDEXING, ANALYSIS, REVIEW, FAILED }

    private final Project project;
    private final MavenSync sync;
    private final Executor worker;
    private boolean disposed;
    private final BiConsumer<String, Boolean> primary;
    private final JBTextArea status = text("sourceImport.session.final");
    private final JBTextArea code = text("sourceImport.registration.viewFile");
    private final JBTextArea calls = text("sourceImport.session.why");
    private final JBTabbedPane tabs = new JBTabbedPane();
    private final JBTextArea issues = text("sourceImport.session.remaining");
    private final JBCheckBox include = new JBCheckBox();
    private final JPanel preview = new JPanel(new BorderLayout(0, JBUI.scale(5)));
    private final JPanel results = new JPanel(new GridLayout(0, 1, 0, JBUI.scale(10)));
    private final JButton retry = new JButton(StudioBundle.message("sourceImport.session.retry"));
    private Phase phase = Phase.TRANSFER;
    private Checkpoint checkpoint;
    private Review review;
    private int attempt;

    SourceImportReviewPanel(Project project, MavenSync sync, Executor worker, Disposable lifetime,
                            BiConsumer<String, Boolean> primary) {
        super(new BorderLayout(0, JBUI.scale(8)));
        this.project = project;
        this.sync = sync;
        this.worker = worker;
        Disposer.register(lifetime, () -> disposed = true);
        this.primary = primary;
        status.setOpaque(false);
        status.setFont(UIUtil.getLabelFont());
        code.setLineWrap(false);
        preview.add(include, BorderLayout.NORTH);
        tabs.addTab(StudioBundle.message("sourceImport.registration.viewFile"), new JBScrollPane(code));
        tabs.addTab(StudioBundle.message("sourceImport.session.why"), new JBScrollPane(calls));
        preview.add(tabs, BorderLayout.CENTER);
        include.setSelected(true);
        include.addActionListener(event -> showFindings());
        JPanel findings = new JPanel(new BorderLayout(0, JBUI.scale(5)));
        findings.add(new TitledSeparator(StudioBundle.message("sourceImport.session.remaining")), BorderLayout.NORTH);
        findings.add(new JBScrollPane(issues), BorderLayout.CENTER);
        results.add(findings);
        add(status, BorderLayout.NORTH);
        add(results, BorderLayout.CENTER);
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(6), 0));
        JButton report = new JButton(StudioBundle.message("sourceImport.session.openReport"));
        report.addActionListener(event -> openTransferReport());
        footer.add(report);
        retry.addActionListener(event -> retry());
        footer.add(retry);
        add(footer, BorderLayout.SOUTH);
    }

    private static JBTextArea text(String label) {
        JBTextArea area = new JBTextArea();
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setMinimumSize(JBUI.emptySize());
        area.getAccessibleContext().setAccessibleName(StudioBundle.message(label));
        return area;
    }

    boolean active() { return phase != Phase.TRANSFER; }
    boolean canRetry() { return phase == Phase.FAILED; }
    Checkpoint checkpoint() { return checkpoint; }
    Review review() { return review; }
    boolean includeRegistration() { return review != null && review.registration() != null && include.isSelected(); }

    void start(Checkpoint saved) {
        checkpoint = saved;
        retry();
    }

    private void openTransferReport() {
        CompletableFuture.supplyAsync(() -> StudioNavigator.openFileByNioPath(project,
                checkpoint.destination().resolve(StudioProjectLayout.developerRoot(checkpoint.destination()) + "import-reviews").resolve(checkpoint.report())), worker)
                .whenComplete((opened, failure) -> {
                    if (Boolean.TRUE.equals(opened)) return;
                    ApplicationManager.getApplication().invokeLater(() -> {
                        if (!disposed && !project.isDisposed()) StudioUIUtils.displayIdeaWarnMessage(project,
                                StudioBundle.message("sourceImport.session.reportUnavailable", reportPath()));
                    }, ModalityState.nonModal());
                });
    }

    void retry() {
        int request = ++attempt;
        review = null;
        retry.setVisible(false);
        results.setVisible(false);
        progress(Phase.REFRESH, "sourceImport.session.refresh");
        StudioProjectFiles.saveConfigurationDocuments(project, List.of("pom.xml", ProjectArtifactRenderer.MODEL, "src/main/model/model.json"));
        background(request, Phase.REFRESH, () -> {
            // An asynchronous directory refresh followed immediately by Maven can reload the old POM.
            LocalFileSystem.getInstance().refreshIoFiles(List.of(checkpoint.destination().toFile()), false, true, null);
            return SourceModuleImport.destinationPomSnapshot(checkpoint.destination());
        }, pom -> {
            if (!checkpoint.reload()) { analyse(request, pom, false); return; }
            progress(Phase.MAVEN, "sourceImport.session.reloading");
            sync.start(project, () -> dispatch(request, Phase.MAVEN, () -> waitForIndexes(request, pom)),
                    () -> dispatch(request, Phase.MAVEN, () -> analyse(request, pom, true)));
        });
    }

    private void waitForIndexes(int request, String pom) {
        progress(Phase.INDEXING, "sourceImport.session.indexing");
        DumbService.getInstance(project).runWhenSmart(() ->
                dispatch(request, Phase.INDEXING, () -> analyse(request, pom, false)));
    }

    private void analyse(int request, String pom, boolean failed) {
        progress(Phase.ANALYSIS, "sourceImport.registration.checking");
        background(request, Phase.ANALYSIS, () -> SourceImportFollowUp.review(project, checkpoint, pom, failed), result -> {
            // Another indexing cycle can start while the checkout is being parsed.
            if (result.resolutions().values().stream().anyMatch(value -> value.problem() == FactoryProblem.INDEXING)) {
                waitForIndexes(request, pom);
                return;
            }
            review = result;
            phase = Phase.REVIEW;
            status.setText(summary() + (failed ? "" : "\n" + StudioBundle.message("sourceImport.session.verify")));
            results.remove(preview);
            if (result.registration() != null) {
                include.setText(StudioBundle.message("sourceImport.session.create", result.registration().destination()));
                tabs.setSelectedIndex(0);
                code.setText(result.registration().javaSource());
                code.setCaretPosition(0);
                calls.setText(String.join("\n\n", result.registration().factoryDetails()));
                calls.setCaretPosition(0);
                results.add(preview, 0);
            }
            retry.setText(retryLabel());
            retry.setVisible(true);
            results.setVisible(true);
            showFindings();
            revalidate();
            repaint();
        });
    }

    private void showFindings() {
        issues.setText(review.details(includeRegistration()));
        issues.setCaretPosition(0);
        primary.accept(StudioBundle.message(includeRegistration() ? "sourceImport.session.write"
                : review.mavenFailed() ? "sourceImport.session.finishIssues" : "sourceImport.session.finish"), true);
    }

    private String reportPath() {
        return (StudioProjectFiles.layout(project) == null ? "user/" : "jar/") + "import-reviews/" + checkpoint.report();
    }

    private String summary() {
        return StudioBundle.message("sourceImport.session.saved", checkpoint.checkout().toString(), reportPath());
    }

    private void progress(Phase next, String key) {
        phase = next;
        status.setText(summary() + "\n" + StudioBundle.message(key));
        primary.accept(StudioBundle.message("sourceImport.session.finish"), false);
    }

    private interface Read<T> { T run() throws Exception; }

    private <T> void background(int request, Phase expected, Read<T> read, Consumer<T> done) {
        CompletableFuture.supplyAsync(() -> {
            try { return read.run(); }
            catch (Exception failure) { throw new CompletionException(failure); }
        }, worker).whenComplete((value, failure) -> dispatch(request, expected, () -> {
            if (failure != null) { failed(failure.getCause() == null ? failure : failure.getCause()); return; }
            done.accept(value);
        }));
    }

    private void dispatch(int request, Phase expected, Runnable callback) {
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed() || disposed || attempt != request || phase != expected) return;
            try { callback.run(); }
            catch (RuntimeException failure) { failed(failure); }
        }, ModalityState.nonModal());
    }

    private String retryLabel() {
        return StudioBundle.message(checkpoint.reload() ? "sourceImport.session.retry" : "sourceImport.session.retryReview");
    }

    void failed(Throwable failure) {
        phase = Phase.FAILED;
        review = null;
        retry.setVisible(false);
        results.setVisible(false);
        String message = failure instanceof ProcessCanceledException ? StudioBundle.message("sourceImport.session.cancelled")
                : failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
        status.setText(summary() + "\n" + StudioBundle.message("sourceImport.session.failed", message));
        primary.accept(retryLabel(), true);
    }
}
