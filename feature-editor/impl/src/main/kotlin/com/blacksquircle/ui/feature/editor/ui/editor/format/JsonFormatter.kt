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
 * Pretty-prints JSON. Short arrays of primitives stay on one line.
 * Returns null when the text is not valid enough (comments, unbalanced brackets, ...),
 * the caller then falls back to plain re-indentation.
 */
internal object JsonFormatter {

    private const val MAX_INLINE_WIDTH = 80

    fun format(source: String, unit: String): String? {
        val s = source.trim()
        if (s.isEmpty()) return null
        val out = StringBuilder()
        var depth = 0
        var i = 0
        val closers = ArrayList<Char>()
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c == '"' -> {
                    val end = stringEnd(s, i) ?: return null
                    out.append(s, i, end + 1)
                    i = end + 1
                }
                c == '/' -> return null
                c == '{' || c == '[' -> {
                    val close = if (c == '{') '}' else ']'
                    val next = nextSignificant(s, i + 1)
                    if (next < s.length && s[next] == close) {
                        out.append(c).append(close)
                        i = next + 1
                    } else {
                        val inline = if (c == '[') inlineArray(s, i, out.currentColumn()) else null
                        if (inline != null) {
                            out.append(inline.first)
                            i = inline.second
                        } else {
                            closers.add(close)
                            depth++
                            out.append(c).append('\n').append(unit.repeat(depth))
                            i++
                        }
                    }
                }
                c == '}' || c == ']' -> {
                    if (closers.isEmpty() || closers.removeAt(closers.size - 1) != c) return null
                    depth--
                    out.append('\n').append(unit.repeat(depth)).append(c)
                    i++
                }
                c == ',' -> {
                    out.append(",\n").append(unit.repeat(depth))
                    i++
                }
                c == ':' -> {
                    out.append(": ")
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        if (closers.isNotEmpty()) return null
        return out.append('\n').toString()
    }

    private fun StringBuilder.currentColumn(): Int {
        return length - lastIndexOf("\n") - 1
    }

    private fun nextSignificant(s: String, from: Int): Int {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    /** Index of the closing quote of the string starting at [start], or null. */
    private fun stringEnd(s: String, start: Int): Int? {
        var i = start + 1
        while (i < s.length) {
            when (s[i]) {
                '\\' -> i++
                '"' -> return i
                '\n' -> return null
            }
            i++
        }
        return null
    }

    /** `[1, 2, "a"]` as one line, when it holds no nested containers and fits. */
    private fun inlineArray(s: String, start: Int, column: Int): Pair<String, Int>? {
        val sb = StringBuilder("[")
        var i = start + 1
        var needSpace = false
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                c == '"' -> {
                    val end = stringEnd(s, i) ?: return null
                    if (needSpace) sb.append(' ')
                    needSpace = false
                    sb.append(s, i, end + 1)
                    i = end + 1
                }
                c == ',' -> {
                    sb.append(',')
                    needSpace = true
                    i++
                }
                c == ']' -> {
                    sb.append(']')
                    val result = sb.toString()
                    return if (column + result.length <= MAX_INLINE_WIDTH) result to i + 1 else null
                }
                c == '{' || c == '[' || c == '}' || c == ':' || c == '/' -> return null
                else -> {
                    if (needSpace) sb.append(' ')
                    needSpace = false
                    sb.append(c)
                    i++
                }
            }
            if (sb.length > MAX_INLINE_WIDTH) return null
        }
        return null
    }
}
