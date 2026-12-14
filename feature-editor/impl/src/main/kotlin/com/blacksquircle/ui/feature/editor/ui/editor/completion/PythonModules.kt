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

import java.io.File

/**
 * The module-level names of a Python source file: functions, classes and variables.
 *
 * Comments and strings are masked first, so a `def` inside a docstring is never taken for a declaration.
 * Only lines that start in the first column count; nested code is not visible from `from module import ...`.
 */
internal object PySymbols {

    private val DEF = safeRegex("""^(?:async[ \t]+)?def[ \t]+([A-Za-z_]\w*)[ \t]*\(""")
    private val CLASS = safeRegex("""^class[ \t]+([A-Za-z_]\w*)""")
    private val ASSIGN = safeRegex("""^([A-Za-z_]\w*)[ \t]*(?::[^=\n]*)?=(?!=)""")
    private val FROM_IMPORT = safeRegex("""^from[ \t]+[.\w]+[ \t]+import[ \t]+([^\n]+)${'$'}""")
    private val IMPORT = safeRegex("""^import[ \t]+([^\n]+)${'$'}""")
    private val RETURN_TYPE = safeRegex("""^[ \t]*->[ \t]*([^:\n]+)""")
    private val SPACES = safeRegex("""\s+""")
    private val IDENTIFIER = safeRegex("""^[A-Za-z_]\w*${'$'}""")

    private val KEYWORDS = setOf(
        "if", "else", "elif", "try", "except", "finally", "for", "while", "with", "match", "case", "lambda",
        "return", "yield", "pass", "break", "continue", "raise", "assert", "del", "global", "nonlocal",
        "import", "from", "as", "in", "is", "not", "and", "or", "None", "True", "False", "async", "await",
    )

    /**
     * @param includeImports also list the names a file imports (the way a package's `__init__.py` re-exports things)
     */
    fun scan(text: String, includeImports: Boolean = false): List<Entry> {
        if (text.isEmpty()) return emptyList()
        val masked = String(LexicalScanner.scan(text, Syntax.PYTHON, 0).masked)
        val out = LinkedHashMap<String, Entry>()

        var start = 0
        while (start < masked.length) {
            var end = masked.indexOf('\n', start)
            if (end < 0) end = masked.length
            val first = masked[start]
            if (first != ' ' && first != '\t' && first != '\r' && first != '\n') {
                val line = masked.substring(start, end).trimEnd()
                scanLine(line, text, start, end, includeImports, out)
            }
            start = end + 1
        }
        return out.values.toList()
    }

    private fun scanLine(
        line: String,
        raw: String,
        start: Int,
        end: Int,
        includeImports: Boolean,
        out: MutableMap<String, Entry>,
    ) {
        DEF.find(line)?.let { m ->
            val name = m.groupValues[1]
            val open = m.range.last + 1
            val close = matchingParen(line, open)
            val rawLine = raw.substring(start, end)
            val params = (if (close >= 0) rawLine.substring(open, close) else rawLine.substring(open) + "…")
                .trim().replace(SPACES, " ")
            val ret = if (close >= 0) RETURN_TYPE.find(rawLine.substring(close + 1))?.groupValues?.get(1)?.trim() else null
            out[name] = Entry(
                kind = SuggestKind.FUNCTION,
                name = name,
                sig = "($params)" + (ret?.let { " -> $it" } ?: ""),
                doc = docstringAfter(raw, end),
                ret = ret,
            )
            return
        }
        CLASS.find(line)?.let { m ->
            val name = m.groupValues[1]
            out[name] = Entry(kind = SuggestKind.CLASS, name = name, doc = docstringAfter(raw, end))
            return
        }
        if (includeImports) {
            if (importedNames(line, out)) return
        }
        ASSIGN.find(line)?.let { m ->
            val name = m.groupValues[1]
            if (name in KEYWORDS) return
            val constant = name == name.uppercase() && name.any { it.isLetter() }
            out[name] = Entry(kind = if (constant) SuggestKind.CONSTANT else SuggestKind.VARIABLE, name = name)
        }
    }

