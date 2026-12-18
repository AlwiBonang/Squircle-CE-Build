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
 * Re-indents curly-brace languages (and CSS) by bracket depth. Strings, comments,
 * template literals, raw strings and heredocs are understood so brackets inside
 * them never count, and their contents are left untouched.
 */
internal class BraceIndenter(
    private val lang: Lang,
    private val unit: String,
    private val baseDepth: Int = 0,
) {

    enum class Lang { C_LIKE, JS, PHP, CSS }

    private class Frame(val ch: Char, val line: Int, val isSwitch: Boolean) {
        var inCase = false
    }

    private val stack = ArrayList<Frame>()
    private var lineNo = 0
    private var blockComment = false

    /** Non-null while inside a multi-line string: "`", "\"\"\"" or "<<<ID". */
    private var verbatim: String? = null
    private var stmt = StringBuilder()
    private var lastSig = ';'
    private var lastWord = ""

    /** Number of brackets still open after the last processed line. */
    val openFrames: Int
        get() = stack.size

    fun formatAll(lines: List<String>): List<FormattedLine> {
        return lines.map(::processLine)
    }

    /** Updates the state with [text] without producing output. */
    fun scanOnly(text: String) {
        lineNo++
        scan(text.trim())
    }

    fun processLine(raw: String): FormattedLine {
        lineNo++
        val trimmed = raw.trim()

        // Inside a multi-line string / heredoc: keep the line exactly as it is.
        if (verbatim != null) {
            scan(raw)
            return FormattedLine(raw, keep = true)
        }

        if (blockComment) {
            val depth = baseDepth + depth()
            val out = when {
                trimmed.isEmpty() -> FormattedLine("")
                trimmed.startsWith("*") -> FormattedLine(unit.repeat(depth) + " " + trimmed)
                else -> FormattedLine(raw.trimEnd(), keep = true)
            }
            scan(trimmed)
            return out
        }

        if (trimmed.isEmpty()) {
            return FormattedLine("")
        }

        var indent = depth()
        val first = trimmed[0]
        val top = stack.lastOrNull()
        if (first == '}' || first == ')' || first == ']') {
            indent -= 1
            if (top != null && top.isSwitch && top.inCase) indent -= 1
        } else if (top != null && top.isSwitch && isCaseLabel(trimmed)) {
            if (top.inCase) indent -= 1
            top.inCase = true
        } else if (lang != Lang.CSS && isContinuation(trimmed)) {
            indent += 1
        }
        val result = FormattedLine(unit.repeat(maxOf(0, baseDepth + indent)) + trimmed)
        scan(trimmed)
        return result
    }

    private fun depth(): Int {
        var levels = 0
        var previousLine = -1
        var caseBonus = 0
        for (frame in stack) {
            if (frame.line != previousLine) {
                levels++
                previousLine = frame.line
            }
            if (frame.isSwitch && frame.inCase) caseBonus++
        }
        return levels + caseBonus
    }

    private fun isCaseLabel(line: String): Boolean {
        return line.startsWith("case ") || line.startsWith("case(") ||
            line.startsWith("default:") || line.startsWith("default :")
    }

    private fun isContinuation(line: String): Boolean {
        return line.startsWith("->") || line.startsWith("?->") ||
            line.startsWith("&&") || line.startsWith("||") || line.startsWith("??") ||
            (line.length > 1 && line[0] == '.' && line[1].isLetter())
    }

    // region SCANNER

    private fun scan(s: String) {
        var i = 0

        // Continue a multi-line string / comment from the previous line.
        verbatim?.let { open ->
            val end = findVerbatimEnd(s, open)
            if (end < 0) return
            verbatim = null
            i = end
        }
        if (blockComment) {
            val end = s.indexOf("*/")
            if (end < 0) return
            blockComment = false
            i = end + 2
        }

        while (i < s.length) {
            val c = s[i]
            val next = if (i + 1 < s.length) s[i + 1] else '\u0000'
            when {
                c == '/' && next == '*' -> {
                    val end = s.indexOf("*/", i + 2)
                    if (end < 0) {
                        blockComment = true
                        return
                    }
                    i = end + 2
                }
                c == '/' && next == '/' && lang != Lang.CSS -> return
                c == '#' && lang == Lang.PHP && next != '[' -> return
                lang == Lang.PHP && c == '<' && s.startsWith("<<<", i) -> {
                    val match = HEREDOC.find(s, i)
                    if (match != null && match.range.first == i) {
                        verbatim = "<<<" + match.groupValues[1]
                        return
                    }
                    i++
                }
                c == '`' -> {
                    val end = findUnescaped(s, '`', i + 1)
                    if (end < 0) {
                        if (lang == Lang.JS) {
                            verbatim = "`"
                            return
                        }
                        i++
                    } else {
                        markSig('`')
                        i = end + 1
                    }
                }
                (c == '"') && s.startsWith("\"\"\"", i) && lang == Lang.C_LIKE -> {
                    val end = s.indexOf("\"\"\"", i + 3)
                    if (end < 0) {
                        verbatim = "\"\"\""
                        return
                    }
                    markSig('"')
                    i = end + 3
                }
                c == '"' || c == '\'' -> {
                    val end = findUnescaped(s, c, i + 1)
                    markSig(c)
                    i = if (end < 0) s.length else end + 1
                }
                c == '/' && lang == Lang.JS && regexAllowed() -> {
                    val end = regexEnd(s, i + 1)
                    if (end < 0) {
                        markSig('/')
                        i++
                    } else {
                        markSig('/')
                        i = end + 1
                    }
                }
                c == '{' || c == '(' || c == '[' -> {
                    val isSwitch = c == '{' && SWITCH.containsMatchIn(stmt)
                    stack.add(Frame(c, lineNo, isSwitch))
                    if (c == '{') stmt = StringBuilder() else stmt.append(c)
                    markSig(c)
                    i++
                }
                c == '}' || c == ')' || c == ']' -> {
                    if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                    if (c == '}') stmt = StringBuilder() else stmt.append(c)
                    markSig(c)
                    i++
                }
                c == ';' -> {
                    stmt = StringBuilder()
                    markSig(c)
                    i++
                }
                else -> {
                    if (!c.isWhitespace()) markSig(c)
                    stmt.append(c)
                    i++
                }
            }
        }
    }

    private fun markSig(c: Char) {
        if (c.isLetterOrDigit() || c == '_' || c == '$') {
            lastWord = if (lastSig.isLetterOrDigit() || lastSig == '_' || lastSig == '$') {
                lastWord + c
            } else {
                c.toString()
            }
        } else {
            lastWord = ""
        }
        lastSig = c
    }

    private fun regexAllowed(): Boolean {
        if (lastSig.isLetterOrDigit() || lastSig == '_' || lastSig == '$') {
            return lastWord in REGEX_KEYWORDS
        }
        return lastSig != ')' && lastSig != ']' && lastSig != '}' && lastSig != '"' &&
            lastSig != '\'' && lastSig != '`'
    }

    private fun regexEnd(s: String, from: Int): Int {
        var i = from
        var inClass = false
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                '[' -> inClass = true
                ']' -> inClass = false
                '/' -> if (!inClass) return if (i == from) -1 else i
            }
            i++
        }
        return -1
    }

    private fun findUnescaped(s: String, quote: Char, from: Int): Int {
        var i = from
        while (i < s.length) {
            if (s[i] == '\\') {
                i += 2
                continue
            }
            if (s[i] == quote) return i
            i++
        }
        return -1
    }

    /** Index just after the terminator of an open multi-line string, or -1. */
    private fun findVerbatimEnd(s: String, open: String): Int {
        return when {
            open == "`" -> findUnescaped(s, '`', 0).let { if (it < 0) -1 else it + 1 }
            open == "\"\"\"" -> s.indexOf("\"\"\"").let { if (it < 0) -1 else it + 3 }
            else -> {
                val id = open.removePrefix("<<<")
                val match = Regex("^\\s*" + Regex.escape(id) + "\\b").find(s)
                if (match == null) -1 else match.range.last + 1
            }
        }
    }

    // endregion

    private companion object {
        val HEREDOC = Regex("<<<\\s*[\"']?([A-Za-z_][A-Za-z0-9_]*)[\"']?")
        val SWITCH = Regex("\\bswitch\\b")
        val REGEX_KEYWORDS = setOf("return", "typeof", "case", "in", "of", "delete", "void", "throw")
    }
}
