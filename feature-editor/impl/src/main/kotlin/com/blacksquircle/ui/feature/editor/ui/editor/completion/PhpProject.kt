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
 * Finds the PHP files whose symbols are visible from the edited file:
 *
 * - files named by `include` / `require` (and `_once`), also when the path is built with `__DIR__`,
 *   `dirname(...)` or a constant defined with `define()` / `const`;
 * - classes named by `use`, `extends` and `implements`, and classes of the file's own namespace, found through the
 *   `psr-4` section of `composer.json` or, without it, by file name and namespace folders.
 *
 * The files found are searched in turn (a few levels deep), so a class that extends a class from another file works.
 * Paths that are only known at run time (`require $file;`) are skipped.
 */
internal object PhpProject {

    private const val MAX_FILES = 40
    private const val MAX_DEPTH = 3
    private const val MAX_GUESSES = 60
    private const val MAX_STATEMENT = 400

    private val RE_NAMESPACE = safeRegex("""(?m)^\s*namespace\s+([\w\\]+)\s*[;{]""")
    private val RE_USE = safeRegex("""(?m)^\s*use\s+([^;]+);""")
    private val RE_INHERIT = safeRegex("""\b(?:extends|implements)\s+([\w\\]+(?:\s*,\s*[\w\\]+)*)""")
    private val RE_INCLUDE = safeRegex("""\b(?:include_once|require_once|include|require)\b""")
    private val RE_CAPITAL = safeRegex("""\b[A-Z][A-Za-z0-9_]{2,}\b""")

    private class FileScan(
        val includes: List<String>,
        val classes: List<ClassRef>,
    )

    private class ClassRef(val fqn: String, val strict: Boolean)

    private class Context(val project: ProjectRoot, val root: String, val self: String) {
        val psr4 by lazy { ProjectFiles.psr4(root) }
        val index by lazy { ProjectFiles.phpIndex(root) }
    }

    /** The scan of a project file, kept while its text is unchanged. */
    private class ScanEntry(val text: String, val scan: FileScan)

