package org.ikasan.studio.intellij.project;

import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.ValidationInfo;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.JBUI;
import java.awt.Component;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.DefaultListCellRenderer;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.project.DistributionSettings;
import org.ikasan.studio.ui.StudioBundle;

/** Shared by setup and the reviewed deployment change action. */
public final class DistributionOptionsPanel extends JPanel {
    private final ComboBox<DistributionProfile> profiles = new ComboBox<>();
    private final JBTextField name = new JBTextField(24);
    private final JBCheckBox h2 = new JBCheckBox(StudioBundle.message("distribution.h2"));
    private final JBCheckBox migration = new JBCheckBox(StudioBundle.message("distribution.migration"));
    private final JBLabel description = new JBLabel();
    private final JBLabel nameLabel = new JBLabel(StudioBundle.message("distribution.name"));
    private String initialName;

    public DistributionOptionsPanel() {
        super(new GridBagLayout());
        profiles.setRenderer(new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
                return super.getListCellRendererComponent(list, value instanceof DistributionProfile profile
                        ? label(profile) : "", index, selected, focus);
            }
        });
        profiles.addActionListener(event -> updateControls());
        JBLabel label = new JBLabel(StudioBundle.message("distribution.profile"));
        label.setLabelFor(profiles);
        nameLabel.setLabelFor(name);
        GridBagConstraints c = new GridBagConstraints();
        c.anchor = GridBagConstraints.WEST;
        c.insets = JBUI.insets(3, 0, 3, 8);
        c.gridx = 0; c.gridy = 0; add(label, c);
        c.gridy = 2; add(nameLabel, c);
        c.fill = GridBagConstraints.HORIZONTAL; c.weightx = 1;
        c.gridx = 1; c.gridy = 0; add(profiles, c);
        c.gridy = 2; add(name, c);
        c.gridx = 0; c.gridwidth = 2;
        c.gridy = 1; add(description, c);
        c.gridy = 3; add(h2, c);
        c.gridy = 4; add(migration, c);
    }

    public static String label(DistributionProfile profile) {
        return switch (profile) {
            case STUDIO_STANDALONE -> StudioBundle.message("distribution.profile.STUDIO_STANDALONE");
            case IKASAN_SHELL -> StudioBundle.message("distribution.profile.IKASAN_SHELL");
            case IKASAN_SHELL_CONFIG_SERVICE -> StudioBundle.message("distribution.profile.IKASAN_SHELL_CONFIG_SERVICE");
        };
    }

    public void configure(MetaPackManifest pack, DistributionSettings settings) {
        initialName = settings.name();
        profiles.setModel(new DefaultComboBoxModel<>(pack.deployment().supportedProfiles().toArray(DistributionProfile[]::new)));
        profiles.setSelectedItem(settings.profile());
        name.setText(settings.name());
        h2.setSelected(!settings.profile().shell() || settings.independentH2());
        migration.setSelected(pack.deployment().migrationTools() && (!settings.profile().shell() || settings.migrationTools()));
        migration.setToolTipText(pack.deployment().migrationTools() ? null : StudioBundle.message("distribution.noMigration"));
        migration.setEnabled(pack.deployment().migrationTools());
        updateControls();
    }

    private DistributionProfile profile() { return (DistributionProfile) profiles.getSelectedItem(); }

    private void updateControls() {
        DistributionProfile profile = profile();
        if (profile == null) return;
        description.setText(switch (profile) {
            case STUDIO_STANDALONE -> StudioBundle.message("distribution.help.STUDIO_STANDALONE");
            case IKASAN_SHELL -> StudioBundle.message("distribution.help.IKASAN_SHELL");
            case IKASAN_SHELL_CONFIG_SERVICE -> StudioBundle.message("distribution.help.IKASAN_SHELL_CONFIG_SERVICE");
        });
        boolean resize = name.isVisible() != profile.shell();
        for (Component control : new Component[]{nameLabel, name, h2, migration}) control.setVisible(profile.shell());
        revalidate();
        if (resize && isShowing() && SwingUtilities.getWindowAncestor(this) instanceof java.awt.Dialog dialog)
            dialog.pack();
    }

    public ValidationInfo validateOptions() {
        return profile().shell() && !DistributionSettings.validName(name.getText().trim())
                ? new ValidationInfo(StudioBundle.message("distribution.invalidName"), name) : null;
    }

    public DistributionSettings settings() {
        DistributionProfile profile = profile();
        return new DistributionSettings(profile, profile.shell() ? name.getText().trim() : initialName, profile.shell() && h2.isSelected(),
                profile.shell() && migration.isSelected());
    }
}
