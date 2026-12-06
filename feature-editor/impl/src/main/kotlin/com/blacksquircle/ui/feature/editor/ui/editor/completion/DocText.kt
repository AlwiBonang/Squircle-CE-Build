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

internal enum class Syntax { JS, PHP, PYTHON }

internal enum class LexState { CODE, COMMENT, STRING, HTML }

/** Minimal read-only view over the edited document (adapter for Sora's `ContentReference`). */
internal interface DocView {
    val lineCount: Int
    fun line(index: Int): String
}

internal class ListDocView(private val lines: List<String>) : DocView {
    constructor(text: String) : this(text.split('\n'))

    override val lineCount: Int get() = lines.size
    override fun line(index: Int): String = lines[index]
}

/**
 * Snapshot of the document around the cursor.
 *
 * [raw] is the original text, [code] is the same text where comments, string contents and
 * (for PHP) inline HTML are replaced with spaces. Both have identical offsets, which lets
 * the providers run simple regular expressions on [code] without tripping over text in strings.
 */
internal class DocText(
    val raw: String,
    val code: String,
    /** Offset of the cursor inside [raw] / [code]. */
    val cursor: Int,
    val state: LexState,
) {

    /** Text of the current line before the cursor (raw). */
    val rawLineBefore: String
        get() = raw.substring(lineStartOf(cursor), cursor)

    /** Text of the current line before the cursor (masked). */
    val codeLineBefore: String
        get() = code.substring(lineStartOf(cursor), cursor)

    fun lineStartOf(offset: Int): Int {
        var i = offset
        while (i > 0 && raw[i - 1] != '\n') i--
        return i
    }

    companion object {

        private const val MAX_CHARS = 400_000
        private const val WINDOW_LINES = 2_500

        fun build(doc: DocView, line: Int, column: Int, syntax: Syntax): DocText {
            val total = doc.lineCount
            var from = 0
            var to = total
            var approxSize = 0L
            for (i in 0 until total) {
                approxSize += doc.line(i).length + 1
                if (approxSize > MAX_CHARS) break
            }
            if (approxSize > MAX_CHARS) {
                from = maxOf(0, line - WINDOW_LINES)
                to = minOf(total, line + WINDOW_LINES)
            }
            val sb = StringBuilder()
            var cursor = 0
            for (i in from until to) {
                if (i == line) cursor = sb.length + column.coerceIn(0, doc.line(i).length)
                sb.append(doc.line(i))
                if (i != to - 1) sb.append('\n')
            }
            val raw = sb.toString()
            val result = LexicalScanner.scan(raw, syntax, cursor, startInCode = from > 0)
            return DocText(raw, String(result.masked), cursor, result.cursorState)
        }

        fun build(text: String, line: Int, column: Int, syntax: Syntax): DocText {
            return build(ListDocView(text), line, column, syntax)
        }
    }
}

internal class ScanResult(val masked: CharArray, val cursorState: LexState)

internal object LexicalScanner {

    private const val CODE = 0
    private const val LINE_COMMENT = 1
    private const val BLOCK_COMMENT = 2
    private const val STR = 3
    private const val TEMPLATE = 4
    private const val REGEX = 5
    private const val HTML = 6
    private const val HEREDOC = 7

    fun scan(src: String, syntax: Syntax, cursor: Int, startInCode: Boolean = false): ScanResult {
        return when (syntax) {
            Syntax.JS -> scanJs(src, cursor)
            Syntax.PHP -> scanPhp(src, cursor, startInCode)
            Syntax.PYTHON -> scanPython(src, cursor)
        }
    }

