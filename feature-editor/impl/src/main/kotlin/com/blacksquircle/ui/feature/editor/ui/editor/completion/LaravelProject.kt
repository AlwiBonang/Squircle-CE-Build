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
 * What the Laravel project around the edited file declares: route names, views, config keys and env variables.
 *
 * Everything is read through [ProjectFiles] (limited to the project root, cached by modification time) and the
 * resulting suggestion lists are kept for a few seconds, because this runs on Sora's completion thread for
 * almost every key press inside a `route('`, `view('`, `config('` or `env('` string.
 */
internal object LaravelProject {

    private const val TTL = 4_000L
    private const val MAX_ITEMS = 6_000
    private const val MAX_VIEW_DEPTH = 8
    private const val MAX_VIEW_ENTRIES = 12_000
    private const val MAX_ROUTE_FILES = 40

    private class Built(val builtAt: Long, val items: List<Suggestion>)

    private val built = HashMap<String, Built>()

    /** A parsed file, kept while its text instance is unchanged (see [ProjectFiles.read]). */
    private class Parsed(val text: String, val value: Any)

    private val parsed = object : LinkedHashMap<String, Parsed>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Parsed>?): Boolean = size > 128
    }

    /** The folder with `artisan` that contains the edited file, inside the project root; `null` when there is none. */
    fun find(project: ProjectRoot): String? {
        val limit = ProjectFiles.canonical(project.rootPath) ?: return null
        var dir: File? = File(project.filePath).parentFile
        var steps = 0
        while (dir != null && steps++ < 12) {
            val path = ProjectFiles.canonical(dir.path) ?: return null
            if (!ProjectFiles.isWithin(path, limit)) return null
            if (File(dir, "artisan").isFile) return path
            if (path == limit) return null
            dir = dir.parentFile
        }
        return null
    }

    fun suggestions(laravelRoot: String, projectRoot: String, kind: LaravelKind): List<Suggestion> {
        val key = "$laravelRoot|$kind"
        val now = System.currentTimeMillis()
        synchronized(built) {
            val hit = built[key]
            if (hit != null && now - hit.builtAt < TTL) return hit.items
        }
        val all = try {
            when (kind) {
                LaravelKind.ROUTE -> routes(laravelRoot, projectRoot)
                LaravelKind.VIEW -> views(laravelRoot)
                LaravelKind.CONFIG -> config(laravelRoot, projectRoot)
                LaravelKind.ENV -> env(laravelRoot, projectRoot)
            }
        } catch (e: Exception) {
            emptyList<Suggestion>()
        }
        val items = all.take(MAX_ITEMS)
        synchronized(built) { built[key] = Built(now, items) }
        return items
    }

    // ---------------------------------------------------------------------------------------------

    private fun routes(root: String, projectRoot: String): List<Suggestion> {
        val seen = HashSet<String>()
        val out = ArrayList<Suggestion>()
        for (file in phpFiles(File(root, "routes"), 2)) {
            val text = ProjectFiles.read(file.path, projectRoot) ?: continue
            @Suppress("UNCHECKED_CAST")
            val list = cached(file.path, text) { LaravelSources.parseRoutes(text) } as List<LaravelSources.RouteInfo>
            for (route in list) {
                if (!seen.add(route.name)) continue
                out.add(
                    Suggestion(
                        label = route.name,
                        kind = SuggestKind.REFERENCE,
                        detail = "${route.method} ${route.uri}",
                        documentation = "routes/${file.relativeTo(File(root, "routes")).path}",
                        sortText = route.name.lowercase(),
                    ),
                )
            }
        }
        return out
    }

    private fun views(root: String): List<Suggestion> {
        val base = File(root, "resources/views")
        val out = ArrayList<Suggestion>()
        var visited = 0
        fun walk(dir: File, depth: Int) {
            if (depth > MAX_VIEW_DEPTH) return
            val children = dir.listFiles() ?: return
            for (child in children.sortedBy { it.name }) {
                if (visited++ >= MAX_VIEW_ENTRIES) return
                if (child.isDirectory) {
                    if (!child.name.startsWith(".")) walk(child, depth + 1)
                } else {
                    val relative = child.relativeTo(base).path
                    val name = LaravelSources.viewName(relative) ?: continue
                    out.add(
                        Suggestion(
                            label = name,
                            kind = SuggestKind.FILE_CODE,
                            detail = "resources/views/$relative",
                            sortText = name.lowercase(),
                        ),
                    )
                }
            }
        }
        if (base.isDirectory) walk(base, 0)
        return out
    }

    private fun config(root: String, projectRoot: String): List<Suggestion> {
        val out = ArrayList<Suggestion>()
        for (file in phpFiles(File(root, "config"), 1)) {
            val text = ProjectFiles.read(file.path, projectRoot) ?: continue
            val fileKey = file.name.dropLast(4)
            @Suppress("UNCHECKED_CAST")
            val keys = cached(file.path, text) { LaravelSources.parseConfigKeys(text, fileKey) } as List<String>
            for (key in keys) {
                out.add(
                    Suggestion(
                        label = key,
                        kind = SuggestKind.PROPERTY,
                        detail = "config/${file.name}",
                        sortText = key.lowercase(),
                    ),
                )
            }
        }
        return out
    }

    private fun env(root: String, projectRoot: String): List<Suggestion> {
        val seen = HashSet<String>()
        val out = ArrayList<Suggestion>()
        for (name in listOf(".env", ".env.example")) {
            val file = File(root, name)
            if (!file.isFile) continue
            val text = ProjectFiles.read(file.path, projectRoot) ?: continue
            @Suppress("UNCHECKED_CAST")
            val keys = cached(file.path, text) { LaravelSources.parseEnvKeys(text) } as List<String>
            for (key in keys) {
                if (!seen.add(key)) continue
                // Only the names: the values of a .env file are secrets and must not end up in a popup.
                out.add(Suggestion(label = key, kind = SuggestKind.VARIABLE, detail = name, sortText = key.lowercase()))
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------------------------

    private fun phpFiles(dir: File, depth: Int): List<File> {
        val out = ArrayList<File>()
        fun walk(current: File, level: Int) {
            val children = current.listFiles() ?: return
            for (child in children.sortedBy { it.name }) {
                if (out.size >= MAX_ROUTE_FILES) return
                if (child.isDirectory) {
                    if (level < depth && !child.name.startsWith(".")) walk(child, level + 1)
                } else if (child.name.endsWith(".php", ignoreCase = true)) {
                    out.add(child)
                }
            }
        }
        if (dir.isDirectory) walk(dir, 0)
        return out
    }

    private fun cached(path: String, text: String, parse: () -> Any): Any {
        synchronized(parsed) {
            val hit = parsed[path]
            if (hit != null && hit.text === text) return hit.value
        }
        val value = parse()
        synchronized(parsed) { parsed[path] = Parsed(text, value) }
        return value
    }
}
