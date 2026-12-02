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

package com.blacksquircle.ui.feature.themes.data.interactor

import android.content.Context
import android.net.Uri
import android.graphics.Color
import com.blacksquircle.ui.core.contract.FileType
import com.blacksquircle.ui.core.files.Directories
import com.blacksquircle.ui.core.provider.coroutine.DispatcherProvider
import com.blacksquircle.ui.feature.themes.api.interactor.ThemeInteractor
import com.blacksquircle.ui.feature.themes.api.model.ColorScheme
import com.blacksquircle.ui.feature.themes.api.model.ImportedTheme
import com.blacksquircle.ui.feature.themes.data.mapper.ThemeMapper
import com.blacksquircle.ui.feature.themes.data.model.AssetsTheme
import com.blacksquircle.ui.feature.themes.data.model.ExternalTheme
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import org.eclipse.tm4e.core.registry.IThemeSource
import java.io.File

@OptIn(ExperimentalSerializationApi::class)
internal class ThemeInteractorImpl(
    private val dispatcherProvider: DispatcherProvider,
    private val jsonParser: Json,
    private val context: Context
) : ThemeInteractor {

    private val themesDir: File
        get() = Directories.themesDir(context)

    override suspend fun loadTheme(themeId: String): ColorScheme {
        return withContext(dispatcherProvider.io()) {
            val themeRegistry = ThemeRegistry.getInstance()

            /** Check if [themeId] is in assets */
            val assetsTheme = AssetsTheme.find(themeId)
            if (assetsTheme != null) {
                val relativePath = assetsTheme.themeUri.substring(ASSET_PATH.length)
                val themeSource = IThemeSource.fromInputStream(
                    /* stream = */ context.assets.open(relativePath),
                    /* fileName = */ relativePath.substringAfterLast(File.separator),
                    /* charset = */ Charsets.UTF_8
                )
                themeRegistry.loadTheme(themeSource, true)

                val externalTheme = jsonParser
                    .decodeFromStream<ExternalTheme>(context.assets.open(relativePath))
                return@withContext ThemeMapper.toColorScheme(externalTheme)
            }

            /** Couldn't find in assets, look in [themesDir] */
            val themeFile = File(themesDir, themeId + FileType.JSON)
            if (themeFile.exists()) {
                val themeSource = IThemeSource.fromFile(themeFile)
                themeRegistry.loadTheme(themeSource, true)

                val externalTheme = jsonParser
                    .decodeFromStream<ExternalTheme>(themeFile.inputStream())
                return@withContext ThemeMapper.toColorScheme(externalTheme)
            }

            throw IllegalStateException("Theme $themeId not found")
        }
    }


    override suspend fun importTheme(uri: Uri): ImportedTheme {
        return withContext(dispatcherProvider.io()) {
            val source = context.contentResolver.openInputStream(uri)
                ?: throw IllegalArgumentException("Unable to open theme file")
            val raw = source.bufferedReader().use { it.readText() }
            val root = jsonParser.parseToJsonElement(raw).jsonObject
            val name = root["name"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: throw IllegalArgumentException("Theme name is missing")
            val type = root["type"]?.jsonPrimitive?.contentOrNull
                ?: throw IllegalArgumentException("Theme type is missing")
            require(type.equals("dark", true) || type.equals("light", true)) {
                "Theme type must be dark or light"
            }
            val colors = root["colors"]?.jsonObject
                ?: throw IllegalArgumentException("Theme colors are missing")
            val tokenColors = root["tokenColors"]?.jsonArray
                ?: throw IllegalArgumentException("Theme tokenColors are missing")

            val safeName = name.replace(Regex("[^A-Za-z0-9._ -]"), "")
                .trim().replace(Regex("\\s+"), "_")
                .take(60)
                .ifBlank { throw IllegalArgumentException("Invalid theme name") }
            val id = safeName
            val destination = File(themesDir, id + FileType.JSON)
            val existing = loadImportedThemesInternal()
            require(existing.none { it.name.equals(name, ignoreCase = true) }) {
                "A theme named '$name' is already installed"
            }
            require(!AssetsTheme.entries.any { it.themeName.equals(name, ignoreCase = true) }) {
                "A built-in theme named '$name' already exists"
            }
            require(!destination.exists()) { "Theme file already exists" }
            require(AssetsTheme.find(id) == null) { "A theme with this identifier already exists" }

            // Validate every color value before persisting the original theme JSON.
            fun color(key: String, fallback: Int): Int {
                val value = colors[key]?.jsonPrimitive?.contentOrNull ?: return fallback
                return try { Color.parseColor(value) } catch (_: Exception) {
                    throw IllegalArgumentException("Invalid color value for $key")
                }
            }
            fun tokenColor(scope: String, fallback: Int): Int {
                for (token in tokenColors) {
                    val obj = token.jsonObject
                    val scopes = obj["scope"]?.let { element ->
                        runCatching { element.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }
                            .getOrElse { listOfNotNull(element.jsonPrimitive.contentOrNull) }
                    }.orEmpty()
                    if (scopes.any { it.contains(scope, ignoreCase = true) }) {
                        val value = obj["settings"]?.jsonObject
                            ?.get("foreground")?.jsonPrimitive?.contentOrNull
                        if (value != null) return try { Color.parseColor(value) } catch (_: Exception) {
                            throw IllegalArgumentException("Invalid token color for $scope")
                        }
                    }
                }
                return fallback
            }
            val foreground = color("editor.foreground", Color.WHITE)
            val background = color("editor.background", Color.BLACK)
            val imported = ImportedTheme(
                id = id,
                name = name,
                author = root["author"]?.jsonPrimitive?.contentOrNull ?: "Imported",
                textColor = foreground,
                backgroundColor = background,
                numberColor = tokenColor("constant.numeric", color("editor.foreground", foreground)),
                operatorColor = tokenColor("keyword.operator", foreground),
                keywordColor = tokenColor("keyword", foreground),
                variableColor = tokenColor("variable", foreground),
                functionColor = tokenColor("entity.name.function", foreground),
                stringColor = tokenColor("string", foreground),
                commentColor = tokenColor("comment", foreground),
            )
            destination.writeText(raw)
            imported
        }
    }

    override suspend fun loadImportedThemes(): List<ImportedTheme> =
        withContext(dispatcherProvider.io()) { loadImportedThemesInternal() }

    private fun loadImportedThemesInternal(): List<ImportedTheme> {
        return themesDir.listFiles { file -> file.isFile && file.extension.equals("json", true) }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    val root = jsonParser.parseToJsonElement(file.readText()).jsonObject
                    val colors = root["colors"]?.jsonObject ?: return@runCatching null
                    val tokens = root["tokenColors"]?.jsonArray ?: return@runCatching null
                    val name = root["name"]?.jsonPrimitive?.contentOrNull ?: file.nameWithoutExtension
                    // Reuse the same importer validation/mapping without writing the file.
                    fun parseColor(value: String?, fallback: Int) =
                        value?.let { runCatching { Color.parseColor(it) }.getOrNull() } ?: fallback
                    fun tokenColor(scope: String, fallback: Int): Int {
                        for (token in tokens) {
                            val obj = token.jsonObject
                            val scopes = obj["scope"]?.let { element ->
                                runCatching { element.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }
                                    .getOrElse { listOfNotNull(element.jsonPrimitive.contentOrNull) }
                            }.orEmpty()
                            if (scopes.any { it.contains(scope, true) }) {
                                val value = obj["settings"]?.jsonObject?.get("foreground")
                                    ?.jsonPrimitive?.contentOrNull
                                return parseColor(value, fallback)
                            }
                        }
                        return fallback
                    }
                    val fg = parseColor(colors["editor.foreground"]?.jsonPrimitive?.contentOrNull, Color.WHITE)
                    val bg = parseColor(colors["editor.background"]?.jsonPrimitive?.contentOrNull, Color.BLACK)
                    ImportedTheme(
                        id = file.nameWithoutExtension,
                        name = name,
                        author = root["author"]?.jsonPrimitive?.contentOrNull ?: "Imported",
                        textColor = fg, backgroundColor = bg,
                        numberColor = tokenColor("constant.numeric", fg),
                        operatorColor = tokenColor("keyword.operator", fg),
                        keywordColor = tokenColor("keyword", fg),
                        variableColor = tokenColor("variable", fg),
                        functionColor = tokenColor("entity.name.function", fg),
                        stringColor = tokenColor("string", fg),
                        commentColor = tokenColor("comment", fg),
                    )
                }.getOrNull()
            }
    }

    override suspend fun removeImportedTheme(themeId: String) {
        withContext(dispatcherProvider.io()) {
            val file = File(themesDir, themeId + FileType.JSON)
            if (file.exists()) file.delete()
        }
    }

    companion object {
        private const val ASSET_PATH = "file:///android_asset/"
    }
}