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

package com.blacksquircle.ui.feature.explorer.ui.explorer.compose

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.util.fastAny
import com.blacksquircle.ui.feature.explorer.ui.explorer.model.FileNode

@Composable
internal fun FileExplorer(
    contentPadding: PaddingValues,
    fileNodes: List<FileNode>,
    selectedNodes: List<FileNode>,
    modifier: Modifier = Modifier,
    onFileClicked: (FileNode) -> Unit = {},
    onFileSelected: (FileNode) -> Unit = {},
) {
    val hapticFeedback = LocalHapticFeedback.current

    val iconPack = rememberActiveIconPack()

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewportWidth = maxWidth
        LazyColumn(
            contentPadding = contentPadding,
            modifier = Modifier
                .fillMaxSize()
                .horizontalScroll(rememberScrollState())
        ) {
            items(
                items = fileNodes,
                key = { it.file.fileUri },
            ) { fileNode ->
                val isSelected = selectedNodes.fastAny { it.key == fileNode.key }
                val iconPath = remember(
                    iconPack,
                    fileNode.file.name,
                    fileNode.isDirectory,
                    fileNode.isExpanded,
                    fileNode.isRoot,
                ) {
                    iconPack.pack?.resolve(
                        name = fileNode.file.name,
                        isDirectory = fileNode.isDirectory,
                        isExpanded = fileNode.isExpanded,
                        isRoot = fileNode.isRoot,
                        isLight = iconPack.isLight,
                    )
                }
                FileItem(
                    fileNode = fileNode,
                    isSelected = isSelected,
                    iconPath = iconPath,
                    onClick = { onFileClicked(fileNode) },
                    onLongClick = {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        onFileSelected(fileNode)
                    },
                    modifier = Modifier
                        .widthIn(min = viewportWidth)
                        .animateItem()
                )
            }
        }
    }
}