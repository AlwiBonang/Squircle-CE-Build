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

import io.github.rosemoe.sora.lang.completion.CompletionItem
import io.github.rosemoe.sora.lang.completion.CompletionItemKind
import io.github.rosemoe.sora.lang.completion.snippet.parser.CodeSnippetParser
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.getComponent

/**
 * Completion item that carries the [Suggestion] it was created from.
 *
 * Accepting an item replaces the [prefixLength] characters in front of the cursor, either with plain
 * text or - for snippets - through Sora's snippet controller (tab stops, placeholders, `$0`).
 */
internal class VsCodeCompletionItem(
    source: Suggestion,
    prefixLength: Int,
    private val enrichOnDemand: Boolean = false,
) : CompletionItem(source.label) {

    /**
     * The suggestion as it is inserted. With [enrichOnDemand] the snippet form of callables is built the first
     * time it is needed (row rendering, docs pane, accepting), not for every candidate of every request.
     * Enriching only changes how the text is inserted, never label, sort/filter text, kind or detail.
     */
    val suggestion: Suggestion by lazy(LazyThreadSafetyMode.NONE) {
        if (enrichOnDemand) SnippetCompletionFactory.enrich(source) else source
    }

    init {
        this.prefixLength = prefixLength
        this.sortText = source.sortText
        this.filterText = source.filterText
        this.deprecated = source.deprecated
        this.kind = source.kind.toSora()
        this.desc = source.detail
    }

    override fun performCompletion(editor: CodeEditor, text: Content, line: Int, column: Int) {
        val start = (column - prefixLength).coerceAtLeast(0)
        val separator = suggestion.pathSeparator
        if (separator != null) {
            completePath(editor, text, line, start, column, separator)
            return
        }
        if (!suggestion.isSnippet) {
            text.replace(line, start, line, column, suggestion.insertText)
            if (suggestion.retrigger) {
                // `App\` of a PHP namespace: Sora hides the popup after this call, so ask again for the next level.
                editor.postDelayedInLifecycle({
                    editor.getComponent<EditorAutoCompletion>().requireCompletion()
                }, RETRIGGER_DELAY_MS)
            }
            return
        }

        val snippetText = adaptIndentation(editor, text, line, suggestion.insertText)
        val snippet = try {
            CodeSnippetParser.parse(snippetText)
        } catch (e: Exception) {
            null
        }
        if (snippet == null) {
            text.replace(line, start, line, column, SuggestFactory.snippetPreview(suggestion.insertText))
            return
        }
        val index = text.getCharIndex(line, column)
        val startIndex = index - (column - start)
        val selected = text.subSequence(startIndex, index).toString()
        text.delete(startIndex, index)
        editor.snippetController.startSnippet(startIndex, snippet, selected)
        showParameterHints(editor)
    }

    /** Callable suggestions end up with the caret between `(` and `)`: show their parameters there. */
    private fun showParameterHints(editor: CodeEditor) {
        if (suggestion.kind !in HINT_KINDS) return
        val hints = (editor as? com.blacksquircle.ui.feature.editor.ui.editor.view.CodeEditor)?.parameterHints ?: return
        // Let the snippet controller finish placing the caret first.
        editor.post { hints.show(suggestion.detail ?: suggestion.labelDetail) }
    }

    /**
     * Path items replace the whole segment under the cursor (not just what was typed), so completing in the middle
     * of a path doesn't leave the old tail behind, and a directory swallows the separator that already follows it.
     * Directories reopen the list so the user can keep walking down the tree.
     */
    private fun completePath(editor: CodeEditor, text: Content, line: Int, start: Int, column: Int, separator: Char) {
        val end = PathEdit.replacementEnd(text.getLineString(line), column, separator, suggestion.retrigger)
        val insert = suggestion.insertText
        text.replace(line, start, line, end, insert)
        if (end > column) {
            editor.setSelection(line, start + insert.length)
        }
        if (suggestion.retrigger) {
            // Sora hides the popup right after this call returns; ask again once it has.
            editor.postDelayedInLifecycle({
                editor.getComponent<EditorAutoCompletion>().requireCompletion()
            }, RETRIGGER_DELAY_MS)
        }
    }

    /** Continuation lines of a snippet follow the indentation of the line it is inserted on. */
    private fun adaptIndentation(editor: CodeEditor, text: Content, line: Int, body: String): String {
        val current = text.getLineString(line)
        val indent = current.takeWhile { it == ' ' || it == '\t' }
        val unit = if (editor.editorLanguage.useTab()) "\t" else " ".repeat(editor.tabWidth)
        return body.replace("\t", unit).replace("\n", "\n$indent")
    }

    private companion object {
        /** Longer than Sora's `cancelCompletionNs` (70 ms), or the request would be dropped as a duplicate. */
        const val RETRIGGER_DELAY_MS = 100L

        val HINT_KINDS = setOf(SuggestKind.FUNCTION, SuggestKind.METHOD, SuggestKind.CONSTRUCTOR)
    }
}

