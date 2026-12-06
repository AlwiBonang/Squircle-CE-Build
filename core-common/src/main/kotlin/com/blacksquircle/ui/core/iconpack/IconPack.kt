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

package com.blacksquircle.ui.core.iconpack

import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Short description of an imported icon pack.
 */
data class IconPackInfo(
    val id: String,
    val name: String,
    val iconCount: Int,
    /** Number of rules that map files to icons (default icon, names, extensions). */
    val fileRules: Int = 0,
    /** Number of rules that map folders to icons (default icon, names). */
    val folderRules: Int = 0,
)

/**
 * Icon mapping in the Squircle icon pack format.
 *
 * Every value is a path of an icon file relative to the pack directory (e.g. `icons/kotlin.svg`).
 * All keys of the maps are lower-cased.
 */
internal data class IconSet(
    val file: String? = null,
    val folder: String? = null,
    val folderExpanded: String? = null,
    val rootFolder: String? = null,
    val rootFolderExpanded: String? = null,
    val fileNames: Map<String, String> = emptyMap(),
    val fileExtensions: Map<String, String> = emptyMap(),
    val languageIds: Map<String, String> = emptyMap(),
    val folderNames: Map<String, String> = emptyMap(),
    val folderNamesExpanded: Map<String, String> = emptyMap(),
)

/**
 * Icon pack that was imported (and converted) into the Squircle format.
 *
 * Lookup order follows the VS Code file icon theme rules:
 * file name -> file extension (longest first) -> default icon.
 */
class IconPack internal constructor(
    val info: IconPackInfo,
    private val rootDir: File,
    private val base: IconSet,
    private val light: IconSet,
) {

    val id: String
        get() = info.id

    /**
     * @return absolute path of the icon file, or `null` if the pack has no icon for this entry.
     * The file is not checked for existence here, because this method is called while composing.
     */
    fun resolve(
        name: String,
        isDirectory: Boolean,
        isExpanded: Boolean,
        isRoot: Boolean,
        isLight: Boolean,
    ): String? {
        // The light set overrides the base set, but only for the keys it defines.
        val sets = if (isLight) listOf(light, base) else listOf(base)
        val lower = name.lowercase(Locale.ROOT)
        val relativePath = if (isDirectory) {
            resolveFolder(sets, lower, isExpanded, isRoot)
        } else {
            resolveFile(sets, lower)
        }
        return relativePath?.let { File(rootDir, it).path }
    }

    private fun resolveFile(sets: List<IconSet>, lower: String): String? {
        lookup(sets) { it.fileNames[lower] }?.let { return it }

        // "a.spec.ts" -> try "spec.ts", then "ts"
        var dot = lower.indexOf('.')
        while (dot != -1 && dot < lower.length - 1) {
            val extension = lower.substring(dot + 1)
            lookup(sets) { it.fileExtensions[extension] }?.let { return it }
            dot = lower.indexOf('.', dot + 1)
        }
        LanguageIds.guess(lower)?.let { languageId ->
            lookup(sets) { it.languageIds[languageId] }?.let { return it }
        }
        return lookup(sets) { it.file }
    }

    private fun resolveFolder(
        sets: List<IconSet>,
        lower: String,
        isExpanded: Boolean,
        isRoot: Boolean,
    ): String? {
        if (isRoot) {
            val root = lookup(sets) {
                if (isExpanded) it.rootFolderExpanded ?: it.rootFolder else it.rootFolder
            }
            if (root != null) return root
        }
        if (isExpanded) {
            lookup(sets) { it.folderNamesExpanded[lower] }?.let { return it }
        }
        lookup(sets) { it.folderNames[lower] }?.let { return it }

        return if (isExpanded) {
            lookup(sets) { it.folderExpanded ?: it.folder }
        } else {
            lookup(sets) { it.folder }
        }
    }

    private inline fun lookup(sets: List<IconSet>, selector: (IconSet) -> String?): String? {
        for (set in sets) {
            val value = selector(set)
            if (value != null) return value
        }
        return null
    }
}

