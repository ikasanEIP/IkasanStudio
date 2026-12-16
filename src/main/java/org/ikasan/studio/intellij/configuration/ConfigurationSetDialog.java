package org.ikasan.studio.intellij.configuration;

import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.components.ActionLink;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Objects;
import java.util.stream.Stream;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicReference;
import javax.swing.AbstractAction;
import javax.swing.BoxLayout;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import org.ikasan.studio.core.configuration.EnvironmentProperties;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.DiscoveredConfigurationFiles;
import org.ikasan.studio.intellij.navigation.StudioNavigator;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;

/** Edits local launch metadata. The selected files are read as independent sources by Spring at startup. */
public final class ConfigurationSetDialog extends StudioDialogWrapper {
    private final Project project;
    private final Path applicationDirectory;
    private final Path localConfigurationDirectory;
    private final Path localExecutionOverrides;
    private final IkasanRunConfigurationService launcher;
    private final ComboBox<String> name = new ComboBox<>();
    private final DefaultListModel<Path> baseModel = new DefaultListModel<>();
    private final DefaultListModel<Path> overrideModel = new DefaultListModel<>();
    private final JBList<Path> baseFiles = new JBList<>(baseModel);
    private final JBList<Path> overrideFiles = new JBList<>(overrideModel);
    private final DiscoveredConfigurationFiles discovered;
    private final JCheckBox copy = new JCheckBox(message("configurationSet.copy"));

    public static void showForProject(Project project, String setName) {
        String applicationPath = StudioProjectFiles.getApplicationBasePath(project);
        if (applicationPath != null) {
            ConfigurationSetDialog dialog = new ConfigurationSetDialog(project, Path.of(applicationPath), setName);
            dialog.setModal(false);
            dialog.show();
        }
    }

    ConfigurationSetDialog(Project project, Path application, String setName) {
        super(project, true);
        this.project = project;
        applicationDirectory = application.toAbsolutePath().normalize();
        localExecutionOverrides = applicationDirectory.resolve(EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES);
        localConfigurationDirectory = localExecutionOverrides.getParent();
        copy.setToolTipText(message("configurationSet.copyLocation", localConfigurationDirectory));
        launcher = project.getService(IkasanRunConfigurationService.class);
        discovered = launcher.discoveredConfigurationFiles();
        List<ConfigurationSet> existing = launcher.configurationSets();
        name.addItem("");
        existing.forEach(set -> name.addItem(set.name()));
        name.setEditable(true);
        name.addItemListener(event -> {
            if (event.getStateChange() != java.awt.event.ItemEvent.SELECTED) return;
            if ("".equals(event.getItem())) {
                baseModel.clear();
                overrideModel.clear();
                addDefaultOverride();
            }
            existing.stream().filter(set -> set.name().equals(event.getItem())).findFirst().ifPresent(set -> {
                baseModel.clear();
                overrideModel.clear();
                baseModel.addAll(set.baseFiles());
                overrideModel.addAll(set.overrideFiles());
            });
        });
        if (setName != null) {
            name.setSelectedItem(setName);
            name.setEnabled(false);
        } else {
            addDefaultOverride();
        }
        configureFileList(baseFiles, "configurationSet.baseFiles");
        configureFileList(overrideFiles, "configurationSet.overrideFiles");
        setTitle(message("configurationSet.title"));
        setOKButtonText(message("configurationSet.save"));
        init();
    }

