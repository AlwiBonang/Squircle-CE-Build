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

package com.blacksquircle.ui.feature.editor.ui.editor.view

import com.blacksquircle.ui.core.extensions.showToast
import com.blacksquircle.ui.feature.editor.data.model.LanguageScope
import com.blacksquircle.ui.feature.editor.ui.editor.completion.BladeCompletionContributor
import com.blacksquircle.ui.feature.editor.ui.editor.completion.EmmetCompletionContributor
import com.blacksquircle.ui.feature.editor.ui.editor.completion.EmmetContext
import com.blacksquircle.ui.feature.editor.ui.editor.completion.HtmlCompletionContributor
import com.blacksquircle.ui.feature.editor.ui.editor.completion.IdentifierCompletionContributor
import com.blacksquircle.ui.feature.editor.ui.editor.completion.LaravelCompletionContributor
import com.blacksquircle.ui.feature.editor.ui.editor.completion.PathCompletionContributor
import com.blacksquircle.ui.feature.editor.ui.editor.completion.PathContextDetector
import com.blacksquircle.ui.feature.editor.ui.editor.completion.PathSuggestSource
import com.blacksquircle.ui.feature.editor.ui.editor.completion.ProjectRoot
import com.blacksquircle.ui.feature.editor.ui.editor.completion.ProjectStyles
import com.blacksquircle.ui.feature.editor.ui.editor.completion.ScriptProviders
import com.blacksquircle.ui.feature.editor.ui.editor.completion.TailwindData
import com.blacksquircle.ui.feature.editor.ui.editor.format.CodeFormatter
import com.blacksquircle.ui.feature.editor.ui.editor.completion.VsCodeAutoCompletion
import com.blacksquircle.ui.feature.editor.ui.editor.completion.VsCodeCompletionContributor
import io.github.rosemoe.sora.lang.EmptyLanguage
import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.langs.textmate.CompletionContributor
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.SelectionMovement
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.getComponent

internal val Content.selectionStart: Int
    get() = cursor.left

internal val Content.selectionEnd: Int
    get() = cursor.right

internal fun CodeEditor.selectLine() {
    val line = cursor.rightLine
    val column = text.getColumnCount(line)
    setSelectionRegion(line, 0, line, column)
}

internal fun CodeEditor.deleteLine() {
    val line = cursor.rightLine
    val column = text.getColumnCount(line)
    text.delete(line, 0, line, column)
}

internal fun CodeEditor.toggleCase() {
    if (isTextSelected) {
        val left = cursor.left()
        val right = cursor.right()
        val replace = text.substring(left.index, right.index)
        if (replace.all(Char::isUpperCase)) {
            text.replace(left.index, right.index, replace.lowercase())
        } else {
            text.replace(left.index, right.index, replace.uppercase())
        }
        setSelectionRegion(left.line, left.column, right.line, right.column)
    }
}

internal enum class FormatResult { FORMATTED, UNCHANGED, UNSUPPORTED }

/**
 * Tidies the whole document (indentation, trailing spaces, blank lines) as one undoable
 * edit and keeps the caret next to the same code.
 */
internal fun Content.formatInPlace(language: String, useTabs: Boolean, tabSize: Int): FormatResult {
    if (!CodeFormatter.isSupported(language)) {
        return FormatResult.UNSUPPORTED
    }
    val oldText = toString()
    val indentUnit = if (useTabs) "\t" else " ".repeat(tabSize.coerceIn(1, 16))
    val newText = CodeFormatter.format(oldText, language, indentUnit)
        ?: return FormatResult.UNSUPPORTED
    if (newText == oldText) {
        return FormatResult.UNCHANGED
    }

    // Caret = "n-th non-whitespace character", which survives re-indentation.
    val caret = cursor.left.coerceIn(0, oldText.length)
    var significant = 0
    for (index in 0 until caret) {
        if (!oldText[index].isWhitespace()) significant++
    }
    var newCaret = 0
    if (significant > 0) {
        var seen = 0
        newCaret = newText.length
        for (index in newText.indices) {
            if (!newText[index].isWhitespace()) seen++
            if (seen == significant) {
                newCaret = index + 1
                break
            }
        }
    }

    replace(0, length, newText)
    val position = indexer.getCharPosition(newCaret.coerceIn(0, length))
    cursor.set(position.line, position.column)
    return FormatResult.FORMATTED
}

