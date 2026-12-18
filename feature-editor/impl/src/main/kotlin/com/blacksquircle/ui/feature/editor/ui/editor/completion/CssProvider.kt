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
 * CSS suggestions like the ones of VS Code: properties, their values, units, selectors, at-rules and `var(--...)`.
 *
 * Pure Kotlin. It completes whole `.css` files ([suggest]) and the CSS inside HTML files ([suggestIn]): the
 * `<style>` element and the `style` attribute.
 */
internal class CssProvider : ScriptProvider {

    override fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource?,
    ): SuggestResult {
        val current = doc.line(line)
        val col = column.coerceIn(0, current.length)
        return suggestIn(textBefore(doc, line, col), current.substring(col), doc, declarations = false, html = false, manual = manual)
    }

    /**
     * @param before the CSS in front of the cursor (from the start of the stylesheet or of the `style` attribute)
     * @param after the rest of the line behind the cursor
     * @param doc the whole document, for the class names, ids and custom properties it already uses
     * @param declarations [before] is the value of a `style` attribute: declarations without a selector
     * @param html [doc] is an HTML file, where the classes and ids of the markup are known too
     */
    fun suggestIn(
        before: String,
        after: String,
        doc: DocView,
        declarations: Boolean,
        html: Boolean,
        manual: Boolean = false,
    ): SuggestResult {
        val cursor = CssContext.analyze(before, declarations)
        val items = ArrayList<Suggestion>()
        val prefix = cursor.prefix
        when (cursor.slot) {
            CssSlot.NONE -> return SuggestResult.NONE
            CssSlot.PROPERTY -> properties(cursor, after, doc, html, items)
            CssSlot.VALUE -> values(cursor, items)
            CssSlot.UNIT -> units(cursor, items)
            CssSlot.VAR -> for (name in names(doc, html).customProperties) {
                if (matches(prefix, name)) items += Suggestion(name, SuggestKind.VARIABLE, detail = "Custom property", sortText = "0$name")
            }
            CssSlot.IMPORTANT -> items += Suggestion("!important", SuggestKind.KEYWORD, detail = "Raises the priority of the declaration")
            CssSlot.TAG -> {
                if (prefix.isNotEmpty() || manual) {
                    for (tag in HtmlData.tags) {
                        if (matches(prefix, tag.name)) {
                            items += Suggestion(tag.name, SuggestKind.KEYWORD, detail = "<${tag.name}>", documentation = tag.description, sortText = "0${tag.name}")
                        }
                    }
                }
            }
            CssSlot.CLASS -> for (name in names(doc, html).classes) {
                if (matches(prefix, name)) items += Suggestion(name, SuggestKind.CLASS, detail = "class in this file", sortText = "0$name")
            }
            CssSlot.ID -> for (name in names(doc, html).ids) {
                if (matches(prefix, name)) items += Suggestion(name, SuggestKind.REFERENCE, detail = "id in this file", sortText = "0$name")
            }
            CssSlot.PSEUDO_CLASS -> pseudo(CssData.pseudoClasses, prefix, "Pseudo-class", items)
            CssSlot.PSEUDO_ELEMENT -> pseudo(CssData.pseudoElements, prefix, "Pseudo-element", items)
            CssSlot.ATTRIBUTE -> for (name in CssData.attributes) {
                if (matches(prefix, name)) items += Suggestion(name, SuggestKind.PROPERTY, detail = "Attribute", sortText = "0$name")
            }
            CssSlot.AT_RULE -> for (rule in CssData.atRules) {
                if (matches(prefix, rule.name)) {
                    items += Suggestion(
                        label = rule.name,
                        kind = SuggestKind.KEYWORD,
                        insertText = rule.snippet,
                        isSnippet = true,
                        detail = rule.description,
                        sortText = "0${rule.name}",
                    )
                }
            }
            CssSlot.MEDIA -> media(cursor, items)
            CssSlot.KEYFRAME -> for (name in CssData.keyframeSelectors) {
                if (matches(prefix, name)) items += Suggestion(name, SuggestKind.KEYWORD, sortText = "0${name.padStart(5, '0')}")
            }
        }
        return SuggestResult(prefixLengthOf(cursor), items)
    }

    /** How many characters in front of the cursor an accepted item replaces. */
    private fun prefixLengthOf(cursor: CssCursor): Int = cursor.prefix.length

    private fun properties(cursor: CssCursor, after: String, doc: DocView, html: Boolean, items: MutableList<Suggestion>) {
        val bare = after.trimStart().startsWith(":")
        val prefix = cursor.prefix
        for (name in CssData.properties) {
            if (!matches(prefix, name)) continue
            items += Suggestion(
                label = name,
                kind = SuggestKind.PROPERTY,
                insertText = if (bare) name else "$name: \$0;",
                isSnippet = !bare,
                detail = "CSS property",
                sortText = (if (name.startsWith("-")) "1" else "0") + name,
            )
        }
        if (prefix.startsWith("-")) {
            for (name in names(doc, html).customProperties) {
                if (!matches(prefix, name)) continue
                items += Suggestion(
                    label = name,
                    kind = SuggestKind.VARIABLE,
                    insertText = if (bare) name else "$name: \$0;",
                    isSnippet = !bare,
                    detail = "Custom property",
                    sortText = "2$name",
                )
            }
        }
    }

    private fun values(cursor: CssCursor, items: MutableList<Suggestion>) {
        val prefix = cursor.prefix
        val spec = CssData.spec(cursor.property)
        val seen = HashSet<String>()

        fun keyword(value: String, kind: SuggestKind, group: String) {
            if (!matches(prefix, value) || !seen.add(value)) return
            items += Suggestion(value, kind, sortText = group + value)
        }

        fun functions(list: List<CssFunction>, group: String) {
            for (f in list) {
                if (!matches(prefix, f.name) || !seen.add(f.name + "()")) continue
                items += Suggestion(
                    label = f.name,
                    kind = SuggestKind.FUNCTION,
                    insertText = f.snippet,
                    isSnippet = true,
                    detail = f.detail,
                    sortText = group + f.name,
                )
            }
        }

        if (spec != null) {
            for (value in spec.values) {
                // `circle()`, `polygon()`: shapes that are written with their arguments.
                if (value.endsWith("()")) {
                    val name = value.removeSuffix("()")
                    if (matches(prefix, name) && seen.add(value)) {
                        items += Suggestion(name, SuggestKind.FUNCTION, insertText = "$name(\$0)", isSnippet = true, sortText = "0$name")
                    }
                } else {
                    keyword(value, SuggestKind.ENUM_MEMBER, "0")
                }
            }
            val groups = spec.groups
            if ("@color" in groups) {
                for (color in CssData.colors) keyword(color, SuggestKind.COLOR, "1")
                functions(CssData.colorFunctions, "1")
            }
            if ("@image" in groups) functions(CssData.imageFunctions, "1")
            if ("@transform" in groups) functions(CssData.transformFunctions, "1")
            if ("@filter" in groups) functions(CssData.filterFunctions, "1")
            if ("@easing" in groups) functions(CssData.easingFunctions, "1")
            if ("@grid" in groups) functions(CssData.gridFunctions, "1")
            if ("@properties" in groups) {
                for (name in CssData.properties) {
                    if (!name.startsWith("-")) keyword(name, SuggestKind.PROPERTY, "1")
                }
            }
        }
        for (value in CssData.GLOBAL) keyword(value, SuggestKind.KEYWORD, "8")
        functions(CssData.commonFunctions, "9")
    }

    private fun units(cursor: CssCursor, items: MutableList<Suggestion>) {
        val spec = CssData.spec(cursor.property)
        val groups = spec?.groups.orEmpty()
        if ("@number" in groups) return
        val units = when {
            "@time" in groups -> CssData.TIME_UNITS
            "@angle" in groups -> CssData.ANGLE_UNITS
            else -> CssData.LENGTH_UNITS
        }
        val typed = cursor.prefix
        var split = typed.length
        while (split > 0 && (typed[split - 1].isLetter() || typed[split - 1] == '%')) split--
        val number = typed.substring(0, split)
        val unit = typed.substring(split)
        for ((index, name) in units.withIndex()) {
            // Units are short: `r` is `rem`, not every unit that has an r somewhere.
            if (!name.startsWith(unit, ignoreCase = true)) continue
            items += Suggestion(
                label = number + name,
                kind = SuggestKind.UNIT,
                detail = name,
                sortText = index.toString().padStart(2, '0'),
            )
        }
    }

    private fun pseudo(list: List<String>, prefix: String, detail: String, items: MutableList<Suggestion>) {
        for (entry in list) {
            val name = entry.removeSuffix("()")
            if (!matches(prefix, name)) continue
            val call = entry.endsWith("()")
            items += Suggestion(
                label = name,
                kind = SuggestKind.CONSTANT,
                insertText = if (call) "$name(\$1)" else name,
                isSnippet = call,
                detail = detail,
                sortText = "0$name",
            )
        }
    }

    private fun media(cursor: CssCursor, items: MutableList<Suggestion>) {
        val prefix = cursor.prefix
        if (cursor.inParens) {
            for (name in CssData.mediaFeatures) {
                if (!matches(prefix, name)) continue
                items += Suggestion(name, SuggestKind.PROPERTY, insertText = "$name: \$0", isSnippet = true, detail = "Media feature", sortText = "0$name")
            }
        } else {
            for (name in CssData.mediaTypes) {
                if (matches(prefix, name)) items += Suggestion(name, SuggestKind.KEYWORD, sortText = "0$name")
            }
        }
    }

    private fun matches(prefix: String, name: String): Boolean {
        if (prefix.isEmpty()) return true
        // `@` of `@media` and the dashes of names are not typed again
        return Scan.isSubsequence(prefix.trimStart('-', '@'), name.trimStart('-', '@'))
    }

    // region Names of the document

    private class Names(val classes: List<String>, val ids: List<String>, val customProperties: List<String>)

    private fun names(doc: DocView, html: Boolean): Names {
        val classes = LinkedHashSet<String>()
        val ids = LinkedHashSet<String>()
        val properties = LinkedHashSet<String>()
        for (i in 0 until minOf(doc.lineCount, MAX_SCANNED_LINES)) {
            val text = doc.line(i)
            if (text.length > MAX_LINE_LENGTH) continue
            for (m in CUSTOM_PROPERTY.findAll(text)) properties.add(m.groupValues[1])
            if (html) {
                for (m in CLASS_ATTRIBUTE.findAll(text)) {
                    for (word in m.groupValues[1].split(' ', '\t')) {
                        if (word.isNotEmpty() && word.all { it.isLetterOrDigit() || it == '-' || it == '_' }) classes.add(word)
                    }
                }
                for (m in ID_ATTRIBUTE.findAll(text)) {
                    val id = m.groupValues[1]
                    if (id.isNotEmpty() && id.all { it.isLetterOrDigit() || it == '-' || it == '_' }) ids.add(id)
                }
            }
            val selector = selectorPart(text) ?: continue
            for (m in CLASS_SELECTOR.findAll(selector)) classes.add(m.groupValues[1])
            for (m in ID_SELECTOR.findAll(selector)) ids.add(m.groupValues[1])
        }
        return Names(classes.toList(), ids.toList(), properties.toList())
    }

    /** The part of a line that can hold a selector: in front of `{`, or the whole line of a selector list. */
    private fun selectorPart(line: String): String? {
        val brace = line.indexOf('{')
        if (brace >= 0) return line.substring(0, brace)
        val trimmed = line.trim()
        if (trimmed.endsWith(",") && !trimmed.contains(';')) return trimmed
        return null
    }

    // endregion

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
        const val MAX_LINE_LENGTH = 2000
        val CUSTOM_PROPERTY = Regex("""(--[A-Za-z0-9_-]+)\s*:""")
        val CLASS_ATTRIBUTE = Regex("""\bclass\s*=\s*["']([^"']*)["']""")
        val ID_ATTRIBUTE = Regex("""\bid\s*=\s*["']([^"']*)["']""")
        val CLASS_SELECTOR = Regex("""\.(-?[_a-zA-Z][_a-zA-Z0-9-]*)""")
        val ID_SELECTOR = Regex("""#(-?[_a-zA-Z][_a-zA-Z0-9-]*)""")
    }
}
