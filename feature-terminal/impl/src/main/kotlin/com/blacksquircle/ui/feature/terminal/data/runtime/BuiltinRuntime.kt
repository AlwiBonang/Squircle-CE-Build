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

import android.system.Os
import com.blacksquircle.ui.feature.terminal.api.model.RuntimeType
import com.blacksquircle.ui.feature.terminal.data.runtime.BuiltinPaths.Companion.GUEST_CACHE
import com.blacksquircle.ui.feature.terminal.data.runtime.BuiltinPaths.Companion.GUEST_HOME
import com.blacksquircle.ui.feature.terminal.data.runtime.BuiltinPaths.Companion.GUEST_PREFIX
import com.blacksquircle.ui.feature.terminal.domain.runtime.TerminalRuntime
import java.io.File

/**
 * A Termux environment that runs inside the app, without the Termux app.
 *
 * The session starts `proot`, which binds the unpacked bootstrap to the `/data/data/com.termux/files/usr` path its
 * files expect and starts `bash` there. Android keeps the rest of the filesystem (`/sdcard`, `/system`...) visible.
 */
internal class BuiltinRuntime(private val paths: BuiltinPaths) : TerminalRuntime {

    override val name = "Termux"
    override val type = RuntimeType.BUILTIN

    override val shellPath: String
        get() = paths.proot.path
    override val homeDir: String
        get() = paths.home.path
    override val tmpDir: String
        get() = paths.prootTmp.path

    override val environment: Map<String, String>
        get() = mapOf(
            "HOME" to GUEST_HOME,
            "PREFIX" to GUEST_PREFIX,
            "PATH" to "$GUEST_PREFIX/bin:/system/bin",
            "TMPDIR" to "$GUEST_PREFIX/tmp",
            "SHELL" to "$GUEST_PREFIX/bin/bash",
            "PROOT_TMP_DIR" to paths.prootTmp.path,
            "PROOT_LOADER" to paths.loader.path,
            // The seccomp accelerator of proot crashes on several Android versions; the plain mode always works.
            "PROOT_NO_SECCOMP" to "1",
            "LD_LIBRARY_PATH" to paths.lib.path,
        )

    override fun shellArgs(workingDir: String?): List<String> {
        val cwd = workingDir?.takeIf { File(it).isDirectory } ?: GUEST_HOME
        return listOf(
            "--kill-on-exit",
            "-b", "${paths.usr.path}:$GUEST_PREFIX",
            "-b", "${paths.home.path}:$GUEST_HOME",
            // apt keeps its download cache outside of `files/`: without this folder `apt install` fails with
            // "Archives directory .../cache/apt/archives/partial is missing".
            "-b", "${paths.cache.path}:$GUEST_CACHE",
            // Scripts written for a normal Linux: `#!/bin/sh`, `#!/usr/bin/env`.
            "-b", "${paths.usr.path}:/usr",
            "-b", "${paths.usr.path}/bin:/bin",
            "-w", cwd,
            "$GUEST_PREFIX/bin/bash", "-l",
        )
    }

    override fun prepare() {
        check(paths.proot.isFile && paths.loader.isFile) { MESSAGE_NO_PROOT }

        paths.home.mkdirs()
        paths.prootTmp.mkdirs()
        File(paths.usr, "tmp").mkdirs()
        paths.lib.mkdirs()
        prepareApt()

        // The libraries proot links against ship as `libd_<name>.so` (a native library has to be called `lib*.so`).
        // `libd_libtalloc.so.2.so` is `libtalloc.so.2`: link every one of them back to the name proot asks for.
        for (file in paths.nativeDir.listFiles().orEmpty()) {
            val alias = libraryName(file.name) ?: continue
            val link = File(paths.lib, alias)
            link.delete()
            Os.symlink(file.path, link.path)
        }
    }

    /**
     * Makes the first `apt update` / `apt install` work: creates the folders apt expects and stops `pkg` from
     * picking a random (sometimes out of sync) mirror, by selecting the default Termux mirror once.
     * Safe to call on every start; a mirror the user chose later (`termux-change-repo`) is left alone.
     */
    private fun prepareApt() {
        File(paths.cache, "apt/archives/partial").mkdirs()
        File(paths.usr, "var/cache/apt/archives/partial").mkdirs()
        File(paths.usr, "var/lib/apt/lists/partial").mkdirs()
        File(paths.usr, "var/log/apt").mkdirs()

        if (paths.aptConfigured.exists()) return

        val termuxEtc = File(paths.usr, "etc/termux")
        val defaultMirror = File(termuxEtc, "mirrors/default")
        if (defaultMirror.isFile) {
            val chosen = File(termuxEtc, "chosen_mirrors")
            chosen.delete()
            // Same thing `termux-change-repo` does for a single mirror.
            Os.symlink("mirrors/default", chosen.path)
        }
        File(paths.usr, "etc/apt/sources.list").writeText(DEFAULT_SOURCES)
        paths.aptConfigured.writeText("1")
    }

    private fun libraryName(shipped: String): String? {
        if (!shipped.startsWith(DEPENDENCY_PREFIX) || !shipped.endsWith(".so")) return null
        val name = shipped.removePrefix(DEPENDENCY_PREFIX)
        return if (VERSIONED.matches(name)) name.removeSuffix(".so") else name
    }

    companion object {
        private const val DEFAULT_SOURCES =
            "deb https://packages-cf.termux.dev/apt/termux-main/ stable main\n"
        private const val DEPENDENCY_PREFIX = "libd_"
        private val VERSIONED = Regex("""lib.+\.so\..+\.so""")

        const val MESSAGE_NO_PROOT =
            "proot is missing from this build. Run scripts/fetch-termux-runtime.sh and build again " +
                "(the built-in terminal needs an arm64 device)."
    }
}
