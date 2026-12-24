package org.ikasan.studio.intellij.documentation;

import com.intellij.openapi.editor.colors.EditorColorsManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.FileEditorProvider;
import com.intellij.testFramework.HeavyPlatformTestCase;
import com.intellij.ui.components.ActionLink;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JEditorPane;
import org.ikasan.studio.core.metapack.ComponentLibrary;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation.Document;
import org.ikasan.studio.core.metapack.model.ComponentMeta;
import org.ikasan.studio.ui.component.properties.HtmlScrollingDisplayPanel;

public class ComponentDocumentationHeavyTest extends HeavyPlatformTestCase {
    public void testRendersRichMarkdownWithSafeLinksAndLocalImageInReadOnlyEditor() throws Exception {
        ComponentMeta meta = ComponentLibrary.getIkasanComponentByKeyMandatory("V5.1.0", "Dev Null Producer");
        String directory = meta.getIconResourceDirectory();
        Document document = new Document(directory, directory + "/Readme.md", """
                # Payload documentation

                | Property | Meaning |
                | --- | --- |
                | filterField | Field name |

                ## How to use

                ```java
                String value = "text";
                ```

                ```properties
                sample.enabled=true
                ```

                [How to use](#how-to-use) [Local guide](Details.md) [Website](https://example.invalid/guide)

                ![Local icon](small.png) ![Remote icon](https://example.invalid/icon.png)

                <div style="color:red">Plain text</div>
                """);
        DocumentationHtml.Rendered rendered = DocumentationHtml.render(document, EditorColorsManager.getInstance().getGlobalScheme());
        assertTrue(rendered.html().contains("<h1"));
        assertTrue(rendered.html().contains("<table"));
        assertTrue(rendered.html().contains("filterField"));
        assertTrue(rendered.html().contains("<pre>"));
        assertTrue(rendered.html().contains("style=\"color:#"));
        assertTrue(rendered.html().contains("id=\"how-to-use\""));
        assertFalse(rendered.html().contains("https://example.invalid"));
        assertFalse(rendered.html().contains("color:red"));
        assertEquals(1, rendered.images().size());
        assertTrue(rendered.html().contains("studio-doc-image-0"));
        assertEquals(3, rendered.links().size());
        assertTrue(rendered.links().values().stream().anyMatch(link -> link.kind() == DocumentationHtml.LinkKind.LOCAL && link.target().equals("Details.md")));
        ComponentDocumentationFile file = new ComponentDocumentationFile(meta.getName(), document, rendered, null);
        FileEditorManager manager = FileEditorManager.getInstance(getProject());
        // The platform unit-test manager bypasses extension discovery for virtual files.
        FileEditorProvider provider = FileEditorProvider.EP_FILE_EDITOR_PROVIDER.getExtensionList().stream()
                .filter(candidate -> candidate instanceof ComponentDocumentationEditorProvider)
                .findFirst().orElseThrow();
        assertTrue(provider.accept(getProject(), file));
        file.putUserData(FileEditorProvider.KEY, provider);
        try {
            FileEditor[] editors = manager.openFile(file, true);
            assertEquals(1, editors.length);
            assertInstanceOf(editors[0], ComponentDocumentationEditor.class);
            assertFalse(file.isWritable());
            assertFalse(editors[0].isModified());
            JEditorPane pane = (JEditorPane) editors[0].getPreferredFocusedComponent();
            assertFalse(pane.isEditable());
            String text = pane.getDocument().getText(0, pane.getDocument().getLength());
            assertTrue(text.contains("Payload documentation"));
            assertTrue(text.contains("sample.enabled=true"));
            assertNotNull(pane.getDocument().getProperty("imageCache"));
        } finally { manager.closeFile(file); }
    }

