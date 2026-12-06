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

import android.content.Context
import android.net.Uri
import com.blacksquircle.ui.core.files.Directories
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class IconPackImportException(message: String) : Exception(message)

/**
 * Converts VS Code file icon themes (VSCode Icons, Material Icon Theme and any other extension
 * that contributes `iconThemes`) to the Squircle icon pack format.
 *
 * The source is a `.vsix` file (it is a plain zip archive) or any zip archive that contains
 * the extension `package.json`, the icon theme json and the icon files referenced by it.
 */
internal class IconPackImporter(private val context: Context) {

    /**
     * @return icon packs that were created, one for each icon theme of the extension.
     * @throws IconPackImportException if the archive can't be used.
     */
    fun import(uri: Uri, packsDir: File): List<IconPackInfo> {
        val tmpFile = File(Directories.tmpDir(context), "icon_pack_${System.nanoTime()}.zip")
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IconPackImportException("Can't open the selected file")
            input.use { source ->
                tmpFile.outputStream().use { target -> source.copyTo(target) }
            }
            val zip = try {
                ZipFile(tmpFile)
            } catch (e: IOException) {
                throw IconPackImportException("The selected file is not a .vsix or .zip archive")
            }
            return zip.use { importFromZip(it, packsDir) }
        } finally {
            tmpFile.delete()
        }
    }

    private fun importFromZip(zip: ZipFile, packsDir: File): List<IconPackInfo> {
        val entries = HashMap<String, ZipEntry>()
        for (entry in zip.entries()) {
            if (!entry.isDirectory) {
                val name = normalize(entry.name)
                entries[name] = entry
                // .vsix is an OPC package, so some file names may be percent-encoded
                entries.putIfAbsent(Uri.decode(name), entry)
            }
        }

        val manifest = findManifest(zip, entries)
            ?: throw IconPackImportException(
                "No icon theme found. Select the .vsix of an icon theme extension " +
                    "(its package.json must contain contributes.iconThemes)"
            )
        val manifestDir = manifest.path.substringBeforeLast('/', "")

        val result = mutableListOf<IconPackInfo>()
        for (theme in manifest.themes) {
            val themePath = resolvePath(manifestDir, theme.path)
                ?: continue
            val themeEntry = entries[themePath]
                ?: throw IconPackImportException(
                    "The icon theme file '$themePath' is missing in the archive. " +
                        "Use the packaged .vsix instead of the source code archive"
                )
            val themeJson = try {
                JSONObject(zip.readText(themeEntry))
            } catch (e: Exception) {
                throw IconPackImportException("The icon theme file '$themePath' is not valid JSON")
            }
            val themeDir = themePath.substringBeforeLast('/', "")
            result += convertTheme(zip, entries, themeJson, themeDir, theme, packsDir)
        }
        if (result.isEmpty()) {
            throw IconPackImportException("The archive does not contain a usable icon theme")
        }
        return result
    }

    private fun convertTheme(
        zip: ZipFile,
        entries: Map<String, ZipEntry>,
        themeJson: JSONObject,
        themeDir: String,
        theme: ManifestTheme,
        packsDir: File,
    ): IconPackInfo {
        val id = slug(theme.id.ifBlank { theme.label })
        val name = theme.label.ifBlank { theme.id }.ifBlank { id }

        val stagingDir = File(packsDir, ".staging-${System.nanoTime()}")
        val iconsDir = File(stagingDir, IconPackFormat.ICONS_DIR)
        if (!iconsDir.mkdirs()) {
            throw IconPackImportException("Can't create the icon pack directory")
        }

        try {
            val definitions = themeJson.optJSONObject("iconDefinitions") ?: JSONObject()
            val copied = HashMap<String, String?>() // definition id -> relative path in the pack
            val usedNames = HashSet<String>()

            fun icon(definitionId: String?): String? {
                if (definitionId.isNullOrBlank()) return null
                if (copied.containsKey(definitionId)) return copied[definitionId]

                var relativePath: String? = null
                val iconPath = definitions.optJSONObject(definitionId)?.optString("iconPath", "").orEmpty()
                val entryName = if (iconPath.isNotEmpty()) resolvePath(themeDir, iconPath) else null
                val entry = entryName?.let(entries::get)
                val extension = entryName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
                if (entry != null && (extension == "svg" || extension == "png")) {
                    var fileName = "${slug(definitionId)}.$extension"
                    var index = 1
                    while (!usedNames.add(fileName)) {
                        fileName = "${slug(definitionId)}_${index++}.$extension"
                    }
                    zip.getInputStream(entry).use { source ->
                        File(iconsDir, fileName).outputStream().use { target -> source.copyTo(target) }
                    }
                    relativePath = "${IconPackFormat.ICONS_DIR}/$fileName"
                }
                copied[definitionId] = relativePath
                return relativePath
            }

            fun iconMap(json: JSONObject?): Map<String, String> {
                if (json == null) return emptyMap()
                val map = HashMap<String, String>(json.length())
                val keys = json.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    icon(json.optString(key, ""))?.let { map[key.lowercase(Locale.ROOT)] = it }
                }
                return map
            }

            fun iconSet(json: JSONObject?): IconSet {
                if (json == null) return IconSet()
                return IconSet(
                    file = icon(json.optString("file", "")),
                    folder = icon(json.optString("folder", "")),
                    folderExpanded = icon(json.optString("folderExpanded", "")),
                    rootFolder = icon(json.optString("rootFolder", "")),
                    rootFolderExpanded = icon(json.optString("rootFolderExpanded", "")),
                    fileNames = iconMap(json.optJSONObject("fileNames")),
                    fileExtensions = iconMap(json.optJSONObject("fileExtensions")),
                    languageIds = iconMap(json.optJSONObject("languageIds")),
                    folderNames = iconMap(json.optJSONObject("folderNames")),
                    folderNamesExpanded = iconMap(json.optJSONObject("folderNamesExpanded")),
                )
            }

            val base = iconSet(themeJson)
            val light = iconSet(themeJson.optJSONObject("light"))

            val iconCount = usedNames.size
            if (iconCount == 0) {
                throw IconPackImportException(
                    "The icon theme '$name' has no SVG or PNG icons (icon fonts are not supported)"
                )
            }

            val info = IconPackInfo(
                id = id,
                name = name,
                iconCount = iconCount,
                fileRules = listOf(base.file, light.file).count { it != null } +
                    base.fileNames.size + base.fileExtensions.size + base.languageIds.size,
                folderRules = listOf(base.folder, base.folderExpanded).count { it != null } +
                    base.folderNames.size + base.folderNamesExpanded.size,
            )
            IconPackFormat.write(stagingDir, info, base, light)

            val targetDir = File(packsDir, id)
            if (targetDir.exists() && !targetDir.deleteRecursively()) {
                throw IconPackImportException("Can't replace the existing icon pack '$name'")
            }
            if (!stagingDir.renameTo(targetDir)) {
                throw IconPackImportException("Can't save the icon pack '$name'")
            }
            return info
        } finally {
            if (stagingDir.exists()) {
                stagingDir.deleteRecursively()
            }
        }
    }

    private class Manifest(val path: String, val themes: List<ManifestTheme>)

    private class ManifestTheme(val id: String, val label: String, val path: String)

    /** Finds the shallowest package.json that contributes at least one icon theme. */
    private fun findManifest(zip: ZipFile, entries: Map<String, ZipEntry>): Manifest? {
        val candidates = entries.keys
            .filter { it == "package.json" || it.endsWith("/package.json") }
            .filterNot { it.startsWith("node_modules/") || it.contains("/node_modules/") }
            .sortedBy { path -> path.count { it == '/' } }

        for (path in candidates) {
            try {
                val json = JSONObject(zip.readText(entries.getValue(path)))
                val array = json.optJSONObject("contributes")?.optJSONArray("iconThemes") ?: continue
                val themes = (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val themePath = item.optString("path", "")
                    if (themePath.isEmpty()) return@mapNotNull null
                    ManifestTheme(
                        id = item.optString("id", ""),
                        label = item.optString("label", ""),
                        path = themePath,
                    )
                }
                if (themes.isNotEmpty()) {
                    return Manifest(path, themes)
                }
            } catch (e: Exception) {
                // not a usable package.json, try the next one
            }
        }
        return null
    }

    private fun ZipFile.readText(entry: ZipEntry): String {
        return getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
            .removePrefix("﻿")
    }

    /** Resolves [relative] against [baseDir] inside the archive, handles `./` and `../`. */
    private fun resolvePath(baseDir: String, relative: String): String? {
        val parts = ArrayDeque<String>()
        val joined = if (relative.startsWith("/")) relative else "$baseDir/$relative"
        for (part in joined.replace('\\', '/').split('/')) {
            when (part) {
                "", "." -> Unit
                ".." -> if (parts.isEmpty()) return null else parts.removeLast()
                else -> parts.addLast(part)
            }
        }
        return parts.joinToString("/").ifEmpty { null }
    }

    private fun normalize(name: String): String {
        return name.replace('\\', '/').trimStart('/').removePrefix("./")
    }

    private fun slug(value: String): String {
        val result = value.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9._-]+"), "_")
            .trim('_', '.')
        return result.ifEmpty { "icon_pack" }.take(64)
    }
}
