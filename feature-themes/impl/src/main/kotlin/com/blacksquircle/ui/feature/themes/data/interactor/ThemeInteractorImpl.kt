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
import com.blacksquircle.ui.core.contract.FileType
import com.blacksquircle.ui.core.files.Directories
import com.blacksquircle.ui.core.provider.coroutine.DispatcherProvider
import com.blacksquircle.ui.core.settings.SettingsManager
import com.blacksquircle.ui.feature.themes.api.interactor.ThemeInteractor
import com.blacksquircle.ui.feature.themes.api.model.ColorScheme
import com.blacksquircle.ui.feature.themes.api.model.ImportedTheme
import com.blacksquircle.ui.feature.themes.data.mapper.ThemeMapper
import com.blacksquircle.ui.feature.themes.data.mapper.VsCodeThemeConverter
import com.blacksquircle.ui.feature.themes.data.mapper.VsixThemeReader
import com.blacksquircle.ui.feature.themes.data.model.AssetsTheme
import com.blacksquircle.ui.feature.themes.data.model.ExternalTheme
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.eclipse.tm4e.core.registry.IThemeSource
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File

internal class ThemeInteractorImpl(
    private val dispatcherProvider: DispatcherProvider,
    private val jsonParser: Json,
    private val context: Context,
    private val settingsManager: SettingsManager,
) : ThemeInteractor {

    /** Applies the "italic text" setting before the theme reaches the TextMate registry. */
    private fun themeSource(text: String, fileName: String): IThemeSource {
        val effective = if (settingsManager.fontItalic) text else VsCodeThemeConverter.stripItalics(text)
        return IThemeSource.fromInputStream(
            /* stream = */ ByteArrayInputStream(effective.toByteArray(Charsets.UTF_8)),
            /* fileName = */ fileName,
            /* charset = */ Charsets.UTF_8,
        )
    }

    private val themesDir: File
        get() = Directories.themesDir(context)

    override suspend fun loadTheme(themeId: String): ColorScheme {
        return withContext(dispatcherProvider.io()) {
            val themeRegistry = ThemeRegistry.getInstance()

            /** Check if [themeId] is in assets */
            val assetsTheme = AssetsTheme.find(themeId)
            if (assetsTheme != null) {
                val relativePath = assetsTheme.themeUri.substring(ASSET_PATH.length)
                val text = context.assets.open(relativePath)
                    .bufferedReader().use { it.readText() }
                themeRegistry.loadTheme(
                    themeSource(text, relativePath.substringAfterLast(File.separator)),
                    true,
                )

                val externalTheme = jsonParser.decodeFromString<ExternalTheme>(text)
                return@withContext ThemeMapper.toColorScheme(externalTheme)
            }

            /** Couldn't find in assets, look in [themesDir] */
            val themeFile = File(themesDir, themeId + FileType.JSON)
            if (themeFile.exists()) {
                val text = readConvertedThemeFile(themeFile)
                themeRegistry.loadTheme(themeSource(text, themeFile.name), true)

                val externalTheme = jsonParser.decodeFromString<ExternalTheme>(text)
                return@withContext ThemeMapper.toColorScheme(externalTheme)
            }

            throw IllegalStateException("Theme $themeId not found")
        }
    }


    /**
     * Imports a VS Code extension package (`.vsix`) with all of its color themes.
     * A single VS Code theme `.json` is still accepted as a fallback.
     */
    override suspend fun importThemes(uri: Uri): List<ImportedTheme> {
        return withContext(dispatcherProvider.io()) {
            val failures = ArrayList<String>()
            val stream = context.contentResolver.openInputStream(uri)
                ?.let { BufferedInputStream(it) }
                ?: throw IllegalArgumentException("Unable to open theme file")

            val converted = stream.use { input ->
                input.mark(2)
                val header = ByteArray(2)
                val read = input.read(header)
                input.reset()
                if (read == 2 && VsixThemeReader.isVsix(header)) {
                    val content = VsixThemeReader.read(input)
                    val results = content.themes.mapNotNull { theme ->
                        runCatching { VsCodeThemeConverter.convert(theme.root) }
                            .onFailure { error ->
                                failures += "${theme.root["name"]}: ${error.message}"
                            }
                            .getOrNull()
                    }
                    failures += content.failures
                    results
                } else {
                    listOf(VsCodeThemeConverter.convert(input.bufferedReader().readText()))
                }
            }

            val imported = ArrayList<ImportedTheme>()
            for (theme in converted) {
                try {
                    imported += saveTheme(theme)
                } catch (e: IllegalArgumentException) {
                    failures += "${theme.name}: ${e.message}"
                }
            }
            if (imported.isEmpty()) {
                throw IllegalArgumentException(
                    failures.firstOrNull() ?: "No themes found in this file"
                )
            }
            imported
        }
    }

    private fun saveTheme(converted: VsCodeThemeConverter.Result): ImportedTheme {
        val name = converted.name
        val id = name.replace(Regex("[^A-Za-z0-9._ -]"), "")
            .trim().replace(Regex("\\s+"), "_")
            .take(60)
            .ifBlank { throw IllegalArgumentException("Invalid theme name") }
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

        themesDir.mkdirs()
        destination.writeText(converted.json)
        return converted.preview.copy(id = id)
    }

    override suspend fun loadImportedThemes(): List<ImportedTheme> =
        withContext(dispatcherProvider.io()) { loadImportedThemesInternal() }

    private fun loadImportedThemesInternal(): List<ImportedTheme> {
        return themesDir.listFiles { file -> file.isFile && file.extension.equals("json", true) }
            .orEmpty()
            .mapNotNull { file ->
                runCatching {
                    val root = VsCodeThemeConverter.parseRoot(readConvertedThemeFile(file))
                    VsCodeThemeConverter.toImportedTheme(
                        id = file.nameWithoutExtension,
                        root = root,
                        fileName = file.nameWithoutExtension,
                    )
                }.getOrNull()
            }
    }

    /**
     * Earlier builds stored VS Code files as-is. Convert such a file once, in place, so that
     * both the app UI (global.*) and the editor (editor.*) get their colors.
     */
    private fun readConvertedThemeFile(file: File): String {
        val raw = file.readText()
        if (VsCodeThemeConverter.isConverted(raw)) return raw
        val converted = VsCodeThemeConverter.convert(raw).json
        file.writeText(converted)
        return converted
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