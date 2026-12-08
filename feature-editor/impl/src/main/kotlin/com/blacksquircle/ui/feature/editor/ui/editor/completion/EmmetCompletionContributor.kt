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

import android.os.Bundle
import com.blacksquircle.ui.feature.editor.data.model.LanguageScope
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete
import io.github.rosemoe.sora.lang.completion.createCompletionItemComparator
import io.github.rosemoe.sora.lang.completion.filterCompletionItems
import io.github.rosemoe.sora.langs.textmate.CompletionContributor
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import timber.log.Timber

/**
 * Offers the expansion of the Emmet abbreviation in front of the cursor (`ul>li*3`, `div.card`, `!`).
 *
 * Pure Kotlin, so it is unit tested without Android. [php] marks files that mix HTML with `<?php ... ?>`:
 * abbreviations are only offered in the HTML parts there.
 */
internal class EmmetProvider(private val php: Boolean) : ScriptProvider {

    override fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource?,
    ): SuggestResult {
        val current = doc.line(line)
        val col = column.coerceIn(0, current.length)
        // Inside a word (`di|v`) nothing is expanded.
        if (col < current.length && current[col].isLetterOrDigit()) return SuggestResult.NONE

        val abbreviation = EmmetContext.extract(current.substring(0, col)) ?: return SuggestResult.NONE
        if (!worthOffering(abbreviation, manual)) return SuggestResult.NONE

        val before = textBefore(doc, line, col - abbreviation.length)
        if (!EmmetContext.isHtmlText(before, php)) return SuggestResult.NONE

        val result = EmmetExpander.expand(abbreviation) ?: return SuggestResult.NONE
        val suggestion = Suggestion(
            label = abbreviation,
            kind = SuggestKind.SNIPPET,
            insertText = result.snippet,
            isSnippet = true,
            detail = "Emmet Abbreviation",
            documentation = result.preview,
            sortText = "0",
        )
        return SuggestResult(abbreviation.length, listOf(suggestion))
    }

    private fun worthOffering(abbreviation: String, manual: Boolean): Boolean {
        if (EmmetContext.hasSyntax(abbreviation)) return true
        if (abbreviation.length == 1) return manual
        return manual || EmmetExpander.isKnownTag(abbreviation)
    }

    /** Everything before ([line], [column]); very long files are cut at a line boundary. */
    private fun textBefore(doc: DocView, line: Int, column: Int): String {
        val from = (line - MAX_LINES).coerceAtLeast(0)
        val sb = StringBuilder()
        for (i in from until line) {
            sb.append(doc.line(i)).append('\n')
        }
        val last = doc.line(line)
        sb.append(last, 0, column.coerceIn(0, last.length))
        return sb.toString()
    }

    private companion object {
        const val MAX_LINES = 3000
    }
}

/**
 * Puts the Emmet suggestion in front of whatever [next] completes, the same way [PathCompletionContributor] does.
 * [next] is always asked as well, so tag names and words from the document are still offered.
 */
internal class EmmetCompletionContributor(
    private val provider: ScriptProvider,
    private val manualTrigger: () -> Boolean,
    private val next: CompletionContributor,
) : CompletionContributor {

    override fun requireAutoComplete(
        scopeName: String,
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle,
        identifiers: IdentifierAutoComplete.Identifiers?,
    ) {
        try {
            val doc = object : DocView {
                override val lineCount: Int get() = content.lineCount
                override fun line(index: Int): String = content.getLine(index)
            }
            val result = provider.suggest(doc, position.line, position.column, manualTrigger(), null)
            if (result.items.isNotEmpty()) {
                val items = result.items.map { VsCodeCompletionItem(it, result.prefixLength) }
                val filtered = filterCompletionItems(content, position, items)
                if (filtered.isNotEmpty()) {
                    publisher.setComparator(createCompletionItemComparator(filtered))
                    publisher.addItems(filtered)
                }
            }
        } catch (e: CompletionCancelledException) {
            throw e
        } catch (e: Throwable) {
            // Sora's completion thread only catches Exception; an Error here would crash the app.
            Timber.e(e, "Emmet completion failed")
        }
        next.requireAutoComplete(scopeName, content, position, publisher, extraArguments, identifiers)
    }

    companion object {

        fun supports(scope: String): Boolean =
            scope == LanguageScope.HTML || scope == LanguageScope.PHP_HTML || scope == LanguageScope.BLADE

        fun create(scope: String, manualTrigger: () -> Boolean, next: CompletionContributor): CompletionContributor {
            return EmmetCompletionContributor(EmmetProvider(php = scope == LanguageScope.PHP_HTML || scope == LanguageScope.BLADE), manualTrigger, next)
        }
    }
}
