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

import com.blacksquircle.ui.feature.editor.data.model.FileAssociation
import com.blacksquircle.ui.feature.editor.data.model.LanguageScope
import com.blacksquircle.ui.filesystem.base.model.FileModel

/** A child of a directory. */
internal class PathEntry(val name: String, val isDirectory: Boolean)

/** Source of directory listings. Implementations may block; they are called from the completion thread only. */
internal fun interface DirectoryLister {
    /**
     * @param dir absolute, normalized path (`/a/b`) of the directory
     * @return its children, or `null` when it doesn't exist or can't be read
     */
    fun list(dir: String): List<PathEntry>?
}

/** Provides path suggestions for the line the cursor is on, or `null` when the cursor isn't inside a path. */
internal fun interface PathSuggestSource {
    fun suggest(scope: String, line: String, column: Int, manual: Boolean): SuggestResult?
}

/**
 * Where the edited file lives.
 *
 * @property fileDir directory of the edited file
 * @property root outermost directory path completion may look into (the project root)
 */
internal class PathLocation(val fileDir: String, val root: String)

/** Operations on absolute, `/` separated paths. */
internal object PathMath {

    /** Resolves `.` and `..`. Returns `null` when the path climbs above `/`. */
    fun normalize(path: String): String? {
        val out = ArrayList<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (out.isEmpty()) return null else out.removeAt(out.size - 1)
                else -> out.add(segment)
            }
        }
        return "/" + out.joinToString("/")
    }

    fun isWithin(path: String, root: String): Boolean {
        return root == "/" || path == root || path.startsWith("$root/")
    }

    fun parent(path: String): String {
        return path.substringBeforeLast('/', "").ifEmpty { "/" }
    }
}

/** How much of the text after the cursor a path suggestion replaces. */
internal object PathEdit {

    private const val STOPS = " \t\"'`)]}>,;|<?#&"

    /**
     * Index (exclusive) up to which accepting a path suggestion replaces the line.
     *
     * The rest of the segment under the cursor is replaced too, so `./sr|c/a.js` + `src/` gives `./src/a.js`.
     * When a directory is accepted, the separator that follows is swallowed so it isn't doubled.
     */
    fun replacementEnd(line: String, column: Int, separator: Char, directory: Boolean): Int {
        var i = column.coerceIn(0, line.length)
        while (i < line.length) {
            val c = line[i]
            if (c == separator || c in STOPS) break
            i++
        }
        if (directory && i < line.length && line[i] == separator) i++
        return i
    }
}

/** Picks the codicon of a file from its name. Built on the same associations the file explorer uses. */
internal object PathIcons {

    private val BINARY = FileModel.APPLICATION.toSet() + setOf(
        ".so", ".bin", ".exe", ".dll", ".class", ".dex", ".o", ".a", ".dylib", ".wasm",
    )

    fun kindFor(name: String): SuggestKind {
        val extension = "." + name.substringAfterLast('.')
        val lower = extension.lowercase()
        return when {
            lower in FileModel.IMAGE || lower in FileModel.AUDIO || lower in FileModel.VIDEO -> SuggestKind.FILE_MEDIA
            lower == ".pdf" -> SuggestKind.FILE_PDF
            lower in FileModel.ARCHIVE -> SuggestKind.FILE_ZIP
            lower in BINARY -> SuggestKind.FILE_BINARY
            else -> {
                val language = FileAssociation.guessLanguageByName(name, extension)
                if (language != null && language != LanguageScope.TEXT) SuggestKind.FILE_CODE else SuggestKind.FILE
            }
        }
    }
}

/**
 * Turns a [PathContext] into suggestions using real directory listings.
 *
 * Pure Kotlin (no Android types) so it can be unit tested on the JVM.
 */
internal class PathCompletionEngine(private val lister: DirectoryLister) {

    fun suggest(context: PathContext, location: PathLocation, manual: Boolean): SuggestResult {
        return when (context.style) {
            PathStyle.SLASH -> suggestPaths(context, location, manual)
            PathStyle.PY_MODULE -> suggestModules(context, location, manual)
        }
    }

    // region Slash separated paths

