package org.ikasan.studio.intellij.documentation;

import com.intellij.openapi.editor.colors.EditorColorsScheme;
import com.intellij.openapi.editor.colors.TextAttributesKey;
import com.intellij.openapi.editor.markup.TextAttributes;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.fileTypes.SyntaxHighlighter;
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.lexer.Lexer;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation.Document;
import org.intellij.markdown.ast.ASTNode;
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor;
import org.intellij.markdown.html.HtmlGenerator;
import org.intellij.markdown.parser.MarkdownParser;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

/** Offline Markdown rendering. Only inert HTML and explicit, reviewed link targets reach Swing. */
final class DocumentationHtml {
    private static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;
    private static final int MAX_IMAGE_PIXELS = 4_000_000;
    private static final int MAX_IMAGES = 16;
    private static final int MAX_TOTAL_IMAGE_PIXELS = 8_000_000;
    private static final int MAX_CODE_CHARS = 64 * 1024;
    private static final Map<String, String> CODE_EXTENSIONS = Map.ofEntries(
            Map.entry("java", "java"), Map.entry("properties", "properties"), Map.entry("xml", "xml"),
            Map.entry("json", "json"), Map.entry("yaml", "yaml"), Map.entry("yml", "yaml"),
            Map.entry("bash", "sh"), Map.entry("sh", "sh"), Map.entry("sql", "sql"), Map.entry("kotlin", "kt"));

    enum LinkKind { EXTERNAL, LOCAL, ANCHOR }
    record Link(LinkKind kind, String target, String anchor) { }
    record Rendered(String html, Map<String, Link> links, Map<String, BufferedImage> images, Color codeBackground, Color codeForeground) {
        Rendered { links = Map.copyOf(links); images = Map.copyOf(images); }
    }

    private DocumentationHtml() { }

