package org.ikasan.studio.intellij.project;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.editor.colors.EditorFontType;
import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTabbedPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.UIUtil;
import java.awt.*;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.diagnostics.RuntimeImportReport.Stage;
import org.ikasan.studio.core.diagnostics.RuntimeImportReport;
import org.ikasan.studio.core.importer.IkasanRuntimeImport.ComponentRef;
import org.ikasan.studio.core.importer.IkasanRuntimeImport.MappingChoice;
import org.ikasan.studio.core.importer.IkasanRuntimeImport.PackRecommendation;
import org.ikasan.studio.core.importer.IkasanRuntimeImport;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.integration.ikasan.RuntimeImportClient.Documents;
import org.ikasan.studio.intellij.configuration.ImportEnvironmentPropertiesDialog;
import org.ikasan.studio.intellij.diagnostics.RuntimeImportDiagnostics;
import org.ikasan.studio.intellij.importer.ImportSourceModuleDialog;
import org.ikasan.studio.intellij.settings.IkasanStudioSettings;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.UiContext;
import org.jetbrains.annotations.Nullable;

/**
 * Collects a model.json for import either by pasting it directly or by choosing a file (which fills the same text
 * area, so the chosen content stays reviewable before Import is pressed). Import itself is delegated to
 * {@link ModelImporter#importFromText} - a failed validation keeps the dialog open for correction.
 */
// Local-IDE dialog; remote Split Mode requires a frontend UI and RPC service boundary.
public class ImportModelJsonDialog extends ImportDialogWrapper {
    private final Project project;
    private RuntimeImportReport activeReport;
    private Predicate<String> adoption;

    public void enableAdoption(Predicate<String> accept, BiConsumer<Component, String> inspect) {
        adoption = accept;
        inspectAdoption.addActionListener(event -> {
            String metadata = jsonArea.getText();
            inspect.accept(messageParent(), metadata.isBlank() ? null : metadata);
        });
        setTitle(StudioBundle.message("adoption.title"));
        if (!runtimeMode.isSelected()) runtimeMode.doClick();
        applicationPackage.setText("org.ikasan.studio.adopted");
        bundleButton.setVisible(false);
        updateOkAction();
    }
    private final JBTextArea jsonArea = new JBTextArea();
    private final JBLabel chosenFilePathLabel = new JBLabel();

