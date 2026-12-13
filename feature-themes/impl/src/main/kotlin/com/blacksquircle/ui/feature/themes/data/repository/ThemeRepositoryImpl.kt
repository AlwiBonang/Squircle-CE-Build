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

package com.blacksquircle.ui.feature.themes.data.repository

import android.net.Uri

import com.blacksquircle.ui.core.provider.coroutine.DispatcherProvider
import com.blacksquircle.ui.core.settings.SettingsManager
import com.blacksquircle.ui.feature.themes.api.interactor.ThemeInteractor
import com.blacksquircle.ui.feature.themes.api.model.ImportedTheme
import com.blacksquircle.ui.feature.themes.data.mapper.ThemeMapper
import com.blacksquircle.ui.feature.themes.data.model.AssetsTheme
import com.blacksquircle.ui.feature.themes.domain.model.ColorModel
import com.blacksquircle.ui.feature.themes.domain.model.ThemeModel
import com.blacksquircle.ui.feature.themes.domain.repository.ThemeRepository
import kotlinx.coroutines.withContext

internal class ThemeRepositoryImpl(
    private val dispatcherProvider: DispatcherProvider,
    private val settingsManager: SettingsManager,
    private val themeInteractor: ThemeInteractor,
) : ThemeRepository {

    override suspend fun loadThemes(query: String): List<ThemeModel> {
        return withContext(dispatcherProvider.io()) {
            val builtIn = AssetsTheme.entries
                .map(ThemeMapper::toModel)
            val imported = themeInteractor.loadImportedThemes().map { toModel(it) }
            (builtIn + imported).filter { it.name.contains(query, ignoreCase = true) }
        }
    }

    override suspend fun removeTheme(themeModel: ThemeModel) {
        withContext(dispatcherProvider.io()) {
            if (themeModel.isExternal) {
                themeInteractor.removeImportedTheme(themeModel.uuid)
            }
            if (settingsManager.editorTheme == themeModel.uuid) {
                settingsManager.remove(SettingsManager.KEY_EDITOR_THEME)
            }
        }
    }

    override suspend fun importThemes(uri: Uri): List<ThemeModel> {
        return withContext(dispatcherProvider.io()) {
            themeInteractor.importThemes(uri).map { toModel(it) }
        }
    }

    override suspend fun selectTheme(themeModel: ThemeModel) {
        withContext(dispatcherProvider.io()) {
            themeInteractor.loadTheme(themeModel.uuid)
            settingsManager.editorTheme = themeModel.uuid
            // The app colors follow the saved theme; tell them right away instead of waiting for the preference
            // callback (the app UI otherwise only changed after restarting the app).
            settingsManager.notifyChanged(SettingsManager.KEY_EDITOR_THEME)
        }
    }

    private fun toModel(imported: ImportedTheme): ThemeModel {
        return ThemeModel(
            uuid = imported.id,
            name = imported.name,
            author = imported.author,
            colors = ColorModel(
                textColor = imported.textColor,
                backgroundColor = imported.backgroundColor,
                numberColor = imported.numberColor,
                operatorColor = imported.operatorColor,
                keywordColor = imported.keywordColor,
                variableColor = imported.variableColor,
                functionColor = imported.functionColor,
                stringColor = imported.stringColor,
                commentColor = imported.commentColor,
            ),
            isExternal = true,
        )
    }
}
