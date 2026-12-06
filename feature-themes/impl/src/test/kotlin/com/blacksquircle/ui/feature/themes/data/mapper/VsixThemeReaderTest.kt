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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VsixThemeReaderTest {

    private fun vsix(files: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val manifest = """
        {
          "publisher": "acme",
          "displayName": "%displayName%",
          "contributes": { "themes": [
            { "label": "%dark%", "uiTheme": "vs-dark", "path": "./themes/dark.json" },
            { "label": "Light", "uiTheme": "vs", "path": "./themes/light.json" },
            { "label": "Legacy", "uiTheme": "vs", "path": "./themes/legacy.tmTheme" }
          ] }
        }
    """.trimIndent()

    @Test
    fun `reads all json themes, merges include and reports unsupported ones`() {
        val bytes = vsix(
            mapOf(
                "extension/package.json" to manifest,
                "extension/package.nls.json" to """{"displayName":"Acme Themes","dark":"Acme Dark"}""",
                "extension/themes/base.json" to """
                    { "colors": { "editor.background": "#101010", "editor.foreground": "#eeeeee" },
                      "tokenColors": [ { "scope": "comment", "settings": { "foreground": "#777777" } } ] }
                """.trimIndent(),
                "extension/themes/dark.json" to """
                    { "include": "./base.json",
                      "colors": { "editor.background": "#000000" },
                      "tokenColors": [ { "scope": "string", "settings": { "foreground": "#00ff00" } } ] }
                """.trimIndent(),
                "extension/themes/light.json" to """
                    { "colors": { "editor.background": "#ffffff" }, "tokenColors": [] }
                """.trimIndent(),
            )
        )

        assertTrue(VsixThemeReader.isVsix(bytes))
        val content = VsixThemeReader.read(ByteArrayInputStream(bytes))

        assertEquals(2, content.themes.size)
        assertEquals(1, content.failures.size)

        val dark = content.themes[0].root
        assertEquals("Acme Dark", dark["name"]?.jsonPrimitive?.content)
        assertEquals("dark", dark["type"]?.jsonPrimitive?.content)
        val colors = dark["colors"]!!.jsonObject
        assertEquals("#000000", colors["editor.background"]?.jsonPrimitive?.content) // child wins
        assertEquals("#eeeeee", colors["editor.foreground"]?.jsonPrimitive?.content) // from base
        assertEquals(2, dark["tokenColors"]!!.let { (it as kotlinx.serialization.json.JsonArray).size })

        assertEquals("light", content.themes[1].root["type"]?.jsonPrimitive?.content)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects archives without a manifest`() {
        VsixThemeReader.read(ByteArrayInputStream(vsix(mapOf("readme.txt" to "hi"))))
    }
}
