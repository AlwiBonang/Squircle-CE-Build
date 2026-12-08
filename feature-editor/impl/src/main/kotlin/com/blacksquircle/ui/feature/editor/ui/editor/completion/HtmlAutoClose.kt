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

import com.blacksquircle.ui.feature.editor.data.model.LanguageScope

/** Works out which closing tag to add after the user typed the `>` of an opening tag. */
internal object HtmlAutoClose {

    fun supports(scope: String): Boolean =
        scope == LanguageScope.HTML || scope == LanguageScope.PHP_HTML || scope == LanguageScope.BLADE

    fun isPhp(scope: String): Boolean = scope == LanguageScope.PHP_HTML || scope == LanguageScope.BLADE

    /**
     * @param before the text in front of the cursor, ending with the `>` that has just been typed
     * @param after the rest of the line behind the cursor
     * @param php `true` for files that mix HTML with `<?php ... ?>`
     * @return e.g. `</div>`, or `null` when the `>` doesn't end an opening tag (void and self-closing tags, closing
     * tags, text, scripts, PHP code, quoted attribute values) or the closing tag is already there
     */
    fun closingTag(before: String, after: String, php: Boolean): String? {
        if (!before.endsWith(">")) return null
        val head = before.substring(0, before.length - 1)
        if (head.isEmpty() || head.endsWith("/")) return null

        val cursor = HtmlContext.analyze(head, php) ?: return null
        val name = when (cursor.slot) {
            HtmlSlot.TAG_NAME -> cursor.prefix
            HtmlSlot.ATTR_NAME -> originalName(head, cursor.tag)
            HtmlSlot.ATTR_VALUE -> if (cursor.quoted) return null else originalName(head, cursor.tag)
            HtmlSlot.CLOSE_TAG -> return null
        }
        if (name.isEmpty() || name.lowercase() in HtmlData.VOID) return null
        if (after.startsWith("</$name", ignoreCase = true)) return null
        return "</$name>"
    }

    /** The tag name as it was typed (`linearGradient`), [lowered] when it can't be found. */
    private fun originalName(head: String, lowered: String): String {
        val masked = maskPhp(head)
        var start = masked.lastIndexOf('<')
        while (start >= 0 && !(start + 1 < masked.length && masked[start + 1].isLetter())) {
            start = if (start > 0) masked.lastIndexOf('<', start - 1) else -1
        }
        if (start < 0) return lowered
        var end = start + 1
        while (end < masked.length && (masked[end].isLetterOrDigit() || masked[end] == '-' || masked[end] == ':' || masked[end] == '_')) end++
        val name = head.substring(start + 1, end)
        return if (name.lowercase() == lowered) name else lowered
    }

    private fun maskPhp(text: String): String {
        if (!text.contains("<?")) return text
        val sb = StringBuilder(text)
        var i = text.indexOf("<?")
        while (i >= 0) {
            val end = text.indexOf("?>", i + 2)
            val stop = if (end < 0) text.length else end + 2
            for (k in i until stop) sb.setCharAt(k, '_')
            i = text.indexOf("<?", stop)
        }
        return sb.toString()
    }
}
