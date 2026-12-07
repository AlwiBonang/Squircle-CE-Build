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
 * @property snippet text in Sora / VS Code snippet syntax (`$1`, `$0`, `\$` for a literal dollar).
 * @property preview the same text as the user will see it, without tab stops.
 */
internal class EmmetResult(val snippet: String, val preview: String)

/**
 * Turns an Emmet abbreviation (`ul>li.item$*3>a{Link}`) into HTML.
 *
 * Android free, so it can be unit tested on the JVM. Supported: tag names with aliases (`a:link`, `input:c`, `btn`),
 * `#id`, `.class`, `[attr=value]`, `{text}`, `>`, `+`, `^`, `( )` groups, `*n` repeat, `$` numbering (`$$`, `$@-`, `$@3`),
 * implicit tag names (`ul>.item`), and the `!` / `html:5` document skeleton.
 */
internal object EmmetExpander {

    private const val MAX_LENGTH = 400
    private const val MAX_REPEAT = 200
    private const val END = '\u0000'

    private val NUMBERING = Regex("""\\\$|(\$+)(?:@(-)?(\d*))?""")

    private val INLINE = setOf(
        "a", "abbr", "acronym", "b", "bdo", "big", "br", "button", "cite", "code", "dfn", "em", "font", "i", "img",
        "input", "kbd", "label", "map", "object", "output", "q", "samp", "select", "small", "span", "strike",
        "strong", "sub", "sup", "textarea", "time", "tt", "u", "var",
    )

