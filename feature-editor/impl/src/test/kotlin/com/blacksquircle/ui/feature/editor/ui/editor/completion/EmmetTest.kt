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

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Behaviour checks of Emmet: expansion, abbreviation extraction, HTML / PHP context detection and the provider.
 *
 * `¤` stands for a dollar sign in expectations, so snippet tab stops stay readable.
 */
class EmmetTest {

    private val failures = ArrayList<String>()

    private fun d(text: String) = text.replace('¤', '$')

    private fun check(name: String, condition: Boolean, extra: String = "") {
        if (!condition) failures += "$name $extra"
    }

    private fun expand(abbreviation: String, expected: String) {
        val actual = EmmetExpander.expand(d(abbreviation))?.snippet
        check("expand ${d(abbreviation)}", actual == d(expected), "expected <${d(expected)}> but was <$actual>")
    }

    private fun invalid(abbreviation: String) {
        check("invalid $abbreviation", EmmetExpander.expand(abbreviation) == null)
    }

    private fun extract(before: String, expected: String?) {
        val actual = EmmetContext.extract(before)
        check("extract <$before>", actual == expected, "expected <$expected> but was <$actual>")
    }

    private fun html(text: String, php: Boolean, expected: Boolean) {
        val actual = EmmetContext.isHtmlText(text, php)
        check("isHtmlText <$text> php=$php", actual == expected, "was $actual")
    }

    private fun lineCol(src: String): Triple<String, Int, Int> {
        val i = src.indexOf('|')
        val text = src.removeRange(i, i + 1)
        val before = text.substring(0, i)
        val line = before.count { it == '\n' }
        val col = i - (before.lastIndexOf('\n') + 1)
        return Triple(text, line, col)
    }

    private fun suggest(src: String, php: Boolean = false, manual: Boolean = false): SuggestResult {
        val (text, line, col) = lineCol(src)
        return EmmetProvider(php).suggest(ListDocView(text), line, col, manual, null)
    }

