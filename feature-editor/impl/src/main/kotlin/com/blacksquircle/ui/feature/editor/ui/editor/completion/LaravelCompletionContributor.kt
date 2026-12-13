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
 * Names that only the Laravel project knows: inside `route('`, `view('`, `config('`, `env('` (and `Route::has`,
 * `@include`, `redirect()->route`, ...) it offers the route names, views, config keys and env variables of the
 * project the edited file belongs to.
 *
 * Everywhere else, and in files that are not inside a Laravel project (no `artisan` file above them), the request
 * goes to [next] untouched, so the language's own completion behaves exactly as before.
 */
internal class LaravelCompletionContributor(
    private val project: () -> ProjectRoot?,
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
        val handled = try {
            publish(content, position, publisher)
        } catch (e: CompletionCancelledException) {
            throw e
        } catch (e: Throwable) {
            // Sora's completion thread only catches Exception; an Error here would crash the app.
            Timber.e(e, "Laravel completion failed")
            false
        }
        if (!handled) {
            next.requireAutoComplete(scopeName, content, position, publisher, extraArguments, identifiers)
        }
    }

    private fun publish(content: ContentReference, position: CharPosition, publisher: CompletionPublisher): Boolean {
        if (position.line !in 0 until content.lineCount) return false
        val line = content.getLine(position.line).toString()
        val column = position.column.coerceIn(0, line.length)
        val context = LaravelContextDetector.detect(line.substring(0, column)) ?: return false

        val root = project() ?: return false
        val laravel = LaravelProject.find(root) ?: return false
        val suggestions = LaravelProject.suggestions(laravel, root.rootPath, context.kind)
        if (suggestions.isEmpty()) return false

        val items = suggestions.map { VsCodeCompletionItem(it, context.typed.length) }
        val filtered = filterCompletionItems(content, position, items)
        if (filtered.isNotEmpty()) {
            publisher.setComparator(createCompletionItemComparator(filtered))
            publisher.addItems(filtered)
        }
        return true
    }
}
