package org.ikasan.studio.core.project;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.apache.maven.model.Build;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Exclusion;
import org.apache.maven.model.Model;
import org.apache.maven.model.Parent;
import org.apache.maven.model.Plugin;
import org.apache.maven.model.PluginExecution;
import org.apache.maven.model.Resource;
import org.codehaus.plexus.util.xml.Xpp3Dom;
import org.ikasan.studio.core.metapack.model.MetaPackManifest;
import org.ikasan.studio.core.metapack.model.MetaPackManifest.Coordinate;

/** Repackage only the distribution. The generated and user JARs stay ordinary classpath dependencies. */
final class DistributionBuild {
    private static final String BOOT = "org.springframework.boot";
    private static final String REPACKAGE = "studio-shell-repackage";
    private static final String CLIENT = "spring-cloud-config-client";
    private static final String SHELL = "ikasan-shell-distribution";
    private static final String BOOT_VERSION = "studio.distribution.springBootVersion";
    private static final String CLIENT_VERSION = "studio.distribution.configClientVersion";
    private static final String CONFIG_SERVICE = "config-service";

    private DistributionBuild() { }

    /** Pack defaults are offered during setup and explicit preview only. Never replace an existing parent. */
    static void seedCoordinates(Model root, Model distribution, MetaPackManifest pack) {
        Coordinate parent = pack.deployment().mavenParent();
        if (parent != null && root.getParent() == null) {
            Parent declared = new Parent();
            declared.setGroupId(parent.groupId());
            declared.setArtifactId(parent.artifactId());
            declared.setVersion(parent.version());
            declared.setRelativePath("");
            root.setParent(declared);
        }
        for (Coordinate requested : pack.deployment().runtimeDependencies()) {
            if (distribution.getDependencies().stream().anyMatch(d -> requested.groupId().equals(d.getGroupId())
                    && requested.artifactId().equals(d.getArtifactId()))) continue;
            Dependency addition = new Dependency();
            addition.setGroupId(requested.groupId());
            addition.setArtifactId(requested.artifactId());
            addition.setVersion(requested.version());
            addition.setScope("runtime");
            distribution.addDependency(addition);
        }
    }

