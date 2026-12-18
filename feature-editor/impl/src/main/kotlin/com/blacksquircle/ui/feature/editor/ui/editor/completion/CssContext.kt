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

internal enum class CssSlot {
    /** `col|` inside a rule. */
    PROPERTY,

    /** `color: re|` */
    VALUE,

    /** `margin: 10|` */
    UNIT,

    /** `color: var(--pr|` */
    VAR,

    /** `!imp|` */
    IMPORTANT,

    /** `di|` at the start of a selector. */
    TAG,

    /** `.bt|` */
    CLASS,

    /** `#ma|` */
    ID,

    /** `a:ho|` */
    PSEUDO_CLASS,

    /** `a::be|` */
    PSEUDO_ELEMENT,

    /** `a[hr|` */
    ATTRIBUTE,

    /** `@me|` */
    AT_RULE,

    /** `@media sc|` or `@media (min-|` */
    MEDIA,

    /** `fr|` inside `@keyframes`. */
    KEYFRAME,

    /** Nothing is offered: comments, strings, `url(...)`, hex colors. */
    NONE,
}

/**
 * Where the cursor is inside a stylesheet.
 *
 * @property prefix what has been typed of the name, value or number (and its unit)
 * @property property lower case name of the property for [CssSlot.VALUE] and [CssSlot.UNIT]
 * @property inParens for [CssSlot.MEDIA]: the cursor is inside `( )`, where the features are
 */
internal class CssCursor(
    val slot: CssSlot,
    val prefix: String = "",
    val property: String = "",
    val inParens: Boolean = false,
) {
    companion object {
        val NONE = CssCursor(CssSlot.NONE)
    }
}

/** Finds out which part of a stylesheet the cursor is in, by reading everything in front of it. */
internal object CssContext {

    private const val RULES = 0
    private const val DECLARATIONS = 1
    private const val KEYFRAMES = 2

    /** At-rules whose block holds rules (or, inside a rule, declarations). */
    private val CONDITIONAL = setOf("media", "supports", "layer", "container", "document", "-moz-document", "scope", "starting-style")

    private val DECLARATION = Regex("""^(-{0,2}[A-Za-z_][\w-]*)\s*:(?!:)([\s\S]*)$""")

    /**
     * @param css everything in front of the cursor
     * @param declarations `true` when [css] is the value of a `style` attribute: a rule without a selector
     */
    fun analyze(css: String, declarations: Boolean): CssCursor {
        val blocks = ArrayList<Int>()
        if (declarations) blocks.add(DECLARATIONS)
        val parens = ArrayList<Int>()
        var statement = 0
        var i = 0
        val n = css.length
        while (i < n) {
            val c = css[i]
            if (c == '/' && i + 1 < n && css[i + 1] == '*') {
                val end = css.indexOf("*/", i + 2)
                if (end < 0) return CssCursor.NONE
                i = end + 2
                continue
            }
            if (c == '"' || c == '\'') {
                i = skipString(css, i)
                if (i < 0) return CssCursor.NONE
                continue
            }
            if (c == '(') {
                parens.add(i)
            } else if (c == ')') {
                if (parens.isNotEmpty()) parens.removeAt(parens.size - 1)
            } else if (parens.isEmpty()) {
                if (c == '{') {
                    blocks.add(blockKind(css.substring(statement, i), blocks))
                    statement = i + 1
                } else if (c == '}') {
                    if (blocks.isNotEmpty() && !(declarations && blocks.size == 1)) blocks.removeAt(blocks.size - 1)
                    statement = i + 1
                } else if (c == ';') {
                    statement = i + 1
                }
            }
            i++
        }

        val text = css.substring(statement)
        val top = if (blocks.isEmpty()) RULES else blocks[blocks.size - 1]

        val open = if (parens.isEmpty()) -1 else parens[parens.size - 1]
        if (open >= 0) {
            val function = functionBefore(css, open)
            if (function == "url" || function == "src" || function == "local" || function == "format") return CssCursor.NONE
        }

        if (top == KEYFRAMES) {
            val t = text.trimStart()
            return if (t.all { it.isLetterOrDigit() || it == '%' || it == '.' }) CssCursor(CssSlot.KEYFRAME, t) else CssCursor.NONE
        }

        val trimmed = text.trimStart()
        if (trimmed.startsWith("@")) return atRule(trimmed, open >= 0)

        if (top == DECLARATIONS) {
            val match = DECLARATION.matchEntire(trimmed)
            if (match != null) {
                val property = match.groupValues[1].lowercase()
                if (CssData.isProperty(property)) {
                    if (open >= 0 && functionBefore(css, open) == "var") return var_(match.groupValues[2])
                    return value(match.groupValues[2], property)
                }
            } else if (trimmed.all { it.isLetterOrDigit() || it == '-' || it == '_' }) {
                return CssCursor(CssSlot.PROPERTY, trimmed)
            }
        }
        return selector(text)
    }

