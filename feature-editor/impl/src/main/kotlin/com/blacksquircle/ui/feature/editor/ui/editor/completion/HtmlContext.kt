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

internal enum class HtmlSlot {
    /** `<di|` */
    TAG_NAME,

    /** `</di|` */
    CLOSE_TAG,

    /** `<div cl|` */
    ATTR_NAME,

    /** `<div class="a|` */
    ATTR_VALUE,
}

/**
 * Where the cursor is inside the markup.
 *
 * @property tag lower case name of the tag the cursor is in (empty for [HtmlSlot.TAG_NAME] and [HtmlSlot.CLOSE_TAG])
 * @property prefix what has been typed of the name or of the value
 * @property attribute attribute that owns the value, for [HtmlSlot.ATTR_VALUE]
 * @property existing names of the attributes that are already on the tag
 * @property open the elements that are still open, outermost first
 * @property quoted whether the value is inside quotes, for [HtmlSlot.ATTR_VALUE]
 */
internal class HtmlCursor(
    val slot: HtmlSlot,
    val tag: String = "",
    val prefix: String = "",
    val attribute: String = "",
    val existing: Set<String> = emptySet(),
    val open: List<String> = emptyList(),
    val quoted: Boolean = false,
)

/**
 * The content of a `<script>`, `<style>`, `<textarea>` or `<title>` element that the cursor is in.
 *
 * @property name lower case name of the element
 * @property openTag the opening tag, with its attributes (`<script type="module">`)
 * @property content what is in front of the cursor, from the end of [openTag]
 */
internal class RawRegion(val name: String, val openTag: String, val content: String)

/** Finds out whether the cursor is inside a tag, and in which part of it. */
internal object HtmlContext {

    private const val NONE = '\u0000'
    private const val TEXT = 0
    private const val TAG = 1
    private const val MAX_OPEN = 500

    private val RAW_TAGS = setOf("script", "style", "textarea", "title")

    /**
     * @param text everything in front of the cursor
     * @param php `true` for files that mix HTML with `<?php ... ?>`: PHP blocks are skipped, and `null` is returned
     * when the cursor is inside one
     * @param raw is told about the element when the cursor is inside the content of a raw text element (`<script>`...)
     * @return `null` when the cursor is not inside a tag (text content, comments, scripts, PHP code)
     */
    fun analyze(text: String, php: Boolean, raw: ((RawRegion) -> Unit)? = null): HtmlCursor? {
        var i = 0
        val n = text.length
        var state = TEXT
        var tagStart = 0
        var closing = false
        var quote = NONE
        var inRaw = false
        var rawName = ""
        var rawOpen = ""
        val open = ArrayList<String>()
        while (i < n) {
            if (inRaw) {
                val end = text.indexOf("</$rawName", i, ignoreCase = true)
                if (end < 0) {
                    raw?.invoke(RawRegion(rawName, rawOpen, text.substring(i)))
                    return null
                }
                inRaw = false
                tagStart = end
                closing = true
                quote = NONE
                state = TAG
                i = end + 2
                continue
            }
            if (php && text.startsWith("<?", i)) {
                val end = text.indexOf("?>", i + 2)
                if (end < 0) return null
                i = end + 2
                continue
            }
            if (state == TEXT) {
                if (text.startsWith("<!--", i)) {
                    val end = text.indexOf("-->", i + 4)
                    if (end < 0) return null
                    i = end + 3
                } else if (text[i] == '<' && i + 1 < n && (text[i + 1].isLetter() || text[i + 1] == '/' || text[i + 1] == '!')) {
                    tagStart = i
                    closing = text[i + 1] == '/'
                    quote = NONE
                    state = TAG
                    i += if (closing) 2 else 1
                } else {
                    i++
                }
            } else {
                val c = text[i]
                if (quote != NONE) {
                    if (c == quote) quote = NONE
                } else if (c == '"' || c == '\'') {
                    quote = c
                } else if (c == '>') {
                    val name = nameAt(text, tagStart + if (closing) 2 else 1)
                    val selfClosed = i > tagStart && text[i - 1] == '/'
                    if (closing) {
                        val index = open.lastIndexOf(name)
                        if (index >= 0) while (open.size > index) open.removeAt(open.size - 1)
                    } else if (name.isNotEmpty() && name !in HtmlData.VOID && !selfClosed) {
                        if (open.size >= MAX_OPEN) open.removeAt(0)
                        open.add(name)
                        if (name in RAW_TAGS) {
                            inRaw = true
                            rawName = name
                            rawOpen = text.substring(tagStart, i + 1)
                        }
                    }
                    state = TEXT
                }
                i++
            }
        }
        if (inRaw) {
            // The cursor is right behind the `>` of the opening tag.
            raw?.invoke(RawRegion(rawName, rawOpen, ""))
            return null
        }
        if (state == TEXT) {
            return if (text.endsWith("<")) HtmlCursor(HtmlSlot.TAG_NAME, open = open) else null
        }
        return inTag(maskPhp(text.substring(tagStart)), closing, open)
    }