    private val VOID = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr",
    )

    private val BOOLEAN_ATTRIBUTES = setOf(
        "disabled", "checked", "selected", "readonly", "required", "multiple", "autofocus", "hidden", "async",
        "defer", "novalidate",
    )

    private val KNOWN_TAGS = setOf(
        "a", "abbr", "address", "article", "aside", "audio", "b", "blockquote", "body", "br", "button", "canvas",
        "caption", "cite", "code", "col", "colgroup", "data", "datalist", "dd", "details", "dialog", "div", "dl",
        "dt", "em", "fieldset", "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6", "head",
        "header", "hr", "html", "i", "iframe", "img", "input", "label", "legend", "li", "link", "main", "mark",
        "menu", "meta", "nav", "noscript", "object", "ol", "optgroup", "option", "output", "p", "picture", "pre",
        "progress", "q", "s", "script", "section", "select", "small", "source", "span", "strong", "style", "sub",
        "summary", "sup", "svg", "table", "tbody", "td", "template", "textarea", "tfoot", "th", "thead", "time",
        "title", "tr", "u", "ul", "video",
    )

    private class Alias(val tag: String, val attrs: List<Pair<String, String>>)

    private val ALIASES: Map<String, Alias> = buildMap {
        fun add(name: String, tag: String, vararg attrs: Pair<String, String>) {
            put(name, Alias(tag, attrs.toList()))
        }
        add("a", "a", "href" to "")
        add("a:link", "a", "href" to "http://")
        add("a:mail", "a", "href" to "mailto:")
        add("img", "img", "src" to "", "alt" to "")
        add("link", "link", "rel" to "stylesheet", "href" to "")
        add("link:css", "link", "rel" to "stylesheet", "href" to "style.css")
        add("script:src", "script", "src" to "")
        add("meta:vp", "meta", "name" to "viewport", "content" to "width=device-width, initial-scale=1.0")
        add("meta:utf", "meta", "http-equiv" to "Content-Type", "content" to "text/html;charset=UTF-8")
        add("meta:charset", "meta", "charset" to "UTF-8")
        add("form", "form", "action" to "")
        add("form:get", "form", "action" to "", "method" to "get")
        add("form:post", "form", "action" to "", "method" to "post")
        add("label", "label", "for" to "")
        add("input", "input", "type" to "text")
        add("inp", "input", "type" to "text")
        add("iframe", "iframe", "src" to "")
        add("ifr", "iframe", "src" to "")
        add("btn", "button")
        add("btn:s", "button", "type" to "submit")
        add("btn:r", "button", "type" to "reset")
        add("btn:b", "button", "type" to "button")
        add("bq", "blockquote")
        add("fig", "figure")
        add("figc", "figcaption")
        add("opt", "option")
        add("optg", "optgroup")
        add("tarea", "textarea", "name" to "", "id" to "", "cols" to "30", "rows" to "10")
        add("sect", "section")
        add("art", "article")
        add("hdr", "header")
        add("ftr", "footer")
        add("adr", "address")
        add("str", "strong")
        add("cap", "caption")
        add("colg", "colgroup")
        add("dlg", "dialog")
        add("det", "details")
        add("sty", "style")
        add("src", "source", "src" to "", "type" to "")
        add("prog", "progress")
        add("out", "output")
        add("fst", "fieldset")
        add("fset", "fieldset")
        val shortTypes = mapOf(
            "t" to "text", "p" to "password", "c" to "checkbox", "r" to "radio", "s" to "submit", "b" to "button",
            "f" to "file", "h" to "hidden", "i" to "image", "e" to "email", "n" to "number",
        )
        for ((short, type) in shortTypes) add("input:$short", "input", "type" to type)
        for (type in listOf(
            "text", "password", "checkbox", "radio", "submit", "button", "file", "hidden", "image", "email", "number",
            "date", "color", "range", "search", "tel", "url", "time", "reset",
        )) add("input:$type", "input", "type" to type)
    }

    private val DOCUMENT = listOf(
        "<!DOCTYPE html>",
        "<html lang=\"\${1:en}\">",
        "<head>",
        "\t<meta charset=\"UTF-8\">",
        "\t<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">",
        "\t<title>\${2:Document}</title>",
        "</head>",
        "<body>",
        "\t\$0",
        "</body>",
        "</html>",
    ).joinToString("\n")

    /** `true` for names Emmet knows (`div`, `ul`, `btn`, `a:link`): they are offered even without any operator. */
    fun isKnownTag(name: String): Boolean = name in KNOWN_TAGS || name in ALIASES

    fun expand(abbreviation: String): EmmetResult? {
        if (abbreviation.isEmpty() || abbreviation.length > MAX_LENGTH) return null
        val snippet = when (abbreviation) {
            "!", "html:5", "doc" -> DOCUMENT
            else -> {
                val roots = Parser(abbreviation).parse() ?: return null
                val context = Context()
                renderList(roots, null, context).join() + "\$0"
            }
        }
        return EmmetResult(snippet, preview(snippet))
    }

    /** Removes tab stops and unescapes the snippet. */
    fun preview(snippet: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < snippet.length) {
            val c = snippet[i]
            if (c == '\\' && i + 1 < snippet.length) {
                out.append(snippet[i + 1])
                i += 2
            } else if (c == '$') {
                i++
                if (i < snippet.length && snippet[i] == '{') {
                    val end = snippet.indexOf('}', i)
                    if (end < 0) {
                        out.append(snippet, i - 1, snippet.length)
                        break
                    }
                    val body = snippet.substring(i + 1, end)
                    out.append(body.substringAfter(':', ""))
                    i = end + 1
                } else {
                    while (i < snippet.length && snippet[i].isDigit()) i++
                }
            } else {
                out.append(c)
                i++
            }
        }
        return out.toString()
    }

    // region Model

    private class Attr(val name: String, val value: String?)

    private class Node {
        var name = ""
        val attrs = ArrayList<Attr>()
        var text: String? = null
        var repeat = 1
        var group = false
        val children = ArrayList<Node>()
    }

    // endregion

    // region Parser

    private class Parser(private val s: String) {

        private var i = 0

        fun parse(): List<Node>? = sequence(inner = false)?.takeIf { it.isNotEmpty() }

        private fun peek(): Char = if (i < s.length) s[i] else END

        private fun sequence(inner: Boolean): List<Node>? {
            val roots = ArrayList<Node>()
            var current: MutableList<Node> = roots
            val stack = ArrayList<MutableList<Node>>()
            while (true) {
                val unit = unit() ?: return null
                current.add(unit)
                when (peek()) {
                    '+' -> i++
                    '>' -> {
                        i++
                        stack.add(current)
                        current = unit.children
                    }
                    '^' -> {
                        while (peek() == '^') {
                            i++
                            if (stack.isNotEmpty()) current = stack.removeAt(stack.size - 1)
                        }
                    }
                    ')' -> return if (inner) roots else null
                    END -> return if (inner) null else roots
                    else -> return null
                }
            }
        }

        private fun unit(): Node? {
            val node = Node()
            if (peek() == '(') {
                i++
                val children = sequence(inner = true) ?: return null
                if (peek() != ')') return null
                i++
                node.group = true
                node.children.addAll(children)
            } else {
                val start = i
                while (i < s.length && (s[i].isLetterOrDigit() || s[i] in NAME_CHARS)) i++
                node.name = s.substring(start, i)
                if (node.name.isNotEmpty() && !(node.name[0].isLetter() || node.name[0] == '$')) return null
                var modifiers = false
                while (true) {
                    val c = peek()
                    if (c != '#' && c != '.' && c != '[' && c != '{') break
                    modifiers = true
                    when (c) {
                        '#', '.' -> {
                            i++
                            val from = i
                            while (i < s.length && (s[i].isLetterOrDigit() || s[i] in TOKEN_CHARS)) i++
                            val value = s.substring(from, i)
                            if (value.isEmpty()) return null
                            node.attrs.add(Attr(if (c == '#') "id" else CLASS_PART, value))
                        }
                        '[' -> {
                            val end = matching('[', ']')
                            if (end < 0) return null
                            val attrs = attributes(s.substring(i + 1, end)) ?: return null
                            node.attrs.addAll(attrs)
                            i = end + 1
                        }
                        else -> {
                            val end = matching('{', '}')
                            if (end < 0) return null
                            node.text = s.substring(i + 1, end)
                            i = end + 1
                        }
                    }
                }
                if (node.name.isEmpty() && !modifiers) return null
            }
            if (peek() == '*') {
                i++
                val from = i
                while (peek().isDigit()) i++
                if (from == i) return null
                val count = s.substring(from, i).toIntOrNull() ?: return null
                if (count < 1 || count > MAX_REPEAT) return null
                node.repeat = count
            }
            return node
        }

        /** Index of the bracket that closes the one at [i], or -1. */
        private fun matching(open: Char, close: Char): Int {
            var depth = 0
            var quote = END
            var p = i
            while (p < s.length) {
                val c = s[p]
                if (quote != END) {
                    if (c == quote) quote = END
                } else if ((c == '"' || c == '\'') && open == '[') {
                    quote = c
                } else if (c == open) {
                    depth++
                } else if (c == close) {
                    depth--
                    if (depth == 0) return p
                }
                p++
            }
            return -1
        }

        private fun attributes(body: String): List<Attr>? {
            val out = ArrayList<Attr>()
            var p = 0
            val n = body.length
            while (p < n) {
                while (p < n && body[p].isWhitespace()) p++
                if (p >= n) break
                val from = p
                while (p < n && !body[p].isWhitespace() && body[p] != '=') p++
                val name = body.substring(from, p)
                if (name.isEmpty()) return null
                if (p < n && body[p] == '=') {
                    p++
                    if (p < n && (body[p] == '"' || body[p] == '\'')) {
                        val quote = body[p]
                        val close = body.indexOf(quote, p + 1)
                        if (close < 0) return null
                        out.add(Attr(name, body.substring(p + 1, close)))
                        p = close + 1
                    } else {
                        val valueFrom = p
                        while (p < n && !body[p].isWhitespace()) p++
                        out.add(Attr(name, body.substring(valueFrom, p)))
                    }
                } else {
                    out.add(Attr(name, null))
                }
            }
            return out
        }
    }

    // endregion

    // region Renderer

    private class Context {
        var tab = 1
        /** `[index, count]` of every repeated node around the one being rendered. */
        val repeats = ArrayList<IntArray>()

        fun slot(): String = "\$" + tab++
    }

    private class Piece(val text: String, val block: Boolean)

    private fun List<Piece>.join(): String {
        val out = StringBuilder()
        for ((index, piece) in withIndex()) {
            if (index > 0 && (this[index - 1].block || piece.block)) out.append('\n')
            out.append(piece.text)
        }
        return out.toString()
    }

    private fun renderList(nodes: List<Node>, parent: String?, ctx: Context): List<Piece> {
        val pieces = ArrayList<Piece>()
        for (node in nodes) {
            for (k in 0 until node.repeat) {
                val own = node.repeat > 1
                if (own) ctx.repeats.add(intArrayOf(k, node.repeat))
                if (node.group) pieces.addAll(renderList(node.children, parent, ctx)) else pieces.add(renderNode(node, parent, ctx))
                if (own) ctx.repeats.removeAt(ctx.repeats.size - 1)
            }
        }
        return pieces
    }

    private fun renderNode(node: Node, parent: String?, ctx: Context): Piece {
        if (node.name.isEmpty() && node.attrs.isEmpty()) {
            return Piece(escape(number(node.text.orEmpty(), ctx)), block = false)
        }
        var name = number(node.name.ifEmpty { implicitName(parent) }, ctx)
        var defaults: List<Pair<String, String>> = emptyList()
        ALIASES[name]?.let {
            name = it.tag
            defaults = it.attrs
        }

        val given = node.attrs.map { if (it.name == CLASS_PART) "class" else it.name }.toSet()
        val attrs = ArrayList<Attr>()
        for ((key, value) in defaults) if (key !in given) attrs.add(Attr(key, value))
        for (attr in node.attrs) {
            if (attr.name == CLASS_PART || attr.name == "class") {
                val index = attrs.indexOfFirst { it.name == "class" }
                if (index >= 0) {
                    attrs[index] = Attr("class", "${attrs[index].value.orEmpty()} ${attr.value.orEmpty()}".trim())
                } else {
                    attrs.add(Attr("class", attr.value.orEmpty()))
                }
            } else {
                attrs.add(attr)
            }
        }

        val open = StringBuilder()
        for (attr in attrs) {
            val key = escape(number(attr.name, ctx))
            val value = attr.value
            when {
                value == null && attr.name in BOOLEAN_ATTRIBUTES -> open.append(' ').append(key)
                value.isNullOrEmpty() -> open.append(' ').append(key).append("=\"").append(ctx.slot()).append('"')
                else -> open.append(' ').append(key).append("=\"").append(escape(number(value, ctx))).append('"')
            }
        }

        val block = name !in INLINE
        if (name in VOID) return Piece("<$name$open>", block)

        val text = node.text?.let { escape(number(it, ctx)) }
        val kids = renderList(node.children, name, ctx)
        if (kids.isEmpty()) {
            return Piece("<$name$open>${text ?: ctx.slot()}</$name>", block)
        }
        if (kids.none { it.block }) {
            return Piece("<$name$open>${text.orEmpty()}${kids.join()}</$name>", block)
        }
        val body = kids.join().replace("\n", "\n\t")
        val inner = if (text.isNullOrEmpty()) "\t$body" else "\t$text\n\t$body"
        return Piece("<$name$open>\n$inner\n</$name>", block)
    }

    private fun implicitName(parent: String?): String {
        val p = parent?.lowercase().orEmpty()
        return when {
            p == "ul" || p == "ol" -> "li"
            p == "table" || p == "tbody" || p == "thead" || p == "tfoot" -> "tr"
            p == "tr" -> "td"
            p == "select" || p == "optgroup" || p == "datalist" -> "option"
            p == "colgroup" -> "col"
            p in INLINE || p == "p" || (p.length == 2 && p[0] == 'h' && p[1] in '1'..'6') -> "span"
            else -> "div"
        }
    }

    /** Applies `$` numbering of the innermost repeated node; `\$` stays a literal dollar. */
    private fun number(text: String, ctx: Context): String {
        if (text.indexOf('$') < 0) return text
        val current = ctx.repeats.lastOrNull()
        val index = current?.get(0) ?: 0
        val count = current?.get(1) ?: 1
        return NUMBERING.replace(text) { m ->
            if (m.groupValues[1].isEmpty()) {
                "$"
            } else {
                val width = m.groupValues[1].length
                val descending = m.groupValues[2].isNotEmpty()
                val start = m.groupValues[3].toIntOrNull() ?: 1
                val value = if (descending) start + (count - 1 - index) else start + index
                value.toString().padStart(width, '0')
            }
        }
    }

    /** Text that ends up inside the snippet must not be read as snippet syntax. */
    private fun escape(text: String): String = text.replace("\\", "\\\\").replace("$", "\\$")

    // endregion

    private const val NAME_CHARS = ":-_$@"
    private const val TOKEN_CHARS = "_$@-"
    private const val CLASS_PART = "class+"
}
