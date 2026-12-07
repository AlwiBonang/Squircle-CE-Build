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

/** Behaviour checks of the closing tag that is added after typing `>`. */
class HtmlAutoCloseTest {

    private val failures = ArrayList<String>()

    private fun closing(before: String, expected: String?, after: String = "", php: Boolean = false) {
        val actual = HtmlAutoClose.closingTag(before, after, php)
        if (actual != expected) failures += "closingTag <$before> expected <$expected> but was <$actual>"
    }

    @Test
    fun `opening tags are closed`() {
        closing("<div>", "</div>")
        closing("<div class=\"a\">", "</div>")
        closing("<input disabled><div>", "</div>")
        closing("<p>text <b>", "</b>")
        closing("<SVG viewBox=\"0 0 1 1\">", "</SVG>")
        closing("<linearGradient id=x>", "</linearGradient>")
        closing("<my-element>", "</my-element>")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `nothing is added when the tag needs no closing tag`() {
        closing("<br>", null)
        closing("<img src=\"a.png\">", null)
        closing("<input type=\"text\" disabled>", null)
        closing("<div/>", null)
        closing("<div class=\"a\" />", null)
        closing("</div>", null)
        closing("<>", null)
        closing("<!DOCTYPE html>", null)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `nothing is added outside of a tag`() {
        closing("a -> b >", null)
        closing("1 > ", null)
        closing("<a title=\"x>", null)
        closing("<script>if (a >", null)
        closing("<style>a >", null)
        closing("<!-- note >", null)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `existing closing tag is kept`() {
        closing("<div>", null, after = "</div>")
        closing("<div>", "</div>", after = "</span>")
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `php files`() {
        closing("<?php if (\$a >", null, php = true)
        closing("<?php ?>\n<div>", "</div>", php = true)
        closing("<a href=\"<?= \$url ?>\">", "</a>", php = true)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