    /**
     * Python: `#` comments, single line strings and triple quoted strings (also with `r`/`b`/`f`/`u`
     * prefixes). Delimiters stay in the masked text, contents (and string prefixes) become spaces.
     */
    private fun scanPython(s: String, cursor: Int): ScanResult {
        val n = s.length
        val out = s.toCharArray()
        var mode = CODE
        var quote = ' '
        var triple = false
        var cursorState = LexState.CODE
        var i = 0
        while (i < n) {
            if (i == cursor) cursorState = stateOf(mode)
            val c = s[i]
            when (mode) {
                CODE -> when {
                    c == '#' -> {
                        mode = LINE_COMMENT; out[i] = ' '
                    }
                    c == '\'' || c == '"' -> {
                        // string prefix (r, b, f, u, rb, ...) directly before the quote
                        var p = i
                        while (p > 0 && i - p < 2 && s[p - 1] in "rRbBfFuU") p--
                        if (p < i && !(p > 0 && (s[p - 1] == '_' || s[p - 1].isLetterOrDigit()))) {
                            for (k in p until i) out[k] = ' '
                        }
                        quote = c
                        triple = i + 2 < n && s[i + 1] == c && s[i + 2] == c
                        mode = STR
                        if (triple) {
                            if (i + 1 == cursor || i + 2 == cursor) cursorState = LexState.STRING
                            i += 2
                        }
                    }
                }
                LINE_COMMENT -> if (c == '\n') mode = CODE else out[i] = ' '
                STR -> when {
                    c == '\\' -> {
                        out[i] = ' '
                        if (i + 1 < n && s[i + 1] != '\n') out[i + 1] = ' '
                        i++
                    }
                    triple && c == quote && i + 2 < n && s[i + 1] == quote && s[i + 2] == quote -> {
                        if (i + 1 == cursor || i + 2 == cursor) cursorState = LexState.STRING
                        i += 2
                        mode = CODE
                    }
                    !triple && c == quote -> mode = CODE
                    !triple && c == '\n' -> mode = CODE
                    c != '\n' -> out[i] = ' '
                }
            }
            i++
        }
        if (cursor >= n) cursorState = stateOf(mode)
        return ScanResult(out, cursorState)
    }

    private fun stateOf(mode: Int): LexState = when (mode) {
        CODE -> LexState.CODE
        LINE_COMMENT, BLOCK_COMMENT -> LexState.COMMENT
        HTML -> LexState.HTML
        else -> LexState.STRING
    }

    private fun blank(out: CharArray, src: String, from: Int, to: Int) {
        for (k in from until minOf(to, src.length)) {
            if (src[k] != '\n') out[k] = ' '
        }
    }

    private fun scanJs(s: String, cursor: Int): ScanResult {
        val n = s.length
        val out = s.toCharArray()
        var mode = CODE
        var quote = ' '
        var braceDepth = 0
        val tplStack = ArrayList<Int>()
        var prev = '\u0000'
        var cursorState = LexState.CODE
        var i = 0
        while (i < n) {
            if (i == cursor) cursorState = stateOf(mode)
            val c = s[i]
            val next = if (i + 1 < n) s[i + 1] else '\u0000'
            when (mode) {
                CODE -> {
                    when {
                        c == '/' && next == '/' -> {
                            mode = LINE_COMMENT; out[i] = ' '; out[i + 1] = ' '; i++
                        }
                        c == '/' && next == '*' -> {
                            mode = BLOCK_COMMENT; out[i] = ' '; out[i + 1] = ' '; i++
                        }
                        c == '\'' || c == '"' -> {
                            mode = STR; quote = c; prev = c
                        }
                        c == '`' -> {
                            mode = TEMPLATE; prev = c
                        }
                        c == '/' && regexAllowed(prev) -> {
                            mode = REGEX; out[i] = ' '
                        }
                        c == '{' -> {
                            braceDepth++; prev = c
                        }
                        c == '}' -> {
                            if (tplStack.isNotEmpty() && braceDepth - 1 == tplStack[tplStack.size - 1]) {
                                tplStack.removeAt(tplStack.size - 1)
                                braceDepth--
                                mode = TEMPLATE
                                out[i] = ' '
                            } else {
                                braceDepth--
                                prev = c
                            }
                        }
                        !c.isWhitespace() -> prev = c
                    }
                }
                LINE_COMMENT -> if (c == '\n') mode = CODE else out[i] = ' '
                BLOCK_COMMENT -> {
                    if (c == '*' && next == '/') {
                        out[i] = ' '; out[i + 1] = ' '; i++; mode = CODE
                    } else if (c != '\n') out[i] = ' '
                }
                STR -> when {
                    c == '\\' -> {
                        out[i] = ' '
                        if (i + 1 < n && s[i + 1] != '\n') out[i + 1] = ' '
                        i++
                    }
                    c == quote -> mode = CODE
                    c == '\n' -> mode = CODE
                    else -> out[i] = ' '
                }
                TEMPLATE -> when {
                    c == '\\' -> {
                        out[i] = ' '
                        if (i + 1 < n && s[i + 1] != '\n') out[i + 1] = ' '
                        i++
                    }
                    c == '`' -> mode = CODE
                    c == '$' && next == '{' -> {
                        out[i] = ' '; out[i + 1] = ' '
                        tplStack.add(braceDepth)
                        braceDepth++
                        mode = CODE
                        i++
                    }
                    c != '\n' -> out[i] = ' '
                }
                REGEX -> when {
                    c == '\\' -> {
                        out[i] = ' '
                        if (i + 1 < n && s[i + 1] != '\n') out[i + 1] = ' '
                        i++
                    }
                    c == '/' -> {
                        out[i] = ' '; mode = CODE; prev = ')'
                    }
                    c == '\n' -> mode = CODE
                    else -> out[i] = ' '
                }
            }
            i++
        }
        if (cursor >= n) cursorState = stateOf(mode)
        return ScanResult(out, cursorState)
    }

