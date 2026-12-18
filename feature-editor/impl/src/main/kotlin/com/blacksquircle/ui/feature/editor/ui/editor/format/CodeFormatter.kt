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

import com.blacksquircle.ui.feature.editor.data.model.LanguageScope

/**
 * Offline, dependency-free code tidier. It never rewrites code, it only fixes
 * whitespace: indentation, trailing spaces, blank-line runs and the final newline.
 * Python, YAML, Makefile and similar whitespace-sensitive languages are not supported.
 */
internal object CodeFormatter {

    private val braceLanguages = setOf(
        LanguageScope.JAVASCRIPT, LanguageScope.TYPESCRIPT, LanguageScope.JAVA,
        LanguageScope.KOTLIN, LanguageScope.C, LanguageScope.CPP, LanguageScope.CSHARP,
        LanguageScope.DART, LanguageScope.GO, LanguageScope.GROOVY, LanguageScope.RUST,
        LanguageScope.ZIG, LanguageScope.PHP, LanguageScope.CSS,
    )
    private val markupLanguages = setOf(
        LanguageScope.HTML, LanguageScope.PHP_HTML, LanguageScope.BLADE,
        LanguageScope.XML, LanguageScope.VUE,
    )

    fun isSupported(language: String): Boolean {
        return language == LanguageScope.JSON ||
            language in braceLanguages ||
            language in markupLanguages
    }

    /** Returns the tidied text, or null when [language] is not supported. */
    fun format(source: String, language: String, indentUnit: String): String? {
        val text = source.replace("\r\n", "\n").replace('\r', '\n')
        val lines: List<FormattedLine> = when (language) {
            LanguageScope.JSON -> {
                val json = JsonFormatter.format(text, indentUnit)
                if (json != null) {
                    return json
                }
                BraceIndenter(BraceIndenter.Lang.JS, indentUnit).formatAll(text.lines())
            }
            in markupLanguages -> MarkupIndenter(
                unit = indentUnit,
                xml = language == LanguageScope.XML,
                php = language != LanguageScope.XML && language != LanguageScope.VUE,
                blade = language == LanguageScope.BLADE,
                mustache = language == LanguageScope.BLADE || language == LanguageScope.VUE,
            ).formatAll(text.lines())
            LanguageScope.CSS -> BraceIndenter(BraceIndenter.Lang.CSS, indentUnit)
                .formatAll(text.lines())
            LanguageScope.PHP -> BraceIndenter(BraceIndenter.Lang.PHP, indentUnit)
                .formatAll(text.lines())
            LanguageScope.JAVASCRIPT, LanguageScope.TYPESCRIPT -> {
                BraceIndenter(BraceIndenter.Lang.JS, indentUnit).formatAll(text.lines())
            }
            in braceLanguages -> BraceIndenter(BraceIndenter.Lang.C_LIKE, indentUnit)
                .formatAll(text.lines())
            else -> return null
        }
        return finish(lines)
    }

    /** Collapses blank-line runs, trims trailing spaces and guarantees one final newline. */
    fun finish(lines: List<FormattedLine>): String {
        val out = StringBuilder()
        var blankRun = 0
        var started = false
        for (line in lines) {
            val isBlank = !line.keep && line.text.isBlank()
            if (isBlank) {
                blankRun++
                continue
            }
            if (started && blankRun > 0) {
                out.append('\n')
            }
            blankRun = 0
            started = true
            out.append(if (line.keep) line.text else line.text.trimEnd()).append('\n')
        }
        return out.toString()
    }
}

/** [keep] marks lines whose content is significant (template strings, <pre>, heredocs). */
internal class FormattedLine(val text: String, val keep: Boolean = false)
