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

package com.blacksquircle.ui.application

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blacksquircle.ui.R
import com.blacksquircle.ui.core.extensions.copyText
import com.blacksquircle.ui.core.extensions.showToast
import com.blacksquircle.ui.core.logger.CrashLogger
import com.blacksquircle.ui.ds.SquircleTheme
import com.blacksquircle.ui.ds.button.IconButton
import com.blacksquircle.ui.ds.button.IconButtonSizeDefaults
import com.blacksquircle.ui.ds.button.TextButton
import com.blacksquircle.ui.ds.divider.HorizontalDivider
import com.blacksquircle.ui.ds.emptyview.EmptyView
import com.blacksquircle.ui.ds.preference.Preference
import com.blacksquircle.ui.ds.scaffold.ScaffoldSuite
import com.blacksquircle.ui.ds.toolbar.Toolbar
import java.io.File
import com.blacksquircle.ui.ds.R as UiR

/**
 * Shows crash reports. Runs in its own process (see manifest), so it still works when the main
 * process is dead or in a broken state.
 *
 * Opened automatically after a crash with [CrashLogger.EXTRA_REPORT_PATH], or from
 * Settings -> About to browse the saved reports.
 */
internal class CrashActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val fromCrash = intent.getBooleanExtra(CrashLogger.EXTRA_FROM_CRASH, false)
        val initialPath = intent.getStringExtra(CrashLogger.EXTRA_REPORT_PATH)

        setContent {
            SquircleTheme {
                CrashScreen(
                    fromCrash = fromCrash,
                    initialPath = initialPath,
                    onFinish = ::finish,
                    onRestart = ::restartApp,
                )
            }
        }
    }

    private fun restartApp() {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            startActivity(intent)
        }
        finish()
    }
}

@Composable
private fun CrashScreen(
    fromCrash: Boolean,
    initialPath: String?,
    onFinish: () -> Unit,
    onRestart: () -> Unit,
) {
    val context = LocalContext.current
    var selectedPath by rememberSaveable { mutableStateOf(initialPath) }
    var reloadKey by remember { mutableStateOf(0) }

    val selected = selectedPath?.let(::File)?.takeIf { it.exists() }
    val reports = remember(reloadKey) {
        CrashLogger.reports(context).map(CrashLogger::info)
    }

    // The detail screen goes back to the list, unless it was the only thing shown after a crash.
    val canGoToList = selected != null && !(fromCrash && initialPath == selectedPath)
    BackHandler(enabled = canGoToList) { selectedPath = null }

    ScaffoldSuite(
        topBar = {
            Toolbar(
                title = stringResource(
                    if (selected != null && fromCrash) R.string.crash_title_crashed else R.string.crash_title
                ),
                navigationIcon = UiR.drawable.ic_back,
                onNavigationClicked = {
                    if (canGoToList) selectedPath = null else onFinish()
                },
                navigationActions = {
                    if (selected == null && reports.isNotEmpty()) {
                        IconButton(
                            iconResId = UiR.drawable.ic_delete,
                            iconButtonSize = IconButtonSizeDefaults.L,
                            onClick = {
                                CrashLogger.clear(context)
                                reloadKey++
                            },
                        )
                    }
                },
            )
        },
        bottomBar = {
            if (selected != null) {
                ReportActions(
                    context = context,
                    file = selected,
                    fromCrash = fromCrash,
                    onRestart = onRestart,
                    onDeleted = {
                        CrashLogger.delete(selected)
                        reloadKey++
                        if (canGoToList) selectedPath = null else onFinish()
                    },
                )
            }
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
        ) {
            if (selected != null) {
                val text = remember(selected) { CrashLogger.read(selected) }
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    Text(
                        text = text,
                        color = SquircleTheme.colors.colorTextAndIconPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                            .padding(12.dp)
                    )
                }
            } else if (reports.isEmpty()) {
                EmptyView(
                    iconResId = UiR.drawable.ic_file_find,
                    title = stringResource(R.string.crash_empty),
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(items = reports, key = { it.file.absolutePath }) { report ->
                        Preference(
                            title = report.type + " · " + report.time,
                            subtitle = report.summary.ifEmpty { null },
                            onClick = { selectedPath = report.file.absolutePath },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportActions(
    context: Context,
    file: File,
    fromCrash: Boolean,
    onRestart: () -> Unit,
    onDeleted: () -> Unit,
) {
    Column(modifier = Modifier.navigationBarsPadding()) {
        HorizontalDivider()
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            TextButton(
                text = stringResource(R.string.crash_action_copy),
                onClick = {
                    context.copyText(CrashLogger.read(file))
                    context.showToast(text = context.getString(R.string.crash_copied))
                },
            )
            TextButton(
                text = stringResource(R.string.crash_action_share),
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Squircle CE crash report")
                        putExtra(Intent.EXTRA_TEXT, CrashLogger.read(file))
                    }
                    context.startActivity(Intent.createChooser(send, null))
                },
            )
            TextButton(
                text = stringResource(R.string.crash_action_delete),
                onClick = onDeleted,
            )
            if (fromCrash) {
                TextButton(
                    text = stringResource(R.string.crash_action_restart),
                    onClick = onRestart,
                )
            }
        }
    }
}
