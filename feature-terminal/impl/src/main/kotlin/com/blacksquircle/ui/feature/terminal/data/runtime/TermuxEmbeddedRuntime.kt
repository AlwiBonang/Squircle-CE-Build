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

package com.blacksquircle.ui.feature.terminal.data.runtime

import android.content.Context
import com.blacksquircle.ui.feature.terminal.api.model.RuntimeType
import com.blacksquircle.ui.feature.terminal.data.bridge.TermuxBridge
import com.blacksquircle.ui.feature.terminal.domain.runtime.BridgedRuntime
import com.blacksquircle.ui.feature.terminal.domain.runtime.SessionBridge

internal class TermuxEmbeddedRuntime(
    private val context: Context,
) : BridgedRuntime {

    override val name = "Termux"
    override val type = RuntimeType.TERMUX_EMBEDDED

    // Shell lokal Android hanya dipakai sebagai "pipa" ke bridge.
    override val shellPath: String
        get() = "/system/bin/sh"
    override val homeDir: String
        get() = context.filesDir.absolutePath
    override val tmpDir: String
        get() = context.cacheDir.absolutePath

    override fun createBridge(workingDir: String?): SessionBridge {
        return TermuxBridge(context, workingDir)
    }
}
