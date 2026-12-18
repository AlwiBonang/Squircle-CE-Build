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

import android.content.Context
import com.blacksquircle.ui.feature.editor.data.model.LanguageScope
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException
import timber.log.Timber

/**
 * Creates the VS Code style providers for the languages that have one.
 * The bundled data (`assets/completion/<language>.txt`) is parsed once, on first use.
 */
internal object ScriptProviders {

    private val cache = HashMap<String, CompletionData>()

    init {
        regexErrorSink = { pattern, error -> Timber.e(error, "Regex rejected by this device: $pattern") }
    }

    fun supports(scope: String): Boolean = scope == LanguageScope.JAVASCRIPT || scope == LanguageScope.CSS || scope == LanguageScope.PHP || scope == LanguageScope.PHP_HTML || scope == LanguageScope.PYTHON || scope == LanguageScope.BLADE

    /** @return `null` when [scope] has no dedicated provider. */
    fun create(context: Context, scope: String, project: (() -> ProjectRoot?)? = null): ScriptProvider? {
        val appContext = context.applicationContext ?: context
        return when (scope) {
            LanguageScope.JAVASCRIPT -> LazyProvider { JsProvider(load(appContext, "javascript")) }
            LanguageScope.CSS -> LazyProvider { CssProvider() }
            LanguageScope.PHP, LanguageScope.PHP_HTML -> LazyProvider { PhpProvider(loadPhp(appContext), project) }
            LanguageScope.PYTHON -> LazyProvider { PythonProvider(load(appContext, "python"), project) }
            else -> null
        }
    }

    /** The Blade provider: PHP completion (with Laravel) inside Blade's PHP parts, plus the `@directive` snippets. */
    fun createBlade(context: Context, project: (() -> ProjectRoot?)? = null): BladeProvider {
        val appContext = context.applicationContext ?: context
        return BladeProvider(
            php = LazyProvider { PhpProvider(loadPhp(appContext), project) },
            directives = load(appContext, "blade").snippets,
        )
    }

    /** PHP's own data plus the Laravel helpers, facades, Eloquent and snippets. */
    @Synchronized
    private fun loadPhp(context: Context): CompletionData {
        return cache.getOrPut("php+laravel") {
            CompletionData.merge(load(context, "php"), load(context, "laravel"))
        }
    }

    @Synchronized
    private fun load(context: Context, name: String): CompletionData {
        return cache.getOrPut(name) {
            try {
                val text = context.assets.open("completion/$name.txt").bufferedReader().use { it.readText() }
                CompletionData.parse(text)
            } catch (e: Throwable) {
                Timber.e(e, "Couldn't load completion data for $name")
                CompletionData.EMPTY
            }
        }
    }

    private class LazyProvider(loader: () -> ScriptProvider) : ScriptProvider {

        private val delegate by lazy(loader)

        override fun suggest(
            doc: DocView,
            line: Int,
            column: Int,
            manual: Boolean,
            words: WordSource?,
        ): SuggestResult {
            return try {
                delegate.suggest(doc, line, column, manual, words)
            } catch (e: CompletionCancelledException) {
                throw e // Sora uses it to stop outdated requests
            } catch (e: Throwable) {
                // Errors (ExceptionInInitializerError, StackOverflowError...) are not caught by Sora and would
                // kill the app, so a broken provider has to degrade to "no suggestions".
                Timber.e(e, "Completion provider failed")
                SuggestResult.NONE
            }
        }
    }
}