    private final JBCheckBox runtimeMode = new JBCheckBox(StudioBundle.message("import.runtime.enabled"));
    private final ComboBox<String> runtimePack = new ComboBox<>();
    private final JBTextField detectedVersion = new JBTextField();
    private final JBTextArea versionHelp = importHelp("import.runtime.detectedPending");
    private final Timer metadataRefresh = new Timer(180, event -> refreshRuntimeMetadata());
    private long metadataRevision;
    private boolean updatingPackSelection;
    private boolean explicitPackSelection;
    private final JBTextField applicationPackage = new JBTextField();
    private final JBTextArea configurationArea = new JBTextArea();
    private final JBCheckBox importSource = new JBCheckBox(StudioBundle.message("sourceImport.afterModel"));
    private final JBCheckBox importProperties = new JBCheckBox(StudioBundle.message("environment.afterImport"));
    private enum Acquisition { NONE, MANUAL, FETCHED }
    private Acquisition acquisition = Acquisition.NONE;
    private final JPanel acquisitionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
    private final JPanel runtimeOptions = new JPanel(new GridBagLayout());
    private final JPanel documentPanel = new JPanel(new BorderLayout(0, JBUI.scale(6)));
    private final JPanel optionalSteps = new JPanel();
    private final JPanel fileRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(6), 0));
    private final JTabbedPane documents = new JBTabbedPane();
    private final JButton pasteMetadata = new JButton(StudioBundle.message("import.journey.pasteMetadata"));
    private final JButton pasteConfiguration = new JButton(StudioBundle.message("import.journey.pasteConfiguration"));
    private final JButton bundleButton = new JButton(StudioBundle.message("bundle.importTitle"));
    private final JBTextArea bundleError = importHelp("bundle.importHelp");
    private final JButton chooseFileButton = new JButton();
    private final JButton chooseConfigurationButton = new JButton();
    private final JBLabel studioInputOr = new JBLabel(StudioBundle.message("import.journey.or"));
    private final JBLabel studioPastePrompt = new JBLabel(StudioBundle.message("import.journey.studioPaste"));
    private final JButton diagnostics = new JButton(StudioBundle.message("import.diagnostics.title"));
    private final JButton inspectAdoption = new JButton(StudioBundle.message("adoption.inspect"));
    private final JBTextArea journeyHelp = importHelp("import.journey.studioHelp");
    private final JBTextArea sourceHelp = importHelp("import.journey.chooseSource");
    private final JBTextArea runtimeDefaultsHelp = importHelp("import.runtime.defaultsHelp");
    private final JBTextArea runtimePlaceholder = importHelp("import.journey.chooseSource");


    public ImportModelJsonDialog(Project project, Component parent) {
        this(project, parent, () -> ComponentLibrary.getMetapackList(
                IkasanStudioSettings.areSnapshotMetaPacksAllowed()));
    }

    ImportModelJsonDialog(Project project, Supplier<List<String>> loadPacks) {
        this(project, null, loadPacks);
    }

    private ImportModelJsonDialog(Project project, Component parent, Supplier<List<String>> loadPacks) {
        super(project, parent);
        this.project = project;
        setTitle(StudioBundle.message("import.journey.title"));
        setOKButtonText(StudioBundle.message("button.ImportModelJson"));
        applicationPackage.setText(project.getService(UiContext.class).getOptions().getPackageName());
        detectedVersion.setEditable(false);
        detectedVersion.setColumns(20);
        detectedVersion.setText(StudioBundle.message("import.runtime.detectedMissing"));
        metadataRefresh.setRepeats(false);
        Disposer.register(getDisposable(), metadataRefresh::stop);
        init();
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            try {
                List<String> packs = loadPacks.get();
                // Pure UI publication must run inside the modal import dialog, without PSI/model writes.
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (isDisposed() || project.isDisposed()) return;
                    updatingPackSelection = true;
                    try { packs.forEach(runtimePack::addItem); }
                    finally { updatingPackSelection = false; }
                    refreshRuntimeMetadata();
                    updateOkAction();
                }, ModalityState.any());
            } catch (RuntimeException failure) {
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (!isDisposed() && !project.isDisposed()) Messages.showErrorDialog(messageParent(),
                            StudioBundle.message("import.runtime.packsUnavailable"), StudioBundle.message("dialog.ImportModelJson"));
                }, ModalityState.any());
            }
        });
        runtimePack.addActionListener(event -> {
            if (!updatingPackSelection) {
                explicitPackSelection = true;
                scheduleMetadataPreview();
            }
            updateOkAction();
        });
        // Import needs something to import: keep the OK action disabled until a file has been chosen or model
        // JSON has been pasted into the text area.
        setOKActionEnabled(false);
        jsonArea.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent event) {
                updateOkAction();
                scheduleMetadataPreview();
            }

            @Override
            public void removeUpdate(DocumentEvent event) {
                updateOkAction();
                scheduleMetadataPreview();
            }

            @Override
            public void changedUpdate(DocumentEvent event) {
                updateOkAction();
                scheduleMetadataPreview();
            }
        });
    }

    /** Runtime acquisition is stage one; source review starts only after successful generation. */
    public void enableSourceWizard() {
        setTitle(StudioBundle.message("sourceImport.wizardTitle"));
        if (!runtimeMode.isSelected()) runtimeMode.doClick();
        importSource.setSelected(true);
    }

    private void updateOkAction() {
        boolean runtime = runtimeMode.isSelected();
        boolean hasMetadata = !jsonArea.getText().isBlank();
        boolean hasSource = !runtime || acquisition != Acquisition.NONE;
        acquisitionRow.setVisible(runtime);
        runtimeOptions.setVisible(runtime && hasSource);
        runtimeDefaultsHelp.setVisible(runtime && hasSource && hasMetadata);
        documentPanel.setVisible(hasSource);
        runtimePlaceholder.setVisible(runtime && !hasSource);
        optionalSteps.setVisible(adoption == null && hasSource && hasMetadata);
        diagnostics.setVisible(runtime);
        inspectAdoption.setVisible(adoption != null && runtime);
        fileRow.setVisible(!runtime || acquisition == Acquisition.MANUAL);
        studioInputOr.setVisible(!runtime);
        studioPastePrompt.setVisible(!runtime);
        chosenFilePathLabel.setVisible(fileRow.isVisible());
        jsonArea.getAccessibleContext().setAccessibleName(StudioBundle.message(runtime
                ? "import.runtime.moduleTab" : "import.journey.studioPaste"));
        jsonArea.setEditable(!runtime || acquisition == Acquisition.MANUAL);
        configurationArea.setEditable(acquisition == Acquisition.MANUAL);
        chooseConfigurationButton.setText(StudioBundle.message(acquisition == Acquisition.FETCHED
                ? "import.runtime.overrideConfiguration" : "import.runtime.chooseConfiguration"));
        pasteConfiguration.setEnabled(runtime && hasSource && hasMetadata);
        if (documents.getTabCount() > 1) {
            documents.setEnabledAt(1, hasMetadata && hasSource);
            if (!hasMetadata && documents.getSelectedIndex() == 1) documents.setSelectedIndex(0);
        }
        chooseFileButton.setText(StudioBundle.message(runtime ? "import.journey.chooseMetadata" : "import.journey.chooseStudio"));
        journeyHelp.setText(StudioBundle.message(adoption != null ? "adoption.topology"
                : runtime ? "import.journey.runtimeHelp" : "import.journey.studioHelp"));
        sourceHelp.setVisible(runtime);
        sourceHelp.setText(StudioBundle.message(acquisition == Acquisition.FETCHED
                ? "import.journey.fetchedHelp" : "import.journey.manualHelp"));
        setOKButtonText(StudioBundle.message(adoption != null ? "adoption.ownership"
                : runtime ? "import.journey.reviewImport" : "import.journey.importStudio"));
        setOKActionEnabled(hasSource && hasMetadata && (!runtime || runtimePack.getSelectedItem() != null));
        if (getContentPane() != null) { getContentPane().revalidate(); getContentPane().repaint(); }
    }

    private void supplyJson(int tab) {
        acquisition = Acquisition.MANUAL;
        updateOkAction();
        documents.setSelectedIndex(tab);
        (tab == 0 ? jsonArea : configurationArea).requestFocusInWindow();
    }

    @Override
    protected @Nullable JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        JPanel options = new JPanel();
        options.setLayout(new BoxLayout(options, BoxLayout.Y_AXIS));
        options.add(journeyHelp);
        bundleButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        bundleButton.setToolTipText(StudioBundle.message("bundle.importHelp"));
        bundleButton.addActionListener(event -> {
            showBundleError(null);
            if (PortableModuleActions.importBundle(project, messageParent(), this::showBundleError)) close(OK_EXIT_CODE);
        });
        options.add(bundleButton);
        bundleError.setForeground(JBColor.namedColor("Label.errorForeground", JBColor.RED));
        bundleError.setFocusable(true);
        bundleError.getAccessibleContext().setAccessibleName(StudioBundle.message("bundle.importTitle"));
        bundleError.setText("");
        bundleError.setVisible(false);
        options.add(bundleError);
        options.add(Box.createVerticalStrut(JBUI.scale(8)));
        runtimeMode.setAlignmentX(Component.LEFT_ALIGNMENT);
        runtimeMode.setToolTipText(StudioBundle.message("import.runtime.modeHelp"));
        options.add(runtimeMode);
        options.add(Box.createVerticalStrut(JBUI.scale(6)));

        JButton fetch = new JButton(StudioBundle.message("import.remote.title"));
        fetch.addActionListener(event -> {
            RuntimeImportConnectionDialog connection = new RuntimeImportConnectionDialog(project, getContentPane());
            if (connection.showAndGet() && !isDisposed() && !project.isDisposed()) applyFetchedDocuments(connection.documents());
        });
        acquisitionRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        acquisitionRow.add(fetch);
        acquisitionRow.add(new JBLabel(StudioBundle.message("import.journey.or")));
        pasteMetadata.addActionListener(event -> supplyJson(0));
        acquisitionRow.add(pasteMetadata);
        pasteConfiguration.addActionListener(event -> supplyJson(1));
        pasteConfiguration.setToolTipText(StudioBundle.message("import.journey.configurationPrerequisite"));
        acquisitionRow.add(pasteConfiguration);
        options.add(acquisitionRow);
        runtimePlaceholder.setAlignmentX(Component.LEFT_ALIGNMENT);
        options.add(runtimePlaceholder);
        options.add(Box.createVerticalStrut(JBUI.scale(6)));

        runtimeOptions.setAlignmentX(Component.LEFT_ALIGNMENT);
        GridBagConstraints row = new GridBagConstraints();
        row.anchor = GridBagConstraints.WEST;
        row.insets = JBUI.insets(2, 0, 2, 8);
        JBLabel packLabel = new JBLabel(StudioBundle.message("import.runtime.pack"));
        packLabel.setLabelFor(runtimePack);
        row.gridx = 0; row.gridy = 0; row.gridwidth = 2;
        row.fill = GridBagConstraints.HORIZONTAL;
        runtimeOptions.add(new TitledSeparator(StudioBundle.message("import.runtime.settings")), row);
        row.gridwidth = 1; row.fill = GridBagConstraints.NONE;
        JBLabel detectedLabel = new JBLabel(StudioBundle.message("import.runtime.detected"));
        detectedLabel.setLabelFor(detectedVersion);
        row.gridy = 1;
        runtimeOptions.add(detectedLabel, row);
        row.gridx = 1; row.weightx = 1; row.fill = GridBagConstraints.HORIZONTAL;
        runtimeOptions.add(detectedVersion, row);
        row.gridx = 0; row.gridy = 2; row.weightx = 0; row.fill = GridBagConstraints.NONE;
        runtimeOptions.add(packLabel, row);
        row.gridx = 1; row.weightx = 1; row.fill = GridBagConstraints.HORIZONTAL;
        runtimeOptions.add(runtimePack, row);
        JBLabel packageLabel = new JBLabel(StudioBundle.message("import.runtime.package"));
        packageLabel.setLabelFor(applicationPackage);
        row.gridx = 0; row.gridy = 4; row.weightx = 0; row.fill = GridBagConstraints.NONE;
        runtimeOptions.add(packageLabel, row);
        row.gridx = 1; row.weightx = 1; row.fill = GridBagConstraints.HORIZONTAL;
        runtimeOptions.add(applicationPackage, row);
        row.gridx = 0; row.gridy = 3; row.gridwidth = 2;
        runtimeOptions.add(versionHelp, row);
        row.gridy = 5;
        runtimeOptions.add(importHelp("import.runtime.packageSuggestion"), row);
        panel.add(options, BorderLayout.NORTH);

        jsonArea.setRows(12); jsonArea.setColumns(75); jsonArea.setLineWrap(false);
        jsonArea.setFont(JBFont.create(EditorColorsManager.getInstance().getGlobalScheme().getFont(EditorFontType.PLAIN), false));
        jsonArea.getAccessibleContext().setAccessibleName(StudioBundle.message("import.runtime.moduleTab"));
        configurationArea.setRows(12); configurationArea.setColumns(75); configurationArea.setLineWrap(false);
        configurationArea.setFont(jsonArea.getFont());
        configurationArea.getAccessibleContext().setAccessibleName(StudioBundle.message("import.runtime.configurationTab"));
        JBScrollPane moduleEditor = documentScrollPane(jsonArea);
        JPanel configurationPanel = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        configurationPanel.add(importHelp("import.runtime.configurationHelp"), BorderLayout.NORTH);
        configurationPanel.add(documentScrollPane(configurationArea), BorderLayout.CENTER);
        chooseConfigurationButton.addActionListener(event -> chooseConfiguration());
        configurationPanel.add(chooseConfigurationButton, BorderLayout.SOUTH);
        runtimeMode.addActionListener(event -> {
            documentPanel.remove(runtimeMode.isSelected() ? moduleEditor : documents);
            documents.removeAll();
            if (runtimeMode.isSelected()) {
                documents.addTab(StudioBundle.message("import.runtime.moduleTab"), moduleEditor);
                documents.addTab(StudioBundle.message("import.runtime.configurationTab"), configurationPanel);
                documentPanel.add(documents, BorderLayout.CENTER);
            } else {
                documentPanel.add(moduleEditor, BorderLayout.CENTER);
            }
            updateOkAction();
            scheduleMetadataPreview();
        });
        JPanel documentHeader = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        JPanel documentHelp = new JPanel();
        documentHelp.setLayout(new BoxLayout(documentHelp, BoxLayout.Y_AXIS));
        documentHelp.add(sourceHelp);
        documentHelp.add(runtimeDefaultsHelp);
        documentHeader.add(documentHelp, BorderLayout.NORTH);
        documentHeader.add(fileRow, BorderLayout.SOUTH);
        documentPanel.add(documentHeader, BorderLayout.NORTH);
        documentPanel.add(moduleEditor, BorderLayout.CENTER);
        chooseFileButton.addActionListener(event -> chooseFile());
        fileRow.add(chooseFileButton);
        fileRow.add(studioInputOr);
        studioPastePrompt.setLabelFor(jsonArea);
        fileRow.add(studioPastePrompt);
        chosenFilePathLabel.setForeground(UIUtil.getLabelForeground());
        documentPanel.add(chosenFilePathLabel, BorderLayout.SOUTH);
        // Fetched JSON is inspectable; editing or choosing configuration explicitly switches to manual input.
        panel.add(documentPanel, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        bottom.add(runtimeOptions, BorderLayout.NORTH);
        optionalSteps.setLayout(new BoxLayout(optionalSteps, BoxLayout.Y_AXIS));
        optionalSteps.add(new TitledSeparator(StudioBundle.message("import.journey.followUp")));
        optionalSteps.add(importHelp("import.journey.followUpHelp"));
        importSource.setAlignmentX(Component.LEFT_ALIGNMENT); optionalSteps.add(importSource);
        importProperties.setAlignmentX(Component.LEFT_ALIGNMENT); optionalSteps.add(importProperties);
        bottom.add(optionalSteps, BorderLayout.CENTER);
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        inspectAdoption.setToolTipText(StudioBundle.message("adoption.inspectHelp"));
        footer.add(inspectAdoption);
        diagnostics.addActionListener(event -> new RuntimeImportReportDialog(project, getContentPane()).show());
        footer.add(diagnostics); bottom.add(footer, BorderLayout.SOUTH);
        panel.add(bottom, BorderLayout.SOUTH);
        panel.setPreferredSize(JBUI.size(920, 680));
        updateOkAction();
        return panel;
    }

    private Component messageParent() {
        // Headless DialogWrapper peers have no content pane; the editor is still a valid message parent.
        return getContentPane() == null ? jsonArea : getContentPane();
    }

    private static JBScrollPane documentScrollPane(JBTextArea text) {
        JBScrollPane scroll = new JBScrollPane(text);
        scroll.setPreferredSize(JBUI.size(720, 300));
        scroll.setMinimumSize(new Dimension(0, 0));
        return scroll;
    }

    private void showBundleError(String message) {
        bundleError.setText(message == null ? "" : message);
        bundleError.setVisible(message != null && !message.isBlank());
        bundleError.setCaretPosition(0);
        if (getContentPane() != null) {
            getContentPane().revalidate();
            getContentPane().repaint();
        }
    }

    private static JBTextArea importHelp(String key) {
        JBTextArea help = new JBTextArea(StudioBundle.message(key));
        help.setColumns(70);
        help.setEditable(false);
        help.setFocusable(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        help.setOpaque(false);
        help.setFont(UIUtil.getLabelFont());
        help.setForeground(UIUtil.getLabelForeground());
        help.setAlignmentX(Component.LEFT_ALIGNMENT);
        return help;
    }

    @Override
    public @Nullable JComponent getPreferredFocusedComponent() {
        return runtimeMode.isSelected() && acquisition == Acquisition.NONE ? pasteMetadata : jsonArea;
    }

    /** Acquisition changes only the editable preview; Import still performs mapping and explicit review. */
    void applyFetchedDocuments(Documents documents) {
        if (documents == null || isDisposed() || project.isDisposed()) return;
        if (!runtimeMode.isSelected()) runtimeMode.doClick();
        acquisition = Acquisition.FETCHED;
        jsonArea.setText(documents.moduleJson());
        jsonArea.setCaretPosition(0);
        configurationArea.setText(documents.configurationJson());
        configurationArea.setCaretPosition(0);
        this.documents.setSelectedIndex(0);
        chosenFilePathLabel.setText(StudioBundle.message("import.remote.source"));
        chosenFilePathLabel.setToolTipText(null);
        refreshRuntimeMetadata();
        updateOkAction();
    }

    private void scheduleMetadataPreview() {
        ++metadataRevision;
        detectedVersion.setText(StudioBundle.message("import.runtime.detectedPending"));
        versionHelp.setText(StudioBundle.message("import.runtime.detectedPending"));
        metadataRefresh.restart();
    }

    /** Parsing and pack discovery stay off the EDT for fetched, pasted and file-loaded metadata. */
    private void refreshRuntimeMetadata() {
        metadataRefresh.stop();
        long revision = ++metadataRevision;
        if (!runtimeMode.isSelected() || acquisition == Acquisition.NONE) return;
        String json = jsonArea.getText();
        if (json.isBlank()) {
            detectedVersion.setText(StudioBundle.message("import.runtime.detectedMissing"));
            versionHelp.setText(StudioBundle.message("import.runtime.versionManual"));
            return;
        }
        ArrayList<String> available = new ArrayList<>();
        for (int i = 0; i < runtimePack.getItemCount(); i++) available.add(runtimePack.getItemAt(i));
        boolean maySelect = !explicitPackSelection;
        ApplicationManager.getApplication().executeOnPooledThread(() -> {
            String source = "";
            IkasanRuntimeImport.PackRecommendation recommendation = null;
            boolean valid = true;
            try {
                source = IkasanRuntimeImport.sourceVersion(json);
                recommendation = IkasanRuntimeImport.recommendPack(json, available).orElse(null);
            } catch (StudioBuildException invalid) { valid = false; }
            String reported = source;
            PackRecommendation choice = recommendation;
            boolean parsed = valid;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (isDisposed() || project.isDisposed() || revision != metadataRevision
                        || !runtimeMode.isSelected() || !json.equals(jsonArea.getText())) return;
                detectedVersion.setText(StudioBundle.message(!parsed ? "import.runtime.detectedInvalid"
                        : reported.isBlank() ? "import.runtime.detectedMissing" : "import.runtime.detectedValue", reported));
                if (choice != null && maySelect && !explicitPackSelection) {
                    updatingPackSelection = true;
                    try { runtimePack.setSelectedItem(choice.pack()); }
                    finally { updatingPackSelection = false; }
                }
                String hint = !parsed ? "import.runtime.detectedInvalidHelp"
                        : reported.isBlank() ? "import.runtime.versionManual"
                        : choice == null ? "import.runtime.versionUnsupported"
                        : !choice.pack().equals(runtimePack.getSelectedItem()) ? "import.runtime.versionDifferent"
                        : choice.exact() ? "import.runtime.versionMatched" : "import.runtime.versionProposedPatch";
                versionHelp.setText(StudioBundle.message(hint, reported, choice == null ? "" : choice.targetVersion()));
                updateOkAction();
            }, ModalityState.any());
        });
    }

    private void chooseFile() {
        FileChooserDescriptor descriptor = new FileChooserDescriptor(true, true, true, true, false, false)
                .withTitle(StudioBundle.message(runtimeMode.isSelected() ? "import.journey.chooseMetadata" : "dialog.ChooseModelJsonFile"))
                .withDescription(StudioBundle.message(runtimeMode.isSelected() ? "import.journey.manualHelp" : "message.ChooseModelJsonFileDescription"));
        StudioProjectFiles.chooseFileAndReadText(project, descriptor, result -> {
            if (isDisposed() || project.isDisposed()) return;
            if (result.content() != null) {
                jsonArea.setText(result.content());
                jsonArea.setCaretPosition(0);
                chosenFilePathLabel.setText(result.path());
                chosenFilePathLabel.setToolTipText(result.path());
                jsonArea.requestFocusInWindow();
            } else {
                chosenFilePathLabel.setText("");
                Messages.showErrorDialog(messageParent(),
                        StudioBundle.message("message.ImportModelFileReadFailed", result.errorMessage()),
                        StudioBundle.message("dialog.ImportModelJson"));
            }
        });
    }

    private void chooseConfiguration() {
        if (runtimeMode.isSelected()) supplyJson(1);
        StudioProjectFiles.chooseFileAndReadText(project,
                new FileChooserDescriptor(true, true, true, true, false, false)
                        .withTitle(StudioBundle.message("import.runtime.chooseConfiguration")), result -> {
                    if (isDisposed() || project.isDisposed()) return;
                    if (result.content() != null) {
                        configurationArea.setText(result.content());
                        configurationArea.setCaretPosition(0);
                    }
                    else Messages.showErrorDialog(messageParent(),
                            StudioBundle.message("message.ImportModelFileReadFailed", result.errorMessage()),
                            StudioBundle.message("dialog.ImportModelJson"));
                });
    }

    String selectRuntimePack(String json) throws StudioBuildException {
        String selected = (String) runtimePack.getSelectedItem();
        ArrayList<String> available = new ArrayList<>();
        for (int i = 0; i < runtimePack.getItemCount(); i++) available.add(runtimePack.getItemAt(i));
        String configurationAreaText = configurationArea.getText();
        AtomicReference<PackRecommendation> recommendation = new AtomicReference<>();
        AtomicReference<StudioBuildException> failure = new AtomicReference<>();
        boolean completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try {
                if (activeReport != null) {
                    activeReport.inspect(json, configurationAreaText);
                    activeReport.pack(selected);
                    activeReport.stage(Stage.MATCHING);
                }
                // Honor a suitable explicit selection, otherwise suggest the closest available pack.
                Optional<PackRecommendation> chosen = IkasanRuntimeImport.recommendPack(json, selected == null ? List.of() : List.of(selected));
                recommendation.set(chosen.isPresent() ? chosen.get()
                        : IkasanRuntimeImport.recommendPack(json, available).orElse(null));
            } catch (StudioBuildException problem) { failure.set(problem); }
        }, StudioBundle.message("import.runtime.reviewTitle"), true, project);
        if (!completed || project.isDisposed()) throw new ProcessCanceledException();
        if (failure.get() != null) throw failure.get();
        PackRecommendation choice = recommendation.get();
        if (choice == null) return selected; // Conversion reports the unsupported version with actionable guidance.
        if (!choice.pack().equals(selected) || !choice.exact()) {
            int answer = Messages.showYesNoDialog(messageParent(),
                    StudioBundle.message(choice.exact() ? "import.runtime.versionExact" : "import.runtime.versionPatch",
                            choice.sourceVersion(), choice.pack(), choice.targetVersion()),
                    StudioBundle.message("import.runtime.versionTitle"), Messages.getQuestionIcon());
            if (answer != Messages.YES) throw new ProcessCanceledException();
            runtimePack.setSelectedItem(choice.pack());
        }
        return choice.pack();
    }

    private IkasanRuntimeImport.Result convertRuntime(String json) throws StudioBuildException {
        String config = configurationArea.getText();
        String pack = selectRuntimePack(json);
        String packageName = applicationPackage.getText().trim();
        activeReport.pack(pack);
        AtomicReference<List<IkasanRuntimeImport.MappingChoice>> choices = new AtomicReference<>();
        AtomicReference<StudioBuildException> inspectionFailure = new AtomicReference<>();
        boolean inspected = ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try {
                IkasanRuntimeImport.diagnose(json, config, pack, activeReport);
                choices.set(IkasanRuntimeImport.mappingChoices(json, config, pack));
            }
            catch (StudioBuildException problem) { inspectionFailure.set(problem); }
        }, StudioBundle.message("import.runtime.reviewTitle"), true, project);
        if (!inspected || project.isDisposed()) throw new ProcessCanceledException();
        if (inspectionFailure.get() != null) throw inspectionFailure.get();
        Map<ComponentRef,String> mappings = chooseMappings(choices.get());
        AtomicReference<IkasanRuntimeImport.Result> converted = new AtomicReference<>();
        AtomicReference<StudioBuildException> failure = new AtomicReference<>();
        boolean completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try {
                activeReport.stage(Stage.CONVERSION);
                converted.set(IkasanRuntimeImport.convert(json, config, pack, packageName, mappings));
            }
            catch (StudioBuildException problem) { failure.set(problem); }
        }, StudioBundle.message("import.runtime.reviewTitle"), true, project);
        if (!completed || project.isDisposed()) throw new ProcessCanceledException();
        if (failure.get() != null) throw failure.get();
        return converted.get();
    }

    private Map<IkasanRuntimeImport.ComponentRef, String> chooseMappings(
            List<IkasanRuntimeImport.MappingChoice> choices) {
        Map<IkasanRuntimeImport.ComponentRef, String> result = new LinkedHashMap<>();
        if (choices.isEmpty()) return result;
        Map<IkasanRuntimeImport.ComponentRef, ComboBox<String>> selectors = new LinkedHashMap<>();
        DialogWrapper dialog = new ImportDialogWrapper(project, getContentPane()) {
            { setTitle(StudioBundle.message("import.runtime.mappingTitle")); init(); }
            @Override protected JComponent createStudioContent() {
                JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
                panel.add(new JBLabel(StudioBundle.message("import.runtime.mappingHelp")), BorderLayout.NORTH);
                JPanel rows = new JPanel(new GridLayout(0, 2, JBUI.scale(8), JBUI.scale(4)));
                for (MappingChoice choice : choices) {
                    ComboBox<String> selector = new ComboBox<>(choice.variants().toArray(String[]::new));
                    selector.setSelectedItem(null);
                    selectors.put(choice.component(), selector);
                    JBLabel label = new JBLabel(choice.component().flow() + " → " + choice.component().component());
                    label.setLabelFor(selector);
                    rows.add(label);
                    rows.add(selector);
                }
                JBScrollPane scroll = new JBScrollPane(rows);
                scroll.setPreferredSize(JBUI.size(620, Math.min(320, Math.max(80, rows.getPreferredSize().height))));
                scroll.setMinimumSize(new Dimension(0, 0));
                panel.add(scroll, BorderLayout.CENTER);
                return panel;
            }
            @Override protected ValidationInfo doValidate() {
                for (ComboBox<String> selector : selectors.values()) if (selector.getSelectedItem() == null)
                    return new ValidationInfo(StudioBundle.message("import.runtime.mappingRequired"), selector);
                return null;
            }
        };
        if (!dialog.showAndGet()) throw new ProcessCanceledException();
        selectors.forEach((ref, selector) -> result.put(ref, (String) selector.getSelectedItem()));
        return result;
    }

    private boolean reviewRuntimeImport(IkasanRuntimeImport.Result result) {
        DialogWrapper review = new ImportDialogWrapper(project, getContentPane()) {
            { setTitle(StudioBundle.message("import.runtime.reviewTitle"));
              setOKButtonText(StudioBundle.message("import.runtime.accept")); init(); }
            @Override protected JComponent createStudioContent() {
                JBTextArea text = new JBTextArea(RuntimeImportReviewText.format(result), 20, 85);
                text.setEditable(false);
                text.setLineWrap(true);
                text.setWrapStyleWord(true);
                text.setCaretPosition(0);
                JBScrollPane scroll = new JBScrollPane(text);
                scroll.setPreferredSize(JBUI.size(720, 360));
                scroll.setMinimumSize(new Dimension(0, 0));
                return scroll;
            }
        };
        return review.showAndGet();
    }

    private Runnable sourceReviewStep(boolean propertiesAfterSource) {
        return () -> ImportSourceModuleDialog.open(project, propertiesAfterSource);
    }

    @Override
    protected void doOKAction() {
        if (runtimeMode.isSelected() && acquisition == Acquisition.NONE) {
            setErrorText(StudioBundle.message("import.journey.chooseSource"));
            return;
        }
        String json = jsonArea.getText();
        if (json == null || json.isBlank()) {
            Messages.showErrorDialog(messageParent(),
                    StudioBundle.message("message.ImportModelNoContent"),
                    StudioBundle.message("dialog.ImportModelJson"));
            return;
        }
        activeReport = RuntimeImportDiagnostics.get(project).start();
        activeReport.stage(Stage.PARSE);
        try {
            if (runtimeMode.isSelected()) {
                IkasanRuntimeImport.Result converted = convertRuntime(json);
                if (!reviewRuntimeImport(converted)) { activeReport.cancelled(); return; }
                json = converted.studioJson();
            }
            if (adoption != null) {
                if (!adoption.test(json)) { activeReport.cancelled(); return; }
                activeReport.complete();
                close(OK_EXIT_CODE);
                return;
            }
            ModelImporter.importFromText(project, json, chosenFilePathLabel.getText().isBlank()
                    ? StudioBundle.message("label.PastedModelJson") : chosenFilePathLabel.getText(), activeReport,
                    importSource.isSelected() ? sourceReviewStep(importProperties.isSelected())
                            : importProperties.isSelected() ? () -> new ImportEnvironmentPropertiesDialog(project).show() : null);
        } catch (ProcessCanceledException cancelled) {
            activeReport.cancelled();
            throw cancelled;
        } catch (StudioBuildException | RuntimeException e) {
            activeReport.failure(e);
            Messages.showErrorDialog(messageParent(),
                    StudioBundle.message("message.ImportModelFailed", e.getMessage()),
                    StudioBundle.message("dialog.ImportModelJson"));
            // Keep the dialog open so the developer can correct the JSON and retry.
            return;
        }
        close(OK_EXIT_CODE);
    }
}