    public void testWindowsMarkdownLineEndingsRenderLikeUnix() throws Exception {
        ComponentMeta meta = ComponentLibrary.getIkasanComponentByKeyMandatory("V5.1.0", "Dev Null Producer");
        String directory = meta.getIconResourceDirectory();
        String path = directory + "/Readme.md";
        String markdown = """
                # Example filter

                ## Configuration options

                | Property | Required | Meaning |
                | --- | --- | --- |
                | enabled | Yes | Enable filtering |

                ## Example usage

                ```properties
                example.enabled=true
                ```

                A separate explanatory paragraph.

                ```java
                boolean enabled = true;
                ```

                ## Input and output types

                The original payload is preserved.
                """;
        String expected = DocumentationHtml.render(new Document(directory, path, markdown), null).html();
        org.jsoup.nodes.Document html = org.jsoup.Jsoup.parse(expected);
        assertEquals(1, html.select("table").size());
        assertEquals(2, html.select("pre").size());
        assertEquals(3, html.select("h2").size());
        assertFalse(html.select("pre").text().contains("A separate explanatory paragraph"));
        for (String alternate : List.of(markdown.replace("\n", "\r\n"),
                markdown.replace("\n", "\r"), "\uFEFF" + markdown,
                "\uFEFF" + markdown.replace("\n", "\r\n"))) {
            String rendered = DocumentationHtml.render(new Document(directory, path, alternate), null).html();
            assertEquals("Line endings and an optional UTF-8 BOM must not alter Markdown rendering", expected, rendered);
        }
    }

    public void testBundledGuidesRenderTablesAndHighlightedCode() throws Exception {
        for (String version : List.of("V3.3.9", "V4.1.6", "V5.1.0", "V5.2.1")) {
            ComponentMeta meta = ComponentLibrary.getIkasanComponentByKeyMandatory(version, "Default List Splitter");
            assertTrue(ComponentDocumentationViewer.available(meta));
            Document document = ComponentDocumentation.load(version, meta);
            DocumentationHtml.Rendered rendered = DocumentationHtml.render(document, EditorColorsManager.getInstance().getGlobalScheme());
            assertTrue(rendered.html().contains("<table"));
            assertTrue(rendered.html().contains("CC"));
            ComponentMeta converter = ComponentLibrary.getIkasanComponentByKeyMandatory(version, "Converter");
            DocumentationHtml.Rendered code = DocumentationHtml.render(ComponentDocumentation.load(version, converter),
                    EditorColorsManager.getInstance().getGlobalScheme());
            assertTrue(code.html().contains("<pre>"));
            assertTrue(code.html().contains("style=\"color:#"));
        }
    }

    public void testDescriptionLinkTracksCurrentComponent() {
        HtmlScrollingDisplayPanel panel = new HtmlScrollingDisplayPanel("Summary", null);
        List<ActionLink> links = new ArrayList<>();
        findLinks(panel, links);
        assertEquals(1, links.size());
        assertFalse(links.get(0).isVisible());
        assertEquals("Full description…", links.get(0).getText());
        assertTrue(links.get(0).getFont().isBold());
        assertNotNull(links.get(0).getIcon());
        assertTrue(links.get(0).getToolTipText().contains("editor tab"));
        panel.setComponentDocumentation(getProject(), ComponentMeta.builder().name("Documented").documentation("Readme.md").build());
        assertTrue(links.get(0).isVisible());
        panel.setComponentDocumentation(getProject(), ComponentMeta.builder().name("No documentation").build());
        assertFalse(links.get(0).isVisible());
    }

    public void testSearchWrapsAndMatchesCaseWithoutChangingOffsets() {
        assertEquals(0, ComponentDocumentationEditor.searchIndex("Filter example filter", "FILTER", 0, true));
        assertEquals(15, ComponentDocumentationEditor.searchIndex("Filter example filter", "FILTER", 6, true));
        assertEquals(0, ComponentDocumentationEditor.searchIndex("Filter example filter", "filter", 21, true));
        assertEquals(15, ComponentDocumentationEditor.searchIndex("Filter example filter", "filter", 0, false));
        assertEquals(-1, ComponentDocumentationEditor.searchIndex("Filter example filter", "missing", 0, true));
    }

    private static void findLinks(Component component, List<ActionLink> links) {
        if (component instanceof ActionLink link) links.add(link);
        if (component instanceof Container container) for (Component child : container.getComponents()) findLinks(child, links);
    }
}
