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

package com.blacksquircle.ui.feature.editor.ui.editor.format

/**
 * Re-indents HTML / XML / Blade / PHP templates by tag depth. Text is never wrapped or
 * moved, only the leading whitespace of each line changes. Embedded <script> and <style>
 * bodies are re-indented as JavaScript / CSS, multi-line `<?php ?>` blocks as PHP, and
 * <pre> / <textarea> contents are left alone.
 */
internal class MarkupIndenter(
    private val unit: String,
    private val xml: Boolean,
    private val php: Boolean,
    private val blade: Boolean,
    private val mustache: Boolean = blade,
) {

    private enum class Mode { NORMAL, COMMENT, BLADE_COMMENT, TAG, RAW, SCRIPT, PHP }

    private val out = ArrayList<FormattedLine>()

    /** Open elements (lower-cased names) and pseudo entries: "php" and "@directive". */
    private val stack = ArrayList<String>()
    private var mode = Mode.NORMAL

    // Per line
    private var indent = 0
    private var finalized = false
    private var emitText = ""
    private var pendingInner: String? = null

    // Multi-line constructs
    private var tagName = ""
    private val tagBuf = StringBuilder()
    private var attrQuote: Char? = null
    private var tagLineIndent = 0
    private var commentIndent = 0
    private var rawTag = ""
    private var scriptTag = ""
    private var scriptType = ""
    private var phpIndent = 0
    private var phpFirst = ""

    fun formatAll(lines: List<String>): List<FormattedLine> {
        var li = 0
        while (li < lines.size) {
            val raw = lines[li]
            when (mode) {
                Mode.COMMENT -> commentLine(raw, "-->", Mode.COMMENT)
                Mode.BLADE_COMMENT -> commentLine(raw, "--}}", Mode.BLADE_COMMENT)
                Mode.RAW -> rawLine(raw)
                Mode.TAG -> tagLine(raw)
                else -> normalLine(raw)
            }
            li = drain(lines, li + 1)
        }
        return out
    }

    /** Consumes whole blocks (script bodies, PHP blocks) that started on the previous line. */
    private fun drain(lines: List<String>, from: Int): Int {
        var next = from
        while (true) {
            next = when (mode) {
                Mode.SCRIPT -> consumeScript(lines, next)
                Mode.PHP -> consumePhp(lines, next)
                else -> return next
            }
        }
    }

    // region LINES

    private fun normalLine(raw: String) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            out.add(FormattedLine(""))
            return
        }
        finalized = false
        emitText = trimmed
        pendingInner = null
        scanNormal(trimmed, 0)
        if (!finalized) {
            indent = stack.size
        }
        out.add(FormattedLine(unit.repeat(indent) + emitText))
    }

    private fun commentLine(raw: String, terminator: String, owner: Mode) {
        val trimmed = raw.trim()
        val end = raw.indexOf(terminator)
        if (end >= 0) {
            mode = Mode.NORMAL
            val text = if (trimmed.startsWith(terminator)) unit.repeat(commentIndent) + trimmed else raw.trimEnd()
            out.add(FormattedLine(text, keep = true))
            val rest = raw.substring(end + terminator.length)
            if (rest.isNotBlank()) {
                finalized = true
                scanNormal(rest.trim(), 0)
            }
        } else {
            mode = owner
            out.add(FormattedLine(raw.trimEnd(), keep = true))
        }
    }

    private fun rawLine(raw: String) {
        out.add(FormattedLine(raw, keep = true))
        val close = raw.lowercase().indexOf("</$rawTag")
        if (close >= 0) {
            mode = Mode.NORMAL
            finalized = true
            scanNormal(raw, close)
        }
    }

    private fun tagLine(raw: String) {
        if (attrQuote != null) {
            // Inside a quoted attribute value that spans lines: untouched.
            out.add(FormattedLine(raw, keep = true))
            finalized = true
            emitText = raw
            scanTag(raw, 0)
            return
        }
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            out.add(FormattedLine(""))
            return
        }
        indent = if (trimmed.startsWith(">") || trimmed.startsWith("/>")) tagLineIndent else tagLineIndent + 1
        finalized = true
        emitText = trimmed
        pendingInner = null
        scanTag(trimmed, 0)
        out.add(FormattedLine(unit.repeat(indent) + emitText))
    }

    // endregion

    // region BLOCKS

    private fun consumeScript(lines: List<String>, from: Int): Int {
        val name = scriptTag
        val inner = ArrayList<String>()
        pendingInner?.let { inner.add(it) }
        pendingInner = null

        var li = from
        var closeLine = -1
        while (li < lines.size) {
            if (lines[li].lowercase().contains("</$name")) {
                closeLine = li
                break
            }
            inner.add(lines[li])
            li++
        }
        var closeText: String? = null
        if (closeLine >= 0) {
            val raw = lines[closeLine]
            val idx = raw.lowercase().indexOf("</$name")
            val before = raw.substring(0, idx)
            if (before.isNotBlank()) inner.add(before)
            closeText = raw.substring(idx)
        }
        while (inner.isNotEmpty() && inner.first().isBlank()) inner.removeAt(0)
        while (inner.isNotEmpty() && inner.last().isBlank()) inner.removeAt(inner.size - 1)

        out.addAll(formatScriptBody(name, inner, stack.size))
        mode = Mode.NORMAL
        if (closeText != null) {
            normalLine(closeText)
            return closeLine + 1
        }
        return lines.size
    }

    private fun formatScriptBody(name: String, inner: List<String>, base: Int): List<FormattedLine> {
        if (name == "style") {
            return BraceIndenter(BraceIndenter.Lang.CSS, unit, base).formatAll(inner)
        }
        val type = scriptType.lowercase()
        val isCode = type.isEmpty() || type == "module" || type.contains("javascript") ||
            type.contains("ecmascript") || type.contains("typescript") || type.contains("json") ||
            type.contains("babel")
        return if (isCode) {
            BraceIndenter(BraceIndenter.Lang.JS, unit, base).formatAll(inner)
        } else {
            inner.map { FormattedLine(it, keep = true) }
        }
    }

    private fun consumePhp(lines: List<String>, from: Int): Int {
        val indenter = BraceIndenter(BraceIndenter.Lang.PHP, unit, phpIndent)
        if (phpFirst.isNotEmpty()) indenter.scanOnly(phpFirst)
        var li = from
        while (li < lines.size) {
            val raw = lines[li]
            val end = raw.indexOf("?>")
            if (end < 0) {
                out.add(indenter.processLine(raw))
                li++
                continue
            }
            val before = raw.substring(0, end).trim()
            val rest = raw.substring(end + 2).trim()
            val head = if (before.isNotEmpty()) {
                indenter.processLine(before).text.trimEnd() + " ?>"
            } else {
                unit.repeat(phpIndent) + "?>"
            }
            out.add(FormattedLine(if (rest.isNotEmpty()) "$head $rest" else head))
            if (indenter.openFrames > 0) stack.add("php")
            mode = Mode.NORMAL
            if (rest.isNotEmpty()) {
                finalized = true
                indent = phpIndent
                emitText = rest
                scanNormal(rest, 0)
            }
            return li + 1
        }
        mode = Mode.NORMAL
        return lines.size
    }

    // endregion

    // region SCANNER

    private fun markIndent() {
        if (!finalized) {
            indent = stack.size
            finalized = true
        }
    }

    private fun scanNormal(s: String, from: Int) {
        var i = from
        while (i < s.length) {
            val c = s[i]
            when {
                s.startsWith("<!--", i) -> {
                    markIndent()
                    val end = s.indexOf("-->", i + 4)
                    if (end < 0) {
                        commentIndent = indent
                        mode = Mode.COMMENT
                        return
                    }
                    i = end + 3
                }
                s.startsWith("<!", i) -> {
                    markIndent()
                    val end = s.indexOf('>', i)
                    i = if (end < 0) s.length else end + 1
                }
                php && s.startsWith("<?", i) -> i = scanPhp(s, i)
                blade && s.startsWith("{{--", i) -> {
                    markIndent()
                    val end = s.indexOf("--}}", i + 4)
                    if (end < 0) {
                        commentIndent = indent
                        mode = Mode.BLADE_COMMENT
                        return
                    }
                    i = end + 4
                }
                blade && s.startsWith("{!!", i) -> {
                    markIndent()
                    val end = s.indexOf("!!}", i + 3)
                    i = if (end < 0) s.length else end + 3
                }
                mustache && s.startsWith("{{", i) -> {
                    markIndent()
                    val end = s.indexOf("}}", i + 2)
                    i = if (end < 0) s.length else end + 2
                }
                c == '<' && i + 2 < s.length && s[i + 1] == '/' && s[i + 2].isLetter() -> {
                    var j = i + 2
                    while (j < s.length && isNameChar(s[j])) j++
                    val name = s.substring(i + 2, j)
                    closeTag(if (xml) name else name.lowercase())
                    val end = s.indexOf('>', j)
                    i = if (end < 0) s.length else end + 1
                }
                c == '<' && i + 1 < s.length && s[i + 1].isLetter() -> {
                    var j = i + 1
                    while (j < s.length && isNameChar(s[j])) j++
                    tagName = s.substring(i + 1, j)
                    if (!xml && tagName.lowercase() in AUTO_CLOSE && stack.lastOrNull() == tagName.lowercase()) {
                        // <li>a<li>b : the previous sibling ends implicitly.
                        stack.removeAt(stack.size - 1)
                    }
                    markIndent()
                    tagBuf.setLength(0)
                    attrQuote = null
                    tagLineIndent = indent
                    mode = Mode.TAG
                    scanTag(s, j)
                    return
                }
                blade && c == '@' && i + 1 < s.length && s[i + 1].isLetter() &&
                    (i == 0 || !(s[i - 1].isLetterOrDigit() || s[i - 1] == '@' || s[i - 1] == '_')) -> {
                    i = scanDirective(s, i)
                }
                else -> {
                    if (!c.isWhitespace()) markIndent()
                    i++
                }
            }
        }
    }

    /** Scans the inside of an open tag; resumes normal scanning right after its `>`. */
    private fun scanTag(s: String, from: Int) {
        var i = from
        while (i < s.length) {
            val c = s[i]
            when {
                php && s.startsWith("<?", i) -> {
                    val end = s.indexOf("?>", i + 2)
                    val j = if (end < 0) s.length else end + 2
                    tagBuf.append(s, i, j)
                    i = j
                }
                blade && s.startsWith("{!!", i) -> {
                    val end = s.indexOf("!!}", i + 3)
                    val j = if (end < 0) s.length else end + 3
                    tagBuf.append(s, i, j)
                    i = j
                }
                mustache && s.startsWith("{{", i) -> {
                    val end = s.indexOf("}}", i + 2)
                    val j = if (end < 0) s.length else end + 2
                    tagBuf.append(s, i, j)
                    i = j
                }
                attrQuote != null -> {
                    if (c == attrQuote) attrQuote = null
                    tagBuf.append(c)
                    i++
                }
                c == '"' || c == '\'' -> {
                    attrQuote = c
                    tagBuf.append(c)
                    i++
                }
                c == '>' -> {
                    val selfClosing = tagBuf.toString().trimEnd().endsWith("/")
                    mode = Mode.NORMAL
                    val next = afterOpenTag(s, i + 1, selfClosing)
                    if (mode == Mode.NORMAL) scanNormal(s, next)
                    return
                }
                else -> {
                    tagBuf.append(c)
                    i++
                }
            }
        }
    }

    /** Registers the element that was just opened; returns where scanning resumes. */
    private fun afterOpenTag(s: String, i: Int, selfClosing: Boolean): Int {
        val name = if (xml) tagName else tagName.lowercase()
        if (selfClosing || (!xml && name in VOID_TAGS)) return i
        stack.add(name)
        if (xml) return i
        when (name) {
            "script", "style" -> {
                scriptTag = name
                scriptType = TYPE_ATTR.find(tagBuf)?.groupValues?.get(1).orEmpty()
                mode = Mode.SCRIPT
            }
            "pre", "textarea" -> {
                rawTag = name
                mode = Mode.RAW
            }
            else -> return i
        }
        val close = s.lowercase().indexOf("</$name", i)
        if (close >= 0) {
            mode = Mode.NORMAL
            return close
        }
        if (mode == Mode.SCRIPT) {
            val rest = s.substring(i).trim()
            if (rest.isNotEmpty()) {
                pendingInner = rest
                emitText = s.substring(0, i).trim()
            }
        }
        return s.length
    }

    private fun scanPhp(s: String, i: Int): Int {
        val end = s.indexOf("?>", i + 2)
        if (s.startsWith("<?xml", i)) {
            markIndent()
            return if (end < 0) s.length else end + 2
        }
        val echo = s.startsWith("<?=", i)
        val bodyStart = when {
            s.startsWith("<?php", i) -> i + 5
            echo -> i + 3
            else -> i + 2
        }
        if (end < 0) {
            markIndent()
            phpIndent = indent
            phpFirst = s.substring(bodyStart).trim()
            mode = Mode.PHP
            return s.length
        }
        val inner = s.substring(bodyStart, end).trim()
        if (echo) {
            markIndent()
        } else {
            val closer = inner.startsWith("}") || PHP_CLOSER.containsMatchIn(inner)
            val opener = (inner.endsWith("{") || inner.endsWith(":")) &&
                !inner.startsWith("case") && !inner.startsWith("default")
            if (closer) closePseudo("php")
            markIndent()
            if (opener) stack.add("php")
        }
        return end + 2
    }

    /** Handles a Blade directive at [start]; returns the index after it (and its arguments). */
    private fun scanDirective(s: String, start: Int): Int {
        var j = start + 1
        while (j < s.length && s[j].isLetterOrDigit()) j++
        val name = s.substring(start + 1, j).lowercase()

        var k = j
        while (k < s.length && s[k] == ' ') k++
        var hasParens = false
        var topComma = false
        var next = j
        if (k < s.length && s[k] == '(') {
            hasParens = true
            var depth = 0
            var m = k
            var quote = '\u0000'
            while (m < s.length) {
                val ch = s[m]
                if (quote != '\u0000') {
                    if (ch == '\\') m++ else if (ch == quote) quote = '\u0000'
                } else when (ch) {
                    '"', '\'' -> quote = ch
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> {
                        depth--
                        if (depth == 0) break
                    }
                    ',' -> if (depth == 1) topComma = true
                }
                m++
            }
            next = minOf(m + 1, s.length)
        }

        when {
            name == "else" || name == "elseif" || (name == "empty" && !hasParens) -> {
                val top = stack.indexOfLast { it.startsWith("@") }
                if (top >= 0) {
                    val kind = stack[top]
                    while (stack.size > top) stack.removeAt(stack.size - 1)
                    markIndent()
                    stack.add(kind)
                } else {
                    markIndent()
                }
            }
            name in SECTION_END -> {
                closePseudo("@section")
                markIndent()
            }
            name.startsWith("end") && name.length > 3 -> {
                closePseudo("@" + name.substring(3))
                markIndent()
            }
            name in BLADE_OPENERS -> {
                markIndent()
                val inline = (name == "section" && topComma) || (name == "php" && hasParens)
                if (!inline) stack.add("@$name")
            }
            else -> markIndent()
        }
        return next
    }

    private fun closeTag(name: String) {
        for (j in stack.indices.reversed()) {
            val entry = stack[j]
            if (entry == name) {
                while (stack.size > j) stack.removeAt(stack.size - 1)
                return
            }
            if (entry.startsWith("@") || entry == "php") return
        }
    }

    private fun closePseudo(kind: String) {
        val j = stack.lastIndexOf(kind)
        if (j >= 0) {
            while (stack.size > j) stack.removeAt(stack.size - 1)
        }
    }

    private fun isNameChar(c: Char): Boolean {
        return c.isLetterOrDigit() || c == '-' || c == '_' || c == ':' || c == '.'
    }

    // endregion

    private companion object {
        val VOID_TAGS = setOf(
            "area", "base", "br", "col", "embed", "hr", "img", "input", "link",
            "meta", "param", "source", "track", "wbr", "command", "keygen",
        )
        val AUTO_CLOSE = setOf("li", "p", "dt", "dd", "tr", "td", "th", "option")
        val SECTION_END = setOf("show", "stop", "append", "overwrite")
        val BLADE_OPENERS = setOf(
            "if", "foreach", "forelse", "for", "while", "unless", "isset", "auth", "guest",
            "can", "cannot", "canany", "env", "production", "push", "pushonce", "pushif",
            "prepend", "prependonce", "once", "error", "component", "slot", "switch",
            "section", "php", "fragment", "hassection", "sectionmissing", "empty",
            "verbatim", "session",
        )
        val PHP_CLOSER = Regex("^(endif|endforeach|endfor|endwhile|endswitch|else|elseif)\\b")
        val TYPE_ATTR = Regex("type\\s*=\\s*[\"']?([^\"'\\s>]+)")
    }
}
