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
 * Namespace completion for `namespace App\Exceptions;` and `use App\Models\User;`.
 *
 * It follows the `psr-4` map of `composer.json` (Laravel's `App\` => `app/` when there is none) and the folders
 * of the project, so it needs no index: `app/Exceptions/Handler.php` is `App\Exceptions\Handler`.
 */
internal object PhpNamespaces {

    private const val MAX_ITEMS = 200

    private val STATEMENT = safeRegex("""(?:^|[\s;{}])(namespace|use)\s+(?:(?:function|const)\s+)?([\\\w]*)$""")
    private val IDENTIFIER = safeRegex("""[A-Za-z_][A-Za-z0-9_]*""")
    private val DEFAULT_MAP = listOf("App\\" to listOf("app/"))

    /**
     * @param result what to offer; every item replaces the whole namespace typed so far
     * @param exclusive `true` when nothing else should be offered here (`use App\Mo|`), `false` when the
     * items are only added to the usual class names (`use Mo|`)
     */
    class Outcome(val result: SuggestResult, val exclusive: Boolean)

    /** @return `null` when the cursor is not in a `namespace` or `use` statement, or the file isn't in a project. */
    fun suggest(codeLineBefore: String, project: ProjectRoot?): Outcome? {
        val match = STATEMENT.find(codeLineBefore) ?: return null
        project ?: return null
        val declaring = match.groupValues[1] == "namespace"
        val typed = match.groupValues[2]

        val root = ProjectFiles.canonical(project.rootPath) ?: return null
        val map = ProjectFiles.psr4(root).ifEmpty { DEFAULT_MAP }

        val segments = typed.split('\\')
        val partial = segments.last()
        val parents = segments.dropLast(1).filter { it.isNotEmpty() }
        val head = typed.substring(0, typed.length - partial.length) // everything up to the last `\`

        val items = LinkedHashMap<String, Suggestion>()

        fun add(name: String, isNamespace: Boolean) {
            if (items.size >= MAX_ITEMS || name in items) return
            if (partial.isNotEmpty() && !Scan.isSubsequence(partial, name)) return
            items[name] = if (isNamespace) {
                Suggestion(
                    label = name,
                    kind = SuggestKind.MODULE,
                    insertText = "$head$name\\",
                    filterText = "$head$name",
                    detail = "namespace $head$name",
                    sortText = SuggestFactory.sortKey("10", name),
                    retrigger = true,
                )
            } else {
                Suggestion(
                    label = name,
                    kind = SuggestKind.CLASS,
                    insertText = "$head$name",
                    filterText = "$head$name",
                    detail = "class $head$name",
                    sortText = SuggestFactory.sortKey("11", name),
                )
            }
        }

        if (declaring) {
            val own = namespaceOf(project.filePath, root, map)
            if (own != null && (typed.isEmpty() || Scan.isSubsequence(typed.removePrefix("\\"), own))) {
                items[own] = Suggestion(
                    label = own,
                    kind = SuggestKind.MODULE,
                    insertText = own,
                    filterText = own,
                    detail = "namespace of this folder",
                    sortText = SuggestFactory.sortKey("00", own),
                )
            }
        }

        for ((prefix, dirs) in map) {
            val own = prefix.split('\\').filter { it.isNotEmpty() }
            if (parents.size < own.size) {
                // Still inside the namespace prefix itself: offer its next segment.
                if (own.take(parents.size).zip(parents).all { (a, b) -> a.equals(b, ignoreCase = true) }) {
                    add(own[parents.size], isNamespace = true)
                }
                continue
            }
            if (!own.zip(parents).all { (a, b) -> a.equals(b, ignoreCase = true) }) continue

            val rest = parents.drop(own.size)
            if (!rest.all { IDENTIFIER.matches(it) }) continue
            for (dir in dirs) {
                val folder = File(File(root, dir), rest.joinToString("/"))
                val children = folder.listFiles() ?: continue
                for (child in children.sortedBy { it.name.lowercase() }) {
                    val name = child.name
                    when {
                        child.isDirectory && IDENTIFIER.matches(name) -> add(name, isNamespace = true)
                        !declaring && child.isFile && name.endsWith(".php") -> {
                            val cls = name.removeSuffix(".php")
                            if (IDENTIFIER.matches(cls)) add(cls, isNamespace = false)
                        }
                    }
                }
            }
        }

        val result = if (items.isEmpty()) SuggestResult.NONE else SuggestResult(typed.length, items.values.toList())
        // `use Mo|` keeps the usual class names; once a `\` is typed (or when declaring) only namespaces make sense.
        val exclusive = declaring || typed.contains('\\')
        return Outcome(result, exclusive)
    }

    /** The namespace of the folder [filePath] is in (`app/Exceptions/Handler.php` => `App\Exceptions`). */
    fun namespaceOf(filePath: String, root: String, map: List<Pair<String, List<String>>>): String? {
        val dir = ProjectFiles.canonical(File(filePath).parent ?: return null) ?: return null
        for ((prefix, dirs) in map) {
            for (d in dirs) {
                val base = ProjectFiles.canonical(File(root, d).path) ?: continue
                if (!ProjectFiles.isWithin(dir, base)) continue
                val rest = dir.removePrefix(base).split('/').filter { it.isNotEmpty() }
                if (!rest.all { IDENTIFIER.matches(it) }) continue
                val namespace = (prefix.split('\\').filter { it.isNotEmpty() } + rest).joinToString("\\")
                if (namespace.isNotEmpty()) return namespace
            }
        }
        return null
    }
}
