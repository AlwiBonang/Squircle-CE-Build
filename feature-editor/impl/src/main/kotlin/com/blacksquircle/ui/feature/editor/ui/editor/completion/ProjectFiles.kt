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

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The edited file and the folder of the project it belongs to (local filesystem only).
 *
 * @property filePath absolute path of the edited file
 * @property rootPath outermost folder other files may be read from
 */
internal class ProjectRoot(val filePath: String, val rootPath: String)

/** A project file that was read. [text] is the same instance for as long as the file is unchanged. */
internal class ProjectFile(val path: String, val text: String)

/**
 * Reads other files of the project for completion (included PHP files, linked stylesheets...).
 *
 * Everything is limited to the project root, to small files and to a small number of entries, and results are
 * cached, because it runs on Sora's completion thread for almost every key press.
 */
internal object ProjectFiles {

    private const val MAX_FILE_BYTES = 600_000L
    private const val INDEX_TTL = 15_000L
    private const val INDEX_MAX_ENTRIES = 15_000
    private const val INDEX_MAX_DEPTH = 6
    private val SKIP_DIRS = setOf("vendor", "node_modules", "storage", "cache", "build", "dist")

    private class Cached(val stamp: Long, val length: Long, val text: String)

    private val texts = object : LinkedHashMap<String, Cached>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached>?): Boolean {
            return size > 96
        }
    }

    private class Index(val builtAt: Long, val byName: Map<String, List<String>>)

    private val indexes = HashMap<String, Index>()

    fun canonical(path: String): String? = runCatching { File(path).canonicalPath }.getOrNull()

    fun isWithin(path: String, root: String): Boolean {
        val base = root.trimEnd('/')
        return base.isEmpty() || path == base || path.startsWith("$base/")
    }

    /** @return the text of [path], or `null` when it is missing, too big, unreadable or outside [root]. */
    fun read(path: String, root: String): String? {
        val canonicalPath = canonical(path) ?: return null
        val canonicalRoot = canonical(root) ?: return null
        if (!isWithin(canonicalPath, canonicalRoot)) return null

        val file = File(canonicalPath)
        if (!file.isFile || !file.canRead()) return null
        val length = file.length()
        if (length > MAX_FILE_BYTES) return null
        val stamp = file.lastModified()

        synchronized(texts) {
            val hit = texts[canonicalPath]
            if (hit != null && hit.stamp == stamp && hit.length == length) return hit.text
        }
        val text = try {
            file.readText()
        } catch (e: Exception) {
            return null
        }
        synchronized(texts) { texts[canonicalPath] = Cached(stamp, length, text) }
        return text
    }

    /** PHP files of the project by their name without extension (lower case). */
    fun phpIndex(root: String): Map<String, List<String>> {
        val key = canonical(root) ?: return emptyMap()
        synchronized(indexes) {
            val hit = indexes[key]
            if (hit != null && System.currentTimeMillis() - hit.builtAt < INDEX_TTL) return hit.byName
        }

        val map = HashMap<String, MutableList<String>>()
        var visited = 0
        fun walk(dir: File, depth: Int) {
            if (depth > INDEX_MAX_DEPTH) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (visited++ >= INDEX_MAX_ENTRIES) return
                val name = child.name
                if (child.isDirectory) {
                    if (name.startsWith(".") || name in SKIP_DIRS) continue
                    walk(child, depth + 1)
                } else if (name.endsWith(".php", ignoreCase = true) && !name.endsWith(".blade.php", ignoreCase = true)) {
                    map.getOrPut(name.dropLast(4).lowercase()) { ArrayList() }.add(child.path)
                }
            }
        }
        walk(File(key), 0)

        synchronized(indexes) { indexes[key] = Index(System.currentTimeMillis(), map) }
        return map
    }

    /** The `psr-4` prefixes of `composer.json` (`App\` to its folders), longest prefix first. */
    fun psr4(root: String): List<Pair<String, List<String>>> {
        val json = read(File(root, "composer.json").path, root) ?: return emptyList()
        val result = ArrayList<Pair<String, List<String>>>()
        try {
            val top = JSONObject(json)
            for (section in arrayOf("autoload", "autoload-dev")) {
                val psr = top.optJSONObject(section)?.optJSONObject("psr-4") ?: continue
                val keys = psr.keys()
                while (keys.hasNext()) {
                    val prefix = keys.next()
                    val dirs = ArrayList<String>()
                    when (val value = psr.get(prefix)) {
                        is String -> dirs.add(value)
                        is JSONArray -> for (i in 0 until value.length()) dirs.add(value.optString(i))
                    }
                    result.add(prefix to dirs)
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return result.sortedByDescending { it.first.length }
    }
}