    static void configure(Model root, Model distribution, MetaPackManifest pack,
                          DistributionSettings previous, DistributionSettings settings) {
        excludeLocalResources(root, settings);
        if (!previous.profile().shell() && !settings.profile().shell()) return;
        Build build = distribution.getBuild();
        if (build == null) distribution.setBuild(build = new Build());
        if (!distribution.getPackaging().equals(previous.profile().shell() ? "jar" : "pom"))
            throw new IllegalArgumentException("Review the custom packaging in distribution/pom.xml before changing profiles.");
        distribution.setPackaging(settings.profile().shell() ? "jar" : "pom");
        String finalName = "${studio.distribution.name}-distribution-${project.version}";
        if (settings.profile().shell() && build.getFinalName() == null) build.setFinalName(finalName);
        if (!settings.profile().shell() && finalName.equals(build.getFinalName())) build.setFinalName(null);
        if (settings.profile().shell()) {
            root.getProperties().setProperty(BOOT_VERSION, pack.deployment().springBootVersion());
            if (settings.profile().configService())
                root.getProperties().setProperty(CLIENT_VERSION, pack.deployment().configClientVersion());
        } else root.getProperties().remove(BOOT_VERSION);
        if (!settings.profile().configService()) root.getProperties().remove(CLIENT_VERSION);

        dependency(distribution, "org.ikasan", SHELL, "zip", "${version.ikasan}",
                previous.profile().shell(), settings.profile().shell());
        dependency(distribution, "com.h2database", "h2", "jar", null,
                previous.independentH2(), settings.independentH2());
        dependency(distribution, "org.springframework.cloud", CLIENT, "jar", "${" + CLIENT_VERSION + "}",
                previous.profile().configService(), settings.profile().configService());

        configureServiceResource(build, previous, settings);
        Plugin boot = find(build, BOOT, "spring-boot-maven-plugin");
        if (!settings.profile().shell()) {
            if (boot != null) {
                for (PluginExecution execution : List.copyOf(boot.getExecutions())) {
                    if (!REPACKAGE.equals(execution.getId())) continue;
                    if (!execution.getGoals().equals(List.of("repackage")) || !"package".equals(execution.getPhase())
                            || !bootConfiguration().equals(execution.getConfiguration()) || execution.getInherited() != null)
                        throw new IllegalArgumentException("Preserve your customised " + REPACKAGE + " execution before switching.");
                    boot.removeExecution(execution);
                }
                if (boot.getExecutions().isEmpty() && boot.getConfiguration() == null && boot.getInherited() == null
                        && boot.getExtensions() == null && boot.getDependencies().isEmpty()
                        && ("${" + BOOT_VERSION + "}").equals(boot.getVersion()))
                    build.removePlugin(boot);
                else if (("${" + BOOT_VERSION + "}").equals(boot.getVersion()))
                    throw new IllegalArgumentException("Review the customised Spring Boot plugin in distribution/pom.xml before switching.");
            }
            return;
        }
        if (boot == null) {
            boot = new Plugin();
            boot.setGroupId(BOOT);
            boot.setArtifactId("spring-boot-maven-plugin");
            boot.setVersion("${" + BOOT_VERSION + "}");
            // Maven runs goals bound to the same phase in declaration order. The ZIP must see the Boot JAR.
            build.getPlugins().add(0, boot);
        }
        if (boot.getExecutions().stream().noneMatch(e -> REPACKAGE.equals(e.getId()))) {
            if (boot.getExecutions().stream().anyMatch(e -> e.getGoals().contains("repackage")))
                throw new IllegalArgumentException("Review the existing Spring Boot repackage execution in distribution/pom.xml.");
            PluginExecution execution = new PluginExecution();
            execution.setId(REPACKAGE);
            execution.setPhase("package");
            execution.addGoal("repackage");
            execution.setConfiguration(bootConfiguration());
            boot.addExecution(execution);
        }
    }

    private static Xpp3Dom bootConfiguration() {
        Xpp3Dom config = new Xpp3Dom("configuration");
        child(config, "mainClass", "org.ikasan.studio.boot.Application");
        Xpp3Dom exclude = child(child(config, "excludes", null), "exclude", null);
        child(exclude, "groupId", "org.ikasan");
        child(exclude, "artifactId", SHELL);
        return config;
    }

    private static void configureServiceResource(Build build, DistributionSettings previous, DistributionSettings settings) {
        if (!previous.profile().configService() && !settings.profile().configService()) return;
        List<Resource> resources = build.getResources().stream().filter(r -> CONFIG_SERVICE.equals(r.getDirectory())).toList();
        if (!resources.isEmpty()) {
            Resource existing = resources.get(0);
            if (!previous.profile().configService() || resources.size() != 1 || !existing.isFiltering()
                    || !existing.getIncludes().equals(List.of("config/application.properties"))
                    || !existing.getExcludes().isEmpty() || existing.getTargetPath() != null)
                throw new IllegalArgumentException("Review the config-service resource in distribution/pom.xml before switching.");
            if (!settings.profile().configService()) build.removeResource(existing);
        } else if (settings.profile().configService()) {
            Resource resource = new Resource();
            resource.setDirectory(CONFIG_SERVICE);
            resource.setFiltering(true);
            resource.addInclude("config/application.properties");
            build.addResource(resource);
        }
    }

    static void checkAssembly(Model distribution, Plugin assembly, DistributionSettings settings) {
        if (!settings.profile().shell()) return;
        Build build = distribution.getBuild();
        Plugin boot = find(build, BOOT, "spring-boot-maven-plugin");
        if (build.getPlugins().indexOf(boot) >= build.getPlugins().indexOf(assembly)
                || assembly.getExecutions().stream().noneMatch(e -> "studio-distribution".equals(e.getId())
                && "package".equals(e.getPhase()) && e.getGoals().contains("single"))) {
            throw new IllegalArgumentException("Review distribution/pom.xml. The Studio assembly must run after Spring Boot repackage.");
        }
    }

