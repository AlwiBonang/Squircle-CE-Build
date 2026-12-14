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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** `from module import <name>` for the modules that are files of the project. The cursor is written as `|`. */
class PythonLocalImportTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val data: CompletionData by lazy {
        val file = listOf(
            "src/main/assets/completion/python.txt",
            "feature-editor/impl/src/main/assets/completion/python.txt",
        ).map(::File).first { it.exists() }
        CompletionData.parse(file.readText())
    }

    private fun write(path: String, text: String): File {
        val file = File(folder.root, path)
        file.parentFile.mkdirs()
        file.writeText(text)
        return file
    }

    private fun labels(editedPath: String, src: String): List<String> {
        val edited = File(folder.root, editedPath)
        val provider = PythonProvider(data) { ProjectRoot(edited.path, folder.root.path) }
        val marker = src.indexOf('|')
        val text = src.removeRange(marker, marker + 1)
        val before = text.substring(0, marker)
        val line = before.count { it == '\n' }
        val column = marker - (before.lastIndexOf('\n') + 1)
        return provider.suggest(ListDocView(text), line, column, false, null).items.map { it.label }
    }

    private val q3 = "\"\"\""

    private val orang = """
        anggotaKeluarga = {
          "bapak" : "Bapak Budi",
        }

        def keluarga():
            '''Daftar anggota keluarga.'''
            def dalam(): pass
            return anggotaKeluarga["bapak"]

        class Orang(Base):
            nama = "x"

        MAX_UMUR = 100
        _rahasia = 1
        x: int = 3
        if True: pass
        flag == 2
        $q3
        def palsu(): pass
        $q3
    """.trimIndent()

    @Test
    fun `names of a module file are suggested`() {
        write("rumah/orang.py", orang)
        write("import.py", "")

        val r = labels("import.py", "from rumah.orang import kelu|")
        assertEquals(setOf("keluarga", "anggotaKeluarga"), r.toSet())

        val all = labels("import.py", "from rumah.orang import |")
        for (name in listOf("anggotaKeluarga", "keluarga", "Orang", "MAX_UMUR", "x")) {
            assertTrue("$name in $all", name in all)
        }
        for (name in listOf("dalam", "palsu", "_rahasia", "nama", "flag", "if")) {
            assertTrue("$name not in $all", name !in all)
        }
        assertTrue("private names on request", "_rahasia" in labels("import.py", "from rumah.orang import _|"))
    }

    @Test
    fun `functions are inserted by name, without a call`() {
        write("rumah/orang.py", orang)
        write("import.py", "")
        val edited = File(folder.root, "import.py")
        val provider = PythonProvider(data) { ProjectRoot(edited.path, folder.root.path) }
        for (src in listOf("from rumah.orang import kelu", "from os import getcw")) {
            val items = provider.suggest(ListDocView(src), 0, src.length, false, null).items
            val function = items.first { it.kind == SuggestKind.FUNCTION }
            val inserted = SnippetCompletionFactory.enrich(function)
            assertEquals(function.label, inserted.insertText)
            assertTrue(!inserted.isSnippet)
        }
        // elsewhere a function still gets its parentheses
        val call = Suggestion(label = "keluarga", kind = SuggestKind.FUNCTION, detail = "def keluarga()")
        assertEquals("keluarga(" + "$" + "{0})", SnippetCompletionFactory.enrich(call).insertText)
    }

    @Test
    fun `second name of a list and other forms`() {
        write("rumah/orang.py", orang)
        write("import.py", "")
        assertTrue("keluarga" in labels("import.py", "from rumah.orang import Orang, kel|"))
        assertTrue("keluarga" in labels("import.py", "from rumah.orang import (Orang, kel|"))
    }

    @Test
    fun `details of a function and a class`() {
        write("rumah/orang.py", "def tambah(a, b=(1, 2), *args) -> int:\n    \"\"\"Jumlahkan dua angka.\"\"\"\n    return a\n\nclass Foo: pass\n")
        val entries = PySymbols.scan(File(folder.root, "rumah/orang.py").readText())
        val tambah = entries.first { it.name == "tambah" }
        assertEquals("(a, b=(1, 2), *args) -> int", tambah.sig)
        assertEquals("Jumlahkan dua angka.", tambah.doc)
        assertEquals(SuggestKind.FUNCTION, tambah.kind)
        assertEquals(SuggestKind.CLASS, entries.first { it.name == "Foo" }.kind)
    }

    @Test
    fun `relative imports and packages`() {
        write("rumah/orang.py", orang)
        write("rumah/__init__.py", "from .orang import keluarga\nfrom os import path as p\nimport json\nVERSI = 1\n")
        write("rumah/main.py", "")
        write("top.py", "def atas(): pass\n")

        assertTrue("keluarga" in labels("rumah/main.py", "from .orang import kel|"))
        assertTrue("atas" in labels("rumah/main.py", "from ..top import at|"))
        val pkg = labels("rumah/main.py", "from . import |")
        for (name in listOf("keluarga", "p", "json", "VERSI")) assertTrue("$name in $pkg", name in pkg)
        assertTrue("package by its name", "VERSI" in labels("top.py", "from rumah import VER|"))
        // a module next to the edited file is found without the folder in front of it
        assertTrue("atas" in labels("rumah/main.py", "from top import at|"))
    }

    @Test
    fun `unknown modules and the standard library`() {
        write("import.py", "")
        assertTrue(labels("import.py", "from hantu.modul import |").isEmpty())
        assertTrue(labels("import.py", "from ../x import |").isEmpty())
        assertTrue("path" in labels("import.py", "from os import pat|"))
    }

    @Test
    fun `a project file shadows the standard library and changes are picked up`() {
        write("json.py", "def punyaku(): pass\n")
        write("import.py", "")
        val first = labels("import.py", "from json import |")
        assertTrue("punyaku" in first && "loads" !in first)

        Thread.sleep(20)
        File(folder.root, "json.py").writeText("def lain(): pass\n" + "x".repeat(10))
        File(folder.root, "json.py").setLastModified(System.currentTimeMillis() + 5_000)
        val second = labels("import.py", "from json import |")
        assertTrue("lain" in second && "punyaku" !in second)
    }

    @Test
    fun `without a project nothing local is offered`() {
        val provider = PythonProvider(data)
        val text = "from rumah.orang import kelu"
        val result = provider.suggest(ListDocView(text), 0, text.length, false, null)
        assertTrue(result.items.isEmpty())
    }
}