    static Rendered render(Document document, EditorColorsScheme scheme) {
        // The platform Markdown parser expects LF: CRLF breaks GFM table delimiters and
        // closing fenced-code markers. Normalise only the rendering input, not the pack's bytes.
        String markdown = document.markdown().replace("\r\n", "\n").replace('\r', '\n');
        if (markdown.startsWith("\uFEFF")) markdown = markdown.substring(1);
        GFMFlavourDescriptor flavour = new GFMFlavourDescriptor();
        ASTNode tree = new MarkdownParser(flavour).buildMarkdownTreeFromString(markdown);
        String html = new HtmlGenerator(markdown, tree, flavour, false)
                .generateHtml(new HtmlGenerator.DefaultTagRenderer((node, name, attributes) -> attributes, false));
        // Accept only markup needed by a document. No custom CSS, URL-bearing styles, forms, frames,
        // embedded objects, scripts, or event handlers. All remaining links/images are transformed below.
        Safelist allowed = new Safelist().addTags("p", "div", "span", "h1", "h2", "h3", "h4", "h5", "h6",
                        "ul", "ol", "li", "strong", "b", "em", "i", "del", "s", "blockquote", "hr", "br",
                        "pre", "code", "table", "thead", "tbody", "tr", "th", "td", "a", "img")
                .addAttributes("a", "href", "title").addAttributes("img", "src", "alt", "title")
                .addAttributes("code", "class").addAttributes("ol", "start");
        org.jsoup.nodes.Document cleaned = new Cleaner(allowed).clean(Jsoup.parse(html));
        cleaned.outputSettings().prettyPrint(false);
        Map<String, Link> links = new LinkedHashMap<>();
        Map<String, BufferedImage> images = new LinkedHashMap<>();
        Set<String> headingIds = new HashSet<>();
        for (Element heading : cleaned.select("h1,h2,h3,h4,h5,h6")) {
            String base = heading.text().toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}\\s-]", "")
                    .strip().replaceAll("\\s+", "-");
            if (base.isEmpty()) continue;
            String id = base;
            for (int suffix = 1; !headingIds.add(id); suffix++) id = base + "-" + suffix;
            heading.attr("id", id);
        }
        for (Element element : cleaned.select("a[href]")) {
            Link link = link(document, element.attr("href"));
            if (link == null) element.removeAttr("href");
            else {
                String token = "studio-doc-link-" + links.size();
                links.put(token, link);
                element.attr("href", token);
            }
        }
        int totalPixels = 0;
        int attempts = 0;
        for (Element element : cleaned.select("img")) {
            ProgressManager.checkCanceled();
            BufferedImage image = null;
            if (++attempts <= MAX_IMAGES && totalPixels < MAX_TOTAL_IMAGE_PIXELS) {
                image = loadImage(document, element.attr("src"), MAX_TOTAL_IMAGE_PIXELS - totalPixels);
            }
            if (image == null) {
                String alt = element.attr("alt");
                element.replaceWith(new TextNode(alt.isBlank() ? "[Image unavailable offline]" : "[" + alt + "]"));
            } else {
                totalPixels += image.getWidth() * image.getHeight();
                String token = "studio-doc-image-" + images.size();
                images.put(token, image);
                int width = Math.min(760, image.getWidth());
                int height = Math.max(1, (int) ((long) image.getHeight() * width / image.getWidth()));
                element.attr("src", token).attr("width", Integer.toString(width)).attr("height", Integer.toString(height));
            }
        }
        // Controlled styling from the IDE colour scheme, never styles supplied by a pack.
        if (scheme != null) {
            int remaining = MAX_CODE_CHARS;
            for (Element code : cleaned.select("pre > code")) {
                ProgressManager.checkCanceled();
                String text = code.wholeText();
                if (text.length() <= remaining) {
                    remaining -= text.length();
                    highlight(code, text, scheme);
                }
            }
        }
        String rendered = cleaned.body().html();
        if (rendered.length() > 2 * 1024 * 1024 || cleaned.getAllElements().size() > 20_000)
            throw new IllegalArgumentException("Rendered documentation exceeds display limits");
        return new Rendered(rendered, links, images, scheme == null ? null : scheme.getDefaultBackground(),
                scheme == null ? null : scheme.getDefaultForeground());
    }

    private static Link link(Document document, String raw) {
        try {
            URI uri = URI.create(raw.replace(" ", "%20"));
            String scheme = uri.getScheme();
            if (scheme != null) {
                return ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme)) && uri.getHost() != null
                        ? new Link(LinkKind.EXTERNAL, uri.toASCIIString(), null) : null;
            }
            if (uri.getRawAuthority() != null || uri.getRawQuery() != null) return null;
            String path = uri.getPath();
            if ((path == null || path.isEmpty()) && uri.getFragment() != null)
                return new Link(LinkKind.ANCHOR, uri.getFragment(), null);
            if (path == null || !path.toLowerCase(Locale.ROOT).endsWith(".md")) return null;
            document.resolveRelative(path);
            return new Link(LinkKind.LOCAL, path, uri.getFragment());
        } catch (IllegalArgumentException | IOException invalid) { return null; }
    }

    private static BufferedImage loadImage(Document document, String raw, int remainingPixels) {
        try {
            URI uri = URI.create(raw.replace(" ", "%20"));
            if (uri.getScheme() != null || uri.getRawAuthority() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) return null;
            String path = uri.getPath();
            if (path == null || !path.toLowerCase(Locale.ROOT).matches(".*\\.(png|jpg|jpeg)")) return null;
            byte[] bytes = document.readRelative(path, MAX_IMAGE_BYTES);
            try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                if (input == null) return null;
                Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
                if (!readers.hasNext()) return null;
                ImageReader reader = readers.next();
                try {
                    String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                    if (!Set.of("png", "jpeg", "jpg").contains(format)) return null;
                    reader.setInput(input, true, true);
                    int width = reader.getWidth(0), height = reader.getHeight(0);
                    if (width <= 0 || height <= 0 || width > 4096 || height > 4096
                            || (long) width * height > Math.min(MAX_IMAGE_PIXELS, remainingPixels)) return null;
                    return reader.read(0);
                } finally { reader.dispose(); }
            }
        } catch (IOException | IllegalArgumentException invalid) { return null; }
    }

    private static void highlight(Element code, String text, EditorColorsScheme scheme) {
        String language = code.classNames().stream().filter(name -> name.startsWith("language-") || name.startsWith("lang-") )
                .map(name -> name.substring(name.indexOf('-') + 1).toLowerCase(Locale.ROOT)).findFirst().orElse("");
        String extension = CODE_EXTENSIONS.get(language);
        if (extension == null) return;
        FileType type = FileTypeManager.getInstance().getFileTypeByExtension(extension);
        SyntaxHighlighter highlighter = SyntaxHighlighterFactory.getSyntaxHighlighter(type, null, null);
        if (highlighter == null) return;
        Lexer lexer = highlighter.getHighlightingLexer();
        lexer.start(text);
        Element highlighted = new Element("code");
        int offset = 0;
        int tokens = 0;
        while (lexer.getTokenType() != null) {
            if (++tokens > 15000) return;
            int start = lexer.getTokenStart(), end = lexer.getTokenEnd();
            if (start != offset || end <= start || end > text.length()) return;
            Color color = null;
            for (TextAttributesKey key : highlighter.getTokenHighlights(lexer.getTokenType())) {
                TextAttributes attributes = scheme.getAttributes(key);
                if (attributes != null && attributes.getForegroundColor() != null) color = attributes.getForegroundColor();
            }
            String token = text.substring(start, end);
            if (color == null) highlighted.appendChild(new TextNode(token));
            else highlighted.appendElement("span").attr("style", "color:" + css(color)).appendChild(new TextNode(token));
            offset = end;
            lexer.advance();
        }
        if (offset == text.length()) {
            code.empty();
            code.appendChildren(highlighted.childNodesCopy());
        }
    }

    static String css(Color color) { return String.format(Locale.ROOT, "#%06x", color.getRGB() & 0xffffff); }
}
