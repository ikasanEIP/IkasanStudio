package org.ikasan.studio.core.project;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/** Resolves the application reactor without changing the layout of existing projects. */
public final class StudioProjectLayout {
    public static final String COMMON = "ikasan-studio.properties";
    public static final String ADOPTION = "ikasan-studio-flow-owners.json";
    public static final String LEGACY_MARKER = ".ikasan-studio-project";
    public static final String LEGACY_COMMON = ".ikasan-studio/layout.properties";
    public static final String LEGACY_ADOPTION = ".ikasan-studio/flow-owners.json";

    static final String GIT_IGNORE = """
            # Keep project settings and flow ownership in Git, even with broader ignore rules.
            !/ikasan-studio.properties
            !/ikasan-studio-flow-owners.json

            # Local Studio history and recovery copies
            /.ikasan-studio/
            """;

    public static boolean common(Path root) {
        // An invalid marker still needs validation. Never silently fall back to the old user/ tree.
        return Files.exists(root.resolve(COMMON), LinkOption.NOFOLLOW_LINKS)
                || Files.exists(root.resolve(LEGACY_COMMON), LinkOption.NOFOLLOW_LINKS);
    }

    public static boolean missingConfiguration(Path root) {
        return !common(root) && (Files.exists(root.resolve(ADOPTION), LinkOption.NOFOLLOW_LINKS)
                || Files.exists(root.resolve(LEGACY_ADOPTION), LinkOption.NOFOLLOW_LINKS)
                || (Files.isRegularFile(root.resolve("jar/pom.xml"))
                    && Files.exists(root.resolve("generated/src/main/model/model.json"), LinkOption.NOFOLLOW_LINKS)
                    && !Files.isRegularFile(root.resolve("generated/pom.xml"))));
    }

    /** Continue writing ownership changes to the original file in existing adopted projects. */
    public static String ownershipFile(Path root) {
        return Files.exists(root.resolve(LEGACY_COMMON), LinkOption.NOFOLLOW_LINKS) ? LEGACY_ADOPTION : ADOPTION;
    }

    public static boolean managedDistribution(Path root) {
        if (!common(root)) return isNested(root);
        if (Files.exists(root.resolve(ADOPTION), LinkOption.NOFOLLOW_LINKS)
                || Files.exists(root.resolve(LEGACY_ADOPTION), LinkOption.NOFOLLOW_LINKS)) return false;
        try {
            return !ApplicationLayout.read(root).adopted();
        } catch (java.io.IOException | IllegalArgumentException invalid) {
            return false;
        }
    }

    public static String applicationPom(Path root) {
        return common(root) ? "jar/pom.xml" : "pom.xml";
    }

    public static String executablePom(Path root) {
        return common(root) ? "jar/pom.xml" : "generated/pom.xml";
    }

    public static String developerRoot(Path root) {
        return common(root) ? "jar/" : "user/";
    }

    public static String resolveApplicationFile(String path, boolean common) {
        if (!common) return path;
        if ("pom.xml".equals(path)) return "jar/pom.xml";
        return path.startsWith("user/") ? "jar/" + path.substring(5) : path;
    }

    public static String guidance(String content) {
        return content.replace("user/", "jar/").replace("studio-local.properties", "the module properties in config/");
    }
    public static final String APPLICATION_MARKER = ".ikasan-studio-application";
    private StudioProjectLayout() { }

    public static Path applicationRoot(Path workspace) {
        if (common(workspace)) return workspace;
        Path candidate = workspace.resolve("jar");
        if (Files.isRegularFile(workspace.resolve("generated/pom.xml"))
                && Files.isRegularFile(workspace.resolve("user/pom.xml"))) return workspace;
        return Files.isRegularFile(candidate.resolve(APPLICATION_MARKER))
                || (Files.isRegularFile(candidate.resolve("generated/pom.xml"))
                && Files.isRegularFile(candidate.resolve("user/pom.xml"))) ? candidate : workspace;
    }

    public static String applicationPath(Path workspace, String relative) {
        return (isNested(workspace) ? "jar/" : "") + resolveApplicationFile(relative, common(workspace));
    }

    public static boolean isNested(Path workspace) {
        return !applicationRoot(workspace).equals(workspace);
    }
}
