package org.example.metapack;

import java.nio.file.Path;
import java.util.jar.JarFile;
import org.junit.jupiter.api.Test;
import org.ikasan.studio.core.metapack.loading.MetaPackArchive;
import org.ikasan.studio.core.metapack.loading.MetaPackInstaller;
import org.ikasan.studio.testkit.MetaPackTestKit;
import static org.junit.jupiter.api.Assertions.*;

class PackArchiveIT {
    @Test void packagedArtifactIsAcceptedByTheStudioInstaller() throws Exception {
        Path jar = MetaPackTestKit.packagedJar(Path.of("target"));
        assertEquals("ExampleIkasan4", MetaPackInstaller.validate(MetaPackArchive.open(jar)).id());
        try (JarFile archive = new JarFile(jar.toFile())) {
            assertFalse(archive.stream().anyMatch(entry -> entry.getName().endsWith(".class")));
            assertNotNull(archive.getEntry("studio/metapack/ExampleIkasan4/library/Converter/components/UppercaseConverter/component-meta_en_GB.json"));
        }
    }
}
