package org.ikasan.studio.core.metapack.validation;

import org.apache.maven.model.Dependency;
import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.core.metapack.model.DistributionProfile;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.MavenPlugin;

/** Enforces the version contract before a meta-pack can be exposed to Studio. */
public final class MetaPackValidator {
    /** Increment only when the pack-facing generator contract changes incompatibly. */
    public static final int GENERATOR_API_VERSION = 8;
    private MetaPackValidator() { }

    public static void validate(String directoryName, MetaPackManifest manifest,
                                Map<String, ComponentMeta> components) throws StudioBuildException {
        if (manifest == null) fail(directoryName, "is missing metapack.json");
        if (manifest.schemaVersion() != 1 && manifest.schemaVersion() != 2) {
            fail(directoryName, "uses unsupported schemaVersion " + manifest.schemaVersion());
        }
        if (manifest.schemaVersion() == 2 || manifest.packVersion() != null) {
            require(directoryName, "packVersion", manifest.packVersion());
            if (!manifest.packVersion().matches("[0-9]+[.][0-9]+[.][0-9]+(-[0-9A-Za-z]+([.-][0-9A-Za-z]+)*)?")) {
                fail(directoryName, "packVersion must be a fixed major.minor.patch revision (optionally with a qualifier)");
            }
        }
        if (manifest.schemaVersion() == 2 || manifest.generatorApiVersion() != null) {
            if (manifest.generatorApiVersion() == null || manifest.generatorApiVersion() < 1
                    || manifest.generatorApiVersion() > GENERATOR_API_VERSION) {
                fail(directoryName, "requires generatorApiVersion " + manifest.generatorApiVersion()
                        + "; this generator supports 1 through " + GENERATOR_API_VERSION);
            }
        }
        require(directoryName, "id", manifest.id());
        require(directoryName, "ikasanVersion", manifest.ikasanVersion());
        require(directoryName, "javaVersion", manifest.javaVersion());
        rejectDynamicVersion(directoryName, manifest.ikasanVersion());
        if (!directoryName.equals(manifest.id())) fail(directoryName, "declares id " + manifest.id());
        if (manifest.dependencyManagement().isEmpty()) {
            fail(directoryName, "must declare at least one dependencyManagement BOM import");
        }
        for (MetaPackManifest.BomImport bom : manifest.dependencyManagement()) {
            require(directoryName, "BOM groupId", bom.groupId());
            require(directoryName, "BOM artifactId", bom.artifactId());
            require(directoryName, "BOM version", bom.version());
            rejectDynamicVersion(directoryName, bom.version());
            if ("org.ikasan".equals(bom.groupId()) && !manifest.ikasanVersion().equals(bom.version())) {
                fail(directoryName, "imports Ikasan BOM " + bom.version()
                        + " but declares Ikasan " + manifest.ikasanVersion());
            }
        }

        if (!manifest.mavenPlugins().isEmpty()
                && (manifest.generatorApiVersion() == null || manifest.generatorApiVersion() < 5)) {
            fail(directoryName, "mavenPlugins requires generatorApiVersion 5");
        }
        if (manifest.distribution() != null) {
            if (manifest.generatorApiVersion() == null || manifest.generatorApiVersion() < 8)
                fail(directoryName, "distribution requires generatorApiVersion 8");
            MetaPackManifest.Distribution distribution = manifest.distribution();
            if (distribution.defaultProfile() == null || !distribution.supportedProfiles().contains(distribution.defaultProfile())
                    || new HashSet<>(distribution.supportedProfiles()).size() != distribution.supportedProfiles().size())
                fail(directoryName, "distribution needs distinct supportedProfiles including defaultProfile");
            if (distribution.supportedProfiles().stream().anyMatch(DistributionProfile::shell))
                fixedVersion(directoryName, "springBootVersion", distribution.springBootVersion());
            if (distribution.supportedProfiles().contains(DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE))
                fixedVersion(directoryName, "configClientVersion", distribution.configClientVersion());
            if (distribution.shellNeedsCrypto() && !distribution.supportedProfiles().contains(DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE))
                fail(directoryName, "shellNeedsCrypto requires the configuration-service profile");
            if (distribution.mavenParent() != null) validateCoordinate(directoryName, distribution.mavenParent());
            Set<String> dependencies = new HashSet<>();
            for (MetaPackManifest.Coordinate dependency : distribution.runtimeDependencies()) {
                validateCoordinate(directoryName, dependency);
                String key = dependency.groupId() + ":" + dependency.artifactId();
                if (!dependencies.add(key) || Set.of("org.ikasan:ikasan-shell-distribution", "com.h2database:h2",
                        "org.springframework.cloud:spring-cloud-config-client").contains(key))
                    fail(directoryName, "duplicate or reserved deployment dependency " + key);
            }
        }
        Set<String> pluginKeys = new HashSet<>();
        for (MavenPlugin plugin : manifest.mavenPlugins()) {
            require(directoryName, "Maven plugin groupId", plugin.groupId());
            require(directoryName, "Maven plugin artifactId", plugin.artifactId());
            require(directoryName, "Maven plugin version", plugin.version());
            rejectDynamicVersion(directoryName, plugin.version());
            if (!plugin.version().matches("[0-9]+(?:\\.[0-9]+)+(?:-[A-Za-z0-9.-]+)?")) {
                fail(directoryName, "Maven plugin version must be fixed: " + plugin.version());
            }
            if (!pluginKeys.add(plugin.groupId() + ":" + plugin.artifactId())) {
                fail(directoryName, "declares duplicate Maven plugin " + plugin.groupId() + ":" + plugin.artifactId());
            }
        }

        Map<String, MetaPackManifest.CompatibilityOverride> overrides = new HashMap<>();
        for (MetaPackManifest.CompatibilityOverride override : manifest.compatibilityOverrides()) {
            require(directoryName, "override groupId", override.groupId());
            require(directoryName, "override artifactId", override.artifactId());
            require(directoryName, "override version", override.version());
            require(directoryName, "override reason", override.reason());
            rejectDynamicVersion(directoryName, override.version());
            String key = override.groupId() + ":" + override.artifactId();
            if (overrides.putIfAbsent(key, override) != null) {
                fail(directoryName, "declares duplicate compatibility override " + key);
            }
        }

        Set<String> usedOverrides = new HashSet<>();
        Map<String, String> versions = new HashMap<>();
        for (ComponentMeta component : components.values()) {
            if (component.getJarDependencies() == null) continue;
            for (Dependency dependency : component.getJarDependencies()) {
                String key = dependency.getGroupId() + ":" + dependency.getArtifactId();
                String version = dependency.getVersion();
                if ("org.ikasan".equals(dependency.getGroupId()) && version != null
                        && !manifest.ikasanVersion().equals(version)) {
                    fail(directoryName, component.getName() + " declares " + key + ":" + version
                            + " instead of " + manifest.ikasanVersion());
                }
                if (version == null) continue;
                rejectDynamicVersion(directoryName, version);
                String previous = versions.putIfAbsent(key, version);
                if (previous != null && !previous.equals(version)) {
                    fail(directoryName, "declares conflicting versions for " + key + ": "
                            + previous + " and " + version);
                }
                if (!"org.ikasan".equals(dependency.getGroupId())) {
                    MetaPackManifest.CompatibilityOverride override = overrides.get(key);
                    if (override == null || !version.equals(override.version())) {
                        fail(directoryName, component.getName() + " explicitly versions " + key + ":" + version
                                + " without a matching compatibilityOverrides entry");
                    }
                    usedOverrides.add(key);
                }
            }
        }
        for (String override : overrides.keySet()) {
            if (!usedOverrides.contains(override)) {
                fail(directoryName, "declares unused compatibility override " + override);
            }
        }
        MetaPackDataValidator.validate(directoryName, manifest.ikasanVersion(), components, manifest.generatorApiVersion() == null ? 1 : manifest.generatorApiVersion());
    }

