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

/**
 * Completion item that carries the [Suggestion] it was created from.
 *
 * Accepting an item replaces the [prefixLength] characters in front of the cursor, either with plain
 * text or - for snippets - through Sora's snippet controller (tab stops, placeholders, `$0`).
 */
internal class VsCodeCompletionItem(
    val suggestion: Suggestion,
    prefixLength: Int,
) : CompletionItem(suggestion.label) {

    init {
        this.prefixLength = prefixLength
        this.sortText = suggestion.sortText
        this.filterText = suggestion.filterText
        this.deprecated = suggestion.deprecated
        this.kind = suggestion.kind.toSora()
        this.desc = suggestion.detail
    }

    override fun performCompletion(editor: CodeEditor, text: Content, line: Int, column: Int) {
        val start = (column - prefixLength).coerceAtLeast(0)
        if (!suggestion.isSnippet) {
            text.replace(line, start, line, column, suggestion.insertText)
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
    }

    /** Continuation lines of a snippet follow the indentation of the line it is inserted on. */
    private fun adaptIndentation(editor: CodeEditor, text: Content, line: Int, body: String): String {
        val current = text.getLineString(line)
        val indent = current.takeWhile { it == ' ' || it == '\t' }
        val unit = if (editor.editorLanguage.useTab()) "\t" else " ".repeat(editor.tabWidth)
        return body.replace("\t", unit).replace("\n", "\n$indent")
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
