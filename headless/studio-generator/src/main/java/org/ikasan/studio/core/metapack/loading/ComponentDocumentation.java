package org.ikasan.studio.core.metapack.loading;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.ikasan.studio.core.metapack.model.ComponentMeta;

/** Read-only documentation lookup through the same session-fixed resource source as the descriptor. */
public final class ComponentDocumentation {
    public static final int MAX_MARKDOWN_BYTES = 512 * 1024;
    private ComponentDocumentation() { }

    public record Document(String componentDirectory, String resourcePath, String markdown) {
        /** Links and images are relative to this document and may never escape its component directory. */
        public String resolveRelative(String relative) throws IOException {
            String directory = ClasspathResourcePaths.canonicalRelative(componentDirectory, false);
            String current = ClasspathResourcePaths.canonicalRelative(resourcePath, false);
            if (directory == null || current == null || !directory.startsWith("studio/metapack/") || !current.startsWith(directory + "/"))
                throw new IOException("Invalid documentation resource directory");
            String path = canonical(relative);
            String resolved = resourcePath.substring(0, resourcePath.lastIndexOf('/') + 1) + path;
            if (!resolved.startsWith(componentDirectory + "/")) throw new IOException("Documentation resource is outside the component directory");
            return resolved;
        }

        public byte[] readRelative(String relative, int maxBytes) throws IOException {
            return readResource(resolveRelative(relative), maxBytes);
        }

        public Document openRelative(String relative) throws IOException {
            return readDocument(componentDirectory, resolveRelative(relative));
        }
    }

    public static String path(String packId, ComponentMeta component) throws IOException {
        String directory = component.getIconResourceDirectory();
        String canonicalDirectory = ClasspathResourcePaths.canonicalRelative(directory, false);
        if (!ClasspathResourcePaths.packId(packId) || canonicalDirectory == null
                || !canonicalDirectory.startsWith("studio/metapack/" + packId + "/library/")) {
            throw new IOException("Documentation must belong to the selected component in the same meta-pack");
        }
        String relative = canonical(component.getDocumentation());
        requireMarkdown(relative);
        return canonicalDirectory + "/" + relative;
    }

    public static Document load(String packId, ComponentMeta component) throws IOException {
        return readDocument(component.getIconResourceDirectory(), path(packId, component));
    }

    private static Document readDocument(String directory, String path) throws IOException {
        requireMarkdown(path);
        String markdown = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(readResource(path, MAX_MARKDOWN_BYTES))).toString();
        if (markdown.isBlank()) throw new IOException("Documentation file is empty: " + path);
        return new Document(directory, path, markdown);
    }

    private static String canonical(String relative) throws IOException {
        String canonical = ClasspathResourcePaths.canonicalRelative(relative, false);
        if (canonical == null || canonical.length() > 512 || !canonical.equals(canonical.strip())) {
            throw new IOException("Documentation path must be a canonical component-relative resource name");
        }
        return canonical;
    }

    private static void requireMarkdown(String path) throws IOException {
        if (!path.toLowerCase(Locale.ROOT).endsWith(".md")) throw new IOException("Documentation must be a Markdown (.md) file");
    }

    private static byte[] readResource(String path, int maxBytes) throws IOException {
        if (maxBytes <= 0 || maxBytes > 4 * 1024 * 1024) throw new IOException("Invalid documentation resource size limit");
        try (InputStream input = MetaPackResources.open(path)) {
            if (input == null) throw new IOException("Documentation resource not found: " + path);
            byte[] bytes = input.readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes) throw new IOException("Documentation resource exceeds " + maxBytes + " bytes: " + path);
            return bytes;
        }
    }
}
