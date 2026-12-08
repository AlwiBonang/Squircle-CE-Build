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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Blade completion: directives, PHP inside echoes / `@php` / directive arguments, and the places that must stay quiet.
 * Reads the bundled data files straight from `src/main/assets`.
 */
class BladeCompletionTest {

    private fun data(name: String): CompletionData {
        val file = listOf("src/main/assets/completion/$name.txt", "feature-editor/impl/src/main/assets/completion/$name.txt")
            .map(::File).first { it.exists() }
        return CompletionData.parse(file.readText())
    }

    private val provider by lazy {
        val php = CompletionData.merge(data("php"), data("laravel"))
        BladeProvider(PhpProvider(php), data("blade").snippets)
    }

    /** `|` marks the cursor. */
    private fun suggest(src: String): SuggestResult? {
        val i = src.indexOf('|')
        val text = src.removeRange(i, i + 1)
        val before = text.substring(0, i)
        val line = before.count { it == '\n' }
        val col = i - (before.lastIndexOf('\n') + 1)
        return provider.suggest(ListDocView(text), line, col, false, null)
    }

    private fun labels(src: String): List<String> = suggest(src)?.items?.map { it.label }.orEmpty()

    @Test
    fun directivesAreOfferedAfterAt() {
        val result = suggest("<div>\n@fo|\n</div>")
        assertNotNull(result)
        assertEquals(3, result!!.prefixLength)
        assertTrue(result.items.map { it.label }.containsAll(listOf("@foreach", "@forelse", "@for")))
        assertTrue(result.items.all { it.isSnippet })
    }

    @Test
    fun directivesStayQuietWhereAtIsNotADirective() {
        assertNull(suggest("mail me at a@b|"))
        assertNull(suggest("@@fo|"))
        assertNull(suggest("<style>@media| </style>"))
        assertNull(suggest("<button @cli|>"))
    }

    @Test
    fun phpIsCompletedInsideEchoes() {
        assertTrue("route" in labels("<p>{{ rou| }}</p>"))
        assertTrue("slug" in labels("{!! Str::sl| !!}"))
        assertTrue("route" in labels("<div class=\"{{ rou| }}\">"))
        assertTrue("route" in labels("<p>{{ rou|"))
    }

    @Test
    fun phpIsCompletedInPhpBlocksAndDirectiveArguments() {
        assertTrue("random" in labels("@php\n  \$x = Str::ra|\n@endphp"))
        assertTrue("Auth" in labels("@if (Aut|)\n@endif"))
        assertTrue("current" in labels("@if (count(\$items) > 0 && Route::cur|)\n@endif"))
        assertTrue("user" in labels("@include('partials.x', ['a' => Auth::us|])"))
    }

    @Test
    fun variablesOfLoopsAreInScope() {
        val found = labels("@foreach (\$users as \$user)\n  {{ \$us| }}\n@endforeach")
        assertTrue("\$user" in found)
        assertTrue("\$users" in found)
    }

    @Test
    fun commentsAndVerbatimAreSilent() {
        assertEquals(emptyList<String>(), labels("{{-- Auth::us| --}}"))
        assertEquals(emptyList<String>(), labels("{{-- @fo| --}}"))
        assertEquals(emptyList<String>(), labels("@verbatim\n{{ rou| }}\n@endverbatim"))
    }

    @Test
    fun plainMarkupIsLeftToHtml() {
        assertNull(suggest("<div class=\"a\">te|</div>"))
        assertNull(suggest("{{ \$a }} te|"))
        assertNull(suggest("<script>var a = '{{';</script>\n<p>te|</p>"))
    }

    @Test
    fun directivesAfterABlockAreStillDirectives() {
        assertTrue("@foreach" in labels("@php\n \$x = 1;\n@endphp\n<div>@fo|</div>"))
    }

    @Test
    fun laravelFacadesAndEloquentAreKnown() {
        assertTrue("orderBy" in labels("<?php\nclass Post extends Model {}\nPost::where('a', 1)->ord| "))
        assertTrue("nullable" in labels("<?php\nSchema::create('x', function (Blueprint \$table) {\n  \$table->string('a')->nul|\n});"))
    }

    @Test
    fun bladeIsRewrittenAsPhp() {
        val view = BladeSource.build("@foreach (\$users as \$user)\n{{ \$user->name }}\n@endforeach", 0, "")
        assertTrue(view.php.contains("foreach(\$users as \$user){"))
        assertTrue(view.php.contains("<?php  \$user->name  ?>"))
        assertTrue(view.php.trimEnd().endsWith("<?php } ?>"))
    }

    @Test
    fun laravelDataIsWellFormed() {
        val laravel = data("laravel")
        assertTrue(laravel.globals.any { it.name == "route" })
        assertTrue(laravel.snippets.any { it.name == "routeget" })
        assertTrue(laravel.statics.containsKey("Route"))
        // Union types are written with spaces around the bar; a bare bar would split the column.
        val broken = laravel.globals.filter { it.sig?.startsWith("(") != true && it.kind == SuggestKind.FUNCTION }
        assertTrue(broken.joinToString { it.name }, broken.isEmpty())
        val directives = data("blade").snippets
        assertTrue(directives.all { it.name.startsWith("@") && !it.body.isNullOrEmpty() })
    }
}
