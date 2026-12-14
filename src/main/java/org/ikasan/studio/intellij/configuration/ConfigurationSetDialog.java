package org.ikasan.studio.intellij.configuration;

import com.intellij.openapi.fileChooser.FileChooserDescriptor;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBList;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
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
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService;
import org.ikasan.studio.intellij.execution.IkasanRunConfigurationService.ConfigurationSet;
import org.ikasan.studio.intellij.project.StudioProjectFiles;
import org.ikasan.studio.ui.StudioBundle;
import org.ikasan.studio.ui.StudioDialogWrapper;

/** Edits local launch metadata. The selected files are read as independent sources by Spring at startup. */
public final class ConfigurationSetDialog extends StudioDialogWrapper {
    private final Project project;
    private final Path localConfigurationDirectory;
    private final IkasanRunConfigurationService launcher;
    private final ComboBox<String> name = new ComboBox<>();
    private record ConfigFile(Path path, boolean override) {}

    private final DefaultListModel<ConfigFile> model = new DefaultListModel<>();
    private final JBList<ConfigFile> files = new JBList<>(model);
    private final List<Path> discoveredPaths;
    private final JCheckBox copy = new JCheckBox(message("configurationSet.copy"));

    private String savedName;

    String savedName() {
        return savedName;
    }

    public static void showForProject(Project project, String setName) {
        String applicationPath = StudioProjectFiles.getApplicationBasePath(project);
        if (applicationPath != null) {
            new ConfigurationSetDialog(project, Path.of(applicationPath), List.of(), null, setName).show();
        }
    }

    ConfigurationSetDialog(Project project, Path application, List<Path> discovered, Path suggested) {
        this(project, application, discovered, suggested, null);
    }

    private ConfigurationSetDialog(Project project, Path application, List<Path> discovered, Path suggested,
                                   String setName) {
        super(project, true);
        this.project = project;
        localConfigurationDirectory = application.resolve("config/local").toAbsolutePath().normalize();
        copy.setToolTipText(message("configurationSet.copyLocation", localConfigurationDirectory));
        launcher = project.getService(IkasanRunConfigurationService.class);
        List<ConfigurationSet> existing = launcher.configurationSets();
        name.addItem("");
        existing.forEach(set -> name.addItem(set.name()));
        name.setEditable(true);
        name.addItemListener(event -> {
            if (event.getStateChange() != java.awt.event.ItemEvent.SELECTED) return;
            if ("".equals(event.getItem())) model.clear();
            existing.stream().filter(set -> set.name().equals(event.getItem())).findFirst().ifPresent(set -> {
                model.clear();
                set.baseFiles().forEach(path -> model.addElement(new ConfigFile(path, false)));
                set.overrideFiles().forEach(path -> model.addElement(new ConfigFile(path, true)));
            });
        });
        if (setName != null) {
            name.setSelectedItem(setName);
            name.setEnabled(false);
        }
        if (suggested != null) add(suggested);
        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        files.setCellRenderer((list, file, index, selected, focused) ->
                renderer.getListCellRendererComponent(list,
                        message(file.override() ? "configurationSet.overrideFile" : "configurationSet.baseFile", file.path()),
                        index, selected, focused));
        files.getAccessibleContext().setAccessibleName(message("configurationSet.files"));
        setTitle(message("configurationSet.title"));
        setOKButtonText(message("configurationSet.save"));
        discoveredPaths = List.copyOf(discovered);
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
        if (!discoveredPaths.isEmpty()) {
            ComboBox<Path> sources = new ComboBox<>(discoveredPaths.toArray(Path[]::new));
            sources.getAccessibleContext().setAccessibleName(message("sourceImport.discoveredProperties"));
            JPanel discovered = new JPanel(new BorderLayout(JBUI.scale(8), 0));
            discovered.add(sources, BorderLayout.CENTER);
            discovered.add(button("configurationSet.addDiscovered", () -> {
                if (sources.getSelectedItem() instanceof Path path) add(path);
            }), BorderLayout.EAST);
            options.add(discovered, BorderLayout.SOUTH);
        }
        panel.add(options, BorderLayout.NORTH);
        JBScrollPane scroll = new JBScrollPane(files);
        scroll.setPreferredSize(JBUI.size(680, 200));
        panel.add(scroll, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEADING));
        actions.add(button("configurationSet.add", this::choose));
        actions.add(button("configurationSet.remove", () -> {
            int selected = files.getSelectedIndex();
            if (selected >= 0) model.remove(selected);
        }));
        actions.add(button("configurationSet.up", () -> move(-1)));
        actions.add(button("configurationSet.down", () -> move(1)));
        JButton role = button("configurationSet.makeOverride", this::changeRole);
        Runnable updateRole = () -> {
            ConfigFile selected = files.getSelectedValue();
            role.setEnabled(selected != null);
            role.setText(message(selected != null && selected.override()
                    ? "configurationSet.makeBase" : "configurationSet.makeOverride"));
        };
        files.addListSelectionListener(event -> updateRole.run());
        updateRole.run();
        actions.add(role);
        JPanel footer = new JPanel(new BorderLayout());
        footer.add(actions, BorderLayout.NORTH);
        footer.add(copy, BorderLayout.SOUTH);
        panel.add(footer, BorderLayout.SOUTH);
        return panel;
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

    private void add(Path path) {
        Path absolute = path.toAbsolutePath().normalize();
        if (Collections.list(model.elements()).stream().noneMatch(file -> file.path().equals(absolute))) {
            insertByRole(new ConfigFile(absolute, false));
        }
    }

    private void move(int delta) {
        int selected = files.getSelectedIndex();
        int next = selected + delta;
        if (selected < 0 || next < 0 || next >= model.size()) return;
        if (model.get(selected).override() != model.get(next).override()) return;
        ConfigFile file = model.remove(selected);
        model.add(next, file);
        files.setSelectedIndex(next);
    }

    private int insertByRole(ConfigFile file) {
        int index = model.size();
        if (!file.override()) {
            while (index > 0 && model.get(index - 1).override()) index--;
        }
        model.add(index, file);
        return index;
    }

    private void changeRole() {
        int index = files.getSelectedIndex();
        if (index < 0) return;
        ConfigFile file = model.remove(index);
        files.setSelectedIndex(insertByRole(new ConfigFile(file.path(), !file.override())));
    }

    @Override protected void doOKAction() {
        setErrorText(null);
        try {
            List<ConfigFile> entries = Collections.list(model.elements());
            ConfigurationSet set = new ConfigurationSet(Objects.toString(name.getEditor().getItem(), ""),
                    entries.stream().filter(file -> !file.override()).map(ConfigFile::path).toList(),
                    entries.stream().filter(ConfigFile::override).map(ConfigFile::path).toList());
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
                List<Path> copies = copyLocally(localConfigurationDirectory, set.files());
                int baseCount = set.baseFiles().size();
                return new ConfigurationSet(set.name(), copies.subList(0, baseCount), copies.subList(baseCount, copies.size()));
            }) : set;
            if (module.isDisposed()) {
                setErrorText(message("configurationSet.unavailable"));
                return;
            }
            launcher.saveConfigurationSet(module, saved);
            savedName = saved.name();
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

    private static List<Path> copyLocally(Path local, List<Path> paths) throws IOException {
        Files.createDirectories(local);
        Path folder = Files.createTempDirectory(local, "configuration-set-");
        List<Path> copies = new ArrayList<>();
        try {
            Files.writeString(folder.resolve(".gitignore"), "*\n");
            for (Path path : paths) {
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
