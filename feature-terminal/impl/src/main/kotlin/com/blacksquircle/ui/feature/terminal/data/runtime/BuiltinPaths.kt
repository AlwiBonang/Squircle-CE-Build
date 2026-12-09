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
import java.io.File

/**
 * Where the built-in Termux environment lives.
 *
 * The bootstrap of the official Termux has the `com.termux` prefix written into its files, so it is unpacked under
 * the app's own folder and `proot` maps it onto the [GUEST_PREFIX] path while a session runs.
 */
internal class BuiltinPaths(context: Context) {

    val base = File(context.filesDir, "termux")
    val usr = File(base, "usr")
    val home = File(base, "home")
    val lib = File(base, "lib")
    val prootTmp = File(base, "tmp")
    val marker = File(base, ".installed")

    /** Host folder behind `/data/data/com.termux/cache`: apt keeps downloaded packages there. */
    val cache = File(base, "cache")

    /** Set once the default apt mirror has been selected, so a later `termux-change-repo` is never overridden. */
    val aptConfigured = File(base, ".apt-configured")

    val nativeDir = File(context.applicationInfo.nativeLibraryDir)

    /** `proot` and its loader are shipped as native libraries: the only programs the app may start. */
    val proot = File(nativeDir, "libproot.so")
    val loader = File(nativeDir, "libproot-loader.so")

    companion object {
        const val GUEST_PREFIX = "/data/data/com.termux/files/usr"
        const val GUEST_HOME = "/data/data/com.termux/files/home"
        const val GUEST_CACHE = "/data/data/com.termux/cache"
    }
}
