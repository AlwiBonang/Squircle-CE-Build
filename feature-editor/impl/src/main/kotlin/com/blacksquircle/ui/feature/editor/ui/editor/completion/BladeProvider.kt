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

/**
 * Completion for Blade templates:
 *  - `@directive` snippets in markup;
 *  - PHP completion inside `{{ }}`, `{!! !!}`, `@php ... @endphp` and the arguments of directives;
 *  - nothing inside `{{-- --}}` and `@verbatim`.
 *
 * Everything else (tags, attributes, Emmet) is left to the HTML contributors.
 *
 * @param php the PHP provider (with the Laravel data merged in)
 * @param directives snippets named after the directive, including the `@`
 */
internal class BladeProvider(
    private val php: ScriptProvider,
    private val directives: List<Entry>,
) {

    /** @return `null` when the cursor is in plain markup and Blade has nothing to say. */
    fun suggest(doc: DocView, line: Int, column: Int, manual: Boolean, words: WordSource?): SuggestResult? {
        val view = BladeSource.build(doc, line, column)
        return when (view.state) {
            BladeState.COMMENT, BladeState.VERBATIM -> SuggestResult.NONE
            BladeState.PHP -> phpAt(view, manual, words)
            BladeState.HTML -> directive(view.lineBefore)
                ?: phpAt(view, manual, words).takeIf { it.items.isNotEmpty() }
        }
    }

    private fun phpAt(view: BladeView, manual: Boolean, words: WordSource?): SuggestResult {
        return php.suggest(ListDocView(view.php), view.phpLine, view.phpColumn, manual, words)
    }

    private fun directive(before: String): SuggestResult? {
        val prefix = DIRECTIVE_PREFIX.find(before)?.value ?: return null
        val items = directives
            .filter { it.name.startsWith(prefix, ignoreCase = true) }
            .map(SuggestFactory::fromSnippet)
        // Not a known directive (a CSS at-rule, an Alpine/Vue `@click`...): leave it to the other contributors.
        if (items.isEmpty()) return null
        return SuggestResult(prefix.length, items)
    }

    private companion object {
        /** `@` that is not part of a word or an `@@` escape, plus the letters typed after it. */
        val DIRECTIVE_PREFIX = safeRegex("""(?<![\w@])@\w*$""")
    }
}