    /** `from x import a, b as c` and `import x.y as z`; the lists inside parentheses span lines and are skipped. */
    private fun importedNames(line: String, out: MutableMap<String, Entry>): Boolean {
        FROM_IMPORT.find(line)?.let { m ->
            for (part in m.groupValues[1].split(',')) {
                val name = part.trim().substringAfterLast(" as ").trim()
                if (IDENTIFIER.matches(name)) out.putIfAbsent(name, Entry(kind = SuggestKind.VARIABLE, name = name))
            }
            return true
        }
        IMPORT.find(line)?.let { m ->
            for (part in m.groupValues[1].split(',')) {
                val trimmed = part.trim()
                val alias = if (trimmed.contains(" as ")) trimmed.substringAfterLast(" as ").trim() else trimmed.substringBefore('.')
                if (IDENTIFIER.matches(alias)) out.putIfAbsent(alias, Entry(kind = SuggestKind.MODULE, name = alias))
            }
            return true
        }
        return false
    }

    /** Index of the `)` that closes the `(` before [from], or -1 when the line ends first. */
    private fun matchingParen(line: String, from: Int): Int {
        var depth = 1
        for (i in from until line.length) {
            when (line[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return i
            }
        }
        return -1
    }

    /** First line of the docstring that follows the declaration ending at [declarationEnd], if there is one. */
    private fun docstringAfter(raw: String, declarationEnd: Int): String? {
        var start = declarationEnd + 1
        if (start >= raw.length) return null
        var end = raw.indexOf('\n', start)
        if (end < 0) end = raw.length
        val line = raw.substring(start, end).trim()
        val quote = when {
            line.startsWith("\"\"\"") -> "\"\"\""
            line.startsWith("'''") -> "'''"
            else -> return null
        }
        val body = line.substring(3)
        val closing = body.indexOf(quote)
        val text = (if (closing >= 0) body.substring(0, closing) else body).trim()
        return text.takeIf { it.isNotEmpty() }?.take(200)
    }
}

/** A project file that a `from module import ...` statement refers to. */
internal class PyLocalModule(val fileName: String, val entries: List<Entry>)

/**
 * Finds the file of a module of the project (`rumah.orang` is `rumah/orang.py` or `rumah/orang/__init__.py`, searched
 * from the project folder and from the folder of the edited file) and lists its names. Runs on Sora's completion
 * thread, so file reads and parsed results are cached.
 */
internal class PythonModules(private val project: (() -> ProjectRoot?)?) {

    private class Parsed(val text: String, val entries: List<Entry>)

    private val parsed = object : LinkedHashMap<String, Parsed>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Parsed>?): Boolean {
            return size > 24
        }
    }

    /** @return `null` when [module] isn't a file of the project. */
    fun lookup(module: String): PyLocalModule? {
        val root = try {
            project?.invoke()
        } catch (e: Exception) {
            null
        } ?: return null

        val path = locate(module, root) ?: return null
        val text = ProjectFiles.read(path, root.rootPath) ?: return null
        val entries = synchronized(parsed) {
            val hit = parsed[path]
            if (hit != null && hit.text === text) {
                hit.entries
            } else {
                PySymbols.scan(text, includeImports = path.endsWith("/__init__.py")).also { parsed[path] = Parsed(text, it) }
            }
        }
        return PyLocalModule(path.substringAfterLast('/'), entries)
    }

    /** The path of the file of [module], or `null`. A leading dot is the folder of the edited file, two dots its parent. */
    internal fun locate(module: String, root: ProjectRoot): String? {
        val dots = module.takeWhile { it == '.' }.length
        val parts = module.substring(dots).split('.').filter { it.isNotEmpty() }
        if (parts.any { !isIdentifier(it) }) return null
        if (dots == 0 && parts.isEmpty()) return null

        val fileDir = File(root.filePath).parent ?: return null
        val bases = if (dots > 0) {
            var dir: File? = File(fileDir)
            repeat(dots - 1) { dir = dir?.parentFile }
            listOfNotNull(dir?.path)
        } else {
            listOf(root.rootPath, fileDir).distinct()
        }

        val relative = parts.joinToString("/")
        val current = ProjectFiles.canonical(root.filePath)
        for (base in bases) {
            val folder = if (relative.isEmpty()) base else "$base/$relative"
            val candidates = if (relative.isEmpty()) listOf("$folder/__init__.py") else listOf("$folder.py", "$folder/__init__.py")
            for (candidate in candidates) {
                val canonical = ProjectFiles.canonical(candidate) ?: continue
                if (canonical == current) continue
                if (ProjectFiles.read(candidate, root.rootPath) != null) return candidate
            }
        }
        return null
    }

    private fun isIdentifier(name: String): Boolean {
        return name.isNotEmpty() && !name[0].isDigit() && name.all { it == '_' || it.isLetterOrDigit() }
    }
}
