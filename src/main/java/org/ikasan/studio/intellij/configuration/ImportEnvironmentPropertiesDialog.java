package org.ikasan.studio.intellij.configuration;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.ikasan.studio.core.configuration.EnvironmentProperties.Preview;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.configuration.GeneratedPropertiesComparison;
import org.ikasan.studio.core.configuration.LocalConfigurationImport;
import org.ikasan.studio.core.configuration.LocalConfigurationImport.Candidate;
import org.ikasan.studio.core.configuration.PropertyPlaceholderReview;
import org.ikasan.studio.core.importer.SourceModuleImport.PropertyFile;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;
import org.ikasan.studio.intellij.importer.SourceComparisonDialog;
import org.ikasan.studio.intellij.project.ImportDialogWrapper;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** Original/destination comparison with explicit Copy all or Save preview approval before any write. */
public final class ImportEnvironmentPropertiesDialog extends ImportDialogWrapper {
    private final Project project;
    private final String developerProperties;
    private final Path root;
    private final List<PropertyFile> discovered;
    private final Map<String, List<Candidate>> overrides;
    private final LocalOverridesPanel local;
    private PropertyPlaceholderReview projectReview;
    private final ComboBox<String> sources = new ComboBox<>();
    private final JBTextArea contents = new JBTextArea(12, 75);
    private final JBLabel sourceLabel = new JBLabel();
    private final JButton generatedComparisonButton = new JButton(StudioBundle.message("environment.generatedComparison"));
    private final JButton copyAllButton = new JButton(StudioBundle.message("environment.copyAll"));
    private final JButton selectiveCopyButton = new JButton(StudioBundle.message("environment.selectiveCopy"));
    private final JButton revertButton = new JButton(StudioBundle.message("sourceImport.revert"));
    private final JButton placeholdersButton = new JButton(StudioBundle.message("environment.placeholders.review"));
    private final JBLabel placeholderSummary = new JBLabel();
    private PropertyPlaceholderReview placeholders;
    private boolean deferred;
    private String sourceName;
    private boolean sourceEdited;
    private EnvironmentProperties.Preview snapshot;
    private String pending;
    private DocumentContent destinationContent;

    public ImportEnvironmentPropertiesDialog(Project project) {
        this(project, Path.of(Objects.requireNonNull(StudioProjectFiles.getApplicationBasePath(project), "Import requires a project directory")));
    }

    public ImportEnvironmentPropertiesDialog(Project project, List<PropertyFile> discovered) {
        this(project, discovered, null);
    }

    public ImportEnvironmentPropertiesDialog(Project project, List<PropertyFile> discovered, PropertyFile suggested) {
        this(project, discovered, suggested, Map.of());
    }

    public ImportEnvironmentPropertiesDialog(Project project, List<PropertyFile> discovered, PropertyFile suggested,
                                             Map<String, List<Candidate>> overrides) {
        this(project, Path.of(Objects.requireNonNull(StudioProjectFiles.getApplicationBasePath(project),
                "Import requires a project directory")), discovered, suggested, overrides);
    }

    ImportEnvironmentPropertiesDialog(Project project, Path root) { this(project, root, List.of(), null, Map.of()); }

