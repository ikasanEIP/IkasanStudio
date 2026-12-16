package org.ikasan.studio.core.project;

import java.util.Properties;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;

/** Version-controlled deployment choices live with the reactor, separate from the flow model. */
public record DistributionSettings(DistributionProfile profile, String name, boolean independentH2, boolean migrationTools) {
    static final String PREFIX = "studio.distribution.";
    static final String PROFILE = PREFIX + "profile";

    public DistributionSettings {
        if (profile == null || !validName(name))
            throw new IllegalArgumentException("Use a Maven artifact name for the distribution.");
        if (!profile.shell() && (independentH2 || migrationTools))
            throw new IllegalArgumentException("Separate H2 tools require an Ikasan Shell distribution.");
    }

    public static boolean validName(String name) {
        return name != null && name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]*");
    }

    public static DistributionSettings defaults(MetaPackManifest pack, String artifact) {
        DistributionProfile profile = pack.deployment().defaultProfile();
        return new DistributionSettings(profile, artifact, profile.shell(), profile.shell() && pack.deployment().migrationTools());
    }

    static DistributionSettings read(Properties properties, String artifact, MetaPackManifest pack, boolean existing) {
        if (!properties.containsKey(PROFILE)) {
            // A new pack default must never silently convert an existing assembly.
            return existing ? new DistributionSettings(DistributionProfile.STUDIO_STANDALONE, artifact, false, false)
                    : defaults(pack, artifact);
        }
        DistributionProfile profile = DistributionProfile.valueOf(properties.getProperty(PROFILE));
        return new DistributionSettings(profile, properties.getProperty(PREFIX + "name", artifact),
                flag(properties, "independentH2"), flag(properties, "migrationTools"));
    }

    private static boolean flag(Properties properties, String key) {
        return switch (properties.getProperty(PREFIX + key, "false")) {
            case "true" -> true;
            case "false" -> false;
            default -> throw new IllegalArgumentException("Invalid boolean in " + PREFIX + key);
        };
    }

    void write(Properties properties, MetaPackManifest pack) {
        if (!pack.deployment().supportedProfiles().contains(profile))
            throw new IllegalArgumentException("Distribution profile " + profile + " is unavailable in " + pack.id());
        if (migrationTools && !pack.deployment().migrationTools())
            throw new IllegalArgumentException("Disable migration tools before switching to " + pack.id());
        properties.setProperty(PROFILE, profile.name());
        properties.setProperty(PREFIX + "name", name);
        properties.setProperty(PREFIX + "independentH2", Boolean.toString(independentH2));
        properties.setProperty(PREFIX + "migrationTools", Boolean.toString(migrationTools));
    }
}
