package org.ikasan.studio.testkit;

import org.ikasan.studio.core.StudioBuildException;
import org.ikasan.studio.core.generator.*;
import org.ikasan.studio.core.io.ComponentIO;
import org.ikasan.studio.core.metapack.loading.ComponentLibraryLoader;
import org.ikasan.studio.core.metapack.validation.MetaPackValidator;
import org.ikasan.studio.core.model.ikasan.instance.Module;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.ikasan.studio.core.model.ikasan.instance.Flow;

/** Headless operations for pack authors. Packs are resources on the caller's application classpath. */
public final class MetaPackTestKit {
    private MetaPackTestKit() { }

    /** Locate the sole binary produced by a clean pack build without embedding its version in a test. */
    public static Path packagedJar(Path target) throws IOException {
        try (Stream<Path> files = Files.list(target)) {
            List<Path> jars = files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(".jar")).sorted().toList();
            if (jars.size() != 1) {
                throw new IOException("Expected one pack JAR in " + target + ", found " + jars.size()
                        + ". Run mvn clean verify or select the binary explicitly if you build additional JARs.");
            }
            return jars.get(0);
        }
    }

    public static void validatePack(String packId) throws StudioBuildException {
        ComponentLibraryLoader loader = new ComponentLibraryLoader();
        loader.validateSources(packId);
        MetaPackValidator.validate(packId, loader.loadManifest(packId), loader.load(packId));
    }

    public static Module readModel(String json, String source) throws StudioBuildException {
        return ComponentIO.validatePersistedModuleJson(json, source, false);
    }

    /**
     * Renders shared module and flow artifacts without writing files or launching an IDE.
     * Keys are logical artifact names, not filesystem paths. User stubs/recipes can be tested separately
     * through the public generator APIs with the author's own component fixtures.
     */
    public static Map<String, String> render(Module module) throws StudioBuildException, StudioGeneratorException {
        validatePack(module.getVersion());
        Map<String, String> artifacts = new LinkedHashMap<>();
        artifacts.put("model.json", ModelTemplate.create(module));
        artifacts.put("Application.java", ApplicationTemplate.create(module));
        artifacts.put("ModuleConfig.java", ModuleConfigTemplate.create(module));
        artifacts.put("application.properties", PropertiesTemplate.create(module));
        int index = 0;
        for (Flow flow : module.getFlows()) {
            String prefix = "flow[" + index++ + "]/";
            artifacts.put(prefix + "Flow.java", FlowTemplate.create(module.getApplicationPackageName(), module, flow));
            artifacts.put(prefix + "ComponentFactory.java",
                    FlowsComponentFactoryTemplate.create(module.getApplicationPackageName(), module, flow));
        }
        return Collections.unmodifiableMap(artifacts);
    }
}
