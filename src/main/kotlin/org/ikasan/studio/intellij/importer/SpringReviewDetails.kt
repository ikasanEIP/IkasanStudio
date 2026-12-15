package org.ikasan.studio.intellij.importer

import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import org.jetbrains.annotations.Nls

internal object SpringReviewDetails {
    @JvmStatic
    fun collapsed(@Nls title: String, text: JBTextArea) = panel {
        text.accessibleContext.accessibleName = title
        collapsibleGroup(title) {
            row { cell(JBScrollPane(text)).align(AlignX.FILL) }
        }.expanded = false
    }
}
