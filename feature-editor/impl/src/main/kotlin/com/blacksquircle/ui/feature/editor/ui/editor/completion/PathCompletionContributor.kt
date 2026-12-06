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
import io.github.rosemoe.sora.lang.completion.CompletionHelper
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.lang.completion.IdentifierAutoComplete
import io.github.rosemoe.sora.lang.completion.createCompletionItemComparator
import io.github.rosemoe.sora.lang.completion.filterCompletionItems
import io.github.rosemoe.sora.langs.textmate.CompletionContributor
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.util.MyCharacter
import timber.log.Timber

/**
 * Adds file path suggestions in front of another contributor.
 *
 * When the cursor is inside a path, only path suggestions are shown (a path is text, not code). Everywhere else the
 * request goes to [next] untouched, so the language's own completion (JS/PHP providers, identifiers, keywords)
 * behaves exactly as before.
 *
 * The exception is a Python `import` line, where the language provider is asked as well (module names).
 *
 * Items are plain [VsCodeCompletionItem]s: they are filtered, sorted, drawn and accepted by the same code as every
 * other suggestion.
 */
internal class PathCompletionContributor(
    private val scope: String,
    private val paths: PathSuggestSource,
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
        val result = try {
            paths.suggest(scope, content.getLine(position.line), position.column, manualTrigger())
        } catch (e: CompletionCancelledException) {
            throw e
        } catch (e: Throwable) {
            // Sora's completion thread only catches Exception; an Error here would crash the app.
            Timber.e(e, "Path completion failed")
            null
        }

        if (result == null) {
            next.requireAutoComplete(scopeName, content, position, publisher, extraArguments, identifiers)
            return
        }

        if (result.items.isNotEmpty()) {
            val items = result.items.map { VsCodeCompletionItem(it, result.prefixLength) }
            val filtered = filterCompletionItems(content, position, items)
            if (filtered.isNotEmpty()) {
                publisher.setComparator(createCompletionItemComparator(filtered))
                publisher.addItems(filtered)
            }
        }

        // `import os` / `from json import loads` name modules, not only files: project files are offered above,
        // the language provider adds the standard library modules and the names inside them.
        if (scope == LanguageScope.PYTHON) {
            val line = content.getLine(position.line)
            if (isPythonImportLine(line.substring(0, position.column.coerceIn(0, line.length)))) {
                next.requireAutoComplete(scopeName, content, position, publisher, extraArguments, identifiers)
            }
        }
    }
}

/**
 * What a [TextMateLanguage] does on its own when it has no contributor: identifiers and keywords.
 * Needed because installing a contributor replaces that default.
 */
internal class IdentifierCompletionContributor(
    private val language: TextMateLanguage,
) : CompletionContributor {

    override fun requireAutoComplete(
        scopeName: String,
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle,
        identifiers: IdentifierAutoComplete.Identifiers?,
    ) {
        val prefix = CompletionHelper.computePrefix(content, position) { MyCharacter.isJavaIdentifierPart(it) }
        language.autoCompleter.requireAutoComplete(content, position, prefix, publisher, identifiers)
    }
}
