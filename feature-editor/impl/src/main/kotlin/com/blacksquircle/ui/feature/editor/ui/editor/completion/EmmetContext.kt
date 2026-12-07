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

/** Finds the abbreviation in front of the cursor and tells whether Emmet makes sense at that position. */
internal object EmmetContext {

    private const val SYNTAX = ".#>+^*[]{}()$:@!"
    private const val OPERATORS = "_-:.#>+^*$@!"
    private const val NONE = '\u0000'

    private const val TEXT = 0
    private const val TAG = 1
    private const val RAW = 2

    private val RAW_TAGS = setOf("script", "style", "textarea", "title")

    /** `true` when the abbreviation uses Emmet syntax; plain words are only offered when they are known tags. */
    fun hasSyntax(abbreviation: String): Boolean = abbreviation.any { it in SYNTAX }

    /**
     * The abbreviation that ends at the end of [before] (the current line up to the cursor), or `null`.
     *
     * It stops at whitespace, quotes and tag boundaries, but whatever is inside `[ ]`, `{ }` and `( )` belongs to it.
     */
    fun extract(before: String): String? {
        var i = before.length - 1
        var start = before.length
        val open = ArrayList<Char>()
        while (i >= 0) {
            val c = before[i]
            val opener = openerOf(c)
            if (open.isNotEmpty()) {
                if (opener != null) open.add(opener) else if (c == open.last()) open.removeAt(open.size - 1)
                i--
                start = i + 1
                continue
            }
            if (opener != null) {
                open.add(opener)
            } else if (isAbbreviationChar(c)) {
                if (c == '>' && closesTag(before, i)) break
            } else {
                break
            }
            i--
            start = i + 1
        }
        if (open.isNotEmpty()) return null
        return before.substring(start).takeIf { it.isNotEmpty() }
    }

    /**
     * `true` when the end of [text] is plain HTML content: not inside a tag, a comment, `<script>`, `<style>`
     * and (when [php] is set) not inside a `<?php ... ?>` block.
     */
    fun isHtmlText(text: String, php: Boolean): Boolean {
        var i = 0
        val n = text.length
        var state = TEXT
        var raw = ""
        var tag = ""
        var closing = false
        var quote = NONE
        while (i < n) {
            when (state) {
                TEXT -> {
                    if (php && text.startsWith("<?", i)) {
                        val end = text.indexOf("?>", i + 2)
                        if (end < 0) return false
                        i = end + 2
                    } else if (text.startsWith("<!--", i)) {
                        val end = text.indexOf("-->", i + 4)
                        if (end < 0) return false
                        i = end + 3
                    } else if (text[i] == '<' && i + 1 < n && (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '!')) {
                        var k = i + 1
                        closing = text[k] == '/'
                        if (closing) k++
                        val from = k
                        while (k < n && (text[k].isLetterOrDigit() || text[k] == '-')) k++
                        tag = text.substring(from, k).lowercase()
                        quote = NONE
                        state = TAG
                        i = k
                    } else {
                        i++
                    }
                }
                TAG -> {
                    val c = text[i]
                    if (php && text.startsWith("<?", i)) {
                        val end = text.indexOf("?>", i + 2)
                        if (end < 0) return false
                        i = end + 2
                        continue
                    }
                    if (quote != NONE) {
                        if (c == quote) quote = NONE
                    } else if (c == '"' || c == '\'') {
                        quote = c
                    } else if (c == '>') {
                        state = if (!closing && tag in RAW_TAGS) RAW else TEXT
                        raw = tag
                    }
                    i++
                }
                else -> {
                    val end = text.indexOf("</$raw", i, ignoreCase = true)
                    if (end < 0) return false
                    tag = raw
                    closing = true
                    quote = NONE
                    state = TAG
                    i = end + 2
                }
            }
        }
        return state == TEXT
    }

    private fun openerOf(c: Char): Char? = when (c) {
        ']' -> '['
        '}' -> '{'
        ')' -> '('
        else -> null
    }

    private fun isAbbreviationChar(c: Char): Boolean {
        return c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in OPERATORS
    }

    /** A `>` closes a tag when a `<` stands before it without another `>` in between. */
    private fun closesTag(text: String, index: Int): Boolean {
        var j = index - 1
        while (j >= 0) {
            when (text[j]) {
                '>' -> return false
                '<' -> return true
            }
            j--
        }
        return false
    }
}