/**
 * Reads and writes icon packs on disk:
 *
 * ```
 * icon_packs/<id>/info.json   - name and icon count (small, used for listing)
 * icon_packs/<id>/pack.json   - icon mapping
 * icon_packs/<id>/icons/...   - icon files (svg, png)
 * ```
 */
internal object IconPackFormat {

    const val VERSION = 1
    const val INFO_FILE = "info.json"
    const val PACK_FILE = "pack.json"
    const val ICONS_DIR = "icons"

    fun write(dir: File, info: IconPackInfo, base: IconSet, light: IconSet) {
        val infoJson = JSONObject()
            .put("format", VERSION)
            .put("id", info.id)
            .put("name", info.name)
            .put("iconCount", info.iconCount)
            .put("fileRules", info.fileRules)
            .put("folderRules", info.folderRules)
        File(dir, INFO_FILE).writeText(infoJson.toString())

        val packJson = JSONObject()
            .put("format", VERSION)
            .put("id", info.id)
            .put("name", info.name)
            .put("base", base.toJson())
            .put("light", light.toJson())
        File(dir, PACK_FILE).writeText(packJson.toString())
    }

    fun readInfo(dir: File): IconPackInfo? {
        return try {
            val json = JSONObject(File(dir, INFO_FILE).readText())
            IconPackInfo(
                id = json.getString("id"),
                name = json.getString("name"),
                iconCount = json.optInt("iconCount", 0),
                fileRules = json.optInt("fileRules", 0),
                folderRules = json.optInt("folderRules", 0),
            )
        } catch (e: Exception) {
            null
        }
    }

    fun read(dir: File): IconPack? {
        return try {
            val info = readInfo(dir) ?: return null
            val json = JSONObject(File(dir, PACK_FILE).readText())
            IconPack(
                info = info,
                rootDir = dir,
                base = json.optJSONObject("base").toIconSet(),
                light = json.optJSONObject("light").toIconSet(),
            )
        } catch (e: Exception) {
            null
        }
    }

    private fun IconSet.toJson(): JSONObject {
        val json = JSONObject()
        file?.let { json.put("file", it) }
        folder?.let { json.put("folder", it) }
        folderExpanded?.let { json.put("folderExpanded", it) }
        rootFolder?.let { json.put("rootFolder", it) }
        rootFolderExpanded?.let { json.put("rootFolderExpanded", it) }
        json.put("fileNames", fileNames.toJson())
        json.put("fileExtensions", fileExtensions.toJson())
        json.put("languageIds", languageIds.toJson())
        json.put("folderNames", folderNames.toJson())
        json.put("folderNamesExpanded", folderNamesExpanded.toJson())
        return json
    }

    private fun JSONObject?.toIconSet(): IconSet {
        if (this == null) return IconSet()
        return IconSet(
            file = stringOrNull("file"),
            folder = stringOrNull("folder"),
            folderExpanded = stringOrNull("folderExpanded"),
            rootFolder = stringOrNull("rootFolder"),
            rootFolderExpanded = stringOrNull("rootFolderExpanded"),
            fileNames = optJSONObject("fileNames").toStringMap(),
            fileExtensions = optJSONObject("fileExtensions").toStringMap(),
            languageIds = optJSONObject("languageIds").toStringMap(),
            folderNames = optJSONObject("folderNames").toStringMap(),
            folderNamesExpanded = optJSONObject("folderNamesExpanded").toStringMap(),
        )
    }

    private fun JSONObject.stringOrNull(key: String): String? {
        return if (has(key) && !isNull(key)) getString(key) else null
    }

    private fun Map<String, String>.toJson(): JSONObject {
        val json = JSONObject()
        for ((key, value) in this) {
            json.put(key, value)
        }
        return json
    }

    private fun JSONObject?.toStringMap(): Map<String, String> {
        if (this == null) return emptyMap()
        val result = HashMap<String, String>(length())
        val keys = keys()
        while (keys.hasNext()) {
            val key = keys.next()
            result[key] = getString(key)
        }
        return result
    }
}
