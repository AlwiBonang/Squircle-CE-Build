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

/** Behaviour checks of the HTML tag / attribute completion: context detection and the provider. */
class HtmlCompletionTest {

    private val failures = ArrayList<String>()

    private fun check(name: String, condition: Boolean, extra: String = "") {
        if (!condition) failures += "$name $extra"
    }

    private fun assertNoFailures() {
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private fun lineCol(src: String): Triple<String, Int, Int> {
        val i = src.indexOf('|')
        val text = src.removeRange(i, i + 1)
        val before = text.substring(0, i)
        val line = before.count { it == '\n' }
        val col = i - (before.lastIndexOf('\n') + 1)
        return Triple(text, line, col)
    }

    private fun suggest(src: String, php: Boolean = false): SuggestResult? {
        val (text, line, col) = lineCol(src)
        return HtmlProvider(php).suggestInTag(ListDocView(text), line, col)
    }

    private fun labels(src: String, php: Boolean = false): List<String> {
        return suggest(src, php)?.items?.map { it.label }.orEmpty()
    }

    private fun cursor(text: String, php: Boolean = false) = HtmlContext.analyze(text, php)

    @Test
    fun `context inside tags`() {
        check("lone <", cursor("<")?.slot == HtmlSlot.TAG_NAME && cursor("<")?.prefix == "")
        check("tag name", cursor("<di")?.slot == HtmlSlot.TAG_NAME && cursor("<di")?.prefix == "di")
        check("close tag", cursor("<div></")?.slot == HtmlSlot.CLOSE_TAG)
        check("open elements", cursor("<div><p><br></")?.open == listOf("div", "p"), "was ${cursor("<div><p><br></")?.open}")
        check("closed elements", cursor("<div><p></p></")?.open == listOf("div"))
        check("self closed", cursor("<div/><p></")?.open == listOf("p"))

        val name = cursor("<div cl")
        check("attribute name", name?.slot == HtmlSlot.ATTR_NAME && name.tag == "div" && name.prefix == "cl")
        val empty = cursor("<div ")
        check("attribute name, nothing typed", empty?.slot == HtmlSlot.ATTR_NAME && empty.prefix.isEmpty())
        val used = cursor("<input type=\"text\" disabled ")
        check("existing attributes", used?.existing == setOf("type", "disabled"), "was ${used?.existing}")

        val value = cursor("<div class=\"a b")
        check("quoted value", value?.slot == HtmlSlot.ATTR_VALUE && value.attribute == "class" && value.prefix == "a b" && value.quoted)
        val bare = cursor("<a href=")
        check("value without quotes", bare?.slot == HtmlSlot.ATTR_VALUE && !bare.quoted)
        assertNoFailures()
    }

    @Test
    fun `context outside tags`() {
        check("text", cursor("<p>hello") == null)
        check("after a tag", cursor("<p>") == null)
        check("script", cursor("<script>var a = ") == null)
        check("after script", cursor("<script>x</script><div ")?.slot == HtmlSlot.ATTR_NAME)
        check("comment", cursor("<!-- <a ") == null)
        check("doctype", cursor("<!DOCTYPE ") == null)
        assertNoFailures()
    }

    @Test
    fun `context in php files`() {
        check("php code", cursor("<?php \$x = 1; ", php = true) == null)
        check("php string", cursor("<?php echo '<div ", php = true) == null)
        check("after php", cursor("<?php echo 1; ?><div ", php = true)?.slot == HtmlSlot.ATTR_NAME)
        val tag = cursor("<a href=\"<?= \$url ?>\" ", php = true)
        check("php in attribute", tag?.slot == HtmlSlot.ATTR_NAME && tag.existing == setOf("href"), "was ${tag?.existing}")
        assertNoFailures()
    }

    @Test
    fun `tag names`() {
        val names = labels("<di|")
        check("div", "div" in names)
        check("dialog", "dialog" in names)
        check("prefix length", suggest("<di|")?.prefixLength == 2)
        check("plain insert", suggest("<di|")?.items?.first { it.label == "div" }?.insertText == "div")
        check("not in text", suggest("<p>hello|") == null)
        check("inside a word", suggest("<d|iv>")?.items?.isEmpty() == true)
        assertNoFailures()
    }

    @Test
    fun `closing tags`() {
        val result = suggest("<div><span></|")
        check("nearest first", result?.items?.sortedBy { it.sortText }?.map { it.label } == listOf("span", "div"))
        check("adds >", result?.items?.first { it.label == "span" }?.insertText == "span>")
        val closed = suggest("<div><span></|>")
        check("keeps existing >", closed?.items?.first { it.label == "span" }?.insertText == "span")
        check("nothing open", suggest("</|")?.items?.isEmpty() == true)
        assertNoFailures()
    }

    @Test
    fun `attribute names`() {
        val names = labels("<div |")
        check("global", "class" in names && "id" in names)
        check("aria", "aria-label" in names)
        check("event", "onclick" in names)
        check("tag specific", "href" in labels("<a |") && "href" !in names)
        check("existing are left out", "class" !in labels("<div class=\"a\" |"))

        val klass = suggest("<div cl|")?.items?.first { it.label == "class" }
        check("snippet", klass?.isSnippet == true && klass.insertText == "class=\"\$1\"\$0", "was ${klass?.insertText}")
        val flag = suggest("<input dis|")?.items?.first { it.label == "disabled" }
        check("boolean attribute", flag?.isSnippet == false && flag.insertText == "disabled")
        val before = suggest("<div cl|=\"x\"")?.items?.first { it.label == "class" }
        check("value already there", before?.isSnippet == false && before.insertText == "class")
        check("specific attributes first", suggest("<a |")?.items?.minByOrNull { it.sortText.orEmpty() }?.label == "download")
        assertNoFailures()
    }

    @Test
    fun `attribute values`() {
        check("input type", "checkbox" in labels("<input type=\"|"))
        check("button type", labels("<button type=\"|").toSet() == setOf("submit", "reset", "button"))
        check("target", "_blank" in labels("<a target=\"|"))
        check("global values", "ltr" in labels("<p dir=\"|"))
        check("prefix is the last word", suggest("<link rel=\"stylesheet pre|")?.prefixLength == 3)
        check("used words are left out", "stylesheet" !in labels("<link rel=\"stylesheet |"))
        check("unquoted", suggest("<input type=|")?.items?.isEmpty() == true)

        val doc = "<style>\n.btn { color: red; }\n</style>\n<p class=\"card wide\" id=\"intro\"></p>\n"
        val classes = labels(doc + "<div class=\"|")
        check("classes", "btn" in classes && "card" in classes && "wide" in classes, "was $classes")
        check("ids", "intro" in labels(doc + "<label for=\"|"))
        assertNoFailures()
    }

    @Test
    fun `php files`() {
        check("in php code", suggest("<?php\n\$a = '<di|", php = true) == null)
        check("html part", "div" in labels("<?php ?>\n<di|", php = true))
        assertNoFailures()
    }
}
