/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.blacksquircle.ui.feature.editor.ui.editor.completion

/**
 * Converts callable completion entries into Sora snippets at commit time.
 *
 * This is deliberately applied at the shared completion boundary, so every current
 * ScriptProvider gets the same insertion and tab-stop behavior. Providers that already
 * supply a snippet are left untouched.
 */
internal object SnippetCompletionFactory {

    fun enrich(source: Suggestion): Suggestion {
        if (source.isSnippet || source.plainInsert || source.kind !in CALLABLE_KINDS) return source
        val signature = source.detail ?: source.labelDetail ?: return source
        // Entries whose signature has no parameter list are not callable; they are inserted as plain text.
        if (!hasParameterList(signature)) return source

        // Only the delimiters are inserted, with the caret between them. The parameter names stay in the
        // signature shown by the suggest widget (parameter hints) instead of being typed into the document.
        val body = escapePlaceholder(source.insertText) + "(\${0})"

        return Suggestion(
            label = source.label,
            kind = source.kind,
            insertText = body,
            isSnippet = true,
            labelDetail = source.labelDetail,
            detail = source.detail,
            documentation = source.documentation,
            sortText = source.sortText,
            filterText = source.filterText,
            deprecated = source.deprecated,
        )
    }

    private fun hasParameterList(signature: String): Boolean {
        val open = findOpen(signature) ?: return false
        return matchingParen(signature, open) != null
    }

    /** Index of the `(` that starts the parameter list: the first one that follows an identifier. */
    private fun findOpen(signature: String): Int? {
        return signature.indices.firstOrNull { index ->
            if (signature[index] != '(') return@firstOrNull false
            val previous = signature.substring(0, index).trimEnd().lastOrNull()
            previous != null && (previous.isLetterOrDigit() || previous == '_' || previous == '$' || previous == ']' || previous == '>')
        }
    }

    /** A signature together with the character range of each of its parameters (for parameter hints). */
    class ParsedSignature(val text: String, val parameters: List<IntRange>)

    fun parseSignature(signature: String): ParsedSignature? {
        val text = signature.trim()
        val open = findOpen(text) ?: return null
        val close = matchingParen(text, open) ?: return null
        val raw = text.substring(open + 1, close).trim()
        val ranges = ArrayList<IntRange>()
        if (raw.isNotEmpty() && raw != "void") {
            var from = open + 1
            for (piece in splitParameters(raw)) {
                val at = text.indexOf(piece, from)
                if (at < 0 || at + piece.length > close) break
                ranges += at until at + piece.length
                from = at + piece.length
            }
        }
        return ParsedSignature(text, ranges)
    }

    private fun matchingParen(value: String, open: Int): Int? {
        var depth = 0
        var quote: Char? = null
        var escaped = false
        for (index in open until value.length) {
            val char = value[index]
            if (quote != null) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == quote) quote = null
                continue
            }
            when (char) {
                '\'', '"', '`' -> quote = char
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        return null
    }

    /** Splits a parameter list on top-level commas (respects nested generics, function types, arrays, defaults). */
    private fun splitParameters(value: String): List<String> {
        val result = ArrayList<String>()
        var start = 0
        var round = 0
        var square = 0
        var angle = 0
        var curly = 0
        var quote: Char? = null
        var escaped = false

        value.forEachIndexed { index, char ->
            if (quote != null) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == quote) quote = null
                return@forEachIndexed
            }
            when (char) {
                '\'', '"', '`' -> quote = char
                '(' -> round++
                ')' -> round--
                '[' -> square++
                ']' -> square--
                '<' -> angle++
                '>' -> if (angle > 0) angle--
                '{' -> curly++
                '}' -> curly--
                ',' -> if (round == 0 && square == 0 && angle == 0 && curly == 0) {
                    result += value.substring(start, index).trim()
                    start = index + 1
                }
            }
        }
        result += value.substring(start).trim()
        return result.filter { it.isNotEmpty() }
    }

    private fun escapePlaceholder(value: String): String =
        value.replace("\\", "\\\\").replace("$", "\\$").replace("}", "\\}")

    private val CALLABLE_KINDS = setOf(
        SuggestKind.FUNCTION,
        SuggestKind.METHOD,
        SuggestKind.CONSTRUCTOR,
    )
}
