/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 */

package com.blacksquircle.ui.feature.explorer.ui.explorer.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.DropdownMenu
import androidx.compose.material.DropdownMenuItem
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.blacksquircle.ui.ds.dialog.AlertDialog
import com.blacksquircle.ui.ds.SquircleTheme
import com.blacksquircle.ui.ds.button.IconButton
import com.blacksquircle.ui.ds.button.IconButtonSizeDefaults
import com.blacksquircle.ui.ds.button.IconButtonStyleDefaults
import com.blacksquircle.ui.ds.textfield.TextField
import com.blacksquircle.ui.feature.explorer.R
import com.blacksquircle.ui.feature.explorer.domain.model.SortMode
import com.blacksquircle.ui.feature.explorer.domain.model.WorkspaceModel
import com.blacksquircle.ui.feature.explorer.domain.model.WorkspaceType
import com.blacksquircle.ui.feature.explorer.ui.explorer.menu.SortingMenu
import com.blacksquircle.ui.ds.R as UiR

@Composable
internal fun ExplorerPanelToolbar(
    workspaces: List<WorkspaceModel>,
    selectedWorkspace: WorkspaceModel?,
    searchQuery: String,
    showHidden: Boolean,
    compactPackages: Boolean,
    sortMode: SortMode,
    onWorkspaceClicked: (WorkspaceModel) -> Unit,
    onAddWorkspaceClicked: () -> Unit,
    onCloseAllProjectsClicked: () -> Unit,
    onCloseProjectClicked: (WorkspaceModel) -> Unit,
    onRemoveWorkspaceClicked: (WorkspaceModel) -> Unit,
    onQueryChanged: (String) -> Unit,
    onClearQueryClicked: () -> Unit,
    onShowHiddenClicked: () -> Unit,
    onCompactPackagesClicked: () -> Unit,
    onSortModeSelected: (SortMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    var workspaceExpanded by rememberSaveable { mutableStateOf(false) }
    var menuExpanded by rememberSaveable { mutableStateOf(false) }
    var projectInfo by rememberSaveable { mutableStateOf<WorkspaceModel?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .background(SquircleTheme.colors.colorBackgroundSecondary)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = "Explorer",
                    style = SquircleTheme.typography.text18Medium,
                    color = SquircleTheme.colors.colorTextAndIconPrimary,
                )
            }
            IconButton(
                iconResId = UiR.drawable.ic_dots_vertical,
                onClick = { menuExpanded = true },
                contentDescription = stringResource(UiR.string.common_menu),
                anchor = {
                    SortingMenu(
                        expanded = menuExpanded,
                        onDismiss = { menuExpanded = false },
                        showHidden = showHidden,
                        compactPackages = compactPackages,
                        sortMode = sortMode,
                        onShowHiddenClicked = {
                            menuExpanded = false
                            onShowHiddenClicked()
                        },
                        onCompactPackagesClicked = {
                            menuExpanded = false
                            onCompactPackagesClicked()
                        },
                        onSortModeSelected = {
                            menuExpanded = false
                            onSortModeSelected(it)
                        },
                    )
                },
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    SquircleTheme.colors.colorBackgroundTertiary,
                    androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                )
                .heightIn(min = 36.dp)
                .clickable { workspaceExpanded = true }
                .padding(horizontal = 10.dp, vertical = 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(UiR.drawable.ic_folder),
                contentDescription = null,
                tint = SquircleTheme.colors.colorTextAndIconSecondary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "Workspace: ${selectedWorkspace?.name ?: "Storage"}",
                color = SquircleTheme.colors.colorTextAndIconPrimary,
                style = SquircleTheme.typography.text14Medium,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            Icon(
                painter = painterResource(UiR.drawable.ic_arrow_down),
                contentDescription = "Select workspace",
                tint = SquircleTheme.colors.colorTextAndIconSecondary,
                modifier = Modifier.size(20.dp),
            )
            DropdownMenu(
                expanded = workspaceExpanded,
                onDismissRequest = { workspaceExpanded = false },
            ) {
                Text(
                    text = stringResource(R.string.explorer_workspace_menu_title),
                    color = SquircleTheme.colors.colorTextAndIconSecondary,
                    style = SquircleTheme.typography.text14Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
                workspaces.forEach { workspace ->
                    val isSelected = workspace.uuid == selectedWorkspace?.uuid
                    var itemMenuExpanded by rememberSaveable(workspace.uuid) {
                        mutableStateOf(false)
                    }
                    DropdownMenuItem(
                        onClick = {
                            workspaceExpanded = false
                            onWorkspaceClicked(workspace)
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (isSelected) UiR.drawable.ic_folder_open
                                    else UiR.drawable.ic_folder
                                ),
                                contentDescription = null,
                                tint = if (isSelected) SquircleTheme.colors.colorPrimary
                                else SquircleTheme.colors.colorTextAndIconSecondary,
                                modifier = Modifier.size(22.dp),
                            )
                            Column(
                                modifier = Modifier.weight(1f).padding(start = 12.dp),
                            ) {
                                Text(
                                    text = workspace.name,
                                    color = SquircleTheme.colors.colorTextAndIconPrimary,
                                    style = SquircleTheme.typography.text14Medium,
                                )
                                Text(
                                    text = if (isSelected) {
                                        stringResource(R.string.explorer_workspace_status_active)
                                    } else {
                                        stringResource(R.string.explorer_workspace_status_saved)
                                    },
                                    color = if (isSelected) SquircleTheme.colors.colorPrimary
                                    else SquircleTheme.colors.colorTextAndIconSecondary,
                                    style = SquircleTheme.typography.text12Regular,
                                )
                            }
                            if (isSelected) {
                                Text(
                                    text = "✓",
                                    color = SquircleTheme.colors.colorPrimary,
                                    style = SquircleTheme.typography.text16Medium,
                                )
                            }
                            if (workspace.type == WorkspaceType.CUSTOM) {
                                Box {
                                    IconButton(
                                        iconResId = UiR.drawable.ic_dots_vertical,
                                        iconButtonSize = IconButtonSizeDefaults.S,
                                        iconButtonStyle = IconButtonStyleDefaults.Secondary,
                                        onClick = { itemMenuExpanded = true },
                                    )
                                    DropdownMenu(
                                        expanded = itemMenuExpanded,
                                        onDismissRequest = { itemMenuExpanded = false },
                                    ) {
                                    if (isSelected) {
                                        DropdownMenuItem(onClick = {
                                            itemMenuExpanded = false
                                            workspaceExpanded = false
                                            onCloseProjectClicked(workspace)
                                        }) {
                                            Text(
                                                stringResource(R.string.explorer_workspace_close_project),
                                                color = SquircleTheme.colors.colorTextAndIconPrimary,
                                            )
                                        }
                                    } else {
                                        DropdownMenuItem(onClick = {
                                            itemMenuExpanded = false
                                            workspaceExpanded = false
                                            onWorkspaceClicked(workspace)
                                        }) {
                                            Text(
                                                stringResource(R.string.explorer_workspace_open_project),
                                                color = SquircleTheme.colors.colorTextAndIconPrimary,
                                            )
                                        }
                                    }
                                    DropdownMenuItem(onClick = {
                                        itemMenuExpanded = false
                                        workspaceExpanded = false
                                        onRemoveWorkspaceClicked(workspace)
                                    }) {
                                        Text(
                                            stringResource(R.string.explorer_workspace_remove),
                                            color = SquircleTheme.colors.colorTextAndIconPrimary,
                                        )
                                    }
                                    DropdownMenuItem(onClick = {
                                        itemMenuExpanded = false
                                        workspaceExpanded = false
                                        projectInfo = workspace
                                    }) {
                                        Text(
                                            stringResource(R.string.explorer_workspace_info),
                                            color = SquircleTheme.colors.colorTextAndIconPrimary,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                }
                DropdownMenuItem(onClick = {
                    workspaceExpanded = false
                    onAddWorkspaceClicked()
                }) {
                    Text(
                        stringResource(R.string.explorer_workspace_button_add),
                        color = SquircleTheme.colors.colorTextAndIconPrimary,
                    )
                }
                DropdownMenuItem(onClick = {
                    workspaceExpanded = false
                    onCloseAllProjectsClicked()
                }) {
                    Text(
                        stringResource(R.string.explorer_workspace_close_all_projects),
                        color = SquircleTheme.colors.colorTextAndIconPrimary,
                    )
                }
            }
        }

        TextField(
            inputText = searchQuery,
            onInputChanged = onQueryChanged,
            placeholderText = "Cari file atau folder...",
            startContent = {
                Icon(
                    painter = painterResource(UiR.drawable.ic_search),
                    contentDescription = null,
                    tint = SquircleTheme.colors.colorTextAndIconSecondary,
                    modifier = Modifier.padding(8.dp),
                )
            },
            endContent = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(
                        iconResId = UiR.drawable.ic_close,
                        iconButtonStyle = IconButtonStyleDefaults.Secondary,
                        iconButtonSize = IconButtonSizeDefaults.S,
                        onClick = onClearQueryClicked,
                    )
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
        )
    }

    projectInfo?.let { workspace ->
        AlertDialog(
            title = stringResource(R.string.explorer_workspace_info),
            content = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = workspace.name,
                        color = SquircleTheme.colors.colorTextAndIconPrimary,
                        style = SquircleTheme.typography.text14Medium,
                    )
                    Text(
                        text = workspace.defaultLocation.path,
                        color = SquircleTheme.colors.colorTextAndIconSecondary,
                        style = SquircleTheme.typography.text12Regular,
                    )
                    Text(
                        text = workspace.type.name,
                        color = SquircleTheme.colors.colorTextAndIconSecondary,
                        style = SquircleTheme.typography.text12Regular,
                    )
                }
            },
            confirmButton = stringResource(android.R.string.ok),
            onConfirmClicked = { projectInfo = null },
            onDismissClicked = { projectInfo = null },
        )
    }
}
