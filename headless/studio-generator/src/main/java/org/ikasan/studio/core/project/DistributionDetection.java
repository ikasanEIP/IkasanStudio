package org.ikasan.studio.core.project;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.ikasan.studio.core.metapack.model.DistributionProfile;

/** Advisory only. Never evaluate a legacy build, source an environment script or transfer its values. */
public final class DistributionDetection {
    private DistributionDetection() { }

    public static Optional<DistributionProfile> suggest(Path checkout, String sourceModule) {
        Path root = checkout.toAbsolutePath().normalize();
        Path module = root.resolve(sourceModule).normalize();
        if (!module.startsWith(root)) return Optional.empty();
        Path parent = module.equals(root) ? root : module.getParent();
        if (parent == null) return Optional.empty();
        for (Path part = parent; part != null && part.startsWith(root); part = part.getParent())
            if (Files.isSymbolicLink(part)) return Optional.empty();
        Path distribution = parent.resolve("distribution");
        if (Files.isSymbolicLink(distribution)) return Optional.empty();
        Evidence assembly = Evidence.inspect(distribution.resolve("distribution.xml"), false);
        if (!assembly.shell && !Evidence.inspect(distribution.resolve("pom.xml"), true).shell) return Optional.empty();
        Path bin = parent.resolve("bin");
        boolean env = !Files.isSymbolicLink(bin) && (regular(bin.resolve("config-service-env.sh"))
                || regular(bin.resolve("config-service-env.bat")));
        return Optional.of((assembly.service || env) && !assembly.externalConfig
                ? DistributionProfile.IKASAN_SHELL_CONFIG_SERVICE : DistributionProfile.IKASAN_SHELL);
    }

    private static boolean regular(Path path) {
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS);
    }

    private static final class Evidence {
        private boolean shell;
        private boolean externalConfig;
        private boolean service;

        static Evidence inspect(Path file, boolean pom) {
            Evidence evidence = new Evidence();
            try {
                evidence.read(file, pom);
                return evidence;
            } catch (IOException | XMLStreamException | IllegalArgumentException unavailable) {
                return new Evidence(); // Discard partial evidence without blocking source import.
            }
        }

        private void read(Path file, boolean pom) throws IOException, XMLStreamException {
            if (!regular(file) || Files.size(file) > 1024 * 1024) return;
            XMLInputFactory factory = XMLInputFactory.newFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            try (InputStream stream = Files.newInputStream(file)) {
                XMLStreamReader reader = factory.createXMLStreamReader(stream);
                try {
                    String group = "", artifact = "";
                    boolean dependency = false, exclusion = false;
                    while (reader.hasNext()) {
                        int event = reader.next();
                        if (event == XMLStreamConstants.DTD) throw new XMLStreamException("Unsupported DTD");
                        if (event == XMLStreamConstants.END_ELEMENT) {
                            if ("exclusion".equals(reader.getLocalName())) exclusion = false;
                            if ("dependency".equals(reader.getLocalName())) {
                                shell |= "org.ikasan".equals(group) && "ikasan-shell-distribution".equals(artifact);
                                dependency = false;
                            }
                        }
                        if (event != XMLStreamConstants.START_ELEMENT) continue;
                        String tag = reader.getLocalName();
                        if (pom) {
                            if ("dependency".equals(tag)) {
                                group = artifact = "";
                                dependency = true;
                            } else if ("exclusion".equals(tag)) exclusion = true;
                            else if (dependency && !exclusion && "groupId".equals(tag)) group = reader.getElementText().strip();
                            else if (dependency && !exclusion && "artifactId".equals(tag)) artifact = reader.getElementText().strip();
                        } else if ("include".equals(tag) || "source".equals(tag) || "outputDirectory".equals(tag)) {
                            String value = reader.getElementText().strip().replace('\\', '/');
                            shell |= value.equals("org.ikasan:ikasan-shell-distribution:zip")
                                    || value.startsWith("org.ikasan:ikasan-shell-distribution:zip:");
                            service |= value.contains("config-service-env.");
                            externalConfig |= value.equals("config") || value.endsWith("/config") || value.endsWith("application.properties");
                        }
                    }
                } finally { reader.close(); }
            }
        }
    }
}
