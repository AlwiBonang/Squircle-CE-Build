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
 * Publishes what [BladeProvider] finds. Where Blade has nothing to say (plain markup) [next] completes as before.
 */
internal class BladeCompletionContributor(
    private val provider: BladeProvider,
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
            val words = identifiers?.let { source ->
                WordSource { prefix ->
                    val found = ArrayList<String>()
                    source.filterIdentifiers(prefix, found)
                    found
                }
            }
            val result = provider.suggest(doc, position.line, position.column, manualTrigger(), words)
            if (result != null) {
                if (result.items.isNotEmpty()) {
                    val items = result.items.map { suggestion ->
                        VsCodeCompletionItem(SnippetCompletionFactory.enrich(suggestion), result.prefixLength)
                    }
                    val filtered = filterCompletionItems(content, position, items)
                    if (filtered.isNotEmpty()) {
                        publisher.setComparator(createCompletionItemComparator(filtered))
                        publisher.addItems(filtered)
                    }
                }
                return
            }
        } catch (e: CompletionCancelledException) {
            throw e
        } catch (e: Throwable) {
            // Sora's completion thread only catches Exception; an Error here would crash the app.
            Timber.e(e, "Blade completion failed")
        }
        next.requireAutoComplete(scopeName, content, position, publisher, extraArguments, identifiers)
    }

    companion object {

        fun supports(scope: String): Boolean = scope == LanguageScope.BLADE
    }
}
