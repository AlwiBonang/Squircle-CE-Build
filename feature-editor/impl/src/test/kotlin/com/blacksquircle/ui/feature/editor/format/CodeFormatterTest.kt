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

package com.blacksquircle.ui.feature.editor.format

import com.blacksquircle.ui.feature.editor.data.model.LanguageScope
import com.blacksquircle.ui.feature.editor.ui.editor.format.CodeFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodeFormatterTest {

    private fun format(source: String, language: String) =
        CodeFormatter.format(source, language, "    ")

    @Test
    fun `When formatting minified json Then pretty print it`() {
        val result = format("""{"a":1,"b":[1,2],"c":{}}""", LanguageScope.JSON)
        assertEquals("{\n    \"a\": 1,\n    \"b\": [1, 2],\n    \"c\": {}\n}\n", result)
    }

    @Test
    fun `When formatting braces Then indent by depth and ignore brackets in strings`() {
        val result = format("fun a() {\nval s = \"}\"\nif (s) {\nx()\n}\n}\n", LanguageScope.KOTLIN)
        assertEquals(
            "fun a() {\n    val s = \"}\"\n    if (s) {\n        x()\n    }\n}\n",
            result,
        )
    }

    @Test
    fun `When formatting switch Then indent case bodies`() {
        val result = format("switch (a) {\ncase 1:\nb();\nbreak;\n}\n", LanguageScope.JAVASCRIPT)
        assertEquals("switch (a) {\n    case 1:\n        b();\n        break;\n}\n", result)
    }

    @Test
    fun `When formatting html Then indent children and keep pre content`() {
        val result = format("<div>\n<p>a</p>\n<pre>\n x\n</pre>\n</div>\n", LanguageScope.HTML)
        assertEquals("<div>\n    <p>a</p>\n    <pre>\n x\n</pre>\n</div>\n", result)
    }

    @Test
    fun `When formatting blade Then indent directives`() {
        val result = format("@if(\$a)\n<p>x</p>\n@else\n<p>y</p>\n@endif\n", LanguageScope.BLADE)
        assertEquals("@if(\$a)\n    <p>x</p>\n@else\n    <p>y</p>\n@endif\n", result)
    }

    @Test
    fun `When formatting messy whitespace Then collapse blank lines and end with newline`() {
        val result = format("a {  \n\n\n\nb: c;   \n}", LanguageScope.CSS)
        assertEquals("a {\n\n    b: c;\n}\n", result)
    }

    @Test
    fun `When language is not supported Then return null`() {
        assertNull(format("x = 1", LanguageScope.PYTHON))
    }
}
