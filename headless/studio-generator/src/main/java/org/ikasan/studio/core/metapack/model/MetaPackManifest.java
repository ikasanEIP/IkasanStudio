package org.ikasan.studio.core.metapack.model;

import java.util.List;

/** Version and dependency-management contract for one packaged meta-pack. */
public record MetaPackManifest(
        int schemaVersion,
        String id,
        String ikasanVersion,
        String javaVersion,
        List<BomImport> dependencyManagement,
        List<CompatibilityOverride> compatibilityOverrides,
        String packVersion,
        Integer generatorApiVersion,
        List<MavenPlugin> mavenPlugins,
        Distribution distribution) {

    public MetaPackManifest(int schemaVersion, String id, String ikasanVersion, String javaVersion,
                            List<BomImport> dependencyManagement, List<CompatibilityOverride> compatibilityOverrides,
                            String packVersion, Integer generatorApiVersion, List<MavenPlugin> mavenPlugins) {
        this(schemaVersion, id, ikasanVersion, javaVersion, dependencyManagement, compatibilityOverrides,
                packVersion, generatorApiVersion, mavenPlugins, null);
    }

    /** Existing manifests and callers need no Maven plugin defaults. */
    public MetaPackManifest(int schemaVersion, String id, String ikasanVersion, String javaVersion,
                            List<BomImport> dependencyManagement, List<CompatibilityOverride> compatibilityOverrides,
                            String packVersion, Integer generatorApiVersion) {
        this(schemaVersion, id, ikasanVersion, javaVersion, dependencyManagement, compatibilityOverrides,
                packVersion, generatorApiVersion, List.of());
    }

    /** Source compatibility for legacy schema-1 manifests; revision metadata was not recorded. */
    public MetaPackManifest(int schemaVersion, String id, String ikasanVersion, String javaVersion,
                            List<BomImport> dependencyManagement,
                            List<CompatibilityOverride> compatibilityOverrides) {
        this(schemaVersion, id, ikasanVersion, javaVersion, dependencyManagement,
                compatibilityOverrides, null, null);
    }

    public MetaPackManifest {
        dependencyManagement = dependencyManagement == null ? List.of() : List.copyOf(dependencyManagement);
        compatibilityOverrides = compatibilityOverrides == null ? List.of() : List.copyOf(compatibilityOverrides);
        mavenPlugins = mavenPlugins == null ? List.of() : List.copyOf(mavenPlugins);
    }

    public record BomImport(String groupId, String artifactId, String version) { }

    public record MavenPlugin(String groupId, String artifactId, String version) { }

    public record Coordinate(String groupId, String artifactId, String version) { }

    public record Distribution(DistributionProfile defaultProfile, List<DistributionProfile> supportedProfiles,
                               String springBootVersion, String configClientVersion, boolean migrationTools, boolean shellNeedsCrypto,
                               Coordinate mavenParent, List<Coordinate> runtimeDependencies) {
        public Distribution {
            supportedProfiles = supportedProfiles == null ? List.of() : List.copyOf(supportedProfiles);
            runtimeDependencies = runtimeDependencies == null ? List.of() : List.copyOf(runtimeDependencies);
        }
    }

    /** Legacy packs retain the original classpath distribution. */
    public Distribution deployment() {
        return distribution != null ? distribution : new Distribution(DistributionProfile.STUDIO_STANDALONE,
                List.of(DistributionProfile.STUDIO_STANDALONE), null, null, false, false, null, List.of());
    }

    public record CompatibilityOverride(String groupId, String artifactId, String version, String reason) { }
}