    private val scans = object : LinkedHashMap<String, ScanEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ScanEntry>?): Boolean {
            return size > 96
        }
    }

    /**
     * @param raw the text of the edited document
     * @param code the same text with comments and strings blanked out (same length)
     * @return the project files in the order they were found, never the edited file itself
     */
    fun sources(project: ProjectRoot, raw: String, code: String): List<ProjectFile> {
        val root = ProjectFiles.canonical(project.rootPath) ?: return emptyList()
        val self = ProjectFiles.canonical(project.filePath) ?: project.filePath
        val ctx = Context(project, root, self)

        val seen = HashSet<String>()
        seen.add(self)
        val found = ArrayList<ProjectFile>()
        val queue = ArrayDeque<Pair<ProjectFile, Int>>()

        fun add(path: String?, depth: Int) {
            if (path == null || found.size >= MAX_FILES) return
            val canonical = ProjectFiles.canonical(path) ?: return
            if (!seen.add(canonical)) return
            val text = ProjectFiles.read(canonical, root) ?: return
            val file = ProjectFile(canonical, text)
            found.add(file)
            if (depth < MAX_DEPTH) queue.addLast(file to depth + 1)
        }

        val own = scan(raw, code, self, listOf(raw), ctx, guessNamespace = true)
        for (path in own.includes) add(path, 0)
        for (ref in own.classes) add(resolveClass(ref, ctx), 0)

        while (queue.isNotEmpty() && found.size < MAX_FILES) {
            val (file, depth) = queue.removeFirst()
            val result = scanFile(file, raw, ctx)
            for (path in result.includes) add(path, depth)
            for (ref in result.classes) add(resolveClass(ref, ctx), depth)
        }
        return found
    }

    private fun scanFile(file: ProjectFile, currentRaw: String, ctx: Context): FileScan {
        synchronized(scans) {
            val hit = scans[file.path]
            if (hit != null && hit.text === file.text) return hit.scan
        }
        val code = String(LexicalScanner.scan(file.text, Syntax.PHP, 0).masked)
        val result = scan(file.text, code, file.path, listOf(file.text, currentRaw), ctx, guessNamespace = false)
        synchronized(scans) { scans[file.path] = ScanEntry(file.text, result) }
        return result
    }

    private fun scan(
        raw: String,
        code: String,
        filePath: String,
        constantSources: List<String>,
        ctx: Context,
        guessNamespace: Boolean,
    ): FileScan {
        val dir = File(filePath).parent ?: ctx.root
        return FileScan(
            includes = includesOf(raw, code, dir, filePath, constantSources, ctx),
            classes = classRefsOf(code, guessNamespace),
        )
    }

    // ---------------------------------------------------------------------------------------------
    // include / require
    // ---------------------------------------------------------------------------------------------

    private fun includesOf(
        raw: String,
        code: String,
        dir: String,
        filePath: String,
        constantSources: List<String>,
        ctx: Context,
    ): List<String> {
        val result = ArrayList<String>()
        val eval = PathEval(dir, filePath, constantSources)
        val limit = minOf(raw.length, code.length)
        for (m in RE_INCLUDE.findAll(code)) {
            val before = if (m.range.first > 0) code[m.range.first - 1] else ' '
            if (before == '>' || before == ':' || before == '$') continue // `$a->include()`, `A::require()`
            val start = m.range.last + 1
            if (start >= limit) continue
            val end = raw.indexOf(';', start).let { if (it < 0 || it > start + MAX_STATEMENT) minOf(limit, start + MAX_STATEMENT) else it }
            val path = eval.eval(raw.substring(start, end)) ?: continue
            val resolved = locate(path, dir, ctx) ?: continue
            result.add(resolved)
        }
        return result
    }

    /** `include` looks next to the including file, next to the edited file and in the project root. */
    private fun locate(path: String, dir: String, ctx: Context): String? {
        if (path.isBlank()) return null
        val bases = ArrayList<String>()
        if (path.startsWith("/")) {
            bases.add("")
            bases.add(ctx.root)
        } else {
            bases.add(dir)
            File(ctx.self).parent?.let { bases.add(it) }
            bases.add(ctx.root)
        }
        for (base in bases) {
            val file = if (base.isEmpty()) File(path) else File(base, path)
            if (file.isFile) return file.path
        }
        return null
    }

    /** Evaluates the path expression of an `include`: strings, `__DIR__`, `__FILE__`, `dirname()` and constants. */
    private class PathEval(
        private val dir: String,
        private val file: String,
        private val constantSources: List<String>,
    ) {

        fun eval(expr: String, depth: Int = 0): String? {
            if (depth > 5) return null
            var s = expr.trim()
            while (s.length >= 2 && s.first() == '(' && closing(s, 0) == s.length - 1) {
                s = s.substring(1, s.length - 1).trim()
            }
            if (s.isEmpty()) return null
            val sb = StringBuilder()
            for (part in splitTop(s, '.')) {
                sb.append(atom(part.trim(), depth) ?: return null)
            }
            return sb.toString()
        }

        private fun atom(a: String, depth: Int): String? {
            if (a.isEmpty()) return null
            val first = a[0]
            if ((first == '\'' || first == '"') && a.length >= 2 && a.last() == first) {
                val inner = a.substring(1, a.length - 1)
                if (first == '"' && (inner.contains('$') || inner.contains('{'))) return null
                return inner
            }
            if (a == "__DIR__") return dir
            if (a == "__FILE__") return file
            if (a.startsWith("dirname")) {
                val open = a.indexOf('(')
                if (open < 0 || closing(a, open) != a.length - 1) return null
                val args = splitTop(a.substring(open + 1, a.length - 1), ',')
                var path = eval(args[0], depth + 1) ?: return null
                val levels = if (args.size > 1) args[1].trim().toIntOrNull() ?: return null else 1
                repeat(levels) { path = File(path).parent ?: return null }
                return path
            }
            if (a.startsWith("realpath(") && a.endsWith(")")) {
                return eval(a.substring(9, a.length - 1), depth + 1)
            }
            if (CONSTANT.matches(a)) return constant(a, depth)
            return null
        }

        private fun constant(name: String, depth: Int): String? {
            val escaped = Regex.escape(name)
            val define = Regex("""\bdefine\s*\(\s*['"]$escaped['"]\s*,\s*([^;]*?)\)\s*;""")
            val declared = Regex("""\bconst\s+$escaped\s*=\s*([^;]+);""")
            for (source in constantSources) {
                val expr = define.find(source)?.groupValues?.get(1)
                    ?: declared.find(source)?.groupValues?.get(1)
                    ?: continue
                return eval(expr, depth + 1)
            }
            return null
        }

        /** Index of the `)` that closes the `(` at [open], skipping strings; -1 when there is none. */
        private fun closing(s: String, open: Int): Int {
            var depth = 0
            var quote: Char? = null
            var i = open
            while (i < s.length) {
                val c = s[i]
                if (quote != null) {
                    if (c == '\\') i++ else if (c == quote) quote = null
                } else if (c == '\'' || c == '"') {
                    quote = c
                } else if (c == '(') {
                    depth++
                } else if (c == ')') {
                    depth--
                    if (depth == 0) return i
                }
                i++
            }
            return -1
        }

        /** Splits at [separator] outside strings and brackets. */
        private fun splitTop(s: String, separator: Char): List<String> {
            val parts = ArrayList<String>()
            var depth = 0
            var quote: Char? = null
            var start = 0
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (quote != null) {
                    if (c == '\\') i++ else if (c == quote) quote = null
                } else if (c == '\'' || c == '"') {
                    quote = c
                } else if (c == '(') {
                    depth++
                } else if (c == ')') {
                    depth--
                } else if (c == separator && depth == 0) {
                    parts.add(s.substring(start, i))
                    start = i + 1
                }
                i++
            }
            parts.add(s.substring(start))
            return parts
        }

        private companion object {
            val CONSTANT = Regex("""[A-Za-z_][A-Za-z0-9_]*""")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // classes
    // ---------------------------------------------------------------------------------------------

    private fun classRefsOf(code: String, guessNamespace: Boolean): List<ClassRef> {
        val namespace = RE_NAMESPACE.find(code)?.groupValues?.get(1).orEmpty()
        val imports = LinkedHashMap<String, String>() // alias -> fully qualified name

        for (m in RE_USE.findAll(code)) {
            val body = m.groupValues[1].trim()
            if (body.startsWith("function ") || body.startsWith("const ") || body.startsWith("(")) continue
            val open = body.indexOf('{')
            if (open >= 0) {
                val prefix = body.substring(0, open).trim()
                val inner = body.substring(open + 1).substringBefore('}')
                for (item in inner.split(',')) addImport(imports, prefix + item.trim())
            } else {
                for (item in body.split(',')) addImport(imports, item.trim())
            }
        }

        val refs = LinkedHashMap<String, ClassRef>()
        for ((_, fqn) in imports) refs.putIfAbsent(fqn, ClassRef(fqn, strict = false))

        for (m in RE_INHERIT.findAll(code)) {
            for (name in m.groupValues[1].split(',')) {
                val n = name.trim()
                if (n.isEmpty()) continue
                val fqn = when {
                    n.startsWith("\\") -> n.trimStart('\\')
                    imports.containsKey(n.substringBefore('\\')) ->
                        imports.getValue(n.substringBefore('\\')) + n.removePrefix(n.substringBefore('\\'))
                    namespace.isNotEmpty() -> "$namespace\\$n"
                    else -> n
                }
                refs.putIfAbsent(fqn, ClassRef(fqn, strict = false))
            }
        }

        if (guessNamespace) {
            var guesses = 0
            for (m in RE_CAPITAL.findAll(code)) {
                if (guesses >= MAX_GUESSES) break
                val word = m.value
                if (imports.containsKey(word)) continue
                val fqn = if (namespace.isEmpty()) word else "$namespace\\$word"
                if (refs.containsKey(fqn)) continue
                refs[fqn] = ClassRef(fqn, strict = true)
                guesses++
            }
        }
        return refs.values.toList()
    }

    private fun addImport(imports: MutableMap<String, String>, item: String) {
        if (item.isEmpty()) return
        val fqn = item.substringBefore(" as ").trim().trimStart('\\')
        val alias = if (item.contains(" as ")) item.substringAfter(" as ").trim() else fqn.substringAfterLast('\\')
        if (fqn.isNotEmpty() && alias.isNotEmpty()) imports[alias] = fqn
    }

    private fun resolveClass(ref: ClassRef, ctx: Context): String? {
        val segments = ref.fqn.split('\\')
        val short = segments.last()
        if (short.isEmpty()) return null

        for ((prefix, dirs) in ctx.psr4) {
            if (!ref.fqn.startsWith(prefix)) continue
            val relative = ref.fqn.substring(prefix.length).replace('\\', '/') + ".php"
            for (dir in dirs) {
                val file = File(File(ctx.root, dir), relative)
                if (file.isFile) return file.path
            }
        }

        val candidates = ctx.index[short.lowercase()] ?: return null
        val namespace = segments.dropLast(1)
        val selfDir = File(ctx.self).parent
        var best: String? = null
        var bestScore = -1
        for (path in candidates) {
            val score = folderMatch(namespace, path)
            if (score > bestScore) {
                best = path
                bestScore = score
            }
        }
        val path = best ?: return null
        return when {
            bestScore > 0 -> path
            ref.strict -> path.takeIf { File(it).parent == selfDir }
            else -> path.takeIf { candidates.size == 1 }
        }
    }

    /** How many folders at the end of [path] are named like the end of [namespace] (`App\Models` ~ `app/Models`). */
    private fun folderMatch(namespace: List<String>, path: String): Int {
        val folders = File(path).parent?.split('/')?.filter { it.isNotEmpty() } ?: return 0
        var score = 0
        var i = namespace.size - 1
        var j = folders.size - 1
        while (i >= 0 && j >= 0 && namespace[i].equals(folders[j], ignoreCase = true)) {
            score++
            i--
            j--
        }
        return score
    }
}
