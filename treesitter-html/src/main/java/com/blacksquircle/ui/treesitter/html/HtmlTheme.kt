package com.blacksquircle.ui.treesitter.html

import io.github.rosemoe.sora.editor.ts.TsThemeBuilder
import io.github.rosemoe.sora.lang.styling.TextStyle
import org.eclipse.tm4e.core.internal.grammar.ScopeStack
import org.eclipse.tm4e.core.internal.theme.FontStyle
import org.eclipse.tm4e.core.internal.theme.Theme

/**
 * Highlight capture -> scope stack emitted by the TextMate HTML grammar, so the same theme rules
 * (and therefore the same colors) apply as when the file is highlighted with TextMate.
 */
private val CAPTURE_SCOPES = mapOf(
    "tag" to listOf("meta.tag.structure.html", "entity.name.tag.html"),
    "tag.error" to listOf("invalid.illegal.html"),
    "constant" to listOf("meta.tag.metadata.doctype.html", "entity.name.tag.html"),
    "attribute" to listOf("meta.tag.structure.html", "entity.other.attribute-name.html"),
    "string" to listOf("meta.tag.structure.html", "string.quoted.double.html"),
    "comment" to listOf("comment.block.html"),
    "punctuation.bracket" to listOf("meta.tag.structure.html", "punctuation.definition.tag.begin.html"),
)

/**
 * Colors tree-sitter captures with the same TextMate theme that the editor scheme uses for every
 * other language, so switching to tree-sitter doesn't change the theme colors.
 *
 * Color ids >= 255 are resolved by the scheme through `theme.getColor(id - 255)`.
 */
internal fun TsThemeBuilder.applyHtmlTheme(theme: Theme?) {
    if (theme == null) return
    for ((capture, scopes) in CAPTURE_SCOPES) {
        val attrs = theme.match(ScopeStack.from(listOf("text.html.basic") + scopes)) ?: continue
        // FontStyle.NotSet is -1 (all bits set), which must not be read as "bold + italic"
        val fontStyle = attrs.fontStyle.takeIf { it > 0 } ?: 0
        val style = TextStyle.makeStyle(
            attrs.foregroundId + 255,
            0,
            (fontStyle and FontStyle.Bold) != 0,
            (fontStyle and FontStyle.Italic) != 0,
            false,
        )
        style applyTo capture
    }
}