    private fun suggestPaths(context: PathContext, location: PathLocation, manual: Boolean): SuggestResult {
        val typed = context.typed
        if (context.specifier && !typed.startsWith("/") && !typed.contains('/')) {
            return navigation(typed)
        }

        // `__DIR__ . '|'`: the entries have to bring their own leading slash.
        val lead = if (context.joinSlash && !typed.contains('/')) "/" else ""
        val effective = lead + typed
        val slash = effective.lastIndexOf('/')
        val dirPart = effective.substring(0, slash + 1)
        val prefix = effective.substring(slash + 1)

        val entries = listDirectory(context, location, dirPart) ?: return SuggestResult.NONE
        val showHidden = manual || prefix.startsWith(".")
        val lowPrefix = prefix.lowercase()

        val visible = entries.asSequence()
            .filter { showHidden || !it.name.startsWith(".") }
            .filter { !prefix.startsWith(".") || it.name.startsWith(".") }
            .filter { lowPrefix.isEmpty() || isSubsequence(lowPrefix, it.name.lowercase()) }
            .sortedWith(compareBy<PathEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(MAX_ITEMS)
            .toList()
        if (visible.isEmpty()) return SuggestResult.NONE

        val items = visible.map { entry ->
            val sortName = entry.name.lowercase()
            if (entry.isDirectory) {
                Suggestion(
                    label = entry.name,
                    kind = SuggestKind.FOLDER,
                    insertText = lead + entry.name + "/",
                    sortText = "0$sortName",
                    pathSeparator = '/',
                    retrigger = true,
                )
            } else {
                val wanted = context.preferred.isNotEmpty() && extensionOf(entry.name) in context.preferred
                Suggestion(
                    label = entry.name,
                    kind = PathIcons.kindFor(entry.name),
                    insertText = lead + entry.name,
                    sortText = (if (wanted) "1" else "2") + sortName,
                    pathSeparator = '/',
                )
            }
        }
        return SuggestResult(prefix.length, items)
    }

    /** Module specifiers: only `./` and `../` start a path, the rest is a package name. */
    private fun navigation(typed: String): SuggestResult {
        if (typed.isNotEmpty() && !typed.startsWith(".")) return SuggestResult.NONE
        val items = listOf("./", "../").map { label ->
            Suggestion(
                label = label,
                kind = SuggestKind.FOLDER,
                insertText = label,
                sortText = "0$label",
                pathSeparator = '/',
                retrigger = true,
            )
        }
        return SuggestResult(typed.length, items)
    }

    /**
     * Lists the directory [dirPart] refers to, or `null` when it is outside the permitted root, missing or unreadable.
     */
    private fun listDirectory(context: PathContext, location: PathLocation, dirPart: String): List<PathEntry>? {
        val absolute = dirPart.startsWith("/")
        val raw = when {
            !absolute -> location.fileDir + "/" + dirPart
            context.slashRoot == SlashRoot.PROJECT -> location.root + dirPart
            context.slashRoot == SlashRoot.FILE_DIR -> location.fileDir + dirPart
            else -> dirPart
        }
        val dir = resolve(raw, location.root) ?: return null
        lister.list(dir)?.let { return it }

        // `include 'lib/x.php'` is often meant relative to the project root.
        if (!absolute && dirPart.isNotEmpty() && location.fileDir != location.root) {
            val fromRoot = resolve(location.root + "/" + dirPart, location.root) ?: return null
            return lister.list(fromRoot)
        }
        return null
    }

    private fun resolve(raw: String, root: String): String? {
        val normalized = PathMath.normalize(raw) ?: return null
        return normalized.takeIf { PathMath.isWithin(it, root) }
    }

    // endregion

    // region Python modules

    private fun suggestModules(context: PathContext, location: PathLocation, manual: Boolean): SuggestResult {
        val typed = context.typed
        val dots = typed.takeWhile { it == '.' }.length
        val rest = typed.substring(dots)
        // `import |` would list the whole project; wait until the user asks or types something.
        if (dots == 0 && rest.isEmpty() && !manual) return SuggestResult.NONE

        val parts = rest.split('.')
        val last = parts.last()
        val packages = parts.dropLast(1)
        if (packages.any { !isIdentifier(it) }) return SuggestResult.NONE

        val bases = ArrayList<String>()
        if (dots > 0) {
            var base = location.fileDir
            repeat(dots - 1) { base = PathMath.parent(base) }
            bases.add(base)
        } else {
            bases.add(location.root)
            if (location.fileDir != location.root) bases.add(location.fileDir)
        }

        val lowLast = last.lowercase()
        val found = LinkedHashMap<String, Boolean>()
        for (base in bases) {
            val raw = if (packages.isEmpty()) base else base + "/" + packages.joinToString("/")
            val dir = resolve(raw, location.root) ?: continue
            for (entry in lister.list(dir).orEmpty()) {
                val candidate = if (entry.isDirectory) {
                    entry.name.takeIf { isIdentifier(it) && it != "__pycache__" }
                } else {
                    moduleName(entry.name)
                }
                val name = candidate ?: continue
                if (lowLast.isNotEmpty() && !isSubsequence(lowLast, name.lowercase())) continue
                found.putIfAbsent(name, entry.isDirectory)
            }
        }
        if (found.isEmpty()) return SuggestResult.NONE

        val items = found.entries
            .sortedWith(compareBy<Map.Entry<String, Boolean>> { !it.value }.thenBy { it.key.lowercase() })
            .take(MAX_ITEMS)
            .map { (name, isDirectory) ->
                if (isDirectory) {
                    Suggestion(
                        label = name,
                        kind = SuggestKind.FOLDER,
                        insertText = if (context.fromImport) name else "$name.",
                        sortText = "0" + name.lowercase(),
                        pathSeparator = '.',
                        retrigger = !context.fromImport,
                    )
                } else {
                    Suggestion(
                        label = name,
                        kind = SuggestKind.FILE_CODE,
                        insertText = name,
                        sortText = "1" + name.lowercase(),
                        pathSeparator = '.',
                    )
                }
            }
        return SuggestResult(last.length, items)
    }

    private fun moduleName(fileName: String): String? {
        val extension = when {
            fileName.endsWith(".py") -> ".py"
            fileName.endsWith(".pyi") -> ".pyi"
            else -> return null
        }
        val name = fileName.removeSuffix(extension)
        return name.takeIf { isIdentifier(it) && it != "__init__" }
    }

    private fun isIdentifier(name: String): Boolean {
        if (name.isEmpty() || name[0].isDigit()) return false
        return name.all { it.isLetterOrDigit() || it == '_' }
    }

    // endregion

    private fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot < 0) "" else name.substring(dot).lowercase()
    }

    /** Cheap pre-filter; Sora's fuzzy scorer ranks and highlights what survives. */
    private fun isSubsequence(pattern: String, word: String): Boolean {
        var p = 0
        for (c in word) {
            if (p < pattern.length && pattern[p] == c) p++
        }
        return p == pattern.length
    }

    private companion object {
        const val MAX_ITEMS = 400
    }
}