internal fun CodeEditor.formatCode(language: String, useTabs: Boolean, tabSize: Int): FormatResult {
    val result = text.formatInPlace(language, useTabs, tabSize)
    if (result == FormatResult.FORMATTED) {
        setSelection(cursor.leftLine, cursor.leftColumn)
    }
    return result
}

internal fun CodeEditor.previousWord() {
    moveOrExtendSelection(SelectionMovement.PREVIOUS_WORD_BOUNDARY, false)
}

internal fun CodeEditor.nextWord() {
    moveOrExtendSelection(SelectionMovement.NEXT_WORD_BOUNDARY, false)
}

/**
 * Moves the cursor one line up. While the completion popup is visible the same
 * button moves the highlighted suggestion instead.
 */
internal fun CodeEditor.moveUp() {
    val completion = getComponent<EditorAutoCompletion>()
    if (completion.isShowing) {
        completion.moveUp()
    } else {
        moveOrExtendSelection(SelectionMovement.UP, false)
    }
}

internal fun CodeEditor.moveDown() {
    val completion = getComponent<EditorAutoCompletion>()
    if (completion.isShowing) {
        completion.moveDown()
    } else {
        moveOrExtendSelection(SelectionMovement.DOWN, false)
    }
}

internal fun CodeEditor.startOfLine() {
    moveOrExtendSelection(SelectionMovement.LINE_START, false)
}

internal fun CodeEditor.endOfLine() {
    moveOrExtendSelection(SelectionMovement.LINE_END, false)
}

internal fun CodeEditor.createFromRegistry(
    language: String,
    codeCompletion: Boolean,
    autoIndentation: Boolean,
    autoClosePairs: Boolean,
    useTab: Boolean,
    tabSize: Int,
    pathCompletion: PathSuggestSource? = null,
    project: (() -> ProjectRoot?)? = null,
): Language {
    return try {
        (this as? com.blacksquircle.ui.feature.editor.ui.editor.view.CodeEditor)?.parameterHints?.resolver = null
        (getComponent<EditorAutoCompletion>() as? VsCodeAutoCompletion)?.extraTrigger =
            if (codeCompletion) completionTriggers(language) else null
        if (language == LanguageScope.TEXT) {
            return EmptyLanguage()
        }
        val editor = this
        TextMateLanguage.create(language, codeCompletion).apply {
            this.tabSize = tabSize
            newlineHandler.isEnabled = autoIndentation
            symbolPairs.setEnabled(autoClosePairs)
            useTab(useTab)

            val manualTrigger = {
                (editor.getComponent<EditorAutoCompletion>() as? VsCodeAutoCompletion)?.manualTrigger == true
            }
            val scriptProvider = ScriptProviders.create(editor.context, language, project)
            val languageCompletion = scriptProvider
                ?.let { provider -> VsCodeCompletionContributor(provider, manualTrigger) }

            // Parameter hints for a `(` typed by hand use the same data; Blade borrows PHP's.
            val hintProvider = scriptProvider?.takeIf { language != LanguageScope.CSS } ?: if (language == LanguageScope.BLADE) {
                ScriptProviders.create(editor.context, LanguageScope.PHP, project)
            } else {
                null
            }
            (editor as? com.blacksquircle.ui.feature.editor.ui.editor.view.CodeEditor)
                ?.parameterHints?.resolver = if (codeCompletion) hintProvider else null

            // Tags, attributes and their values inside markup; elsewhere the language completes as before.
            var completion: CompletionContributor? = languageCompletion
            if (codeCompletion && HtmlCompletionContributor.supports(language)) {
                completion = HtmlCompletionContributor.create(
                    scope = language,
                    next = completion ?: IdentifierCompletionContributor(this),
                    styles = ProjectStyles(project) { TailwindData.load(editor.context) },
                    // JavaScript inside `<script>` and event attributes of plain HTML files (CSS is built in).
                    js = if (language == LanguageScope.HTML) ScriptProviders.create(editor.context, LanguageScope.JAVASCRIPT, project) else null,
                    manualTrigger = manualTrigger,
                )
            }

            // Emmet abbreviations come first in HTML (and in the HTML parts of PHP files).
            if (codeCompletion && EmmetCompletionContributor.supports(language)) {
                completion = EmmetCompletionContributor.create(
                    scope = language,
                    manualTrigger = manualTrigger,
                    next = completion ?: IdentifierCompletionContributor(this),
                )
            }

            // Blade: directives and PHP inside `{{ }}`, `@php` and directive arguments, before Emmet can interfere.
            if (codeCompletion && BladeCompletionContributor.supports(language)) {
                completion = BladeCompletionContributor(
                    provider = ScriptProviders.createBlade(editor.context, project),
                    manualTrigger = manualTrigger,
                    next = completion ?: IdentifierCompletionContributor(this),
                )
            }

            // File paths are offered on top of whatever the language already completes.
            if (pathCompletion != null && codeCompletion && PathContextDetector.supports(language)) {
                completion = PathCompletionContributor(
                    scope = language,
                    paths = pathCompletion,
                    manualTrigger = manualTrigger,
                    next = completion ?: IdentifierCompletionContributor(this),
                )
            }

            // Laravel projects: route names, views, config keys and env variables inside `route('`, `view('`...
            if (project != null && codeCompletion &&
                (language == LanguageScope.PHP || language == LanguageScope.PHP_HTML || language == LanguageScope.BLADE)
            ) {
                completion = LaravelCompletionContributor(
                    project = project,
                    next = completion ?: IdentifierCompletionContributor(this),
                )
            }

            if (completion != null) {
                setCompletionContributor(completion)
            }
        }
    } catch (e: Exception) {
        context.showToast(text = "Couldn't load grammar from registry: ${e.message}")
        EmptyLanguage()
    }
}

