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

internal enum class BladeState {
    /** Markup (or anything Blade leaves alone). */
    HTML,

    /** `{{ }}`, `{!! !!}`, `@php ... @endphp` or the arguments of a directive. */
    PHP,

    /** `{{-- --}}` */
    COMMENT,

    /** `@verbatim ... @endverbatim` or `@{{ ... }}` */
    VERBATIM,
}

/**
 * A Blade template rewritten as a PHP file: every echo, `@php` block and directive becomes a `<?php ... ?>`
 * block, so the regular [PhpProvider] can complete inside it. Blocks opened by directives (`@if`, `@foreach`...)
 * become real PHP blocks, which keeps the variables of `@foreach ($users as $user)` in scope.
 *
 * @property php the rewritten text
 * @property phpLine line of the cursor inside [php]
 * @property phpColumn column of the cursor inside [php]
 * @property lineBefore text of the current line before the cursor, as written by the user
 */
internal class BladeView(
    val state: BladeState,
    val php: String,
    val phpLine: Int,
    val phpColumn: Int,
    val lineBefore: String,
)

internal object BladeSource {

    private const val MAX_CHARS = 400_000
    private const val WINDOW_LINES = 2_500

    /** Directive arguments longer than this are treated as unterminated. */
    private const val MAX_ARGS_CHARS = 3_000
    private const val NO_QUOTE = '\u0000'

    /** CSS at-rules that look like directives and are left alone (same list as the grammar). */
    private val CSS_AT_RULES = setOf(
        "media", "supports", "import", "charset", "namespace", "page", "layer", "container", "property",
        "tailwind", "apply", "screen", "theme", "plugin", "source", "utility", "variant", "document",
        "viewport", "scope",
    )

    /** Directives that open a PHP block when they are closed by one of [CLOSERS] (or `@endif`). */
    private val BLOCK_OPENERS = setOf(
        "auth", "guest", "can", "cannot", "canany", "env", "production", "hasSection", "sectionMissing",
    )

    private val CLOSERS = setOf(
        "endif", "endunless", "endisset", "endempty", "endfor", "endforeach", "endforelse", "endwhile",
        "endswitch", "endauth", "endguest", "endcan", "endcannot", "endcanany", "endenv", "endproduction",
    )

    fun build(doc: DocView, line: Int, column: Int): BladeView {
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
        var lineBefore = ""
        for (i in from until to) {
            val text = doc.line(i)
            if (i == line) {
                val col = column.coerceIn(0, text.length)
                cursor = sb.length + col
                lineBefore = text.substring(0, col)
            }
            sb.append(text)
            if (i != to - 1) sb.append('\n')
        }
        return build(sb.toString(), cursor, lineBefore)
    }

    fun build(text: String, cursor: Int, lineBefore: String): BladeView {
        val t = Transformer(text, cursor.coerceIn(0, text.length))
        t.run()
        val php = t.out.toString()
        val at = t.outCursor.coerceIn(0, php.length)
        var line = 0
        var lineStart = 0
        for (i in 0 until at) {
            if (php[i] == '\n') {
                line++
                lineStart = i + 1
            }
        }
        return BladeView(t.state, php, line, at - lineStart, lineBefore)
    }

    private class Transformer(val s: String, val cursor: Int) {

        val out = StringBuilder(s.length + 64)
        var outCursor = -1
        var state = BladeState.HTML
        private var i = 0
        private val n = s.length

