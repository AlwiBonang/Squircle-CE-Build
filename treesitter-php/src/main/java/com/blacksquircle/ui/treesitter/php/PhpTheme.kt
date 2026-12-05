package com.blacksquircle.ui.treesitter.php

import io.github.rosemoe.sora.editor.ts.TsThemeBuilder
import io.github.rosemoe.sora.lang.styling.TextStyle
import org.eclipse.tm4e.core.internal.grammar.ScopeStack
import org.eclipse.tm4e.core.internal.theme.FontStyle
import org.eclipse.tm4e.core.internal.theme.Theme

/**
 * Highlight capture -> scope stack emitted by the TextMate PHP grammar, so the same theme rules
 * (and therefore the same colors) apply as when the file is highlighted with TextMate.
 */
private val CAPTURE_SCOPES = mapOf(
    "keyword" to listOf("keyword.control.php"),
    "tag" to listOf("punctuation.section.embedded.begin.php"),
    "module" to listOf("entity.name.type.namespace.php"),
    "type" to listOf("support.class.php"),
    "punctuation.variable" to listOf("punctuation.definition.variable.php"),
    "namespace.prefix" to listOf("support.other.namespace.php"),
    "type.definition" to listOf("entity.name.type.class.php"),
    "type.builtin" to listOf("storage.type.php"),
    "constructor" to listOf("support.class.php"),
    "constant" to listOf("constant.other.php"),
    "constant.builtin" to listOf("constant.language.php"),
    "variable" to listOf("variable.other.property.php"),
    "variable.builtin" to emptyList<String>(), // $this: no theme rule applies, so it keeps the plain text color
    "function" to listOf("meta.function-call.php", "entity.name.function.php"),
    "function.method" to listOf("meta.function-call.php", "entity.name.function.php"),
    "function.builtin" to listOf("support.function.php"),
    "property" to listOf("variable.other.property.php"),
    "string" to listOf("string.quoted.single.php"),
    "number" to listOf("constant.numeric.decimal.php"),
    "operator" to listOf("keyword.operator.assignment.php"),
    "comment" to listOf("comment.line.double-slash.php"),
)

/**
 * Colors tree-sitter captures with the same TextMate theme that [SquircleScheme][io.github.rosemoe.sora.widget.schemes.EditorColorScheme]
 * uses for every other language, so switching to tree-sitter doesn't change the theme colors.
 *
 * Color ids >= 255 are resolved by the scheme through `theme.getColor(id - 255)`.
 */
internal fun TsThemeBuilder.applyPhpTheme(theme: Theme?) {
    if (theme == null) return
    for ((capture, scopes) in CAPTURE_SCOPES) {
        val attrs = theme.match(ScopeStack.from(listOf("source.php") + scopes)) ?: continue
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
