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

package com.blacksquircle.ui.feature.editor.data.interactor

import android.net.Uri
import com.blacksquircle.ui.feature.editor.api.interactor.EditorInteractor
import com.blacksquircle.ui.feature.editor.api.model.EditorApiEvent
import com.blacksquircle.ui.feature.editor.api.model.EditorOutlineItem
import com.blacksquircle.ui.filesystem.base.model.FileModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update

internal class EditorInteractorImpl : EditorInteractor {

    private val _eventBus = Channel<EditorApiEvent>(Channel.BUFFERED)
    override val eventBus: Flow<EditorApiEvent> = _eventBus.receiveAsFlow()

    private val _recentFiles = MutableStateFlow<List<FileModel>>(emptyList())
    override val recentFiles: StateFlow<List<FileModel>> = _recentFiles.asStateFlow()

    private val _outline = MutableStateFlow<List<EditorOutlineItem>>(emptyList())
    override val outline: StateFlow<List<EditorOutlineItem>> = _outline.asStateFlow()

    private val _workspaceRoot = MutableStateFlow<FileModel?>(null)
    override val workspaceRoot: StateFlow<FileModel?> = _workspaceRoot.asStateFlow()

    private val _filesRevision = MutableStateFlow(0L)
    override val filesRevision: StateFlow<Long> = _filesRevision.asStateFlow()

    override fun recordOpenedFile(fileModel: FileModel) {
        _recentFiles.value = listOf(fileModel) + _recentFiles.value
            .filterNot { it.fileUri == fileModel.fileUri }
            .take(19)
    }

    override fun updateOutline(items: List<EditorOutlineItem>) {
        _outline.value = items
    }

    override fun updateWorkspaceRoot(root: FileModel?) {
        _workspaceRoot.value = root
        notifyFilesChanged()
    }

    override fun notifyFilesChanged() {
        _filesRevision.update { it + 1 }
    }

    override suspend fun openFile(fileModel: FileModel) {
        _eventBus.send(EditorApiEvent.OpenFile(fileModel))
    }

    override suspend fun openFileUri(fileUri: Uri) {
        _eventBus.send(EditorApiEvent.OpenFileUri(fileUri))
    }

    override suspend fun renameFile(fileModel: FileModel, newName: String) {
        _recentFiles.value = _recentFiles.value.map { recent ->
            if (recent.fileUri == fileModel.fileUri) recent.copy(
                fileUri = recent.fileUri.substringBeforeLast('/') + "/" + newName,
                name = newName,
            ) else recent
        }
        _eventBus.send(EditorApiEvent.RenameFile(fileModel, newName))
    }

    override suspend fun deleteFile(fileModel: FileModel) {
        _recentFiles.value = _recentFiles.value.filterNot { it.fileUri == fileModel.fileUri }
        _eventBus.send(EditorApiEvent.DeleteFile(fileModel))
    }

    override suspend fun closeAllDocuments() {
        _eventBus.send(EditorApiEvent.CloseAllDocuments)
    }
}