    ImportEnvironmentPropertiesDialog(Project project, Path root, List<PropertyFile> discovered, PropertyFile suggested,
                                      Map<String, List<Candidate>> overrides) {
        super(project, project.getService(UiContext.class).getDesignerCanvas());
        this.project = project;
        this.developerProperties = StudioProjectFiles.developerProperties(project);
        this.root = root;
        this.discovered = List.copyOf(discovered);
        this.overrides = Map.copyOf(overrides);
        local = new LocalOverridesPanel(project, this::overrideChanged);
        this.discovered.forEach(file -> sources.addItem(file.source()));
        int initialSelection = suggested == null ? -1 : this.discovered.indexOf(suggested);
        if (initialSelection < 0 && this.discovered.size() == 1) initialSelection = 0;
        sources.setSelectedIndex(initialSelection);
        sources.getAccessibleContext().setAccessibleName(StudioBundle.message("sourceImport.discoveredProperties"));
        sources.addActionListener(event -> loadSelectedSource());
        contents.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { changed(); }
            @Override public void removeUpdate(DocumentEvent event) { changed(); }
            @Override public void changedUpdate(DocumentEvent event) { changed(); }
            private void changed() {
                sourceEdited = sourceName != null;
                discardSelection();
            }
        });
        generatedComparisonButton.addActionListener(event -> compareGenerated());
        copyAllButton.addActionListener(event -> copyAll());
        selectiveCopyButton.addActionListener(event -> compare());
        revertButton.addActionListener(event -> discardSelection());
        placeholdersButton.addActionListener(event -> reviewPlaceholders(false));
        setTitle(StudioBundle.message("environment.title"));
        setOKButtonText(StudioBundle.message("environment.import"));
        init();
        loadSelectedSource();
        refreshControls();
    }

    @Override protected @NotNull JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        panel.add(new JBLabel(StudioBundle.message("environment.help")), BorderLayout.NORTH);
        JPanel editor = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JPanel fields = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        JPanel sourceActions = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        JButton choose = new JButton(StudioBundle.message("environment.choose"));
        choose.addActionListener(event -> chooseFile());
        if (discovered.isEmpty()) {
            sourceActions.add(choose, BorderLayout.WEST);
        } else {
            sourceActions.add(sources, BorderLayout.CENTER);
            JPanel browse = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(6), 0));
            browse.add(new JBLabel(StudioBundle.message("environment.sourceOr")));
            browse.add(choose);
            sourceActions.add(browse, BorderLayout.EAST);
        }
        fields.add(sourceActions, BorderLayout.CENTER);
        sourceLabel.setLabelFor(contents);
        JPanel sourceHeader = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        sourceHeader.add(sourceLabel, BorderLayout.CENTER);
        sourceHeader.add(generatedComparisonButton, BorderLayout.EAST);
        fields.add(sourceHeader, BorderLayout.SOUTH);
        editor.add(fields, BorderLayout.NORTH);
        JBScrollPane contentScroll = new JBScrollPane(contents);
        contentScroll.setMinimumSize(new Dimension(0, 0));
        editor.add(contentScroll, BorderLayout.CENTER);
        panel.add(editor, BorderLayout.CENTER);

        JPanel destination = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JBLabel destinationLabel = new JBLabel(StudioBundle.message("environment.destinationLabel",
                developerProperties));
        destination.add(destinationLabel, BorderLayout.NORTH);
        JPanel copyActions = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0));
        copyActions.add(copyAllButton);
        copyActions.add(selectiveCopyButton);
        copyActions.add(revertButton);
        copyActions.add(placeholdersButton);
        destination.add(copyActions, BorderLayout.CENTER);
        JPanel review = new JPanel(new BorderLayout(0, JBUI.scale(5)));
        review.add(local, BorderLayout.CENTER);
        review.add(placeholderSummary, BorderLayout.SOUTH);
        destination.add(review, BorderLayout.SOUTH);
        panel.add(destination, BorderLayout.SOUTH);
        panel.setPreferredSize(JBUI.size(800, 480));
        return panel;
    }

    private void loadSelectedSource() {
        int index = sources.getSelectedIndex();
        if (index >= 0) {
            PropertyFile file = discovered.get(index);
            loadSource(file.source(), file.text());
        }
    }

    private void loadSource(String name, String text) {
        contents.setText(text);
        contents.setCaretPosition(0);
        sourceName = name;
        sourceEdited = false;
        discardSelection();
    }

    private void chooseFile() {
        StudioProjectFiles.chooseFileAndReadProperties(project,
                new FileChooserDescriptor(true, false, false, false, false, false)
                        .withFileFilter(file -> file.getName().endsWith(".properties"))
                        .withTitle(StudioBundle.message("environment.choose")), result -> {
                    if (isDisposed() || project.isDisposed()) return;
                    if (result.content() == null) { error(result.errorMessage()); return; }
                    sources.setSelectedIndex(-1);
                    loadSource(result.path(), result.content());
                });
    }

    private void discardSelection() {
        if (destinationContent != null) destinationContent.getDocument().setReadOnly(true);
        destinationContent = null;
        snapshot = null;
        pending = null;
        projectReview = null;
        if (!local.options().isEmpty()) local.present(List.of());
        placeholders = null;
        deferred = false;
        refreshControls();
    }

    private String sourceDescription() {
        if (sourceName == null) {
            return StudioBundle.message(contents.getDocument().getLength() == 0 ? "environment.noSource" : "environment.pasted");
        }
        return sourceEdited ? StudioBundle.message("environment.editedSource", sourceName) : sourceName;
    }

    private void refreshControls() {
        String label = StudioBundle.message("environment.contents", sourceDescription());
        sourceLabel.setText(label);
        sourceLabel.setToolTipText(label);
        contents.getAccessibleContext().setAccessibleName(label);
        boolean hasSource = !contents.getText().isBlank();
        generatedComparisonButton.setEnabled(hasSource);
        copyAllButton.setEnabled(hasSource);
        selectiveCopyButton.setEnabled(hasSource);
        revertButton.setVisible(pending != null);
        placeholdersButton.setVisible(pending != null);
        placeholdersButton.setEnabled(placeholders != null && !placeholders.references().isEmpty());
        placeholderSummary.setVisible(placeholders != null);
        if (placeholders != null) {
            placeholderSummary.setText(placeholders.outstanding() == 0
                    ? StudioBundle.message("environment.placeholders.clear")
                    : StudioBundle.message(deferred ? "environment.placeholders.deferred" : "environment.placeholders.pending",
                            placeholders.outstanding()));
        }
        setOKActionEnabled(pending != null);
    }

    private boolean destinationUnavailable() {
        if (contents.getText().isBlank()) { error(StudioBundle.message("environment.empty")); return true; }
        if (snapshot != null) return false;
        StudioProjectFiles.saveConfigurationDocuments(project,
                configurationPaths());
        snapshot = background(() -> EnvironmentProperties.previewDeveloperDestination(root));
        return snapshot == null;
    }

    private String validationProblem(String text) {
        String problem = background(() -> {
            try {
                EnvironmentProperties.validateImport(EnvironmentProperties.Selection.developerOwned(text));
                return "";
            } catch (Exception failure) { return failure.getMessage(); }
        });
        return problem == null ? StudioBundle.message("environment.validationFailed") : problem.isEmpty() ? null : problem;
    }

    private void copyAll() {
        if (destinationUnavailable()) return;
        stage(contents.getText());
    }

    record CheckedProperties(String text, PropertyPlaceholderReview review) { }
    private record Staged(CheckedProperties projectDefaults, List<LocalOverridesPanel.Option> options) { }

    private List<String> configurationPaths() {
        return candidates().isEmpty() ? List.of(developerProperties, EnvironmentProperties.APPLICATION_CONFIGURATION)
                : List.of(developerProperties, EnvironmentProperties.APPLICATION_CONFIGURATION,
                        EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES);
    }

    private List<Candidate> candidates() {
        int index = sources.getSelectedIndex();
        if (index >= 0) return overrides.getOrDefault(discovered.get(index).source(), List.of());
        // An explicit choice of the same original file retains its companions, even on Windows.
        if (sourceName != null && !overrides.isEmpty()) {
            Path selected = Path.of(sourceName);
            for (Map.Entry<String, List<Candidate>> entry : overrides.entrySet()) {
                List<Candidate> matches = entry.getValue();
                if (!matches.isEmpty() && matches.get(0).checkout().resolve(entry.getKey()).equals(selected)) return matches;
            }
        }
        return List.of();
    }

    private void stage(String text) {
        String generated = snapshot.applicationPrevious();
        List<Candidate> matches = candidates();
        List<LocalOverridesPanel.Option> previous = local.options();
        Staged checked = background(() -> {
            EnvironmentProperties.Selection selection = EnvironmentProperties.Selection.developerOwned(text);
            EnvironmentProperties.validateImport(selection);
            PropertyPlaceholderReview plain = PropertyPlaceholderReview.inspect(selection.text(), generated);
            return new Staged(new CheckedProperties(selection.text(), plain),
                    LocalOverridesPanel.inspect(root, matches, previous, selection.text(), generated, plain));
        });
        if (checked == null) return;
        projectReview = checked.projectDefaults().review();
        local.present(checked.options());
        pending = checked.projectDefaults().text();
        overrideChanged();
    }

    private void overrideChanged() {
        LocalOverridesPanel.Option option = local.selected();
        setPending(pending, option == null ? projectReview : option.review(), false);
    }

    private void setPending(String text, PropertyPlaceholderReview checked, boolean leaveForRuntime) {
        pending = text;
        placeholders = checked;
        deferred = leaveForRuntime && checked.outstanding() > 0;
        if (destinationContent != null) destinationContent.getDocument().setReadOnly(true);
        destinationContent = null;
        refreshControls();
    }

    boolean needsPlaceholderReview() {
        return placeholders != null && placeholders.outstanding() > 0 && !deferred;
    }

    private boolean reviewPlaceholders(boolean importing) {
        PropertyPlaceholderReview checked = placeholders;
        LocalOverridesPanel.Option option = local.selected();
        PropertyPlaceholderReviewDialog dialog = new PropertyPlaceholderReviewDialog(project, getContentPane(),
                pending, snapshot.applicationPrevious(), checked, importing, deferred, option == null ? null : option.local());
        if (!dialog.showAndGet() || checked != placeholders) return false;
        if (option != null) {
            local.updateLocal(dialog.text(), dialog.review(), projectReview);
        } else if (!local.options().isEmpty() && !pending.equals(dialog.text())) {
            stage(dialog.text());
            if (!pending.equals(dialog.text())) return false;
        } else {
            projectReview = dialog.review();
        }
        setPending(option == null ? dialog.text() : pending, dialog.review(), dialog.leaveForRuntime());
        return !needsPlaceholderReview();
    }

    /** Immutable original left; isolated pending destination right. Neither document is a project file. */
    @Nullable SimpleDiffRequest comparison() {
        if (destinationUnavailable()) return null;
        DiffContentFactory factory = DiffContentFactory.getInstance();
        FileType type = FileTypeManager.getInstance().getFileTypeByExtension("properties");
        DocumentContent original = factory.create(EnvironmentProperties.Selection.developerOwned(contents.getText()).text(), type);
        original.getDocument().setReadOnly(true);
        if (destinationContent == null) {
            destinationContent = factory.create(pending != null ? pending : snapshot.previous() == null ? "" : snapshot.previous(), type);
            destinationContent.getDocument().setReadOnly(false);
        }
        return new SimpleDiffRequest(developerProperties, original, destinationContent,
                StudioBundle.message("environment.original", sourceDescription()),
                StudioBundle.message("environment.destination", developerProperties));
    }

    private void compareGenerated() {
        String source = contents.getText();
        GeneratedPropertiesComparison comparison = background(() -> {
            GeneratedPropertiesComparison result = EnvironmentProperties.compareGenerated(root, source);
            if (result == null) throw new IOException(StudioBundle.message("environment.generatedUnavailable"));
            return result;
        });
        if (comparison == null) return;
        GeneratedPropertiesComparisonDialog review = new GeneratedPropertiesComparisonDialog(
                project, getContentPane(), comparison.properties());
        if (!review.showAndGet()) return;
        if (!source.equals(contents.getText())) {
            error(StudioBundle.message("environment.generatedComparisonStale"));
            return;
        }
        Map<String, String> selected = review.selectedValues();
        String updated = background(() -> comparison.applySelection(selected));
        if (updated != null && !updated.equals(source)) {
            contents.setText(updated);
            contents.setCaretPosition(0);
        }
    }

    private void compare() {
        SimpleDiffRequest request = comparison();
        if (request == null) return;
        if (new SourceComparisonDialog(project, getContentPane(), request, this::validationProblem).showAndGet()) acceptComparison();
    }

    void acceptComparison() {
        String reference = snapshot.previous() == null ? contents.getText() : snapshot.previous();
        String separator = reference.contains("\r\n") ? "\r\n" : reference.contains("\r") && !reference.contains("\n") ? "\r" : "\n";
        stage(destinationContent.getDocument().getText().replace("\n", separator));
    }

    @Override protected @Nullable ValidationInfo doValidate() {
        return pending == null ? new ValidationInfo(StudioBundle.message("environment.selectChanges"), copyAllButton) : null;
    }

    @Override protected void doOKAction() {
        ValidationInfo validation = doValidate();
        if (validation != null) { error(validation.message); return; }
        if (needsPlaceholderReview() && !reviewPlaceholders(true)) return;
        StudioProjectFiles.saveConfigurationDocuments(project, configurationPaths());
        Preview selected = new EnvironmentProperties.Preview(EnvironmentProperties.Selection.developerOwned(pending),
                snapshot.previous(), snapshot.changes(), snapshot.generatedOverrides(), snapshot.sharedOverrides(), snapshot.applicationPrevious());
        LocalOverridesPanel.Option option = local.selected();
        if (option != null) {
            importWithOverrides(selected, option.local());
            return;
        }
        if (background(() -> { EnvironmentProperties.apply(root, List.of(selected), true); return Boolean.TRUE; }) == null) return;
        StudioProjectFiles.refreshConfigurationDirectory(project);
        super.doOKAction();
        ApplicationManager.getApplication().invokeLater(() -> {
            if (project.isDisposed()) return;
            if (selected.applicationPrevious() == null) {
                Messages.showInfoMessage(project, StudioBundle.message("environment.noApplication"),
                        StudioBundle.message("environment.title"));
                return;
            }
            project.getService(IkasanRunConfigurationService.class).prepareLocalConfiguration(success -> {
                if (!project.isDisposed()) Messages.showInfoMessage(project,
                        StudioBundle.message(success ? "environment.success" : "environment.noApplication"),
                        StudioBundle.message("environment.title"));
            });
        }, ModalityState.nonModal());
    }

    private void importWithOverrides(Preview selected, LocalConfigurationImport plan) {
        IkasanRunConfigurationService launcher = project.getService(IkasanRunConfigurationService.class);
        ConfigurationSet set = new ConfigurationSet(local.setName(), plan.files(root));
        if (launcher.savedConfigurationSets().stream().anyMatch(existing -> existing.name().equals(set.name()))) {
            error(StudioBundle.message("environment.local.nameTaken", set.name()));
            return;
        }
        Module module = background(() -> {
            Module owner = launcher.findConfigurationSetModule();
            if (owner == null || owner.isDisposed() || selected.applicationPrevious() == null)
                throw new IOException(StudioBundle.message("configurationSet.unavailable"));
            EnvironmentProperties.apply(root, List.of(selected), true, plan);
            return owner;
        });
        if (module == null || project.isDisposed()) return;
        StudioProjectFiles.refreshConfigurationDirectory(project);
        boolean saved = false;
        try {
            if (!module.isDisposed() && launcher.savedConfigurationSets().stream().noneMatch(existing -> existing.name().equals(set.name()))) {
                launcher.saveConfigurationSet(module, set);
                saved = true;
            }
        } catch (ProcessCanceledException cancelled) {
            throw cancelled;
        } catch (RuntimeException failure) {
            Logger.getInstance(ImportEnvironmentPropertiesDialog.class).warn("Could not activate the imported configuration set", failure);
        }
        super.doOKAction();
        String message = StudioBundle.message(saved ? "environment.local.success" : "environment.local.failed",
                set.name(), set.overrideFiles().get(0).toString());
        ApplicationManager.getApplication().invokeLater(() -> {
            if (!project.isDisposed()) Messages.showInfoMessage(project, message, StudioBundle.message("environment.title"));
        }, ModalityState.nonModal());
    }

    interface Work<T> { T run() throws Exception; }
    private <T> T background(Work<T> work) {
        return background(project, getContentPane(), work);
    }

    static <T> T background(Project project, Component parent, Work<T> work) {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try { result.set(work.run()); }
            catch (ProcessCanceledException cancelled) { throw cancelled; }
            catch (Exception problem) { failure.set(problem); }
        }, StudioBundle.message("environment.title"), false, project);
        if (failure.get() != null)
            Messages.showErrorDialog(parent, failure.get().getMessage(), StudioBundle.message("environment.title"));
        return result.get();
    }

    private void error(String message) {
        Messages.showErrorDialog(getContentPane(), message, StudioBundle.message("environment.title"));
    }
}
