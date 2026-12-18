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
import java.io.File

/**
 * JavaScript in `<script>`, event attributes and `javascript:` links, and CSS in `<style>`, `style="..."` and
 * stylesheets. `|` marks the cursor.
 */
class HtmlEmbeddedCompletionTest {

    private val failures = ArrayList<String>()

    private fun check(name: String, condition: Boolean, extra: String = "") {
        if (!condition) failures += "$name $extra"
    }

    private fun assertNoFailures() {
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    private val jsData: CompletionData by lazy {
        val file = listOf("src/main/assets/completion/javascript.txt", "feature-editor/impl/src/main/assets/completion/javascript.txt")
            .map(::File).first { it.exists() }
        CompletionData.parse(file.readText())
    }

    private val html: HtmlProvider by lazy { HtmlProvider(php = false, js = JsProvider(jsData)) }
    private val css = CssProvider()

    private fun lineCol(src: String): Triple<String, Int, Int> {
        val i = src.indexOf('|')
        val text = src.removeRange(i, i + 1)
        val before = text.substring(0, i)
        val line = before.count { it == '\n' }
        val col = i - (before.lastIndexOf('\n') + 1)
        return Triple(text, line, col)
    }

    /** `null` when the HTML provider leaves the position alone. */
    private fun inHtml(src: String, provider: HtmlProvider = html): SuggestResult? {
        val (text, line, col) = lineCol(src)
        return provider.suggestInTag(ListDocView(text), line, col)
    }

    private fun htmlLabels(src: String): List<String>? = inHtml(src)?.items?.map { it.label }

    private fun cssLabels(src: String): List<String> {
        val (text, line, col) = lineCol(src)
        return css.suggest(ListDocView(text), line, col, false, null).items.map { it.label }
    }

    private fun cssResult(src: String): SuggestResult {
        val (text, line, col) = lineCol(src)
        return css.suggest(ListDocView(text), line, col, false, null)
    }

    // region JavaScript

    @Test
    fun `javascript inside script`() {
        val global = htmlLabels("<script>\n  docu|\n</script>")
        check("global", global != null && "document" in global, "was $global")

        val member = htmlLabels("<script>\n  document.getElementB|\n</script>")
        check("member", member != null && "getElementById" in member, "was $member")

        val local = htmlLabels("<script>\n  const total = 1;\n  tot|\n</script>")
        check("symbol of the script", local != null && "total" in local, "was $local")

        val empty = htmlLabels("<script>|")
        check("right behind the tag", empty != null)

        val module = htmlLabels("<script type=\"module\">\n  docu|\n</script>")
        check("module", module != null && "document" in module, "was $module")

        val upper = htmlLabels("<SCRIPT>\n  docu|\n</SCRIPT>")
        check("upper case tag", upper != null && "document" in upper, "was $upper")
        assertNoFailures()
    }

    @Test
    fun `scripts of the page see each other`() {
        val before = htmlLabels("<script>\n  function startGame() {}\n</script>\n<script>\n  startG|\n</script>")
        check("earlier script", before != null && "startGame" in before, "was $before")

        val after = htmlLabels("<script>\n  startG|\n</script>\n<script>\n  function startGame() {}\n</script>")
        check("later script", after != null && "startGame" in after, "was $after")

        val skipped = htmlLabels("<script type=\"application/json\">\n{\"startGame\": 1}\n</script>\n<script>\n  startG|\n</script>")
        check("json is not code", skipped != null && "startGame" !in skipped, "was $skipped")
        assertNoFailures()
    }

    @Test
    fun `javascript is not offered in other scripts, strings and comments`() {
        check("json", inHtml("<script type=\"application/json\">\n  {\"a\": docu|}\n</script>") == null)
        check("importmap", inHtml("<script type=\"importmap\">\n  {docu|}\n</script>") == null)
        check("template", inHtml("<script type=\"text/template\">\n  docu|\n</script>") == null)
        check("textarea", inHtml("<textarea>docu|</textarea>") == null)

        val string = htmlLabels("<script>\n  const a = 'docu|';\n</script>")
        check("string", string != null && string.isEmpty(), "was $string")
        val comment = htmlLabels("<script>\n  // docu|\n</script>")
        check("comment", comment != null && comment.isEmpty(), "was $comment")

        check("text", inHtml("<p>docu|</p>") == null)
        check("comment of html", inHtml("<!-- docu| -->") == null)
        check("after the script", inHtml("<script>var a;</script>\n<p>docu|") == null)
        check("without provider", inHtml("<script>\n  docu|\n</script>", HtmlProvider(php = false)) == null)
        assertNoFailures()
    }

    @Test
    fun `javascript in event attributes`() {
        val global = htmlLabels("<button onclick=\"alert(docu|\">")
        check("global in handler", global != null && "document" in global, "was $global")

        val member = htmlLabels("<button onclick=\"document.getElementB|\">")
        check("member in handler", member != null && "getElementById" in member, "was $member")

        val event = htmlLabels("<button onclick=\"event.prevent|\">")
        check("event", event != null && "preventDefault" in event, "was $event")

        val page = htmlLabels("<script>function saveForm() {}</script>\n<form onsubmit=\"saveF|\">")
        check("function of the page", page != null && "saveForm" in page, "was $page")

        val single = htmlLabels("<input onchange='docu|'>")
        check("single quotes", single != null && "document" in single, "was $single")

        val link = htmlLabels("<a href=\"javascript:docu|\">")
        check("javascript url", link != null && "document" in link, "was $link")

        check("plain href stays", inHtml("<a href=\"docu|\">")?.items?.none { it.label == "document" } == true)
        check("class stays", inHtml("<div class=\"docu|\">")?.items?.none { it.label == "document" } == true)
        check("unquoted value", htmlLabels("<button onclick=docu|>").orEmpty().isEmpty())

        // The names of the attributes are still completed as before.
        val names = htmlLabels("<button oncl|")
        check("attribute names", names != null && "onclick" in names, "was $names")
        assertNoFailures()
    }

    @Test
    fun `calls are inserted with parentheses`() {
        val result = inHtml("<script>\n  document.getElementB|\n</script>")
        check("enrich", result?.enrich == true)
        assertNoFailures()
    }

    @Test
    fun `php files are left alone`() {
        val php = HtmlProvider(php = true, js = JsProvider(jsData))
        check("script", inHtml("<script>\n  docu|\n</script>", php) == null)
        check("handler", inHtml("<button onclick=\"docu|\">", php)?.items?.none { it.label == "document" } == true)
        assertNoFailures()
    }

    // endregion

    // region CSS in HTML

    @Test
    fun `css inside style`() {
        val property = htmlLabels("<style>\n  body {\n    back|\n  }\n</style>")
        check("property", property != null && "background-color" in property, "was $property")

        val value = htmlLabels("<style>\n  body {\n    display: fl|\n  }\n</style>")
        check("value", value != null && "flex" in value, "was $value")

        val selector = htmlLabels("<style>\n  .card {}\n  .ca|\n</style>")
        check("selector without markup", selector != null, "was $selector")

        val classes = htmlLabels("<div class=\"hero-title\"></div>\n<style>\n  .her|\n</style>")
        check("class of the markup", classes != null && "hero-title" in classes, "was $classes")

        val ids = htmlLabels("<div id=\"main-nav\"></div>\n<style>\n  #mai|\n</style>")
        check("id of the markup", ids != null && "main-nav" in ids, "was $ids")

        val media = htmlLabels("<style>\n  @media (min-|\n</style>")
        check("media feature", media != null && "min-width" in media, "was $media")

        val tags = htmlLabels("<style>\n  di|\n</style>")
        check("tag", tags != null && "div" in tags, "was $tags")

        val afterStyle = inHtml("<style>a{}</style>\n<p>back|")
        check("after the style", afterStyle == null)
        assertNoFailures()
    }

    @Test
    fun `css in the style attribute`() {
        val property = htmlLabels("<div style=\"col|\">")
        check("property", property != null && "color" in property, "was $property")

        val second = htmlLabels("<div style=\"color: red; mar|\">")
        check("second declaration", second != null && "margin-top" in second, "was $second")

        val value = htmlLabels("<div style=\"display: gr|\">")
        check("value", value != null && "grid" in value, "was $value")

        val unit = htmlLabels("<div style=\"width: 10|\">")
        check("unit", unit != null && "10px" in unit && "10rem" in unit, "was $unit")

        val color = htmlLabels("<p style=\"color: re|\">")
        check("color", color != null && "red" in color, "was $color")

        val custom = htmlLabels("<style>:root { --brand: #f00; }</style>\n<p style=\"color: var(--br|\">")
        check("var", custom != null && "--brand" in custom, "was $custom")

        // Other attributes are not CSS.
        check("title", inHtml("<p title=\"col|\">")?.items?.none { it.label == "color" } == true)
        assertNoFailures()
    }

    // endregion

    // region CSS

    @Test
    fun `css properties`() {
        val all = cssLabels("body {\n  |\n}")
        check("all properties", "color" in all && "display" in all && all.size > 150, "was ${all.size}")

        val typed = cssLabels("a {\n  bord|\n}")
        check("border", "border" in typed && "border-radius" in typed && "color" !in typed, "was $typed")

        val fuzzy = cssLabels("a {\n  bgc|\n}")
        check("subsequence", "background-color" in fuzzy, "was $fuzzy")

        val insert = cssResult("a {\n  disp|\n}").items.first { it.label == "display" }
        check("snippet", insert.isSnippet && insert.insertText == "display: \$0;", insert.insertText)

        val colon = cssResult("a {\n  disp|: block;\n}").items.first { it.label == "display" }
        check("colon behind", !colon.isSnippet && colon.insertText == "display", colon.insertText)

        val vendor = cssLabels("a {\n  -webkit-line|\n}")
        check("vendor", "-webkit-line-clamp" in vendor, "was $vendor")

        val prefix = cssResult("a {\n  back|\n}").prefixLength
        check("prefix length", prefix == 4, "was $prefix")
        assertNoFailures()
    }

    @Test
    fun `css values`() {
        val display = cssLabels("a {\n  display: |\n}")
        check("display values", "flex" in display && "grid" in display && "none" in display && "inherit" in display, "was $display")

        val position = cssLabels("a {\n  position: abs|\n}")
        check("position", position.first() == "absolute", "was $position")

        val color = cssLabels("a {\n  color: |\n}")
        check("colors", "red" in color && "rebeccapurple" in color && "rgb" in color && "var" in color, "was ${color.size}")

        val background = cssLabels("a {\n  background: linear-gradient(to right, re|\n}")
        check("inside a function", "red" in background, "was $background")

        val image = cssLabels("a {\n  background-image: lin|\n}")
        check("gradient", "linear-gradient" in image, "was $image")

        val transform = cssLabels("a {\n  transform: rot|\n}")
        check("transform", "rotate" in transform && "rotateX" in transform, "was $transform")

        val transition = cssLabels("a {\n  transition: opa|\n}")
        check("transition property", "opacity" in transition, "was $transition")

        val call = cssResult("a {\n  color: rg|\n}").items.first { it.label == "rgb" }
        check("function snippet", call.isSnippet && call.insertText.startsWith("rgb("), call.insertText)

        val important = cssResult("a {\n  color: red !imp|\n}")
        check("important", important.items.map { it.label } == listOf("!important") && important.prefixLength == 4, "was ${important.items.map { it.label }}")

        val custom = cssLabels(":root {\n  --size: 4px;\n}\na {\n  width: var(--s|\n}")
        check("custom property", custom == listOf("--size"), "was $custom")

        val allVars = cssLabels(":root {\n  --a: 1;\n  --b: 2;\n}\na {\n  margin: var(|\n}")
        check("var(", allVars.isEmpty() || "--a" in allVars, "was $allVars")

        val hex = cssLabels("a {\n  color: #ff|\n}")
        check("hex color", hex.isEmpty(), "was $hex")

        val url = cssLabels("a {\n  background: url(img/lo|\n}")
        check("url", url.isEmpty(), "was $url")
        assertNoFailures()
    }

    @Test
    fun `css units`() {
        val length = cssResult("a {\n  margin: 10|\n}")
        check("units", length.items.map { it.label }.containsAll(listOf("10px", "10em", "10rem", "10%")), "was ${length.items.map { it.label }}")
        check("unit prefix", length.prefixLength == 2, "was ${length.prefixLength}")

        val typed = cssLabels("a {\n  margin: 1.5r|\n}")
        check("typed unit", typed == listOf("1.5rem"), "was $typed")

        val negative = cssLabels("a {\n  margin: -4|\n}")
        check("negative", "-4px" in negative, "was $negative")

        val time = cssLabels("a {\n  transition-duration: 2|\n}")
        check("time", time == listOf("2s", "2ms"), "was $time")

        val angle = cssLabels("a {\n  rotate: 9|\n}")
        check("angle", "9deg" in angle && "9px" !in angle, "was $angle")

        val plain = cssLabels("a {\n  opacity: 0|\n}")
        check("unitless", plain.isEmpty(), "was $plain")

        val name = cssLabels("a {\n  grid-area: a1|\n}")
        check("digits of a name", "a1px" !in name, "was $name")
        assertNoFailures()
    }

    @Test
    fun `css selectors and at-rules`() {
        val tag = cssLabels("di|")
        check("tag", "div" in tag, "was $tag")

        val classes = cssLabels(".btn { }\n.btn-primary { }\n.bt|")
        check("classes of the file", "btn" in classes && "btn-primary" in classes, "was $classes")

        val ids = cssLabels("#header { }\n#hea|")
        check("ids of the file", "header" in ids, "was $ids")

        val pseudo = cssLabels("a:ho|")
        check("pseudo-class", "hover" in pseudo, "was $pseudo")

        val call = cssResult("li:nth-ch|").items.first { it.label == "nth-child" }
        check("functional pseudo-class", call.isSnippet && call.insertText == "nth-child(\$1)", call.insertText)

        val element = cssLabels("p::aft|")
        check("pseudo-element", "after" in element && "hover" !in element, "was $element")

        val attribute = cssLabels("input[ty|")
        check("attribute", "type" in attribute, "was $attribute")
        check("attribute value", cssLabels("input[type=\"te|").isEmpty())

        val atRule = cssResult("@med|")
        check("at-rule", atRule.items.map { it.label } == listOf("@media") && atRule.prefixLength == 4, "was ${atRule.items.map { it.label }}")
        check("at-rule snippet", atRule.items.first().isSnippet)

        val keyframes = cssLabels("@keyframes spin {\n  fr|\n}")
        check("keyframes", "from" in keyframes, "was $keyframes")
        val keyframeBody = cssLabels("@keyframes spin {\n  from {\n    opac|\n  }\n}")
        check("declarations of a keyframe", "opacity" in keyframeBody, "was $keyframeBody")

        val inMedia = cssLabels("@media (min-width: 600px) {\n  .a { }\n  .|\n}")
        check("rules inside @media", "a" in inMedia, "was $inMedia")
        val mediaProperty = cssLabels("@media print {\n  a {\n    disp|\n  }\n}")
        check("property inside @media", "display" in mediaProperty, "was $mediaProperty")

        val nested = cssLabels(".card {\n  &:ho|\n}")
        check("nested pseudo-class", "hover" in nested, "was $nested")
        val nestedTag = cssLabels(".card {\n  a:hov|\n}")
        check("nested a:hover", "hover" in nestedTag, "was $nestedTag")
        assertNoFailures()
    }

    @Test
    fun `css is quiet in comments and strings`() {
        check("comment", cssLabels("a {\n  /* disp| */\n}").isEmpty())
        check("string", cssLabels("a::after {\n  content: \"dis|\";\n}").isEmpty())
        check("import", cssLabels("@import \"th|").isEmpty())
        check("after the rule", cssLabels("a { color: red; }\ndi|").contains("div"))
        assertNoFailures()
    }

    // endregion

    @Test
    fun `existing tag completion still works`() {
        val tags = htmlLabels("<di|")
        check("tags", tags != null && "div" in tags, "was $tags")
        val attributes = htmlLabels("<div cl|")
        check("attributes", attributes != null && "class" in attributes, "was $attributes")
        val values = htmlLabels("<input type=\"che|\">")
        check("values", values != null && "checkbox" in values, "was $values")
        check("text", inHtml("<p>hello|") == null)
        assertNoFailures()
    }
}
