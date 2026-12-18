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

/** Source of "word based" suggestions (identifiers already present in the document). */
internal fun interface WordSource {
    fun words(prefix: String): List<String>
}

/**
 * @property prefixLength number of characters before the cursor that the chosen item replaces.
 * @property enrich insert callables as calls (`name(|)`), see [SnippetCompletionFactory]. Providers that are asked
 * through [VsCodeCompletionContributor] get this anyway; it is for the ones that are embedded in other languages.
 */
internal class SuggestResult(val prefixLength: Int, val items: List<Suggestion>, val enrich: Boolean = false) {
    companion object {
        val NONE = SuggestResult(0, emptyList())
    }
}

internal interface ScriptProvider {
    fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource? = null,
    ): SuggestResult
}

/** Tiny helpers for turning [Entry] values into [Suggestion]s. */
internal object SuggestFactory {

    private val PLACEHOLDER = safeRegex("""\$\{\d+:([^\}]*)\}|\$\{\d+\|([^|\}]*)[^\}]*\}|\$\{\d+\}|\$\d+""")

    /** Renders a snippet body the way VS Code shows it in the details pane. */
    fun snippetPreview(body: String): String {
        return PLACEHOLDER.replace(body) { m -> m.groupValues[1].ifEmpty { m.groupValues[2] } }
    }

    fun fromSnippet(entry: Entry): Suggestion {
        val body = entry.body.orEmpty()
        return Suggestion(
            label = entry.name,
            kind = SuggestKind.SNIPPET,
            insertText = body,
            isSnippet = true,
            detail = entry.sig,
            documentation = snippetPreview(body),
            sortText = "z" + entry.name.lowercase(),
        )
    }

    fun sortKey(prefix: String, name: String): String = prefix + name.lowercase()
}
