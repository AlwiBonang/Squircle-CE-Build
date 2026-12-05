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

package com.blacksquircle.ui.feature.editor.api.interactor

import android.net.Uri
import com.blacksquircle.ui.feature.editor.api.model.EditorApiEvent
import com.blacksquircle.ui.feature.editor.api.model.EditorOutlineItem
import com.blacksquircle.ui.filesystem.base.model.FileModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface EditorInteractor {

    val eventBus: Flow<EditorApiEvent>
    val recentFiles: StateFlow<List<FileModel>>
    val outline: StateFlow<List<EditorOutlineItem>>

    /** Root of the workspace shown in the file explorer. Path autocomplete never looks outside of it. */
    val workspaceRoot: StateFlow<FileModel?>

    /** Bumped every time files were created, renamed, deleted, moved, extracted... through the explorer. */
    val filesRevision: StateFlow<Long>

    fun recordOpenedFile(fileModel: FileModel)
    fun updateOutline(items: List<EditorOutlineItem>)
    fun updateWorkspaceRoot(root: FileModel?)
    fun notifyFilesChanged()

    suspend fun openFile(fileModel: FileModel)
    suspend fun openFileUri(fileUri: Uri)
    suspend fun renameFile(fileModel: FileModel, newName: String)
    suspend fun deleteFile(fileModel: FileModel)
    suspend fun closeAllDocuments()
}