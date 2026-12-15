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

package com.blacksquircle.ui.feature.explorer.data.interactor

import android.content.Context
import com.blacksquircle.ui.core.database.dao.workspace.WorkspaceDao
import com.blacksquircle.ui.core.settings.SettingsManager
import com.blacksquircle.ui.feature.explorer.api.interactor.ExplorerInteractor
import com.blacksquircle.ui.feature.explorer.data.mapper.WorkspaceMapper
import com.blacksquircle.ui.feature.explorer.data.workspace.LOCAL_WORKSPACE_ID
import com.blacksquircle.ui.feature.explorer.data.workspace.createLocalWorkspace

internal class ExplorerInteractorImpl(
    private val settingsManager: SettingsManager,
    private val workspaceDao: WorkspaceDao,
    private val context: Context,
) : ExplorerInteractor {

    override suspend fun currentProjectDir(): String? {
        val uuid = settingsManager.workspace
        val workspace = if (uuid == LOCAL_WORKSPACE_ID) {
            context.createLocalWorkspace()
        } else {
            workspaceDao.load(uuid)?.let { WorkspaceMapper.toModel(it) }
        }
        val location = workspace
            ?.takeIf { it.type.isLocal() }
            ?.defaultLocation
            ?: return null
        return if (location.scheme == "file") location.path else null
    }
}
