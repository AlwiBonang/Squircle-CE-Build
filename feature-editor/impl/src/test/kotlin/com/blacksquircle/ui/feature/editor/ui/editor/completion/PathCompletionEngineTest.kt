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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PathCompletionEngineTest {

    /** In-memory project: directories end with a slash. */
    private val tree = mapOf(
        "/p" to listOf("src/", "assets/", "index.html", "README.md", ".git/", ".env"),
        "/p/src" to listOf("app.js", "util.js", "style.css", "components/", "main.py"),
        "/p/src/components" to listOf("Button.js", "Card.js"),
        "/p/assets" to listOf("logo.png", "a.zip", "doc.pdf", "tool.so"),
        "/p/pkg" to listOf("__init__.py", "models.py", "views.py", "sub/", "__pycache__/", "notes.txt", "1bad/"),
        "/p/pkg/sub" to listOf("deep.py"),
        "/outside" to listOf("secret.txt"),
    )
    private val listed = ArrayList<String>()

    private val engine = PathCompletionEngine { dir ->
        listed += dir
        tree[dir]?.map { PathEntry(it.removeSuffix("/"), it.endsWith("/")) }
    }
    private val location = PathLocation(fileDir = "/p/src", root = "/p")

    private fun ctx(scope: String, line: String): PathContext {
        val column = line.indexOf('|')
        return PathContextDetector.detect(scope, line.replace("|", ""), column)!!
    }

    private fun labels(result: SuggestResult) = result.items.map { it.label }

    @Test
    fun `dot slash lists the current directory`() {
        val result = engine.suggest(ctx(LanguageScope.HTML, """<img src="./|">"""), location, manual = false)
        assertEquals(listOf("components", "app.js", "main.py", "style.css", "util.js"), labels(result))
        assertEquals(0, result.prefixLength)
    }

    @Test
    fun `dot dot slash lists the parent directory`() {
        val result = engine.suggest(ctx(LanguageScope.HTML, """<img src="../|">"""), location, manual = false)
        assertEquals(listOf("assets", "src", "index.html", "README.md"), labels(result))
    }

    @Test
    fun `nested path and prefix`() {
        val result = engine.suggest(ctx(LanguageScope.HTML, """<script src="components/Bu|">"""), location, manual = false)
        assertEquals(listOf("Button.js"), labels(result))
        assertEquals(2, result.prefixLength)
        val nested = engine.suggest(ctx(LanguageScope.JAVASCRIPT, "import x from '../assets/|'"), location, manual = false)
        assertEquals(4, nested.items.size)
    }

    @Test
    fun `directories get a slash and retrigger, files do not`() {
        val result = engine.suggest(ctx(LanguageScope.HTML, """<img src="./|">"""), location, manual = false)
        val dir = result.items.first { it.label == "components" }
        assertEquals("components/", dir.insertText)
        assertEquals(SuggestKind.FOLDER, dir.kind)
        assertTrue(dir.retrigger)
        val file = result.items.first { it.label == "app.js" }
        assertEquals("app.js", file.insertText)
        assertFalse(file.retrigger)
        assertEquals('/', file.pathSeparator)
    }

    @Test
    fun `web root and filesystem root`() {
        val web = engine.suggest(ctx(LanguageScope.HTML, """<img src="/|">"""), location, manual = false)
        assertEquals(listOf("assets", "src", "index.html", "README.md"), labels(web))
        val absolute = engine.suggest(ctx(LanguageScope.PHP, "include '/p/assets/|';"), location, manual = false)
        assertEquals(4, absolute.items.size)
        val bundler = engine.suggest(ctx(LanguageScope.JAVASCRIPT, "import x from '/assets/|'"), location, manual = false)
        assertEquals(4, bundler.items.size)
    }

    @Test
    fun `never leaves the project root`() {
        assertTrue(engine.suggest(ctx(LanguageScope.HTML, """<img src="../../|">"""), location, manual = false).items.isEmpty())
        assertTrue(engine.suggest(ctx(LanguageScope.HTML, """<img src="../../outside/|">"""), location, manual = false).items.isEmpty())
        assertTrue(engine.suggest(ctx(LanguageScope.PHP, "include '/outside/|';"), location, manual = false).items.isEmpty())
        assertTrue(engine.suggest(ctx(LanguageScope.HTML, """<img src="/../outside/|">"""), location, manual = false).items.isEmpty())
        assertFalse(listed.any { it.startsWith("/outside") })
    }

    @Test
    fun `missing directory gives nothing`() {
        assertTrue(engine.suggest(ctx(LanguageScope.HTML, """<img src="nope/|">"""), location, manual = false).items.isEmpty())
    }

    @Test
    fun `relative path falls back to the project root`() {
        val result = engine.suggest(ctx(LanguageScope.PHP, "include 'assets/|';"), location, manual = false)
        assertEquals(4, result.items.size)
    }

    @Test
    fun `hidden entries need a dot or a manual request`() {
        val root = PathLocation("/p", "/p")
        assertFalse(".git" in labels(engine.suggest(ctx(LanguageScope.HTML, """<img src="|">"""), root, manual = false)))
        assertEquals(listOf(".git", ".env"), labels(engine.suggest(ctx(LanguageScope.HTML, """<img src=".|">"""), root, manual = false)))
        assertTrue(".git" in labels(engine.suggest(ctx(LanguageScope.HTML, """<img src="|">"""), root, manual = true)))
    }

    @Test
    fun `preferred extensions are ranked first`() {
        val result = engine.suggest(ctx(LanguageScope.HTML, """<script src="|">"""), location, manual = false)
        val files = result.items.filter { it.kind != SuggestKind.FOLDER }.sortedBy { it.sortText }.map { it.label }
        assertEquals(listOf("app.js", "util.js"), files.take(2))
        assertEquals("components", result.items.minByOrNull { it.sortText!! }!!.label)
    }

    @Test
    fun `icons come from the existing codicon kinds`() {
        val result = engine.suggest(ctx(LanguageScope.HTML, """<img src="../assets/|">"""), location, manual = false)
        val kinds = result.items.associate { it.label to it.kind }
        assertEquals(SuggestKind.FILE_MEDIA, kinds["logo.png"])
        assertEquals(SuggestKind.FILE_ZIP, kinds["a.zip"])
        assertEquals(SuggestKind.FILE_PDF, kinds["doc.pdf"])
        assertEquals(SuggestKind.FILE_BINARY, kinds["tool.so"])
        assertEquals(SuggestKind.FILE_CODE, PathIcons.kindFor("app.js"))
        assertEquals(SuggestKind.FILE_CODE, PathIcons.kindFor("Dockerfile.Dockerfile"))
        assertEquals(SuggestKind.FILE, PathIcons.kindFor("notes.txt"))
        assertEquals(SuggestKind.FILE, PathIcons.kindFor("LICENSE"))
    }

    @Test
    fun `module specifiers only offer navigation for bare names`() {
        val empty = engine.suggest(ctx(LanguageScope.JAVASCRIPT, "import x from '|'"), location, manual = false)
        assertEquals(listOf("./", "../"), labels(empty))
        assertTrue(empty.items.all { it.retrigger })
        assertEquals(1, engine.suggest(ctx(LanguageScope.JAVASCRIPT, "import x from '..|'"), location, manual = false).prefixLength - 1)
        assertTrue(engine.suggest(ctx(LanguageScope.JAVASCRIPT, "import x from 'react|'"), location, manual = false).items.isEmpty())
    }

    @Test
    fun `dir concatenation brings its own slash`() {
        val root = PathLocation("/p", "/p")
        val result = engine.suggest(ctx(LanguageScope.PHP, "require __DIR__ . '|';"), root, manual = false)
        assertTrue(result.items.any { it.insertText == "/src/" })
        assertTrue(result.items.any { it.insertText == "/index.html" })
        val partial = engine.suggest(ctx(LanguageScope.PHP, "require __DIR__ . 'sr|';"), root, manual = false)
        assertEquals(listOf("/src/"), partial.items.map { it.insertText })
        assertEquals(2, partial.prefixLength)
        val deeper = engine.suggest(ctx(LanguageScope.PHP, "require __DIR__ . '/src/|';"), root, manual = false)
        assertTrue(deeper.items.any { it.insertText == "app.js" })
    }

    @Test
    fun `python modules`() {
        val root = PathLocation("/p/pkg", "/p")
        val relative = engine.suggest(ctx(LanguageScope.PYTHON, "from .|"), root, manual = false)
        assertEquals(listOf("sub", "models", "views"), labels(relative))
        assertEquals("sub.", relative.items.first().insertText)
        assertTrue(relative.items.first().retrigger)
        assertEquals("models", relative.items[1].insertText)
        assertEquals(0, relative.prefixLength)

        val parent = engine.suggest(ctx(LanguageScope.PYTHON, "from ..|"), root, manual = false)
        assertEquals(listOf("assets", "src"), labels(parent))

        val absolute = engine.suggest(ctx(LanguageScope.PYTHON, "import pkg.mo|"), root, manual = false)
        assertEquals(listOf("models"), labels(absolute))
        assertEquals(2, absolute.prefixLength)

        val nested = engine.suggest(ctx(LanguageScope.PYTHON, "import pkg.sub.|"), root, manual = false)
        assertEquals(listOf("deep"), labels(nested))

        val fromImport = engine.suggest(ctx(LanguageScope.PYTHON, "from pkg import su|"), root, manual = false)
        assertEquals("sub", fromImport.items.single().insertText)
        assertFalse(fromImport.items.single().retrigger)
    }

    @Test
    fun `python import without input waits for a request`() {
        val root = PathLocation("/p", "/p")
        assertTrue(engine.suggest(ctx(LanguageScope.PYTHON, "import |"), root, manual = false).items.isEmpty())
        assertFalse(engine.suggest(ctx(LanguageScope.PYTHON, "import |"), root, manual = true).items.isEmpty())
    }

    @Test
    fun `python skips invalid module names`() {
        val root = PathLocation("/p", "/p")
        val all = labels(engine.suggest(ctx(LanguageScope.PYTHON, "import pkg.|"), root, manual = false))
        assertEquals(listOf("sub", "models", "views"), all)
    }

    @Test
    fun `replacement end swallows the rest of the segment and one separator`() {
        val line = "./src/a.js"
        assertEquals(6, PathEdit.replacementEnd(line, 4, '/', directory = true))
        assertEquals(5, PathEdit.replacementEnd(line, 4, '/', directory = false))
        assertEquals(10, PathEdit.replacementEnd(line, 6, '/', directory = false))
        val quoted = "src=\"./ap\">"
        assertEquals(9, PathEdit.replacementEnd(quoted, 9, '/', directory = false))
        assertEquals(8, PathEdit.replacementEnd("pkg.sub.deep", 4, '.', directory = true))
        assertEquals(7, PathEdit.replacementEnd("pkg.sub import x", 4, '.', directory = false))
    }

    @Test
    fun `path math`() {
        assertEquals("/a/c", PathMath.normalize("/a/b/../c/./"))
        assertNull(PathMath.normalize("/a/../../b"))
        assertEquals("/", PathMath.normalize("/"))
        assertTrue(PathMath.isWithin("/p/src", "/p"))
        assertFalse(PathMath.isWithin("/pp/src", "/p"))
        assertTrue(PathMath.isWithin("/anything", "/"))
        assertEquals("/p", PathMath.parent("/p/src"))
        assertEquals("/", PathMath.parent("/p"))
    }
}
