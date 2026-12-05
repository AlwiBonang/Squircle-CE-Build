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

import com.blacksquircle.ui.feature.editor.data.model.LanguageScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathContextTest {

    /** [line] holds a `|` where the cursor is. */
    private fun detect(scope: String, line: String): PathContext? {
        val column = line.indexOf('|')
        return PathContextDetector.detect(scope, line.replace("|", ""), column)
    }

    private fun typed(scope: String, line: String): String? = detect(scope, line)?.typed

    @Test
    fun `html attributes`() {
        assertEquals("./css/", typed(LanguageScope.HTML, """<link rel="stylesheet" href="./css/|">"""))
        assertEquals("", typed(LanguageScope.HTML, """<script src="|"></script>"""))
        assertEquals("im", typed(LanguageScope.HTML, """<img src='im|'>"""))
        assertEquals("/a/b", typed(LanguageScope.HTML, """<a class="x" href = "/a/b|">"""))
        assertEquals(SlashRoot.PROJECT, detect(LanguageScope.HTML, """<img src="/|">""")!!.slashRoot)
    }

    @Test
    fun `html ignores everything else`() {
        assertNull(detect(LanguageScope.HTML, """<div class="a/b|">"""))
        assertNull(detect(LanguageScope.HTML, """<a href="#top|">"""))
        assertNull(detect(LanguageScope.HTML, """<a href="https://example.com/|">"""))
        assertNull(detect(LanguageScope.HTML, """<a href="mailto:a|">"""))
        assertNull(detect(LanguageScope.HTML, """<a href="a.html"|>"""))
        assertNull(detect(LanguageScope.HTML, """<p>don't type src= here|</p>"""))
        assertNull(detect(LanguageScope.HTML, """<img src="{{ url }}/|">"""))
        assertNull(detect(LanguageScope.HTML, """<img src="//cdn.example.com/|">"""))
    }

    @Test
    fun `html hints prefer matching extensions`() {
        assertTrue(".js" in detect(LanguageScope.HTML, """<script src="|">""")!!.preferred)
        assertTrue(".css" in detect(LanguageScope.HTML, """<link rel="stylesheet" href="|">""")!!.preferred)
        assertTrue(".png" in detect(LanguageScope.HTML, """<img src="|">""")!!.preferred)
    }

    @Test
    fun `php includes`() {
        assertEquals("inc/", typed(LanguageScope.PHP, "include 'inc/|';"))
        assertEquals("", typed(LanguageScope.PHP, "require_once(\"|\");"))
        assertEquals("a", typed(LanguageScope.PHP, "require (\"a|\");"))
        assertEquals("./lib/", typed(LanguageScope.PHP, "include_once './lib/|'"))
        assertNull(detect(LanguageScope.PHP, "\$x = 'lib/|';"))
        assertNull(detect(LanguageScope.PHP, "reinclude 'lib/|';"))
    }

    @Test
    fun `php dir concatenation`() {
        val ctx = detect(LanguageScope.PHP, "require_once __DIR__ . '/vendor/|';")!!
        assertEquals("/vendor/", ctx.typed)
        assertEquals(SlashRoot.FILE_DIR, ctx.slashRoot)
        assertTrue(ctx.joinSlash)
        assertNull(detect(LanguageScope.PHP, "require_once \$base . '/vendor/|';"))
    }

    @Test
    fun `php html attributes still work`() {
        assertEquals("img/", typed(LanguageScope.PHP, """<img src="img/|">"""))
    }

    @Test
    fun `javascript modules`() {
        assertEquals("./a/", typed(LanguageScope.JAVASCRIPT, "import x from './a/|'"))
        assertEquals("../", typed(LanguageScope.TYPESCRIPT, "export * from \"../|\""))
        assertEquals("./", typed(LanguageScope.JAVASCRIPT, "import './|'"))
        assertEquals("./u", typed(LanguageScope.JAVASCRIPT, "const m = await import('./u|')"))
        assertEquals("./u", typed(LanguageScope.JAVASCRIPT, "const m = require(\"./u|\")"))
        assertTrue(detect(LanguageScope.JAVASCRIPT, "import x from '|'")!!.specifier)
    }

    @Test
    fun `javascript ordinary code is not a path`() {
        assertNull(detect(LanguageScope.JAVASCRIPT, "const s = 'hello/|'"))
        assertNull(detect(LanguageScope.JAVASCRIPT, "a / b|"))
        assertNull(detect(LanguageScope.JAVASCRIPT, "console.log('x')|"))
        assertNull(detect(LanguageScope.JAVASCRIPT, "import x from 'a' + b + '|'"))
        assertNull(detect(LanguageScope.JAVASCRIPT, "const t = `./\${dir}/|`"))
    }

    @Test
    fun `css urls and imports`() {
        assertEquals("../img/", typed(LanguageScope.CSS, "background: url(../img/|)"))
        assertEquals("img/", typed(LanguageScope.CSS, "background: url('img/|')"))
        assertEquals("", typed(LanguageScope.CSS, "src: url(\"|\")"))
        assertEquals("./base", typed(LanguageScope.CSS, "@import './base|';"))
        assertEquals("partials/", typed(LanguageScope.CSS, "@use \"partials/|\";"))
        assertEquals("b", typed(LanguageScope.CSS, "@import \"a.css\", \"b|\";"))
        assertNull(detect(LanguageScope.CSS, "background: url(a.png) no-repeat|"))
        assertNull(detect(LanguageScope.CSS, "background: url(data:image/png;base64,AA|"))
        assertNull(detect(LanguageScope.CSS, "content: 'x|'"))
    }

    @Test
    fun `css url inside html style`() {
        assertEquals("img/", typed(LanguageScope.HTML, """<div style="background:url(img/|)">"""))
    }

    @Test
    fun `python modules`() {
        val relative = detect(LanguageScope.PYTHON, "from .|")!!
        assertEquals(PathStyle.PY_MODULE, relative.style)
        assertEquals(".", relative.typed)
        assertEquals("..pkg.", detect(LanguageScope.PYTHON, "from ..pkg.|")!!.typed)
        assertEquals("os.pa", typed(LanguageScope.PYTHON, "import os.pa|"))
        val names = detect(LanguageScope.PYTHON, "from pkg import a, mo|")!!
        assertEquals("pkg.mo", names.typed)
        assertTrue(names.fromImport)
        assertEquals(".mo", typed(LanguageScope.PYTHON, "from . import mo|"))
        assertNull(detect(LanguageScope.PYTHON, "x = a.b|"))
    }

    @Test
    fun `python file strings`() {
        assertEquals("data/", typed(LanguageScope.PYTHON, "with open('data/|') as f:"))
        assertEquals("./x/", typed(LanguageScope.PYTHON, "print('./x/|')"))
        assertNull(detect(LanguageScope.PYTHON, "print('data/|')"))
    }

    @Test
    fun `json keys and relative strings`() {
        assertEquals("./dist/", typed(LanguageScope.JSON, """  "main": "./dist/|","""))
        assertEquals("a/", typed(LanguageScope.JSON, """  "extends" : 'a/|'"""))
        assertEquals("../x", typed(LanguageScope.JSON, """  "anything": "../x|""""))
        assertNull(detect(LanguageScope.JSON, """  "name": "dist/|""""))
    }

    @Test
    fun `yaml ini toml`() {
        assertEquals("conf/", typed(LanguageScope.YAML, "path: conf/|"))
        assertEquals("./a", typed(LanguageScope.YAML, "- run: ./a|"))
        assertEquals("src/", typed(LanguageScope.TOML, "include = \"src/|\""))
        assertNull(detect(LanguageScope.YAML, "name: conf/|"))
    }

    @Test
    fun `markdown links`() {
        assertEquals("docs/", typed(LanguageScope.MARKDOWN, "see [guide](docs/|)"))
        assertEquals("", typed(LanguageScope.MARKDOWN, "![logo](|)"))
        assertEquals("img/", typed(LanguageScope.MARKDOWN, "[logo]: img/|"))
        assertNull(detect(LanguageScope.MARKDOWN, "[a](b.md \"ti|"))
        assertNull(detect(LanguageScope.MARKDOWN, "plain text/|"))
    }

    @Test
    fun `c includes`() {
        assertEquals("inc/", typed(LanguageScope.C, "#include \"inc/|\""))
        assertEquals("a", typed(LanguageScope.CPP, "# include \"a|\""))
        assertNull(detect(LanguageScope.C, "#include <std|>"))
    }

    @Test
    fun `shell docker make latex`() {
        assertEquals("./run", typed(LanguageScope.SHELL, "bash ./run|"))
        assertEquals("sc", typed(LanguageScope.SHELL, "source sc|"))
        assertEquals("../x", typed(LanguageScope.SHELL, "FOO=../x|"))
        assertNull(detect(LanguageScope.SHELL, "echo hello|"))
        assertEquals("sr", typed(LanguageScope.DOCKER, "COPY --chown=a sr|"))
        assertNull(detect(LanguageScope.DOCKER, "COPY src ds|"))
        assertEquals("rules/", typed(LanguageScope.MAKE, "include rules/|"))
        assertEquals("fig/", typed(LanguageScope.LATEX, "\\includegraphics[width=1cm]{fig/|}"))
    }

    @Test
    fun `other languages call patterns`() {
        assertEquals("lib/", typed(LanguageScope.RUBY, "require_relative 'lib/|'"))
        assertEquals("a/", typed(LanguageScope.RUST, "include_str!(\"a/|\")"))
        assertEquals("a/", typed(LanguageScope.KOTLIN, "val f = File(\"a/|\")"))
        assertNull(detect(LanguageScope.KOTLIN, "val f = Foo(\"a/|\")"))
        assertEquals("./a/", typed(LanguageScope.KOTLIN, "val s = \"./a/|\""))
    }

    @Test
    fun `plain text never completes`() {
        assertFalse(PathContextDetector.supports(LanguageScope.TEXT))
        assertNull(detect(LanguageScope.TEXT, "'./a/|'"))
    }

    @Test
    fun `cursor edge cases do not crash`() {
        assertNull(PathContextDetector.detect(LanguageScope.HTML, "", 0))
        assertNull(PathContextDetector.detect(LanguageScope.HTML, "src=\"", -5))
        assertNotNull(PathContextDetector.detect(LanguageScope.HTML, "<img src=\"a\">", 10))
        assertNull(PathContextDetector.detect(LanguageScope.HTML, "x".repeat(5000), 5000))
    }
}
