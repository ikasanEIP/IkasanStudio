package org.ikasan.studio.core.importer;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.ikasan.studio.core.configuration.LocalConfigurationImport.Candidate;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.importer.SourceModuleImport.PropertyFile;

/** Probe only companion filenames in the selected Maven module. Test resources never supply identity evidence. */
public final class SourceConfigurationDiscovery {
    private SourceConfigurationDiscovery() { }

    public static Map<String, List<Candidate>> overrides(Analysis analysis) {
        SourceCheckoutIdentity.Candidate module = analysis.identity().candidate();
        if (module == null) return Map.of();
        Map<String, List<Candidate>> matches = new LinkedHashMap<>();
        PropertyFile suggested = analysis.suggestedProperties();
        for (PropertyFile file : analysis.properties()) {
            String path = file.source();
            String expected = analysis.identity().expected();
            Set<Candidate> options = new LinkedHashSet<>();
            if (path.equals("src/main/resources/application.properties") || path.endsWith("/src/main/resources/application.properties")) {
                String prefix = path.substring(0, path.length() - "src/main/resources/application.properties".length());
                probe(analysis, prefix, "application.properties", options);
                if (simpleName(expected)) probe(analysis, prefix, expected + "-override.properties", options);
            } else if (SourceCheckoutIdentity.reactorProperties(path)
                    || path.startsWith(module.directory() + "/config/")) {
                String name = Path.of(path).getFileName().toString();
                String stem = name.substring(0, name.length() - ".properties".length());
                if (SourceCheckoutIdentity.literal(file.moduleName()) && SourceCheckoutIdentity.literal(expected)
                        && !file.moduleName().equals(expected)) continue;
                if (!stem.equals(expected) && !stem.equals(module.artifactId())
                        && !stem.equals(file.moduleName()) && !file.equals(suggested)) continue;
                for (String directory : module.ownedPomDirectories()) {
                    String prefix = directory.isEmpty() ? "" : directory + "/";
                    probe(analysis, prefix, stem + "-override.properties", options);
                    if (simpleName(expected)) probe(analysis, prefix, expected + "-override.properties", options);
                }
            }
            if (!options.isEmpty()) matches.put(path, List.copyOf(options));
        }
        return Map.copyOf(matches);
    }

    private static boolean simpleName(String name) {
        return SourceCheckoutIdentity.literal(name) && name.matches("[a-zA-Z0-9_.-]+");
    }

    private static void probe(Analysis analysis, String prefix, String name, Set<Candidate> options) {
        String relative = prefix + "src/test/resources/" + name;
        Candidate candidate = new Candidate(analysis.sourceRoot(), relative);
        if (analysis.destinationRoot().startsWith(analysis.sourceRoot())
                && analysis.sourceRoot().resolve(relative).startsWith(analysis.destinationRoot())) return;
        if (candidate.available()) options.add(candidate);
    }
}
