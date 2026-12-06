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

package com.blacksquircle.ui.feature.themes.data.mapper

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Reads every color theme of a VS Code extension package (`.vsix`, a plain zip).
 *
 * The package manifest (`extension/package.json`) lists the themes under `contributes.themes`.
 * Each theme file is resolved inside the archive, its `include` chain is merged into one
 * theme, and the result is handed to [VsCodeThemeConverter]. Nothing is extracted to disk:
 * entries are only read into memory, so archive paths can never escape anywhere.
 */
internal object VsixThemeReader {

    private const val MAX_ENTRY_BYTES = 8 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 64 * 1024 * 1024
    private const val MAX_ENTRIES = 10_000
    private const val MAX_INCLUDE_DEPTH = 8
    private const val ROOT = "extension/"

    class Theme(val root: JsonObject)

    class Content(
        val themes: List<Theme>,
        /** Themes that could not be read (unsupported format, missing file, ...). */
        val failures: List<String>,
    )

    fun isVsix(header: ByteArray): Boolean {
        return header.size >= 2 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()
    }

    fun read(input: InputStream): Content {
        val files = readJsonEntries(input)
        val manifestRaw = files[ROOT + "package.json"]
            ?: throw IllegalArgumentException("Not a VS Code extension (extension/package.json not found)")
        val manifest = VsCodeThemeConverter.parseRoot(manifestRaw)
        val nls = files[ROOT + "package.nls.json"]
            ?.let { runCatching { VsCodeThemeConverter.parseRoot(it) }.getOrNull() }

        val declared = ((manifest["contributes"] as? JsonObject)?.get("themes") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        if (declared.isEmpty()) {
            throw IllegalArgumentException("This extension does not contain any color themes")
        }

        val publisher = manifest["publisher"]?.text()
        val author = localize(manifest["displayName"]?.text(), nls)
            ?.takeIf { it.isNotBlank() && !it.startsWith("%") }
            ?.let { name -> if (publisher != null) "$publisher ($name)" else name }
            ?: publisher
            ?: "VS Code"

        val themes = ArrayList<Theme>()
        val failures = ArrayList<String>()
        for (entry in declared) {
            val path = entry["path"]?.text()
            val label = localize(entry["label"]?.text() ?: entry["id"]?.text(), nls)
                ?: path.orEmpty()
            try {
                if (path == null) throw IllegalArgumentException("theme path is missing")
                if (!path.endsWith(".json", ignoreCase = true)) {
                    throw IllegalArgumentException("only JSON themes are supported")
                }
                val merged = load(normalize(ROOT + path), files, depth = 0)
                val fields = LinkedHashMap<String, JsonElement>(merged)
                fields["name"] = JsonPrimitive(label)
                fields["author"] = JsonPrimitive(author)
                if (fields["type"] == null) {
                    fields["type"] = JsonPrimitive(
                        when (entry["uiTheme"]?.text()) {
                            "vs", "hc-light" -> "light"
                            else -> "dark"
                        }
                    )
                }
                themes += Theme(JsonObject(fields))
            } catch (e: Exception) {
                failures += "$label: ${e.message}"
            }
        }
        return Content(themes, failures)
    }

    private fun readJsonEntries(input: InputStream): Map<String, String> {
        val files = HashMap<String, String>()
        var total = 0L
        var count = 0
        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (++count > MAX_ENTRIES) {
                    throw IllegalArgumentException("Archive has too many files")
                }
                val name = entry.name.replace('\\', '/')
                if (entry.isDirectory || !name.startsWith(ROOT) ||
                    !name.endsWith(".json", ignoreCase = true)
                ) continue

                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(8192)
                var size = 0
                while (true) {
                    val read = zip.read(chunk)
                    if (read < 0) break
                    size += read
                    total += read
                    if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                        throw IllegalArgumentException("Archive is too large")
                    }
                    buffer.write(chunk, 0, read)
                }
                files[normalize(name)] = buffer.toString(Charsets.UTF_8.name())
            }
        }
        return files
    }

    /** Loads a theme file and merges the base theme it `include`s (recursively). */
    private fun load(path: String, files: Map<String, String>, depth: Int): JsonObject {
        if (depth > MAX_INCLUDE_DEPTH) {
            throw IllegalArgumentException("include chain is too deep")
        }
        val raw = files[path]
            ?: throw IllegalArgumentException("file not found in package: ${path.removePrefix(ROOT)}")
        val root = VsCodeThemeConverter.parseRoot(raw)
        val include = root["include"]?.text() ?: return root
        if (!include.endsWith(".json", ignoreCase = true)) {
            throw IllegalArgumentException("base theme '$include' is not a JSON file")
        }
        val base = load(normalize(path.substringBeforeLast('/', "") + "/" + include), files, depth + 1)
        return merge(base, root)
    }

    private fun merge(base: JsonObject, child: JsonObject): JsonObject {
        val result = LinkedHashMap<String, JsonElement>(base)
        for ((key, value) in child) {
            if (key == "include") continue
            result[key] = value
        }
        val baseColors = base["colors"] as? JsonObject
        val childColors = child["colors"] as? JsonObject
        if (baseColors != null || childColors != null) {
            result["colors"] = JsonObject(
                LinkedHashMap<String, JsonElement>().apply {
                    baseColors?.let { putAll(it) }
                    childColors?.let { putAll(it) }
                }
            )
        }
        val baseTokens = base["tokenColors"] as? JsonArray
        val childTokens = child["tokenColors"] as? JsonArray
        if (baseTokens != null || childTokens != null) {
            // Later rules win in TextMate, so the child's rules go after the base's.
            result["tokenColors"] = JsonArray(
                baseTokens.orEmpty() + childTokens.orEmpty()
            )
        }
        return JsonObject(result)
    }

    /** Resolves `.` and `..` segments so `extension/themes/../base.json` becomes `extension/base.json`. */
    private fun normalize(path: String): String {
        val parts = ArrayList<String>()
        for (part in path.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += part
            }
        }
        return parts.joinToString("/")
    }

    /** Resolves `%key%` placeholders from `package.nls.json`. */
    private fun localize(value: String?, nls: JsonObject?): String? {
        if (value == null) return null
        if (!value.startsWith("%") || !value.endsWith("%") || value.length < 3) return value
        val entry = nls?.get(value.substring(1, value.length - 1))
        return when (entry) {
            is JsonPrimitive -> entry.content
            is JsonObject -> (entry["message"] as? JsonPrimitive)?.content
            else -> null
        } ?: value
    }

    private fun JsonElement.text(): String? {
        return (this as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