    /** `{` after [prelude]: what the block that it opens holds. */
    private fun blockKind(prelude: String, blocks: List<Int>): Int {
        val p = prelude.trim()
        if (p.startsWith("@")) {
            val name = p.substring(1).takeWhile { it.isLetter() || it == '-' }.lowercase()
            if (name.endsWith("keyframes")) return KEYFRAMES
            if (name in CONDITIONAL) return if (blocks.isNotEmpty() && blocks[blocks.size - 1] == DECLARATIONS) DECLARATIONS else RULES
        }
        return DECLARATIONS
    }

    /** Index after the string that starts at [from], or -1 when it isn't closed. */
    private fun skipString(css: String, from: Int): Int {
        val quote = css[from]
        var i = from + 1
        while (i < css.length) {
            val c = css[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            if (c == '\n') return -1
            i++
        }
        return -1
    }

    private fun functionBefore(css: String, open: Int): String {
        var s = open
        while (s > 0 && (css[s - 1].isLetterOrDigit() || css[s - 1] == '-')) s--
        return css.substring(s, open).lowercase()
    }

    private fun var_(value: String): CssCursor {
        val open = value.lastIndexOf('(')
        val inner = value.substring(open + 1).trimStart()
        return if (inner.all { it.isLetterOrDigit() || it == '-' || it == '_' }) CssCursor(CssSlot.VAR, inner) else CssCursor.NONE
    }

    private fun atRule(text: String, inParens: Boolean): CssCursor {
        if (text.all { it.isLetter() || it == '@' || it == '-' }) return CssCursor(CssSlot.AT_RULE, text)
        val name = text.substring(1).takeWhile { it.isLetter() || it == '-' }.lowercase()
        if (name != "media" && name != "container" && name != "supports") return CssCursor.NONE
        var s = text.length
        while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '-')) s--
        return CssCursor(CssSlot.MEDIA, text.substring(s), inParens = inParens)
    }

    /** [text] is what follows the colon of a declaration. */
    private fun value(text: String, property: String): CssCursor {
        val bang = text.lastIndexOf('!')
        if (bang >= 0 && text.substring(bang + 1).all { it.isLetter() }) {
            return CssCursor(CssSlot.IMPORTANT, text.substring(bang), property)
        }

        // A number, maybe with the beginning of its unit: `10`, `1.5e`, `-20p`.
        var unit = text.length
        while (unit > 0 && (text[unit - 1].isLetter() || text[unit - 1] == '%')) unit--
        var digits = unit
        while (digits > 0 && (text[digits - 1].isDigit() || text[digits - 1] == '.')) digits--
        if (digits < unit) {
            var start = digits
            if (start > 0 && (text[start - 1] == '-' || text[start - 1] == '+')) start--
            val before = if (start > 0) text[start - 1] else ' '
            if (before.isWhitespace() || before == '(' || before == ',' || before == '/' || before == ':') {
                return CssCursor(CssSlot.UNIT, text.substring(start), property)
            }
        }

        var s = text.length
        while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '-' || text[s - 1] == '_')) s--
        if (s > 0 && text[s - 1] == '#') return CssCursor.NONE // hex color
        return CssCursor(CssSlot.VALUE, text.substring(s), property)
    }

    /** [text] is the selector (or the part of it) that is being written. */
    private fun selector(text: String): CssCursor {
        val open = text.lastIndexOf('[')
        if (open > text.lastIndexOf(']')) {
            if (text.indexOf('=', open) >= 0) return CssCursor.NONE
            val name = text.substring(open + 1).trimStart()
            return if (name.all { it.isLetterOrDigit() || it == '-' || it == '_' }) CssCursor(CssSlot.ATTRIBUTE, name) else CssCursor.NONE
        }
        var s = text.length
        while (s > 0 && (text[s - 1].isLetterOrDigit() || text[s - 1] == '-' || text[s - 1] == '_')) s--
        val prefix = text.substring(s)
        val before = if (s > 0) text[s - 1] else ' '
        return when {
            before == '.' -> CssCursor(CssSlot.CLASS, prefix)
            before == '#' -> CssCursor(CssSlot.ID, prefix)
            before == ':' -> {
                if (s > 1 && text[s - 2] == ':') CssCursor(CssSlot.PSEUDO_ELEMENT, prefix) else CssCursor(CssSlot.PSEUDO_CLASS, prefix)
            }
            before.isWhitespace() || before == ',' || before == '>' || before == '+' || before == '~' -> {
                CssCursor(CssSlot.TAG, prefix)
            }
            else -> CssCursor.NONE
        }
    }
}
