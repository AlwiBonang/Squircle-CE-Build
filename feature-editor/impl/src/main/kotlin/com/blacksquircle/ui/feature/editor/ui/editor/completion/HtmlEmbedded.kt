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

/** JavaScript as a document of its own, with the position of the cursor in it. */
internal class JsView(val text: String, offset: Int) {

    val line: Int
    val column: Int

    init {
        val at = offset.coerceIn(0, text.length)
        var count = 0
        for (i in 0 until at) if (text[i] == '\n') count++
        line = count
        column = at - (text.lastIndexOf('\n', at - 1) + 1)
    }

    fun doc(): DocView = ListDocView(text)
}

/**
 * JavaScript and CSS inside of an HTML file: `<script>`, `<style>`, event attributes (`onclick="..."`),
 * `javascript:` links and the `style` attribute.
 */
internal object HtmlEmbedded {

    private const val MAX_BLOCKS = 60
    private const val MAX_LINES = 5000

    private val SCRIPT_OPEN = Regex("""<script\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val TYPE = Regex("""\btype\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+))""", RegexOption.IGNORE_CASE)
    private val JS_TYPE = Regex("""(?:text|application)/(?:x-)?(?:java|ecma)script(?:\s*;.*)?""", RegexOption.IGNORE_CASE)

    /** Attributes whose value can be a `javascript:` URL. */
    private val URL_ATTRIBUTES = setOf("href", "action", "formaction", "src", "data", "xlink:href")

    /** What a handler sees besides the scripts of the page. */
    private const val HANDLER_PRELUDE = "/** @type {Event} */\nvar event;\n"

    /** `onclick`, `onkeydown`... */
    fun isEventAttribute(name: String): Boolean {
        return name.length > 2 && name.startsWith("on") && name.all { it in 'a'..'z' }
    }

    /** The text of a `javascript:` URL, or `null` when [value] is something else. */
    fun javascriptUrl(attribute: String, value: String): String? {
        if (attribute !in URL_ATTRIBUTES) return null
        val trimmed = value.trimStart()
        if (!trimmed.startsWith("javascript:", ignoreCase = true)) return null
        return trimmed.substring("javascript:".length)
    }

    private fun typeOf(openTag: String): String? {
        val m = TYPE.find(openTag) ?: return null
        return (m.groups[1] ?: m.groups[2] ?: m.groups[3])?.value?.trim()?.lowercase()
    }

    /** `<script>` without a type, or with the type of JavaScript or of a module. */
    fun isJavaScript(openTag: String): Boolean {
        val type = typeOf(openTag)
        return type == null || type.isEmpty() || type == "module" || JS_TYPE.matches(type)
    }

    /** `<style>` without a type, or with the type of CSS. */
    fun isCss(openTag: String): Boolean {
        val type = typeOf(openTag)
        return type == null || type.isEmpty() || type == "text/css"
    }

    /** The whole document as one text, or `null` when it is too long to be read for every request. */
    fun textOf(doc: DocView): String? {
        if (doc.lineCount > MAX_LINES) return null
        val sb = StringBuilder()
        for (i in 0 until doc.lineCount) {
            if (i > 0) sb.append('\n')
            sb.append(doc.line(i))
        }
        return sb.toString()
    }

    /** Offset of ([line], [column]) in the text that [textOf] builds. */
    fun offsetOf(doc: DocView, line: Int, column: Int): Int {
        var offset = 0
        for (i in 0 until line) offset += doc.line(i).length + 1
        return offset + column
    }

    private class Block(val start: Int, val text: String)

    /** The content of every JavaScript `<script>` of [text], in order. */
    private fun blocks(text: String): List<Block> {
        val out = ArrayList<Block>()
        var from = 0
        while (out.size < MAX_BLOCKS && from < text.length) {
            val open = SCRIPT_OPEN.find(text, from) ?: break
            val start = open.range.last + 1
            val close = text.indexOf("</script", start, ignoreCase = true)
            val end = if (close < 0) text.length else close
            if (isJavaScript(open.value) && end > start) out.add(Block(start, text.substring(start, end)))
            from = if (close < 0) text.length else close + 1
        }
        return out
    }

    /**
     * The JavaScript the cursor is in, together with the other scripts of the page: what they declare can be
     * used in this one.
     *
     * @param text the whole document ([textOf]), `null` when it is too long
     * @param cursor offset of the cursor in [text]
     * @param before the content of the script in front of the cursor, used when [text] doesn't tell
     */
    fun scriptView(text: String?, cursor: Int, before: String): JsView {
        val blocks = if (text != null) blocks(text) else emptyList()
        val current = blocks.indexOfFirst { cursor >= it.start && cursor <= it.start + it.text.length }
        if (current < 0) return JsView(before, before.length)
        val sb = StringBuilder()
        var offset = 0
        for ((index, block) in blocks.withIndex()) {
            if (sb.isNotEmpty()) sb.append('\n')
            if (index == current) offset = sb.length + (cursor - block.start)
            sb.append(block.text)
        }
        return JsView(sb.toString(), offset)
    }

    /** An event handler: the scripts of the page, then the `event` that the handler gets, then the handler. */
    fun handlerView(text: String?, code: String): JsView {
        val sb = StringBuilder()
        if (text != null) {
            for (block in blocks(text)) sb.append(block.text).append('\n')
        }
        sb.append(HANDLER_PRELUDE)
        sb.append(code)
        return JsView(sb.toString(), sb.length)
    }
}
