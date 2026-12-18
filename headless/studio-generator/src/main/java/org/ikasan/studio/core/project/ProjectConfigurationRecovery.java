package org.ikasan.studio.core.project;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.codehaus.plexus.util.xml.pull.XmlPullParserException;
import org.ikasan.studio.core.configuration.EnvironmentProperties;

/** Only offer a reconstruction when independent files identify the same Studio-managed application. */
public final class ProjectConfigurationRecovery {
    private ProjectConfigurationRecovery() { }

    public static Optional<ApplicationLayout> preview(Path root) throws IOException {
        if (!StudioProjectLayout.missingConfiguration(root)) return Optional.empty();
        for (String path : List.of(StudioProjectLayout.ADOPTION, StudioProjectLayout.LEGACY_ADOPTION,
                StudioProjectLayout.LEGACY_MARKER, "user/pom.xml", "jar/generated/pom.xml")) {
            if (Files.exists(root.resolve(path), LinkOption.NOFOLLOW_LINKS)) return Optional.empty();
        }
        Model parent = pom(root, "pom.xml");
        Model jar = pom(root, "jar/pom.xml");
        String name = parent.getArtifactId();
        List<String> modules = parent.getModules();
        if (!DistributionSettings.validName(name) || !modules.contains("jar") || !modules.contains("distribution")
                || !parent.getProperties().containsKey(DistributionSettings.PROFILE)
                || !(name + "-jar").equals(jar.getArtifactId())
                || !jar.getArtifactId().equals(parent.getProperties().getProperty("studio.application.artifactId"))
                || jar.getParent() == null || !name.equals(jar.getParent().getArtifactId())) return Optional.empty();

        ApplicationLayout candidate = new ApplicationLayout(name);
        if (!Files.isRegularFile(MavenProjectBootstrap.safe(root, candidate.defaults()))) return Optional.empty();
        String settings = read(root, EnvironmentProperties.APPLICATION_CONFIGURATION);
        String imports = EnvironmentProperties.parse(settings).getProperty("spring.config.import", "");
        List<String> shared = Arrays.stream(imports.split(",")).map(String::strip)
                .filter(value -> value.startsWith("optional:file:./config/")).toList();
        return shared.equals(List.of("optional:file:./" + candidate.defaults())) ? Optional.of(candidate) : Optional.empty();
    }

    private static Model pom(Path root, String file) throws IOException {
        try {
            return new MavenXpp3Reader().read(new StringReader(read(root, file)));
        } catch (XmlPullParserException invalid) {
            throw new IOException("Check " + file + " before recovering the Studio project configuration.", invalid);
        }
    }

    private static String read(Path root, String relative) throws IOException {
        Path file = MavenProjectBootstrap.safe(root, relative);
        if (!Files.isRegularFile(file) || Files.size(file) > 2 * 1024 * 1024)
            throw new IOException("Cannot verify " + relative + " for project recovery.");
        return Files.readString(file);
    }

    /** Recheck the evidence after review. Never overwrite a file restored concurrently. */
    public static Path create(Path root, ApplicationLayout reviewed) throws IOException {
        if (reviewed == null || !preview(root).equals(Optional.of(reviewed)))
            throw new IOException("Project files changed. Review the Studio project configuration again.");
        Path file = MavenProjectBootstrap.safe(root, StudioProjectLayout.COMMON);
        return Files.writeString(file, reviewed.marker(), StandardOpenOption.CREATE_NEW);
    }
}