private val EMMET_TRIGGER_CHARS = charArrayOf('!', ']', '}', ')')
/** `from pkg import ` and `from pkg import a, `: the names of the module are offered right away. */
private val PY_IMPORT_LINE = Regex("""^[ \t]*from[ \t]+[.\w]+[ \t]+import[ \t]+(?:[\w, \t]*,[ \t]*)?$""")
private val NAMESPACE_LINE = Regex("""(?:^|[\s;{}])(?:namespace|use)\s+(?:(?:function|const)\s+)?[\\\w]*\\$""")

/**
 * Characters Sora wouldn't request completion for (it only reacts to identifier characters) that still end
 * something worth completing: the `!` of Emmet's doctype, the end of `a[href]`, `{text}` or `(div>p)` (in plain HTML), and the `\`
 * inside a PHP `namespace` / `use` statement.
 */
private fun completionTriggers(language: String): ((String) -> Boolean)? {
    val emmet = EmmetCompletionContributor.supports(language)
    val php = language == LanguageScope.PHP || language == LanguageScope.PHP_HTML || language == LanguageScope.BLADE
    // In files that mix HTML and PHP, `)`, `}` and `]` are almost always PHP; only a lone `!` is Emmet there.
    val mixed = language == LanguageScope.PHP_HTML || language == LanguageScope.BLADE
    val python = language == LanguageScope.PYTHON
    if (!emmet && !php && !python) return null
    return { line ->
        val last = line.lastOrNull()
        val emmetTrigger = emmet && last != null && last in EMMET_TRIGGER_CHARS &&
            (if (mixed) line.trim() == "!" else EmmetContext.extract(line)?.let { EmmetContext.hasSyntax(it) } == true)
        emmetTrigger || (php && last == '\\' && NAMESPACE_LINE.containsMatchIn(line)) ||
            (python && last == ' ' && PY_IMPORT_LINE.containsMatchIn(line))
    }
}