    private fun regexAllowed(prev: Char): Boolean {
        return prev == '\u0000' || prev in "(,=:[!&|?{};+-*%<>~^"
    }

    private fun scanPhp(s: String, cursor: Int, startInCode: Boolean): ScanResult {
        val n = s.length
        val out = s.toCharArray()
        var mode = if (startInCode) CODE else HTML
        var quote = ' '
        var heredocLabel = ""
        var heredocNow = false
        var cursorState = LexState.CODE
        var i = 0
        if (mode == HTML) blank(out, s, 0, 0)
        while (i < n) {
            if (i == cursor) cursorState = stateOf(mode)
            val c = s[i]
            val next = if (i + 1 < n) s[i + 1] else '\u0000'
            when (mode) {
                HTML -> {
                    if (c == '<' && next == '?') {
                        var j = i + 2
                        if (s.regionMatches(j, "php", 0, 3, ignoreCase = true)) j += 3
                        else if (j < n && s[j] == '=') j += 1
                        mode = CODE
                        blank(out, s, i, j)
                        i = j - 1
                    } else if (c != '\n') {
                        out[i] = ' '
                    }
                }
                CODE -> {
                    when {
                        c == '?' && next == '>' -> {
                            out[i] = ' '; out[i + 1] = ' '; mode = HTML; i++
                        }
                        c == '/' && next == '/' -> {
                            mode = LINE_COMMENT; out[i] = ' '; out[i + 1] = ' '; i++
                        }
                        c == '#' && next != '[' -> {
                            mode = LINE_COMMENT; out[i] = ' '
                        }
                        c == '/' && next == '*' -> {
                            mode = BLOCK_COMMENT; out[i] = ' '; out[i + 1] = ' '; i++
                        }
                        c == '\'' || c == '"' -> {
                            mode = STR; quote = c
                        }
                        c == '<' && s.startsWith("<<<", i) -> {
                            var j = i + 3
                            while (j < n && (s[j] == ' ' || s[j] == '\t')) j++
                            val q = if (j < n && (s[j] == '\'' || s[j] == '"')) s[j] else '\u0000'
                            if (q != '\u0000') j++
                            val start = j
                            while (j < n && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                            if (j > start) {
                                heredocLabel = s.substring(start, j)
                                if (q != '\u0000' && j < n && s[j] == q) j++
                                blank(out, s, i, j)
                                mode = HEREDOC
                                heredocNow = true
                                i = j - 1
                            }
                        }
                    }
                }
                LINE_COMMENT -> {
                    if (c == '\n') mode = CODE
                    else if (c == '?' && next == '>') {
                        out[i] = ' '; out[i + 1] = ' '; mode = HTML; i++
                    } else out[i] = ' '
                }
                BLOCK_COMMENT -> {
                    if (c == '*' && next == '/') {
                        out[i] = ' '; out[i + 1] = ' '; i++; mode = CODE
                    } else if (c != '\n') out[i] = ' '
                }
                STR -> when {
                    c == '\\' -> {
                        out[i] = ' '
                        if (i + 1 < n && s[i + 1] != '\n') out[i + 1] = ' '
                        i++
                    }
                    c == quote -> mode = CODE
                    c != '\n' -> out[i] = ' '
                }
                HEREDOC -> {
                    // the body starts on the next line; a closing label may be indented
                    if (heredocNow) {
                        if (c == '\n') heredocNow = false
                        else out[i] = ' '
                    } else {
                        val lineStart = i == 0 || s[i - 1] == '\n'
                        if (lineStart) {
                            var j = i
                            while (j < n && (s[j] == ' ' || s[j] == '\t')) j++
                            if (s.startsWith(heredocLabel, j) &&
                                (j + heredocLabel.length >= n ||
                                    !(s[j + heredocLabel.length].isLetterOrDigit() || s[j + heredocLabel.length] == '_'))
                            ) {
                                blank(out, s, i, j + heredocLabel.length)
                                i = j + heredocLabel.length - 1
                                mode = CODE
                            } else if (c != '\n') out[i] = ' '
                        } else if (c != '\n') out[i] = ' '
                    }
                }
            }
            i++
        }
        if (cursor >= n) cursorState = stateOf(mode)
        return ScanResult(out, cursorState)
    }
}

/** Small helpers shared by the language providers. All of them expect *masked* code. */
internal object Scan {

