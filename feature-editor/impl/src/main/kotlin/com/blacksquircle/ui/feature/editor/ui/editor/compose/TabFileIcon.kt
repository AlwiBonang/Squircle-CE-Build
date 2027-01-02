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

package com.blacksquircle.ui.feature.editor.ui.editor.compose

import androidx.compose.foundation.layout.size
import androidx.compose.material.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.blacksquircle.ui.core.iconpack.IconPack
import com.blacksquircle.ui.core.internal.provideCoreApi
import com.blacksquircle.ui.ds.SquircleTheme
import com.blacksquircle.ui.ds.iconpack.PackIcon
import kotlinx.coroutines.flow.MutableStateFlow
import com.blacksquircle.ui.ds.R as UiR

private val NoIconPack = MutableStateFlow<IconPack?>(null)

@Composable
internal fun TabFileIcon(
    name: String,
    modifier: Modifier = Modifier,
    size: Dp = 16.dp,
) {
    // Previews have no application component.
    val context = LocalContext.current
    val isPreview = LocalInspectionMode.current
    val iconPackManager = remember(context, isPreview) {
        if (isPreview) null else context.provideCoreApi().provideIconPackManager()
    }
    val pack by (iconPackManager?.activePack ?: NoIconPack).collectAsStateWithLifecycle()
    val isLight = !SquircleTheme.colors.isDark
    val iconPath = remember(pack, isLight, name) {
        pack?.resolve(
            name = name,
            isDirectory = false,
            isExpanded = false,
            isRoot = false,
            isLight = isLight,
        )
    }
    val fallback: @Composable () -> Unit = {
        Icon(
            painter = painterResource(UiR.drawable.ic_file),
            contentDescription = null,
            tint = SquircleTheme.colors.colorTextAndIconSecondary,
            modifier = modifier.size(size),
        )
    }
    if (iconPath != null) {
        PackIcon(
            path = iconPath,
            modifier = modifier,
            size = size,
            fallback = fallback,
        )
    } else {
        fallback()
    }
}