    private fun inTag(t: String, closing: Boolean, open: List<String>): HtmlCursor? {
        if (t.length > 1 && t[1] == '!') return null
        var p = if (closing) 2 else 1
        val nameStart = p
        while (p < t.length && isNameChar(t[p])) p++
        val name = t.substring(nameStart, p)
        if (p >= t.length) {
            return HtmlCursor(if (closing) HtmlSlot.CLOSE_TAG else HtmlSlot.TAG_NAME, prefix = name, open = open)
        }
        if (closing) return null

        val tag = name.lowercase()
        val existing = LinkedHashSet<String>()
        while (true) {
            while (p < t.length && t[p].isWhitespace()) p++
            if (p >= t.length) return HtmlCursor(HtmlSlot.ATTR_NAME, tag, existing = existing, open = open)
            if (t[p] == '/') {
                p++
                continue
            }
            val from = p
            while (p < t.length && !t[p].isWhitespace() && t[p] != '=' && t[p] != '/') p++
            val attribute = t.substring(from, p).lowercase()
            if (p >= t.length) {
                return HtmlCursor(HtmlSlot.ATTR_NAME, tag, t.substring(from), existing = existing, open = open)
            }
            var q = p
            while (q < t.length && t[q].isWhitespace()) q++
            if (q < t.length && t[q] == '=') {
                q++
                while (q < t.length && t[q].isWhitespace()) q++
                if (q >= t.length) {
                    return HtmlCursor(HtmlSlot.ATTR_VALUE, tag, "", attribute, existing, open, quoted = false)
                }
                val v = t[q]
                if (v == '"' || v == '\'') {
                    val close = t.indexOf(v, q + 1)
                    if (close < 0) {
                        return HtmlCursor(HtmlSlot.ATTR_VALUE, tag, t.substring(q + 1), attribute, existing, open, quoted = true)
                    }
                    existing.add(attribute)
                    p = close + 1
                } else {
                    var e = q
                    while (e < t.length && !t[e].isWhitespace()) e++
                    if (e >= t.length) {
                        return HtmlCursor(HtmlSlot.ATTR_VALUE, tag, t.substring(q), attribute, existing, open, quoted = false)
                    }
                    existing.add(attribute)
                    p = e
                }
            } else {
                existing.add(attribute)
            }
        }
    }

    /** Lower case tag name that starts at [from], or an empty string. */
    private fun nameAt(text: String, from: Int): String {
        if (from >= text.length || !text[from].isLetter()) return ""
        var k = from
        while (k < text.length && isNameChar(text[k])) k++
        return text.substring(from, k).lowercase()
    }

    private fun isNameChar(c: Char): Boolean = c.isLetterOrDigit() || c == '-' || c == ':' || c == '_'

    /** Replaces complete `<?...?>` blocks by underscores, so that the text keeps its length. */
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
