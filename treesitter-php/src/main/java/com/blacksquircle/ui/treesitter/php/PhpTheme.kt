package com.blacksquircle.ui.treesitter.php

import io.github.rosemoe.sora.editor.ts.TsThemeBuilder
import io.github.rosemoe.sora.lang.styling.TextStyle
import org.eclipse.tm4e.core.internal.grammar.ScopeStack
import org.eclipse.tm4e.core.internal.theme.FontStyle
import org.eclipse.tm4e.core.internal.theme.Theme

/** Highlight capture -> TextMate scope used to look the color up in the active editor theme. */
private val CAPTURE_SCOPES = mapOf(
    "keyword" to "keyword.control",
    "tag" to "punctuation.section.embedded",
    "module" to "entity.name.namespace",
    "type" to "entity.name.type.class",
    "type.builtin" to "support.type",
    "constructor" to "entity.name.type.class",
    "constant" to "variable.other.constant",
    "constant.builtin" to "constant.language",
    "variable" to "variable.other",
    "variable.builtin" to "variable.language",
    "function" to "entity.name.function",
    "function.method" to "entity.name.function",
    "function.builtin" to "support.function",
    "property" to "variable.other.property",
    "string" to "string.quoted",
    "number" to "constant.numeric",
    "operator" to "keyword.operator",
    "comment" to "comment.line",
)

/**
 * Colors tree-sitter captures with the same TextMate theme that [SquircleScheme][io.github.rosemoe.sora.widget.schemes.EditorColorScheme]
 * uses for every other language, so switching to tree-sitter doesn't change the theme colors.
 *
 * Color ids >= 255 are resolved by the scheme through `theme.getColor(id - 255)`.
 */
internal fun TsThemeBuilder.applyPhpTheme(theme: Theme?) {
    if (theme == null) return
    for ((capture, scope) in CAPTURE_SCOPES) {
        val attrs = theme.match(ScopeStack.from("source.php", scope)) ?: continue
        val style = TextStyle.makeStyle(
            attrs.foregroundId + 255,
            0,
            (attrs.fontStyle and FontStyle.Bold) != 0,
            (attrs.fontStyle and FontStyle.Italic) != 0,
            false,
        )
        style applyTo capture
    }
}
