package com.blacksquircle.ui.feature.explorer.ui.explorer.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.blacksquircle.ui.feature.editor.api.model.EditorOutlineItem
import com.blacksquircle.ui.filesystem.base.model.FileModel
import com.blacksquircle.ui.ds.SquircleTheme
import com.blacksquircle.ui.ds.iconpack.PackIcon
import com.blacksquircle.ui.ds.R as UiR

@Composable
internal fun ExplorerBottomSections(
    outline: List<EditorOutlineItem>,
    recentFiles: List<FileModel>,
    onRecentFileClicked: (FileModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    var outlineExpanded by rememberSaveable { mutableStateOf(false) }
    var recentExpanded by rememberSaveable { mutableStateOf(false) }
    val iconPack = rememberActiveIconPack()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SquircleTheme.colors.colorBackgroundSecondary)
            .padding(horizontal = 12.dp),
    ) {
        ExplorerSectionRow(
            title = "Outline",
            iconResId = UiR.drawable.ic_file_code,
            expanded = outlineExpanded,
            onClick = { outlineExpanded = !outlineExpanded },
        )
        if (outlineExpanded) {
            if (outline.isEmpty()) {
                SectionEmptyText("Tidak ada simbol pada dokumen aktif")
            } else {
                outline.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 28.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (item.kind) {
                                "class" -> "C"
                                "function" -> "ƒ"
                                "variable" -> "V"
                                "heading" -> "H"
                                else -> "•"
                            },
                            color = SquircleTheme.colors.colorTextAndIconSecondary,
                            style = SquircleTheme.typography.text12Regular,
                        )
                        Text(
                            text = item.name,
                            color = SquircleTheme.colors.colorTextAndIconPrimary,
                            style = SquircleTheme.typography.text12Regular,
                            modifier = Modifier.weight(1f).padding(start = 9.dp),
                            maxLines = 1,
                        )
                        Text(
                            text = item.line.toString(),
                            color = SquircleTheme.colors.colorTextAndIconSecondary,
                            style = SquircleTheme.typography.text12Regular,
                        )
                    }
                }
            }
        }
        ExplorerSectionRow(
            title = "Recent Files",
            iconResId = UiR.drawable.ic_file_clock,
            expanded = recentExpanded,
            onClick = { recentExpanded = !recentExpanded },
        )
        if (recentExpanded) {
            if (recentFiles.isEmpty()) {
                SectionEmptyText("Belum ada file terbaru")
            } else {
                recentFiles.forEach { file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onRecentFileClicked(file) }
                            .padding(start = 28.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val iconPath = remember(iconPack, file.name) { iconPack.file(file.name) }
                        val builtInIcon: @Composable () -> Unit = {
                            Icon(
                                painter = painterResource(UiR.drawable.ic_file),
                                contentDescription = null,
                                tint = SquircleTheme.colors.colorTextAndIconSecondary,
                            )
                        }
                        if (iconPath != null) {
                            PackIcon(path = iconPath, fallback = builtInIcon)
                        } else {
                            builtInIcon()
                        }
                        Text(
                            text = file.name,
                            color = SquircleTheme.colors.colorTextAndIconPrimary,
                            style = SquircleTheme.typography.text12Regular,
                            modifier = Modifier.weight(1f).padding(start = 9.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionEmptyText(text: String) {
    Text(
        text = text,
        color = SquircleTheme.colors.colorTextAndIconSecondary,
        style = SquircleTheme.typography.text12Regular,
        modifier = Modifier.padding(start = 28.dp, top = 4.dp, bottom = 10.dp),
    )
}

@Composable
private fun ExplorerSectionRow(
    title: String,
    iconResId: Int,
    expanded: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(iconResId),
            contentDescription = null,
            tint = SquircleTheme.colors.colorTextAndIconSecondary,
        )
        Text(
            text = title,
            color = SquircleTheme.colors.colorTextAndIconPrimary,
            style = SquircleTheme.typography.text14Medium,
            modifier = Modifier
                .weight(1f)
                .padding(start = 10.dp),
        )
        Icon(
            painter = painterResource(
                if (expanded) UiR.drawable.ic_arrow_down else UiR.drawable.ic_arrow_right
            ),
            contentDescription = null,
            tint = SquircleTheme.colors.colorTextAndIconSecondary,
        )
    }
}
