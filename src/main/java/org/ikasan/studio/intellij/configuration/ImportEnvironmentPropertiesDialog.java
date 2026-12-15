package org.ikasan.studio.intellij.configuration;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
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
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.ikasan.studio.core.configuration.EnvironmentProperties.Preview;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.core.importer.SourceModuleImport.PropertyFile;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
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
    private final Path root;
    private final List<PropertyFile> discovered;
    private final PropertyFile suggested;
    private final JBTextArea contents = new JBTextArea(12, 75);
    private final JBLabel sourceLabel = new JBLabel();
    private final JButton copyAllButton = new JButton(StudioBundle.message("environment.copyAll"));
    private final JButton selectiveCopyButton = new JButton(StudioBundle.message("environment.selectiveCopy"));
    private final JButton revertButton = new JButton(StudioBundle.message("sourceImport.revert"));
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
        this(project, Path.of(Objects.requireNonNull(StudioProjectFiles.getApplicationBasePath(project),
                "Import requires a project directory")), discovered, suggested);
    }

    ImportEnvironmentPropertiesDialog(Project project, Path root) { this(project, root, List.of(), null); }

    private ImportEnvironmentPropertiesDialog(Project project, Path root,
            List<PropertyFile> discovered, PropertyFile suggested) {
        super(project, project.getService(UiContext.class).getDesignerCanvas());
        this.project = project;
        this.root = root;
        this.discovered = List.copyOf(discovered);
        this.suggested = suggested != null && this.discovered.contains(suggested) ? suggested : null;
        contents.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent event) { changed(); }
            @Override public void removeUpdate(DocumentEvent event) { changed(); }
            @Override public void changedUpdate(DocumentEvent event) { changed(); }
            private void changed() {
                sourceEdited = sourceName != null;
                discardSelection();
            }
        });
        copyAllButton.addActionListener(event -> copyAll());
        selectiveCopyButton.addActionListener(event -> compare());
        revertButton.addActionListener(event -> discardSelection());
        setTitle(StudioBundle.message("environment.title"));
        setOKButtonText(StudioBundle.message("environment.import"));
        init();
        if (this.suggested != null) loadSource(this.suggested.source(), this.suggested.text());
        else refreshControls();
    }

    @Override protected @NotNull JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        panel.add(new JBLabel(StudioBundle.message("environment.help")), BorderLayout.NORTH);
        JPanel editor = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JPanel fields = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        JPanel sourceActions = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0));
        JButton choose = new JButton(StudioBundle.message("environment.choose"));
        choose.addActionListener(event -> chooseFile());
        if (!discovered.isEmpty()) {
            ComboBox<String> sources = new ComboBox<>(discovered.stream()
                    .map(PropertyFile::source).toArray(String[]::new));
            sources.getAccessibleContext().setAccessibleName(StudioBundle.message("sourceImport.discoveredProperties"));
            sources.setSelectedIndex(suggested != null ? discovered.indexOf(suggested) : discovered.size() == 1 ? 0 : -1);
            fields.add(sources, BorderLayout.NORTH);
            JButton use = new JButton(StudioBundle.message("sourceImport.useProperties"));
            use.addActionListener(event -> {
                int index = sources.getSelectedIndex();
                if (index >= 0) {
                    PropertyFile file = discovered.get(index);
                    loadSource(file.source(), file.text());
                }
            });
            use.setEnabled(sources.getSelectedIndex() >= 0);
            sources.addActionListener(event -> use.setEnabled(sources.getSelectedIndex() >= 0));
            sourceActions.add(use);
        }
        sourceActions.add(choose);
        fields.add(sourceActions, BorderLayout.CENTER);
        sourceLabel.setLabelFor(contents);
        fields.add(sourceLabel, BorderLayout.SOUTH);
        editor.add(fields, BorderLayout.NORTH);
        JBScrollPane contentScroll = new JBScrollPane(contents);
        contentScroll.setMinimumSize(new Dimension(0, 0));
        editor.add(contentScroll, BorderLayout.CENTER);
        panel.add(editor, BorderLayout.CENTER);

        JPanel destination = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JBLabel destinationLabel = new JBLabel(StudioBundle.message("environment.destinationLabel",
                EnvironmentProperties.USER_CONFIGURATION));
        destination.add(destinationLabel, BorderLayout.NORTH);
        JPanel copyActions = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(4), 0));
        copyActions.add(copyAllButton);
        copyActions.add(selectiveCopyButton);
        copyActions.add(revertButton);
        destination.add(copyActions, BorderLayout.CENTER);
        panel.add(destination, BorderLayout.SOUTH);
        panel.setPreferredSize(JBUI.size(800, 480));
        return panel;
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
                    loadSource(result.path(), result.content());
                });
    }

    private void discardSelection() {
        if (destinationContent != null) destinationContent.getDocument().setReadOnly(true);
        destinationContent = null;
        snapshot = null;
        pending = null;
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
        copyAllButton.setEnabled(hasSource);
        selectiveCopyButton.setEnabled(hasSource);
        revertButton.setVisible(pending != null);
        setOKActionEnabled(pending != null);
    }

    private boolean destinationUnavailable() {
        if (contents.getText().isBlank()) { error(StudioBundle.message("environment.empty")); return true; }
        if (snapshot != null) return false;
        StudioProjectFiles.saveConfigurationDocuments(project,
                List.of(EnvironmentProperties.USER_CONFIGURATION, EnvironmentProperties.APPLICATION_CONFIGURATION));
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
        String problem = validationProblem(contents.getText());
        if (problem != null) { error(problem); return; }
        pending = EnvironmentProperties.Selection.developerOwned(contents.getText()).text();
        if (destinationContent != null) destinationContent.getDocument().setReadOnly(true);
        destinationContent = null;
        refreshControls();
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
        return new SimpleDiffRequest(EnvironmentProperties.USER_CONFIGURATION, original, destinationContent,
                StudioBundle.message("environment.original", sourceDescription()),
                StudioBundle.message("environment.destination", EnvironmentProperties.USER_CONFIGURATION));
    }

    private void compare() {
        SimpleDiffRequest request = comparison();
        if (request == null) return;
        if (new SourceComparisonDialog(project, getContentPane(), request, this::validationProblem).showAndGet()) acceptComparison();
    }

    void acceptComparison() {
        String reference = snapshot.previous() == null ? contents.getText() : snapshot.previous();
        String separator = reference.contains("\r\n") ? "\r\n" : reference.contains("\r") && !reference.contains("\n") ? "\r" : "\n";
        pending = EnvironmentProperties.Selection.developerOwned(destinationContent.getDocument().getText()
                .replace("\n", separator)).text();
        refreshControls();
    }

    @Override protected @Nullable ValidationInfo doValidate() {
        return pending == null ? new ValidationInfo(StudioBundle.message("environment.selectChanges"), copyAllButton) : null;
    }

    @Override protected void doOKAction() {
        ValidationInfo validation = doValidate();
        if (validation != null) { error(validation.message); return; }
        StudioProjectFiles.saveConfigurationDocuments(project,
                List.of(EnvironmentProperties.USER_CONFIGURATION, EnvironmentProperties.APPLICATION_CONFIGURATION));
        Preview selected = new EnvironmentProperties.Preview(EnvironmentProperties.Selection.developerOwned(pending),
                snapshot.previous(), snapshot.changes(), snapshot.generatedOverrides(), snapshot.sharedOverrides(), snapshot.applicationPrevious());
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

    private interface Work<T> { T run() throws Exception; }
    private <T> T background(Work<T> work) {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> failure = new AtomicReference<>();
        ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try { result.set(work.run()); }
            catch (ProcessCanceledException cancelled) { throw cancelled; }
            catch (Exception problem) { failure.set(problem); }
        }, StudioBundle.message("environment.title"), false, project);
        if (failure.get() != null) error(failure.get().getMessage());
        return result.get();
    }

    private void error(String message) {
        Messages.showErrorDialog(getContentPane(), message, StudioBundle.message("environment.title"));
    }
}
