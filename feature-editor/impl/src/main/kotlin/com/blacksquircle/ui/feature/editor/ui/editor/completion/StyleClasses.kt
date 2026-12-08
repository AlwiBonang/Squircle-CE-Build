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

import android.content.Context
import timber.log.Timber
import java.io.File

/** Tailwind CSS utility classes and variants (`hover`, `md`, `dark`...). */
internal class TailwindIndex(val classes: List<String>, val variants: List<String>) {

    companion object {
        val EMPTY = TailwindIndex(emptyList(), emptyList())

        /** One name per line; a line starting with `:` is a variant. */
        fun parse(text: String): TailwindIndex {
            val classes = ArrayList<String>()
            val variants = ArrayList<String>()
            for (line in text.lineSequence()) {
                val name = line.trim()
                if (name.isEmpty()) continue
                if (name.startsWith(":")) variants.add(name.substring(1)) else classes.add(name)
            }
            return TailwindIndex(classes, variants)
        }
    }
}

/** Loads the bundled Tailwind list (`assets/completion/tailwind.txt`) once. */
internal object TailwindData {

    @Volatile
    private var cached: TailwindIndex? = null

    fun load(context: Context): TailwindIndex {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val index = try {
                val appContext = context.applicationContext ?: context
                TailwindIndex.parse(appContext.assets.open("completion/tailwind.txt").bufferedReader().use { it.readText() })
            } catch (e: Throwable) {
                Timber.e(e, "Couldn't load the Tailwind class list")
                TailwindIndex.EMPTY
            }
            cached = index
            return index
        }
    }
}

/**
 * Class names for `class="..."` that come from outside the edited file: the stylesheets it links to, and Tailwind
 * when the page or the project uses it.
 *
 * Only local stylesheets inside the project are read. A Tailwind build contains just the classes the project
 * uses, so the bundled Tailwind list is what offers the rest.
 */
