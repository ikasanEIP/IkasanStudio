package org.ikasan.studio.intellij.project;

import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.HeavyPlatformTestCase;

import java.nio.file.Files;
import java.nio.file.Path;

public class PortableModuleExportRefreshHeavyTest extends HeavyPlatformTestCase {
    public void testNewArchiveAppearsInAlreadyCachedDirectory() throws Exception {
        Path directory = Files.createTempDirectory("studio-bundle-chooser-");
        Path archive = directory.resolve("example.ikasan.zip");
        try {
            LocalFileSystem files = LocalFileSystem.getInstance();
            VirtualFile cached = files.refreshAndFindFileByNioFile(directory);
            assertNotNull(cached);
            assertNull(cached.findChild(archive.getFileName().toString()));
            Files.write(archive, new byte[]{1, 2, 3});
            PortableModuleActions.refreshExportedArchive(archive);
            assertNotNull(cached.findChild(archive.getFileName().toString()));
            assertNotNull(files.findFileByNioFile(archive));
        } finally {
            Files.deleteIfExists(archive);
            Files.deleteIfExists(directory);
        }
    }
}