internal fun SuggestKind.toSora(): CompletionItemKind = when (this) {
    SuggestKind.TEXT -> CompletionItemKind.Text
    SuggestKind.METHOD -> CompletionItemKind.Method
    SuggestKind.FUNCTION -> CompletionItemKind.Function
    SuggestKind.CONSTRUCTOR -> CompletionItemKind.Constructor
    SuggestKind.FIELD -> CompletionItemKind.Field
    SuggestKind.VARIABLE -> CompletionItemKind.Variable
    SuggestKind.CLASS -> CompletionItemKind.Class
    SuggestKind.STRUCT -> CompletionItemKind.Struct
    SuggestKind.INTERFACE -> CompletionItemKind.Interface
    SuggestKind.MODULE -> CompletionItemKind.Module
    SuggestKind.PROPERTY -> CompletionItemKind.Property
    SuggestKind.EVENT -> CompletionItemKind.Event
    SuggestKind.OPERATOR -> CompletionItemKind.Operator
    SuggestKind.UNIT -> CompletionItemKind.Unit
    SuggestKind.VALUE -> CompletionItemKind.Value
    SuggestKind.CONSTANT -> CompletionItemKind.Constant
    SuggestKind.ENUM -> CompletionItemKind.Enum
    SuggestKind.ENUM_MEMBER -> CompletionItemKind.EnumMember
    SuggestKind.KEYWORD -> CompletionItemKind.Keyword
    SuggestKind.SNIPPET -> CompletionItemKind.Snippet
    SuggestKind.COLOR -> CompletionItemKind.Color
    SuggestKind.FILE -> CompletionItemKind.File
    SuggestKind.REFERENCE -> CompletionItemKind.Reference
    SuggestKind.FOLDER -> CompletionItemKind.Folder
    SuggestKind.TYPE_PARAMETER -> CompletionItemKind.TypeParameter
    SuggestKind.FILE_CODE,
    SuggestKind.FILE_MEDIA,
    SuggestKind.FILE_PDF,
    SuggestKind.FILE_ZIP,
    SuggestKind.FILE_BINARY -> CompletionItemKind.File
}

/** Used to draw icons for items that were not produced by this package (other languages). */
internal fun CompletionItemKind?.toSuggestKind(): SuggestKind = when (this) {
    null -> SuggestKind.TEXT
    CompletionItemKind.Identifier -> SuggestKind.VARIABLE
    CompletionItemKind.Text -> SuggestKind.TEXT
    CompletionItemKind.Method -> SuggestKind.METHOD
    CompletionItemKind.Function -> SuggestKind.FUNCTION
    CompletionItemKind.Constructor -> SuggestKind.CONSTRUCTOR
    CompletionItemKind.Field -> SuggestKind.FIELD
    CompletionItemKind.Variable -> SuggestKind.VARIABLE
    CompletionItemKind.Class -> SuggestKind.CLASS
    CompletionItemKind.Interface -> SuggestKind.INTERFACE
    CompletionItemKind.Module -> SuggestKind.MODULE
    CompletionItemKind.Property -> SuggestKind.PROPERTY
    CompletionItemKind.Unit -> SuggestKind.UNIT
    CompletionItemKind.Value -> SuggestKind.VALUE
    CompletionItemKind.Enum -> SuggestKind.ENUM
    CompletionItemKind.Keyword -> SuggestKind.KEYWORD
    CompletionItemKind.Snippet -> SuggestKind.SNIPPET
    CompletionItemKind.Color -> SuggestKind.COLOR
    CompletionItemKind.Reference -> SuggestKind.REFERENCE
    CompletionItemKind.File -> SuggestKind.FILE
    CompletionItemKind.Folder -> SuggestKind.FOLDER
    CompletionItemKind.EnumMember -> SuggestKind.ENUM_MEMBER
    CompletionItemKind.Constant -> SuggestKind.CONSTANT
    CompletionItemKind.Struct -> SuggestKind.STRUCT
    CompletionItemKind.Event -> SuggestKind.EVENT
    CompletionItemKind.Operator -> SuggestKind.OPERATOR
    CompletionItemKind.TypeParameter -> SuggestKind.TYPE_PARAMETER
    CompletionItemKind.User -> SuggestKind.VARIABLE
    CompletionItemKind.Issue -> SuggestKind.TEXT
}