    private fun assertNoFailures() {
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `abbreviations expand`() {
        expand("ul>li*3", "<ul>\n\t<li>¤1</li>\n\t<li>¤2</li>\n\t<li>¤3</li>\n</ul>¤0")
        expand("div#app.card>h1{Title}+p", "<div id=\"app\" class=\"card\">\n\t<h1>Title</h1>\n\t<p>¤1</p>\n</div>¤0")
        expand("a", "<a href=\"¤1\">¤2</a>¤0")
        expand("img", "<img src=\"¤1\" alt=\"¤2\">¤0")
        expand("input:c", "<input type=\"checkbox\">¤0")
        expand(".wrap>.item¤*2", "<div class=\"wrap\">\n\t<div class=\"item1\">¤1</div>\n\t<div class=\"item2\">¤2</div>\n</div>¤0")
        expand("ul>li.item¤*3>a{Link ¤}", "<ul>\n\t<li class=\"item1\"><a href=\"¤1\">Link 1</a></li>\n\t<li class=\"item2\"><a href=\"¤2\">Link 2</a></li>\n\t<li class=\"item3\"><a href=\"¤3\">Link 3</a></li>\n</ul>¤0")
        expand("(div>p)*2", "<div>\n\t<p>¤1</p>\n</div>\n<div>\n\t<p>¤2</p>\n</div>¤0")
        expand("p>span+em", "<p><span>¤1</span><em>¤2</em></p>¤0")
        expand("table>tr>td*2", "<table>\n\t<tr>\n\t\t<td>¤1</td>\n\t\t<td>¤2</td>\n\t</tr>\n</table>¤0")
        expand("nav>ul>li*2>a[href=#]", "<nav>\n\t<ul>\n\t\t<li><a href=\"#\">¤1</a></li>\n\t\t<li><a href=\"#\">¤2</a></li>\n\t</ul>\n</nav>¤0")
        expand("a[href=x.html target=_blank]{Go}", "<a href=\"x.html\" target=\"_blank\">Go</a>¤0")
        expand("div.a.b#c", "<div class=\"a b\" id=\"c\">¤1</div>¤0")
        expand("li{x}*2", "<li>x</li>\n<li>x</li>¤0")
        expand("select>option*2", "<select>\n\t<option>¤1</option>\n\t<option>¤2</option>\n</select>¤0")
        expand("div>p^footer", "<div>\n\t<p>¤1</p>\n</div>\n<footer>¤2</footer>¤0")
        expand("h¤*3", "<h1>¤1</h1>\n<h2>¤2</h2>\n<h3>¤3</h3>¤0")
        expand("btn", "<button>¤1</button>¤0")
        expand("ul>.x", "<ul>\n\t<li class=\"x\">¤1</li>\n</ul>¤0")
        expand("form:post>input:t+btn:s{Send}", "<form action=\"¤1\" method=\"post\"><input type=\"text\"><button type=\"submit\">Send</button></form>¤0")
        expand("h1{Hi}", "<h1>Hi</h1>¤0")
        expand("input[disabled]", "<input type=\"text\" disabled>¤0")
        expand("li.item¤¤@-*3", "<li class=\"item03\">¤1</li>\n<li class=\"item02\">¤2</li>\n<li class=\"item01\">¤3</li>¤0")
        val literal = EmmetExpander.expand("p{Cost: \\\$5}")?.snippet
        check("literal dollar", literal == "<p>Cost: \\\$5</p>\$0", "was <$literal>")
        assertNoFailures()
    }

    @Test
    fun `document skeleton`() {
        val snippet = EmmetExpander.expand("!")?.snippet.orEmpty()
        check("doctype", snippet.startsWith("<!DOCTYPE html>"))
        check("ends in body", snippet.contains("\t¤0\n</body>".replace('¤', '$')))
        check("same for html:5", EmmetExpander.expand("html:5")?.snippet == snippet)
        assertNoFailures()
    }

    @Test
    fun `invalid abbreviations are rejected`() {
        invalid("a+")
        invalid(">a")
        invalid("lorem()")
        invalid("div>")
        invalid("div*")
        invalid("div*0")
        invalid("(div")
        invalid("5")
        invalid("a[href")
        assertNoFailures()
    }

    @Test
    fun `preview has no tab stops`() {
        val preview = EmmetExpander.expand("ul>li*2")?.preview
        check("preview", preview == "<ul>\n\t<li></li>\n\t<li></li>\n</ul>", "was <$preview>")
        assertNoFailures()
    }

    @Test
    fun `abbreviation is found in front of the cursor`() {
        extract("ul>li", "ul>li")
        extract("<div>ul>li", "ul>li")
        extract("<div class=\"x\">p.a", "p.a")
        extract("hello div.a", "div.a")
        extract("<p>a</p>b>c", "b>c")
        extract("x a[href=a b]{t u}", "a[href=a b]{t u}")
        extract("div[class=\"a b\"]", "div[class=\"a b\"]")
        extract("foo(a>b", "a>b")
        extract("!", "!")
        extract("<div>", null)
        extract("text ", null)
        extract("a[href", null)
        assertNoFailures()
    }

    @Test
    fun `html context`() {
        html("<div>", false, true)
        html("<p>x</p>", false, true)
        html("<div ", false, false)
        html("<div class=\"a", false, false)
        html("<script>var a = ", false, false)
        html("<script>x</script>", false, true)
        html("<style>.a{", false, false)
        html("<!-- note", false, false)
        html("<title>", false, false)
        html("<?php \$a = 1; ", true, false)
        html("<?php \$a = 1; ?>\n<p>", true, true)
        html("<a href=\"<?= \$x ?>\">", true, true)
        html("<?php if (1) { ?>", true, true)
        assertNoFailures()
    }

    @Test
    fun `provider offers the expansion`() {
        val r = suggest("ul>li*2|")
        check("one item", r.items.size == 1, "was ${r.items.size}")
        check("prefix", r.prefixLength == "ul>li*2".length, "was ${r.prefixLength}")
        check("snippet", r.items.firstOrNull()?.isSnippet == true)
        check("insert text", r.items.firstOrNull()?.insertText == EmmetExpander.expand("ul>li*2")?.snippet)

        check("known tag", suggest("<body>\ndiv|").items.size == 1)
        check("plain word", suggest("hello|").items.isEmpty())
        check("single letter", suggest("a|").items.isEmpty())
        check("single letter, manual", suggest("a|", manual = true).items.size == 1)
        check("inside tag", suggest("<a href=\"ul>li|").items.isEmpty())
        check("inside script", suggest("<script>\nul>li|").items.isEmpty())
        check("inside a word", suggest("di|v").items.isEmpty())
        check("php code", suggest("<?php\n\$x = ul>li|", php = true).items.isEmpty())
        check("php html part", suggest("<?php ?>\n<ul>li|", php = true).items.size == 1)
        assertNoFailures()
    }
}
