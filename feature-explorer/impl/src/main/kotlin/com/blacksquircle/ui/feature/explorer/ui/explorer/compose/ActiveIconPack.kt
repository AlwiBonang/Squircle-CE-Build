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

import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blacksquircle.ui.core.iconpack.IconPack
import com.blacksquircle.ui.core.internal.provideCoreApi
import com.blacksquircle.ui.ds.SquircleTheme
import com.blacksquircle.ui.ds.iconpack.PackIcon
import kotlinx.coroutines.flow.MutableStateFlow
import com.blacksquircle.ui.ds.R as UiR

private val NoIconPack = MutableStateFlow<IconPack?>(null)

/**
 * The icon pack selected in Settings -> Files, ready to resolve icons for every
 * place of the file manager (tree, recent files, workspace selector).
 */
@Immutable
internal class ActiveIconPack(
    val pack: IconPack?,
    val isLight: Boolean,
) {

    fun file(name: String): String? {
        return pack?.resolve(
            name = name,
            isDirectory = false,
            isExpanded = false,
            isRoot = false,
            isLight = isLight,
        )
    }

    fun folder(name: String = "", isExpanded: Boolean = false): String? {
        return pack?.resolve(
            name = name,
            isDirectory = true,
            isExpanded = isExpanded,
            isRoot = false,
            isLight = isLight,
        )
    }
}

@Composable
internal fun rememberActiveIconPack(): ActiveIconPack {
    // Previews have no application component.
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val iconPackManager = remember(context, isPreview) {
        if (isPreview) null else context.provideCoreApi().provideIconPackManager()
    }
    val pack by (iconPackManager?.activePack ?: NoIconPack).collectAsStateWithLifecycle()
    val isLight = !SquircleTheme.colors.isDark
    return remember(pack, isLight) { ActiveIconPack(pack, isLight) }
}

/** Folder icon of the active icon pack, or the built-in one if there is no pack. */
@Composable
internal fun FolderIcon(
    iconPack: ActiveIconPack,
    isExpanded: Boolean,
    size: Dp,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val path = remember(iconPack, isExpanded) { iconPack.folder(isExpanded = isExpanded) }
    val builtIn: @Composable () -> Unit = {
        Icon(
            painter = painterResource(
                if (isExpanded) UiR.drawable.ic_folder_open else UiR.drawable.ic_folder
            ),
            contentDescription = null,
            tint = tint,
            modifier = modifier.size(size),
        )
    }
    if (path != null) {
        PackIcon(path = path, size = size, modifier = modifier, fallback = builtIn)
    } else {
        builtIn()
    }
}
