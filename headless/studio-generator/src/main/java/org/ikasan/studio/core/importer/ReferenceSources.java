package org.ikasan.studio.core.importer;

import com.github.javaparser.JavaParser;
import com.github.javaparser.ParserConfiguration;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.TypeDeclaration;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.apache.maven.model.Dependency;
import org.apache.maven.model.Model;
import org.apache.maven.model.io.xpp3.MavenXpp3Reader;
import org.ikasan.studio.core.importer.SourceModuleImport.Analysis;
import org.ikasan.studio.core.maven.IkasanPomModel;
import org.ikasan.studio.core.project.StudioProjectLayout;

/** Additional checkouts are evidence only. They are never added as Maven dependencies or source roots. */
public final class ReferenceSources {
    private ReferenceSources() { }

    public record Evidence(String type, Path source, String coordinates, String requiredVersion,
                           boolean versionMatches, List<String> declarations) { }

    public static List<Evidence> inspect(List<Path> directories, Analysis analysis, List<String> injectedTypes,
                                         Runnable cancelled) throws Exception {
        if (directories.isEmpty()) return List.of();
        Set<String> wanted = new TreeSet<>(injectedTypes);
        analysis.beans().forEach(bean -> wanted.add(bean.type()));
        analysis.inlineFactoryCalls().forEach(call -> wanted.add(call.factoryClass()));
        Model jar = read(analysis.destinationRoot().resolve(
                StudioProjectLayout.applicationPom(analysis.destinationRoot())));
        Map<String, String> versions = new HashMap<>();
        for (Dependency dependency : jar.getDependencies()) {
            String value = dependency.getVersion();
            if (value != null) versions.put(dependency.getGroupId() + ":" + dependency.getArtifactId(), resolve(jar, value));
        }
        List<Evidence> evidence = new ArrayList<>();
        JavaParser parser = new JavaParser(new ParserConfiguration().setLanguageLevel(ParserConfiguration.LanguageLevel.BLEEDING_EDGE));
        wanted.removeIf(type -> !type.contains(".") || !javax.lang.model.SourceVersion.isName(type));
        for (Path input : directories) {
            Path root = input.toRealPath();
            if (!Files.isDirectory(root) || Files.isSymbolicLink(input)) throw new IOException("Invalid reference directory " + input);
            int count = 0;
            // Look up only the requested public types under Maven source roots. Large library reactors
            // should not incur a scan of every Java file, generated class or test fixture.
            try (Stream<Path> files = Files.find(root, 24, (path, attrs) -> attrs.isRegularFile()
                    && path.endsWith("pom.xml"))) {
                for (Path pom : (Iterable<Path>) files::iterator) {
                    cancelled.run();
                    if (++count > 5000) throw new IOException("Select a smaller Maven reference tree.");
                    Path dir = pom.getParent();
                    if (root.relativize(dir).toString().replace('\\', '/').matches("(.*/)?(target|build|generated|\\.git)(/.*)?")) continue;
                    for (String type : wanted) {
                        cancelled.run();
                        String path = "src/main/java/" + type.replace('.', '/') + ".java";
                        Path source = SourceModuleImport.safe(dir, path);
                        if (!Files.isRegularFile(source)) continue;
                        Model model = read(pom);
                        String id = IkasanPomModel.groupId(model) + ":" + model.getArtifactId();
                        String version = resolve(model, IkasanPomModel.version(model));
                        String required = versions.get(id);
                        boolean match = version != null && !version.contains("$") && version.equals(required);
                        CompilationUnit unit = parser.parse(new String(SourceModuleImport.read(source), StandardCharsets.UTF_8))
                                .getResult().orElseThrow(() -> new IOException("Cannot parse " + source));
                        for (TypeDeclaration<?> declaration : unit.getTypes()) {
                            if (!declaration.isPublic() || !type.equals(declaration.getFullyQualifiedName().orElse(""))) continue;
                            List<String> api = new ArrayList<>();
                            declaration.getAnnotations().forEach(a -> api.add("@" + a.getNameAsString()));
                            declaration.getMethods().stream().filter(method -> method.isPublic()
                                    && (method.getNameAsString().equals("create") || method.isAnnotationPresent("Bean")))
                                    .forEach(method -> api.add(method.getDeclarationAsString(false, false, true)));
                            declaration.toClassOrInterfaceDeclaration().ifPresent(clazz ->
                                    clazz.getExtendedTypes().forEach(parent -> api.add("extends " + parent)));
                            evidence.add(new Evidence(type, source, id + ":" + version, required, match, List.copyOf(api)));
                        }
                    }
                }
            }
        }
        return evidence.stream().distinct().sorted(java.util.Comparator.comparing(item -> item.source().toString())).toList();
    }

    private static Model read(Path source) throws Exception {
        return new MavenXpp3Reader().read(new StringReader(new String(SourceModuleImport.read(source), StandardCharsets.UTF_8)));
    }

    private static String resolve(Model model, String version) {
        if (version == null || !version.startsWith("${") || !version.endsWith("}")) return version;
        Properties properties = model.getProperties();
        return properties.getProperty(version.substring(2, version.length() - 1), version);
    }
}
