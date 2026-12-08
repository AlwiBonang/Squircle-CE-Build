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
 * Tag, closing tag, attribute and attribute value suggestions, like the ones of VS Code.
 *
 * Pure Kotlin. [php] marks files that mix HTML with `<?php ... ?>`: nothing is offered inside PHP code.
 */
internal class HtmlProvider(private val php: Boolean) : ScriptProvider {

    override fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource?,
    ): SuggestResult = suggestInTag(doc, line, column) ?: SuggestResult.NONE

    /** `null` when the cursor isn't inside a tag. Otherwise the result may still be empty. */
    fun suggestInTag(doc: DocView, line: Int, column: Int): SuggestResult? {
        val current = doc.line(line)
        val col = column.coerceIn(0, current.length)
        val cursor = HtmlContext.analyze(textBefore(doc, line, col), php) ?: return null
        val after = current.substring(col)
        // Inside a word nothing is completed, the rest of it would be left behind.
        if (cursor.slot != HtmlSlot.ATTR_VALUE && after.firstOrNull()?.let { it.isLetterOrDigit() || it == '-' } == true) {
            return SuggestResult.NONE
        }
        return when (cursor.slot) {
            HtmlSlot.TAG_NAME -> tagNames(cursor)
            HtmlSlot.CLOSE_TAG -> closeTags(cursor, after)
            HtmlSlot.ATTR_NAME -> attributeNames(cursor, after)
            HtmlSlot.ATTR_VALUE -> attributeValues(cursor, doc)
        }
    }

    private fun tagNames(cursor: HtmlCursor): SuggestResult {
        val items = HtmlData.tags.map { tag ->
            Suggestion(
                label = tag.name,
                kind = SuggestKind.KEYWORD,
                insertText = tag.name,
                detail = "<${tag.name}>",
                documentation = tag.description,
                sortText = "0" + tag.name,
            )
        }
        return SuggestResult(cursor.prefix.length, items)
    }

    private fun closeTags(cursor: HtmlCursor, after: String): SuggestResult {
        val names = cursor.open.asReversed().distinct()
        val suffix = if (after.startsWith(">")) "" else ">"
        val items = names.mapIndexed { index, name ->
            Suggestion(
                label = name,
                kind = SuggestKind.KEYWORD,
                insertText = name + suffix,
                detail = "</$name>",
                documentation = HtmlData.tag(name)?.description,
                sortText = index.toString().padStart(3, '0'),
            )
        }
        return SuggestResult(cursor.prefix.length, items)
    }

    private fun attributeNames(cursor: HtmlCursor, after: String): SuggestResult {
        val bare = after.startsWith("=")
        val seen = HashSet<String>(cursor.existing)
        val items = ArrayList<Suggestion>()

        fun add(name: String, group: String, kind: SuggestKind, detail: String) {
            if (!seen.add(name)) return
            val boolean = name in HtmlData.BOOLEAN
            val values = HtmlData.valuesOf(cursor.tag, name)
            items += Suggestion(
                label = name,
                kind = kind,
                insertText = if (boolean || bare) name else "$name=\"\$1\"\$0",
                isSnippet = !(boolean || bare),
                detail = if (boolean) "Boolean attribute" else detail,
                documentation = values.takeIf { it.isNotEmpty() }?.take(8)?.joinToString(" | "),
                sortText = group + name,
            )
        }

        for (name in HtmlData.attributesOf(cursor.tag)) add(name, "0", SuggestKind.PROPERTY, "Attribute of <${cursor.tag}>")
        for (name in HtmlData.GLOBAL) add(name, "1", SuggestKind.PROPERTY, "Global attribute")
        for (name in HtmlData.ARIA) add(name, "2", SuggestKind.PROPERTY, "ARIA attribute")
        for (name in HtmlData.EVENTS) add(name, "3", SuggestKind.EVENT, "Event handler")
        return SuggestResult(cursor.prefix.length, items)
    }

    private fun attributeValues(cursor: HtmlCursor, doc: DocView): SuggestResult {
        if (!cursor.quoted) return SuggestResult.NONE
        // Values like `class` hold several words: only the last one is being completed.
        val typed = cursor.prefix.substringBeforeLast(' ', "").split(' ').filter { it.isNotEmpty() }.toSet()
        val token = cursor.prefix.substringAfterLast(' ')

        val items = ArrayList<Suggestion>()
        fun add(value: String, kind: SuggestKind, detail: String?) {
            if (value in typed) return
            items += Suggestion(label = value, kind = kind, insertText = value, detail = detail, sortText = "0$value")
        }

        for (value in HtmlData.valuesOf(cursor.tag, cursor.attribute)) add(value, SuggestKind.ENUM_MEMBER, null)
        when {
            cursor.attribute == "class" -> for (name in names(doc, CLASS_ATTRIBUTE, classes = true)) add(name, SuggestKind.CLASS, "class in this file")
            cursor.attribute in HtmlData.ID_REFERENCES -> for (name in names(doc, ID_ATTRIBUTE, classes = false)) add(name, SuggestKind.REFERENCE, "id in this file")
        }
        return SuggestResult(token.length, items)
    }

    /** Class names (from `class="..."` and `<style>` selectors) or ids (from `id="..."`) used in the document. */
    private fun names(doc: DocView, attribute: Regex, classes: Boolean): List<String> {
        val found = LinkedHashSet<String>()
        var inStyle = false
        for (i in 0 until minOf(doc.lineCount, MAX_SCANNED_LINES)) {
            val text = doc.line(i)
            for (m in attribute.findAll(text)) {
                for (word in m.groupValues[1].split(' ', '\t')) {
                    if (word.isNotEmpty() && word.all { it.isLetterOrDigit() || it == '-' || it == '_' }) found.add(word)
                }
            }
            if (classes) {
                if (text.contains("<style", ignoreCase = true)) inStyle = true
                if (inStyle) {
                    for (m in SELECTOR.findAll(text)) found.add(m.groupValues[1])
                }
                if (text.contains("</style", ignoreCase = true)) inStyle = false
            }
        }
        return found.toList()
    }

    /** Everything in front of ([line], [column]); very long files are cut at a line boundary. */
    private fun textBefore(doc: DocView, line: Int, column: Int): String {
        val from = (line - MAX_LINES).coerceAtLeast(0)
        val sb = StringBuilder()
        for (i in from until line) sb.append(doc.line(i)).append('\n')
        val last = doc.line(line)
        sb.append(last, 0, column.coerceIn(0, last.length))
        return sb.toString()
    }

    private companion object {
        const val MAX_LINES = 3000
        const val MAX_SCANNED_LINES = 5000
        val CLASS_ATTRIBUTE = Regex("""\bclass\s*=\s*["']([^"']*)["']""")
        val ID_ATTRIBUTE = Regex("""\bid\s*=\s*["']([^"']*)["']""")
        val SELECTOR = Regex("""\.(-?[_a-zA-Z][_a-zA-Z0-9-]*)""")
    }
}

/**
 * Publishes what [HtmlProvider] finds. Outside tags (and inside PHP code) [next] completes as before; inside a tag
 * words from the document are of no use, so [next] is left out.
 */
internal class HtmlCompletionContributor(
    private val provider: HtmlProvider,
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
            val result = provider.suggestInTag(doc, position.line, position.column)
            if (result != null) {
                if (result.items.isNotEmpty()) {
                    val items = result.items.map { VsCodeCompletionItem(it, result.prefixLength) }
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
            Timber.e(e, "HTML completion failed")
        }
        next.requireAutoComplete(scopeName, content, position, publisher, extraArguments, identifiers)
    }

    companion object {

        fun supports(scope: String): Boolean =
            scope == LanguageScope.HTML || scope == LanguageScope.PHP_HTML || scope == LanguageScope.BLADE

        fun create(scope: String, next: CompletionContributor): CompletionContributor {
            return HtmlCompletionContributor(HtmlProvider(php = scope == LanguageScope.PHP_HTML || scope == LanguageScope.BLADE), next)
        }
    }
}