    fun isIdentChar(c: Char): Boolean = c == '_' || c == '$' || c.isLetterOrDigit()

    fun isIdentStart(c: Char): Boolean = c == '_' || c == '$' || c.isLetter()

    /** True when every char of [pattern] occurs in [word] in order (case-insensitive). */
    fun isSubsequence(pattern: String, word: String): Boolean {
        var p = 0
        for (c in word) {
            if (p < pattern.length && c.equals(pattern[p], ignoreCase = true)) p++
        }
        return p == pattern.length
    }

    /** Index of the bracket matching the one at [open], or -1. */
    fun findMatching(code: String, open: Int, limit: Int = code.length): Int {
        if (open < 0 || open >= code.length) return -1
        val o = code[open]
        val cl = when (o) {
            '(' -> ')'
            '[' -> ']'
            '{' -> '}'
            else -> return -1
        }
        var depth = 0
        var i = open
        val end = minOf(limit, code.length)
        while (i < end) {
            val c = code[i]
            if (c == o) depth++
            else if (c == cl) {
                depth--
                if (depth == 0) return i
            }
            i++
        }
        return -1
    }

    /** Offsets of the `{` that are still open at [offset]. */
    fun openBraces(code: String, offset: Int): List<Int> {
        val stack = ArrayList<Int>()
        for (i in 0 until minOf(offset, code.length)) {
            val c = code[i]
            if (c == '{') stack.add(i)
            else if (c == '}' && stack.isNotEmpty()) stack.removeAt(stack.size - 1)
        }
        return stack
    }

    /**
     * Copy of `code[start, end)` where everything nested deeper than the top level is blanked out,
     * so that regexes only see the members declared directly in a class/object body.
     */
    fun topLevelOnly(code: String, start: Int, end: Int): String {
        val sb = StringBuilder(end - start)
        var depth = 0
        for (i in start until minOf(end, code.length)) {
            val c = code[i]
            when {
                c == '{' -> {
                    sb.append(if (depth == 0) c else ' '); depth++
                }
                c == '}' -> {
                    depth--; sb.append(if (depth == 0) c else ' ')
                    if (depth < 0) depth = 0
                }
                c == '\n' -> sb.append(c)
                depth > 0 -> sb.append(' ')
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Reads an expression starting at [start] until `;`, `,` or a newline at nesting level 0. */
    fun readExpression(code: String, start: Int, maxLen: Int = 400): String {
        var i = start
        while (i < code.length && (code[i] == ' ' || code[i] == '\t')) i++
        val begin = i
        var depth = 0
        while (i < code.length && i - begin < maxLen) {
            val c = code[i]
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') {
                if (depth == 0) break
                depth--
            } else if (depth == 0 && (c == ';' || c == ',')) break
            else if (depth == 0 && c == '\n') {
                // continue a method chain written on the next line
                var j = i + 1
                while (j < code.length && code[j].isWhitespace()) j++
                if (j < code.length && (code[j] == '.' || (code[j] == '-' && code.startsWith("->", j)))) {
                    i = j
                    continue
                }
                break
            }
            i++
        }
        return code.substring(begin, i).trim()
    }

    /** Splits a parameter list at top-level commas. */
    fun splitTopLevel(text: String): List<String> {
        val parts = ArrayList<String>()
        var depth = 0
        var last = 0
        for (i in text.indices) {
            when (text[i]) {
                '(', '[', '{', '<' -> depth++
                ')', ']', '}', '>' -> if (depth > 0) depth--
                ',' -> if (depth == 0) {
                    parts.add(text.substring(last, i)); last = i + 1
                }
            }
        }
        if (last < text.length) parts.add(text.substring(last))
        return parts.map { it.trim() }.filter { it.isNotEmpty() }
    }
}