    @Override protected JComponent createStudioContent() {
        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(8)));
        JPanel header = new JPanel(new BorderLayout(JBUI.scale(8), JBUI.scale(4)));
        JBLabel nameLabel = new JBLabel(message("configurationSet.name"));
        nameLabel.setLabelFor(name);
        header.add(nameLabel, BorderLayout.WEST);
        header.add(name, BorderLayout.CENTER);
        header.add(new JBLabel(message("configurationSet.order")), BorderLayout.SOUTH);
        JPanel options = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        options.add(new JBLabel(message("configurationSet.help")), BorderLayout.NORTH);
        options.add(header, BorderLayout.CENTER);
        if (!discovered.files().isEmpty()) {
            ComboBox<Path> sources = new ComboBox<>(Stream.concat(discovered.files().stream(),
                    discovered.overrides().stream()).toArray(Path[]::new));
            sources.setSelectedItem(discovered.suggested() != null ? discovered.suggested() : discovered.files().get(0));
            sources.getAccessibleContext().setAccessibleName(message("sourceImport.discoveredProperties"));
            JPanel discovered = new JPanel(new BorderLayout(JBUI.scale(8), 0));
            discovered.add(sources, BorderLayout.CENTER);
            discovered.add(button("configurationSet.addDiscovered", () -> {
                if (sources.getSelectedItem() instanceof Path path) {
                    if (this.discovered.overrides().contains(path)) addOverride(path);
                    else add(path);
                }
            }), BorderLayout.EAST);
            options.add(discovered, BorderLayout.SOUTH);
        }
        panel.add(options, BorderLayout.NORTH);
        JPanel fileGroups = new JPanel();
        fileGroups.setLayout(new BoxLayout(fileGroups, BoxLayout.Y_AXIS));
        fileGroups.add(fileGroup(baseFiles, "configurationSet.baseFiles"));
        JPanel studio = new JPanel(new FlowLayout(FlowLayout.LEADING, JBUI.scale(8), JBUI.scale(4)));
        studio.add(new JBLabel(message("configurationSet.studioFiles")));
        studio.add(studioFileLink(EnvironmentProperties.APPLICATION_CONFIGURATION, "configurationSet.generatedFile"));
        studio.add(studioFileLink(EnvironmentProperties.USER_CONFIGURATION, "configurationSet.localFile"));
        fileGroups.add(studio);
        fileGroups.add(fileGroup(overrideFiles, "configurationSet.overrideFiles"));
        panel.add(fileGroups, BorderLayout.CENTER);

        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING));
        actions.add(button("configurationSet.add", this::choose));
        JButton open = button("configurationSet.openFile", () -> openFile(selectedFileList().getSelectedValue()));
        JButton remove = button("configurationSet.remove", () -> {
            JBList<Path> selected = selectedFileList();
            int index = selected.getSelectedIndex();
            if (index >= 0) fileModel(selected).remove(index);
        });
        JButton up = button("configurationSet.up", () -> move(-1));
        JButton down = button("configurationSet.down", () -> move(1));
        JButton role = button("configurationSet.makeOverride", this::changeRole);
        Runnable updateActions = () -> {
            JBList<Path> selected = selectedFileList();
            int index = selected.getSelectedIndex();
            open.setEnabled(index >= 0);
            remove.setEnabled(index >= 0);
            up.setEnabled(index > 0);
            down.setEnabled(index >= 0 && index < selected.getModel().getSize() - 1);
            role.setEnabled(index >= 0);
            role.setText(message(selected == overrideFiles ? "configurationSet.makeBase" : "configurationSet.makeOverride"));
        };
        baseFiles.addListSelectionListener(event -> {
            if (!baseFiles.isSelectionEmpty()) overrideFiles.clearSelection();
            updateActions.run();
        });
        overrideFiles.addListSelectionListener(event -> {
            if (!overrideFiles.isSelectionEmpty()) baseFiles.clearSelection();
            updateActions.run();
        });
        updateActions.run();
        for (JButton button : List.of(open, remove, up, down, role)) actions.add(button);
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(actions, BorderLayout.NORTH);
        footer.add(copy, BorderLayout.SOUTH);
        panel.add(footer, BorderLayout.SOUTH);
        return panel;
    }

    private void configureFileList(JBList<Path> list, String label) {
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getAccessibleContext().setAccessibleName(message(label));
        list.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                int index = list.locationToIndex(event.getPoint());
                if (event.getClickCount() == 2 && event.getButton() == MouseEvent.BUTTON1
                        && index >= 0 && list.getCellBounds(index, index).contains(event.getPoint())) {
                    openFile(list.getModel().getElementAt(index));
                }
            }
        });
        list.getInputMap().put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "openConfigurationFile");
        list.getActionMap().put("openConfigurationFile", new AbstractAction() {
            @Override public void actionPerformed(ActionEvent event) {
                openFile(list.getSelectedValue());
            }
        });
    }

    private JPanel fileGroup(JBList<Path> list, String labelKey) {
        JPanel group = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        JBLabel label = new JBLabel(message(labelKey));
        label.setLabelFor(list);
        group.add(label, BorderLayout.NORTH);
        JBScrollPane scroll = new JBScrollPane(list);
        scroll.setPreferredSize(JBUI.size(680, 110));
        group.add(scroll, BorderLayout.CENTER);
        return group;
    }

    private ActionLink studioFileLink(String relativePath, String label) {
        Path path = applicationDirectory.resolve(EnvironmentProperties.USER_CONFIGURATION.equals(relativePath)
                ? StudioProjectFiles.developerProperties(project) : relativePath);
        ActionLink link = new ActionLink(message(label));
        link.addActionListener(event -> {
            if (EnvironmentProperties.USER_CONFIGURATION.equals(relativePath)) openOrCreateDeveloperFile(path);
            else openFile(path);
        });
        link.setToolTipText(path.toString());
        return link;
    }

    private void openOrCreateDeveloperFile(Path path) {
        setErrorText(null);
        try {
            if (background(() -> Files.notExists(path))) {
                if (Messages.showYesNoDialog(getContentPane(), message("configurationSet.createLocalFile", path),
                        message("configurationSet.title"), Messages.getQuestionIcon()) != Messages.YES) return;
                background(() -> {
                    EnvironmentProperties.createDeveloperConfiguration(applicationDirectory);
                    return null;
                });
            }
            openFile(path);
        } catch (Exception failure) {
            if (failure instanceof com.intellij.openapi.progress.ProcessCanceledException cancelled) throw cancelled;
            setErrorText(message("configurationSet.createLocalFileFailed", path, failure.getMessage()));
        }
    }

    private void openFile(Path path) {
        if (path == null) return;
        try {
            boolean opened = background(() -> StudioNavigator.openFileByNioPath(project, path));
            setErrorText(opened ? null : message("configurationSet.fileUnavailable", path));
        } catch (Exception failure) {
            if (failure instanceof com.intellij.openapi.progress.ProcessCanceledException cancelled) throw cancelled;
            setErrorText(message("configurationSet.fileUnavailable", path));
        }
    }

    private JBList<Path> selectedFileList() {
        return overrideFiles.isSelectionEmpty() ? baseFiles : overrideFiles;
    }

    private DefaultListModel<Path> fileModel(JBList<Path> files) {
        return files == baseFiles ? baseModel : overrideModel;
    }

    private void choose() {
        FileChooserDescriptor descriptor = new FileChooserDescriptor(true, false, false, false, false, true)
                .withTitle(message("configurationSet.add"))
                .withFileFilter(file -> file.getName().endsWith(".properties"));
        StudioProjectFiles.chooseFilePaths(project, descriptor, selected -> {
            if (isDisposed() || project.isDisposed() || selected == null) return;
            for (String path : selected) add(Path.of(path));
        });
    }

    private void addDefaultOverride() {
        if (StudioProjectFiles.hasConfigurationFile(project, EnvironmentProperties.LOCAL_EXECUTION_OVERRIDES)) {
            overrideModel.addElement(localExecutionOverrides);
        }
    }

    private void add(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        if (!baseModel.contains(absolute) && !overrideModel.contains(absolute)) {
            baseModel.addElement(absolute);
        }
    }

    private void addOverride(Path path) {
        if (baseModel.contains(path) || overrideModel.contains(path)) return;
        int index = overrideModel.indexOf(localExecutionOverrides);
        if (index < 0) index = overrideModel.size();
        overrideModel.add(index, path);
        overrideFiles.setSelectedIndex(index);
        overrideFiles.ensureIndexIsVisible(index);
    }

    private void move(int delta) {
        JBList<Path> files = selectedFileList();
        DefaultListModel<Path> model = fileModel(files);
        int selected = files.getSelectedIndex();
        int next = selected + delta;
        if (selected < 0 || next < 0 || next >= model.size()) return;
        Path file = model.remove(selected);
        model.add(next, file);
        files.setSelectedIndex(next);
    }

    private void changeRole() {
        JBList<Path> source = selectedFileList();
        int index = source.getSelectedIndex();
        if (index < 0) return;
        JBList<Path> target = source == baseFiles ? overrideFiles : baseFiles;
        DefaultListModel<Path> targetModel = fileModel(target);
        Path file = fileModel(source).remove(index);
        if (target == overrideFiles) {
            addOverride(file);
            return;
        }
        int destination = targetModel.size();
        targetModel.addElement(file);
        target.setSelectedIndex(destination);
        target.ensureIndexIsVisible(destination);
    }

    @Override protected void doOKAction() {
        setErrorText(null);
        try {
            ConfigurationSet set = new ConfigurationSet(Objects.toString(name.getEditor().getItem(), ""),
                    Collections.list(baseModel.elements()), Collections.list(overrideModel.elements()));
            List<String> overlaps = background(() -> overlappingKeys(set.files()));
            if (!overlaps.isEmpty() && Messages.showYesNoDialog(getContentPane(),
                    message("configurationSet.overlaps", String.join("\n", overlaps)),
                    message("configurationSet.title"), Messages.getWarningIcon()) != Messages.YES) return;
            Module module = background(launcher::findConfigurationSetModule);
            if (module == null || module.isDisposed()) {
                setErrorText(message("configurationSet.unavailable"));
                return;
            }
            ConfigurationSet saved = copy.isSelected() ? background(() -> {
                List<Path> copies = copyLocally(localConfigurationDirectory, set.files(), localExecutionOverrides);
                int baseCount = set.baseFiles().size();
                return new ConfigurationSet(set.name(), copies.subList(0, baseCount), copies.subList(baseCount, copies.size()));
            }) : set;
            if (module.isDisposed()) {
                setErrorText(message("configurationSet.unavailable"));
                return;
            }
            launcher.saveConfigurationSet(module, saved);
            super.doOKAction();
        } catch (Exception failure) {
            if (failure instanceof com.intellij.openapi.progress.ProcessCanceledException cancelled) throw cancelled;
            Messages.showErrorDialog(getContentPane(), failure.getMessage(), message("configurationSet.title"));
        }
    }

    static List<String> overlappingKeys(List<Path> paths) throws IOException {
        Map<String, Integer> counts = new TreeMap<>();
        for (Path path : paths) {
            if (!Files.isRegularFile(path) || Files.size(path) > 2 * 1024 * 1024)
                throw new IOException(message("configurationSet.invalidFile", path));
            Properties keys = new Properties();
            try {
                keys.load(new StringReader(Files.readString(path, StandardCharsets.ISO_8859_1)));
            } catch (IllegalArgumentException invalid) {
                throw new IOException(message("configurationSet.invalidFile", path), invalid);
            }
            for (String key : keys.stringPropertyNames()) counts.merge(key, 1, Integer::sum);
        }
        return counts.entrySet().stream().filter(entry -> entry.getValue() > 1).map(Map.Entry::getKey).toList();
    }

    private static List<Path> copyLocally(Path local, List<Path> paths, Path projectOverride) throws IOException {
        if (paths.stream().allMatch(projectOverride::equals)) return paths;
        Files.createDirectories(local);
        Path folder = Files.createTempDirectory(local, "configuration-set-");
        List<Path> copies = new ArrayList<>();
        try {
            Files.writeString(folder.resolve(".gitignore"), "*\n");
            for (Path path : paths) {
                if (path.equals(projectOverride)) {
                    copies.add(path);
                    continue;
                }
                Path target = folder.resolve((copies.size() + 1) + "-" + path.getFileName());
                Files.copy(path, target);
                copies.add(target);
            }
            return copies;
        } catch (IOException failure) {
            try (Stream<Path> entries = Files.list(folder)) {
                for (Path entry : entries.toList()) Files.delete(entry);
                Files.delete(folder);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private <T> T background(Callable<T> task) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Exception> error = new AtomicReference<>();
        ProgressManager.getInstance().runProcessWithProgressSynchronously(() -> {
            try { result.set(task.call()); }
            catch (Exception failure) { error.set(failure); }
        }, message("configurationSet.title"), false, project);
        if (error.get() != null) throw error.get();
        return result.get();
    }

    private static JButton button(String key, Runnable action) {
        JButton button = new JButton(message(key));
        button.addActionListener(event -> action.run());
        return button;
    }

    private static String message(String key, Object... arguments) {
        return StudioBundle.message(key, arguments);
    }
}