    private static void validateCoordinate(String id, MetaPackManifest.Coordinate coordinate) throws StudioBuildException {
        require(id, "groupId", coordinate.groupId());
        require(id, "artifactId", coordinate.artifactId());
        if (!coordinate.groupId().matches("[A-Za-z0-9_.-]+") || !coordinate.artifactId().matches("[A-Za-z0-9_.-]+"))
            fail(id, "invalid distribution Maven coordinate");
        fixedVersion(id, coordinate.artifactId(), coordinate.version());
    }

    private static void fixedVersion(String id, String field, String version) throws StudioBuildException {
        require(id, field, version);
        if (!version.matches("[0-9]+(?:[.][0-9]+)+(?:-[A-Za-z0-9.-]+)?"))
            fail(id, "distribution needs a fixed " + field);
    }

    private static void require(String pack, String field, String value) throws StudioBuildException {
        if (value == null || value.isBlank()) fail(pack, "has a blank " + field);
    }

    private static void rejectDynamicVersion(String pack, String version) throws StudioBuildException {
        String upper = version.toUpperCase();
        if (version.contains("[") || version.contains("(")
                || upper.equals("LATEST") || upper.equals("RELEASE")) {
            fail(pack, "uses non-reproducible version " + version);
        }
    }

    private static void fail(String pack, String reason) throws StudioBuildException {
        throw new StudioBuildException("Meta-pack " + pack + " " + reason);
    }
}
