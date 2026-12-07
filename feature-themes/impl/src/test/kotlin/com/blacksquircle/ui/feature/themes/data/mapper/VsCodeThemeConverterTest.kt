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

package com.blacksquircle.ui.feature.themes.data.mapper

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VsCodeThemeConverterTest {

    private val vsCodeTheme = """
        {
          // comment
          "name": "Night Owl",
          "type": "dark",
          "colors": {
            "editor.background": "#011627",
            "editor.foreground": "#d6deeb",
            "editor.selectionBackground": "#5f7e9779",
            "button.background": "#7e57c2cc",
            "sideBar.background": "#011627",
          },
          "tokenColors": [
            { "scope": "comment", "settings": { "foreground": "#637777" } },
            { "scope": ["keyword", "storage"], "settings": { "foreground": "#c792ea" } },
          ]
        }
    """.trimIndent()

    @Test
    fun `strips comments and trailing commas but keeps strings intact`() {
        val json = VsCodeThemeConverter.stripJsonc(
            """{"url": "http://x.y/*not a comment*/", /* c */ "a": [1, 2,],}"""
        )
        val root = VsCodeThemeConverter.parseRoot(json)
        assertEquals("http://x.y/*not a comment*/", root["url"]?.jsonPrimitive?.content)
    }

    @Test
    fun `moves alpha from the end to the start`() {
        assertEquals(0x80112233.toInt(), VsCodeThemeConverter.parseColor("#11223380"))
        assertEquals(0xFF112233.toInt(), VsCodeThemeConverter.parseColor("#123"))
        assertEquals(null, VsCodeThemeConverter.parseColor("transparent"))
    }

    @Test
    fun `converts vs code theme into squircle format`() {
        val result = VsCodeThemeConverter.convert(vsCodeTheme)
        val root = VsCodeThemeConverter.parseRoot(result.json)
        val colors = root["colors"]!!.jsonObject

        assertEquals("Night Owl", result.name)
        assertEquals("dark", root["type"]?.jsonPrimitive?.content)
        assertEquals("#011627", colors["global.colorBackgroundPrimary"]?.jsonPrimitive?.content)
        assertNotNull(colors["global.colorPrimary"])
        assertNotNull(colors["editor.cursor"])
        assertNotNull(colors["editor.lineNumber.foreground"])
        // alpha is moved to the front: #5f7e9779 -> #795F7E97
        assertEquals("#795F7E97", colors["editor.selection.background"]?.jsonPrimitive?.content)
        assertTrue(VsCodeThemeConverter.isConverted(result.json))
        assertFalse(VsCodeThemeConverter.isConverted(vsCodeTheme))
    }

    @Test
    fun `inherited themes are rejected with a clear message`() {
        try {
            VsCodeThemeConverter.convert("""{"name":"X","include":"./base.json","tokenColors":[]}""")
            fail("Expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("include"))
        }
    }

    @Test
    fun `stripItalics removes only italic from font styles`() {
        val raw = """
            {"tokenColors":[
              {"scope":"a","settings":{"foreground":"#111111","fontStyle":"italic"}},
              {"scope":"b","settings":{"fontStyle":"bold italic"}},
              {"scope":"c","settings":{"foreground":"#222222"}}
            ]}
        """.trimIndent()
        val tokens = VsCodeThemeConverter.parseRoot(VsCodeThemeConverter.stripItalics(raw))["tokenColors"]
            as kotlinx.serialization.json.JsonArray
        fun style(i: Int) = tokens[i].jsonObject["settings"]!!.jsonObject["fontStyle"]?.jsonPrimitive?.content

        assertEquals("", style(0))
        assertEquals("bold", style(1))
        assertEquals(null, style(2))
    }
}
