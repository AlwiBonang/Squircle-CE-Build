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
import com.blacksquircle.ui.core.settings.SettingsManager
import com.blacksquircle.ui.ds.iconpack.PackIconCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Keeps the icon packs that replace the built-in file icons in the explorer.
 * An empty pack id means the built-in icons.
 */
class IconPackManager(
    private val context: Context,
    private val settingsManager: SettingsManager,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loadJob: Job? = null

    private val _activePack = MutableStateFlow<IconPack?>(null)

    /** The selected pack or `null` if the built-in icons are used. */
    val activePack: StateFlow<IconPack?> = _activePack.asStateFlow()

    init {
        reloadActivePack()
    }

    fun activePackId(): String {
        return settingsManager.iconPack
    }

    fun listPacks(): List<IconPackInfo> {
        val dirs = Directories.iconPacksDir(context).listFiles().orEmpty()
        return dirs
            .filter { it.isDirectory && !it.name.startsWith(".") }
            .mapNotNull(IconPackFormat::readInfo)
            .sortedBy { it.name.lowercase() }
    }

    fun selectPack(id: String) {
        settingsManager.iconPack = id
        reloadActivePack()
    }

    /**
     * Imports a `.vsix`/`.zip` of a VS Code icon theme extension and selects the first imported pack.
     *
     * @throws IconPackImportException if the file can't be imported.
     */
    suspend fun importPack(uri: Uri): List<IconPackInfo> {
        return withContext(Dispatchers.IO) {
            val imported = IconPackImporter(context).import(uri, Directories.iconPacksDir(context))
            PackIconCache.clear()
            selectPack(imported.first().id)
            imported
        }
    }

    fun deletePack(id: String) {
        if (!ID_REGEX.matches(id)) return
        File(Directories.iconPacksDir(context), id).deleteRecursively()
        PackIconCache.clear()
        if (settingsManager.iconPack == id) {
            selectPack("")
        }
    }

    private fun reloadActivePack() {
        loadJob?.cancel()
        val id = settingsManager.iconPack
        if (!ID_REGEX.matches(id)) {
            _activePack.value = null
            return
        }
        loadJob = scope.launch {
            _activePack.value = IconPackFormat.read(File(Directories.iconPacksDir(context), id))
        }
    }

    private companion object {
        val ID_REGEX = Regex("[a-z0-9_-][a-z0-9._-]*")
    }
}
