package org.ikasan.studio.intellij.documentation;

import com.intellij.openapi.fileTypes.FileType;
import com.intellij.icons.AllIcons;
import javax.swing.Icon;
import com.intellij.testFramework.LightVirtualFile;
import org.ikasan.studio.core.metapack.loading.ComponentDocumentation.Document;

/** In-memory, read-only editor input; never extracted into the project or added to its source roots. */
final class ComponentDocumentationFile extends LightVirtualFile {
    private static final FileType DOCUMENTATION_TYPE = new FileType() {
        @Override public String getName() { return "IkasanComponentDocumentation"; }
        @Override public String getDescription() { return "Ikasan component documentation"; }
        @Override public String getDefaultExtension() { return ""; }
        @Override public Icon getIcon() { return AllIcons.FileTypes.Text; }
        @Override public boolean isBinary() { return true; }
        @Override public boolean isReadOnly() { return true; }
    };
    final String componentName;
    final Document document;
    final DocumentationHtml.Rendered rendered;
    final String initialAnchor;

    ComponentDocumentationFile(String componentName, Document document, DocumentationHtml.Rendered rendered, String initialAnchor) {
        super(componentName + " — " + document.resourcePath().substring(document.resourcePath().lastIndexOf('/') + 1),
                DOCUMENTATION_TYPE, "");
        this.componentName = componentName;
        this.document = document;
        this.rendered = rendered;
        this.initialAnchor = initialAnchor;
        setWritable(false);
    }
}