    private static void dependency(Model model, String group, String id, String type, String version,
                                   boolean previouslyManaged, boolean required) {
        Dependency current = model.getDependencies().stream().filter(d -> group.equals(d.getGroupId())
                && id.equals(d.getArtifactId()) && type.equals(d.getType()) && d.getClassifier() == null).findFirst().orElse(null);
        if (current != null) {
            if (!previouslyManaged && required)
                throw new IllegalArgumentException("Review the existing " + id + " dependency in distribution/pom.xml before switching.");
            if (previouslyManaged && !required) {
                boolean managedExclusions = id.equals(SHELL) && current.getExclusions().size() == 1
                        && "*:*".equals(current.getExclusions().get(0).getGroupId() + ":" + current.getExclusions().get(0).getArtifactId());
                if (!Objects.equals(current.getVersion(), version) || (id.equals(SHELL) ? !managedExclusions : !current.getExclusions().isEmpty())
                        || current.getScope() != null || current.getOptional() != null || current.getSystemPath() != null)
                    throw new IllegalArgumentException("Preserve your customised " + id + " declaration before switching profiles.");
                model.removeDependency(current);
            }
        } else if (required) {
            Dependency dependency = new Dependency();
            dependency.setGroupId(group);
            dependency.setArtifactId(id);
            dependency.setType(type);
            dependency.setVersion(version);
            if (id.equals(SHELL)) {
                // This is an archive to extract. Its transitive Shell application has its own Spring context.
                Exclusion all = new Exclusion();
                all.setGroupId("*");
                all.setArtifactId("*");
                dependency.addExclusion(all);
            }
            model.addDependency(dependency);
        }
    }

    /** Exclude from packaged JARs, including nested user JARs, while retaining IDE and test classpaths. */
    private static void excludeLocalResources(Model root, DistributionSettings settings) {
        if (root.getBuild() == null) root.setBuild(new Build());
        Build build = root.getBuild();
        Plugin jar = find(build, "org.apache.maven.plugins", "maven-jar-plugin");
        if (jar == null) {
            jar = new Plugin();
            jar.setArtifactId("maven-jar-plugin");
            jar.setVersion("3.4.1");
            build.addPlugin(jar);
        }
        Xpp3Dom config = (Xpp3Dom) jar.getConfiguration();
        if (config == null) {
            config = new Xpp3Dom("configuration");
            jar.setConfiguration(config);
        }
        Xpp3Dom excludes = config.getChild("excludes");
        if (excludes == null) excludes = child(config, "excludes", null);
        for (String pattern : List.of("**/studio-local.properties", "**/studio-harness.properties",
                "**/local-execution-overrides.properties", "**/studio-flow-test-wiring.json", "config/local/**",
                "${studio.distribution.excludedResource}")) {
            if (Arrays.stream(excludes.getChildren("exclude")).noneMatch(entry -> pattern.equals(entry.getValue())))
                child(excludes, "exclude", pattern);
        }
        // The config service supplies the application settings. Only the bootstrap in config/ ships.
        root.getProperties().setProperty("studio.distribution.excludedResource",
                settings.profile().configService() ? "application.properties" : "studio-local.properties");
    }

    private static Plugin find(Build build, String group, String id) {
        return build.getPlugins().stream().filter(p -> group.equals(p.getGroupId()) && id.equals(p.getArtifactId()))
                .findFirst().orElse(null);
    }

    private static Xpp3Dom child(Xpp3Dom parent, String name, String value) {
        Xpp3Dom node = new Xpp3Dom(name);
        if (value != null) node.setValue(value);
        parent.addChild(node);
        return node;
    }
}
