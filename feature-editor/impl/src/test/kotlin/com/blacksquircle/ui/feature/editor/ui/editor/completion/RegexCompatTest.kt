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
 * Android's regex engine (ICU) rejects things the JVM accepts, and a rejected pattern inside a
 * companion object used to crash the app on the first key press. This test reads the sources and
 * flags the constructs ICU doesn't like, so the problem shows up on the JVM.
 */
class RegexCompatTest {

    private val sources = listOf("JsProvider.kt", "PhpProvider.kt", "ScriptProvider.kt", "SuggestModel.kt", "DocText.kt", "PathContext.kt")
    private val dir = listOf(
        "src/main/kotlin/com/blacksquircle/ui/feature/editor/ui/editor/completion",
        "feature-editor/impl/src/main/kotlin/com/blacksquircle/ui/feature/editor/ui/editor/completion",
    ).map(::File).first { it.exists() }

    /** Raw string literals passed straight to `Regex(` / `safeRegex(`. */
    private fun patterns(): List<Pair<String, String>> {
        val call = Regex("""(?:safeRegex|Regex)\(\s*(\"\"\"(.*?)\"\"\"(?:\s*\+\s*\"\"\"(.*?)\"\"\")*)""", RegexOption.DOT_MATCHES_ALL)
        val literal = Regex("\"\"\"(.*?)\"\"\"", RegexOption.DOT_MATCHES_ALL)
        val out = ArrayList<Pair<String, String>>()
        for (name in sources) {
            val text = File(dir, name).readText()
            for (m in call.findAll(text)) {
                val joined = literal.findAll(m.groupValues[1]).joinToString("") { it.groupValues[1] }
                out += name to joined
            }
        }
        return out
    }

    @Test
    fun `sources contain regexes`() {
        assertTrue("found only ${patterns().size}", patterns().size > 30)
    }

    @Test
    fun `braces are escaped`() {
        val bad = patterns().filter { (_, p) ->
            var escaped = false
            var bare = false
            for (c in p) {
                if (escaped) { escaped = false; continue }
                if (c == '\\') { escaped = true; continue }
                if (c == '{' || c == '}') bare = true
            }
            bare
        }
        assertTrue("unescaped { or } in:\n" + bad.joinToString("\n") { "${it.first}: ${it.second}" }, bad.isEmpty())
    }

    @Test
    fun `dollar is not used as a template by accident`() {
        // `$this` inside a raw string is a Kotlin template (even as `\$this`), not a regex; use `[$]this`.
        val bad = patterns().filter { (_, p) -> Regex("""\$(this|[A-Z]\w*Companion)\b""").containsMatchIn(p) }
        assertTrue(bad.joinToString("\n") { "${it.first}: ${it.second}" }, bad.isEmpty())
    }

    @Test
    fun `all patterns compile`() {
        val bad = patterns().filter { (_, p) ->
            val probe = p.replace(Regex("""\$(n|name|tag)\b"""), "x")
            runCatching { Regex(probe) }.isFailure
        }
        assertTrue(bad.joinToString("\n") { "${it.first}: ${it.second}" }, bad.isEmpty())
    }

    @Test
    fun `safeRegex never throws`() {
        var reported = 0
        regexErrorSink = { _, _ -> reported++ }
        val r = safeRegex("(unclosed")
        assertTrue(!r.containsMatchIn("(unclosed") && reported == 1)
        regexErrorSink = { _, _ -> }
    }
}