        fun run() {
            while (i < n) {
                if (i == cursor && outCursor < 0) outCursor = out.length
                val c = s[i]
                when {
                    c == '{' && s.startsWith("{{--", i) -> skipUntil(i, i + 4, "--}}", BladeState.COMMENT)
                    c == '{' && s.startsWith("{!!", i) -> echo(3, "!!}")
                    c == '{' && s.startsWith("{{", i) -> echo(2, "}}")
                    c == '@' -> directive()
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
            if (outCursor < 0) outCursor = out.length
        }

        // -----------------------------------------------------------------------------------------
        // pieces
        // -----------------------------------------------------------------------------------------

        /** Drops `[start, end of close token)`; a cursor strictly inside switches to [inside]. */
        private fun skipUntil(start: Int, from: Int, close: String, inside: BladeState) {
            val closeAt = s.indexOf(close, from)
            val end = if (closeAt < 0) n else closeAt + close.length
            if (cursor > start && (cursor < end || closeAt < 0)) {
                state = inside
                outCursor = out.length
            }
            i = end
        }

        private fun echo(openLength: Int, close: String) {
            val start = i + openLength
            var end = s.indexOf(close, start)
            val terminated = end >= 0
            if (!terminated) {
                val lineEnd = s.indexOf('\n', start)
                end = if (lineEnd < 0) n else lineEnd
                if (cursor < start || cursor > end) {
                    // A stray opening token: plain text.
                    out.append(s, i, start)
                    i = start
                    return
                }
            }
            out.append("<?php ")
            copyCode(start, end)
            out.append(" ?>")
            i = if (terminated) end + close.length else end
        }

        /** Copies `s[from, to)` and tracks the cursor; a cursor in `[from, to]` means PHP code. */
        private fun copyCode(from: Int, to: Int) {
            for (k in from until to) {
                if (k == cursor) outCursor = out.length
                out.append(s[k])
            }
            if (cursor in from..to) {
                if (cursor == to) outCursor = out.length
                state = BladeState.PHP
            }
        }

        private fun directive() {
            val at = i
            val prev = if (at > 0) s[at - 1] else ' '
            if (prev.isLetterOrDigit() || prev == '_' || prev == '@') {
                out.append('@')
                i++
                return
            }
            if (at + 1 < n && s[at + 1] == '@') {
                // `@@name` is an escaped `@name`.
                out.append("@@")
                i += 2
                return
            }
            if (s.startsWith("@{{", at)) {
                skipUntil(at, at + 3, "}}", BladeState.VERBATIM)
                return
            }
            var e = at + 1
            if (e >= n || !(s[e].isLetter() || s[e] == '_')) {
                out.append('@')
                i++
                return
            }
            while (e < n && (s[e].isLetterOrDigit() || s[e] == '_')) e++
            val name = s.substring(at + 1, e)
            if (name in CSS_AT_RULES) {
                out.append(s, at, e)
                i = e
                return
            }
            var j = e
            while (j < n && (s[j] == ' ' || s[j] == '\t')) j++
            val hasArgs = j < n && s[j] == '('

            if (name == "verbatim") {
                skipUntil(at, e, "@endverbatim", BladeState.VERBATIM)
                return
            }
            if (name == "php" && !hasArgs) {
                phpBlock(e)
                return
            }
            if (hasArgs) {
                val close = matchParen(j)
                val lineEnd = s.indexOf('\n', j).let { if (it < 0) n else it }
                val argsEnd = if (close >= 0) close else lineEnd
                val (pre, post) = wrapper(name)
                out.append("<?php ").append(pre)
                copyCode(j + 1, argsEnd)
                out.append(post).append(" ?>")
                i = if (close >= 0) close + 1 else argsEnd
            } else {
                val code = bare(name)
                if (code != null) out.append("<?php ").append(code).append(" ?>")
                i = e
            }
        }

        private fun phpBlock(from: Int) {
            val endAt = s.indexOf("@endphp", from)
            val end = if (endAt < 0) n else endAt
            if (endAt < 0 && cursor < from) {
                out.append(s, i, from)
                i = from
                return
            }
            out.append("<?php ")
            copyCode(from, end)
            out.append(" ?>")
            i = if (endAt < 0) n else endAt + "@endphp".length
        }

        /** Index of the `)` closing the `(` at [open] (strings are skipped), or -1. */
        private fun matchParen(open: Int): Int {
            var depth = 0
            var k = open
            var quote = NO_QUOTE
            val limit = minOf(n, open + MAX_ARGS_CHARS)
            while (k < limit) {
                val c = s[k]
                if (quote != NO_QUOTE) {
                    if (c == '\\') k++ else if (c == quote) quote = NO_QUOTE
                } else if (c == '\'' || c == '"') {
                    quote = c
                } else if (c == '(') {
                    depth++
                } else if (c == ')') {
                    depth--
                    if (depth == 0) return k
                }
                k++
            }
            return -1
        }

        /** PHP that surrounds the arguments of a directive. */
        private fun wrapper(name: String): Pair<String, String> = when (name) {
            "if" -> "if(" to "){"
            "elseif" -> "}elseif(" to "){"
            "unless" -> "if(!(" to ")){"
            "isset" -> "if(isset(" to ")){"
            "empty" -> "if(empty(" to ")){"
            "foreach", "forelse" -> "foreach(" to "){\$loop=null;"
            "for" -> "for(" to "){"
            "while" -> "while(" to "){"
            "switch" -> "switch(" to "){"
            "php" -> "" to ";"
            in BLOCK_OPENERS -> "if((" to ")){"
            else -> if (name.startsWith("else")) "}elseif((" to ")){" else "$name(" to ");"
        }

        /** PHP for a directive without arguments, or `null` when it has no PHP meaning. */
        private fun bare(name: String): String? = when {
            name == "else" || name.startsWith("else") -> "}else{"
            name == "empty" -> "}{"
            name in BLOCK_OPENERS -> "if(true){"
            name in CLOSERS -> "}"
            else -> null
        }
    }
}