internal class ProjectStyles(
    private val project: (() -> ProjectRoot?)?,
    private val tailwindLoader: () -> TailwindIndex,
) {

    private class CssEntry(val text: String, val classes: List<String>)

    private val cssCache = object : LinkedHashMap<String, CssEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CssEntry>?): Boolean {
            return size > 24
        }
    }

    /** Classes declared by the local stylesheets that [doc] links with `<link rel="stylesheet">`. */
    fun linkedClasses(doc: DocView): List<String> {
        val root = currentProject() ?: return emptyList()
        val head = headText(doc)
        val result = LinkedHashSet<String>()
        for (tag in RE_LINK.findAll(head)) {
            val attrs = tag.value
            if (!RE_STYLESHEET.containsMatchIn(attrs)) continue
            val href = RE_HREF.find(attrs)?.groupValues?.get(1) ?: continue
            val file = locate(href, root) ?: continue
            result.addAll(classesOf(file, root))
            if (result.size >= MAX_CLASSES) break
        }
        return result.toList()
    }

    /** The Tailwind list when the page or the project uses Tailwind, `null` otherwise. */
    fun tailwind(doc: DocView): TailwindIndex? {
        if (!usesTailwind(doc)) return null
        return tailwindLoader().takeIf { it.classes.isNotEmpty() }
    }

    private fun currentProject(): ProjectRoot? {
        return try {
            project?.invoke()
        } catch (e: Exception) {
            null
        }
    }

    private fun usesTailwind(doc: DocView): Boolean {
        if (headText(doc).contains("tailwind", ignoreCase = true)) return true
        val root = currentProject() ?: return false
        val rootPath = root.rootPath
        for (name in TAILWIND_CONFIGS) {
            if (File(rootPath, name).isFile) return true
        }
        val packageJson = ProjectFiles.read(File(rootPath, "package.json").path, rootPath) ?: return false
        return packageJson.contains("\"tailwindcss\"") || packageJson.contains("@tailwindcss/")
    }

    private fun headText(doc: DocView): String {
        val sb = StringBuilder()
        for (i in 0 until minOf(doc.lineCount, MAX_HEAD_LINES)) sb.append(doc.line(i)).append('\n')
        return sb.toString()
    }

    /** Maps the `href` of a stylesheet to a file of the project. */
    private fun locate(rawHref: String, root: ProjectRoot): String? {
        var href = rawHref.trim()
        // `{{ asset('css/app.css') }}` / `<?= url('css/app.css') ?>`: take the quoted path.
        val helper = RE_HELPER.find(href)
        if (helper != null) {
            href = helper.groupValues[1]
        } else if (href.contains("{{") || href.contains("<?") || href.contains("\$")) {
            return null
        }
        if (RE_SCHEME.containsMatchIn(href) || href.startsWith("//")) return null
        href = href.substringBefore('?').substringBefore('#')
        if (href.isEmpty()) return null

        val fileDir = File(root.filePath).parent ?: root.rootPath
        val candidates = ArrayList<File>()
        if (href.startsWith("/")) {
            val relative = href.trimStart('/')
            candidates.add(File(root.rootPath, relative))
            candidates.add(File(File(root.rootPath, "public"), relative))
        } else {
            candidates.add(File(fileDir, href))
            candidates.add(File(root.rootPath, href))
            candidates.add(File(File(root.rootPath, "public"), href))
        }
        return candidates.firstOrNull { it.isFile }?.path
    }

    private fun classesOf(path: String, root: ProjectRoot): List<String> {
        val text = ProjectFiles.read(path, root.rootPath) ?: return emptyList()
        synchronized(cssCache) {
            val hit = cssCache[path]
            if (hit != null && hit.text === text) return hit.classes
        }
        val classes = extractClasses(text)
        synchronized(cssCache) { cssCache[path] = CssEntry(text, classes) }
        return classes
    }

    companion object {

        private const val MAX_HEAD_LINES = 600
        private const val MAX_CLASSES = 20_000
        private val TAILWIND_CONFIGS = listOf(
            "tailwind.config.js", "tailwind.config.cjs", "tailwind.config.mjs", "tailwind.config.ts",
        )

        private val RE_LINK = safeRegex("""<link\b[^>]*>""", RegexOption.IGNORE_CASE)
        private val RE_STYLESHEET = safeRegex("""\brel\s*=\s*["']?stylesheet""", RegexOption.IGNORE_CASE)
        private val RE_HREF = safeRegex("""\bhref\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        private val RE_HELPER = safeRegex("""\b(?:asset|url|mix|secure_asset)\(\s*['"]([^'"]+)['"]""")
        private val RE_SCHEME = safeRegex("""^[A-Za-z][A-Za-z0-9+.-]*:""")
        private val RE_COMMENT = safeRegex("""/\*[\s\S]*?\*/""")
        private val RE_CLASS = safeRegex("""\.((?:\\.|[_a-zA-Z0-9-])+)""")
        private val RE_ESCAPE = safeRegex("""\\(.)""")

        /**
         * The class selectors of a stylesheet, unescaped (`.md\:flex` is `md:flex`).
         * Only rule preludes are read, so values like `url(a.png)` or `0.5rem` are never taken for classes.
         */
        fun extractClasses(css: String): List<String> {
            val found = LinkedHashSet<String>()
            val clean = RE_COMMENT.replace(css, " ")
            val segment = StringBuilder()
            var quote: Char? = null
            for (c in clean) {
                if (quote != null) {
                    segment.append(' ')
                    if (c == quote) quote = null
                    continue
                }
                when (c) {
                    '"', '\'' -> {
                        quote = c
                        segment.append(' ')
                    }
                    '{' -> {
                        collect(segment.toString(), found)
                        segment.setLength(0)
                    }
                    '}', ';' -> segment.setLength(0)
                    else -> segment.append(c)
                }
                if (found.size >= MAX_CLASSES) break
            }
            return found.toList()
        }

        private fun collect(prelude: String, into: MutableSet<String>) {
            val text = prelude.trim()
            if (text.isEmpty() || text.startsWith("@")) return
            for (m in RE_CLASS.findAll(text)) {
                val name = RE_ESCAPE.replace(m.groupValues[1], "$1")
                val first = name.firstOrNull() ?: continue
                if (first.isLetter() || first == '_' || first == '-') into.add(name)
            }
        }
    }
}
