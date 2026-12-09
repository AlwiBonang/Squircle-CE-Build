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

package com.blacksquircle.ui.feature.terminal.data.installer

import android.content.Context
import android.system.Os
import com.blacksquircle.ui.feature.terminal.data.runtime.BuiltinPaths
import com.blacksquircle.ui.feature.terminal.data.runtime.BuiltinRuntime
import com.blacksquircle.ui.feature.terminal.domain.installer.RuntimeInstaller
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/**
 * Unpacks the Termux bootstrap bundled in the app (`assets/termux/bootstrap-aarch64.zip`).
 *
 * Like Termux itself, it extracts to a staging folder first, creates the symlinks listed in `SYMLINKS.txt`
 * and only then moves the result into place, so an interrupted install never leaves a half-made prefix.
 */
internal class BuiltinRuntimeInstaller(
    private val context: Context,
    private val paths: BuiltinPaths,
) : RuntimeInstaller {

    override fun isInstalled(): Boolean {
        return paths.marker.isFile && File(paths.usr, "bin/bash").exists()
    }

    override suspend fun install(): Flow<Float> = flow {
        check(paths.proot.isFile && paths.loader.isFile) { BuiltinRuntime.MESSAGE_NO_PROOT }

        val staging = File(paths.base, "usr-staging")
        staging.deleteRecursively()
        paths.usr.deleteRecursively()
        paths.marker.delete()
        paths.aptConfigured.delete() // a fresh prefix gets the default mirror again
        if (!staging.mkdirs()) throw IOException("Can't create ${staging.path}")

        emit(0f)
        val total = countEntries().coerceAtLeast(1)
        val symlinks = ArrayList<Pair<String, String>>()
        val root = staging.canonicalFile

        try {
            open().use { input ->
                ZipInputStream(BufferedInputStream(input)).use { zip ->
                    var done = 0
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val target = inside(root, entry.name)
                        when {
                            entry.name == SYMLINKS -> symlinks += parseSymlinks(zip.readBytes().decodeToString())
                            target == null -> Unit // outside the prefix: ignore
                            entry.isDirectory -> target.mkdirs()
                            else -> {
                                target.parentFile?.mkdirs()
                                FileOutputStream(target).use { zip.copyTo(it) }
                                // proot starts programs through the host's permissions; Termux makes them all runnable.
                                target.setExecutable(true, true)
                            }
                        }
                        done++
                        if (done % PROGRESS_STEP == 0) emit(done.toFloat() / total * EXTRACT_SHARE)
                    }
                }
            }

            emit(EXTRACT_SHARE)
            for ((linkTarget, linkPath) in symlinks) {
                val link = inside(root, linkPath) ?: continue
                link.parentFile?.mkdirs()
                link.delete()
                Os.symlink(linkTarget, link.path)
            }

            File(staging, "tmp").mkdirs()
            if (!staging.renameTo(paths.usr)) throw IOException("Can't move ${staging.path} to ${paths.usr.path}")
            paths.home.mkdirs()
            paths.marker.writeText("1")
        } catch (e: Throwable) {
            staging.deleteRecursively()
            paths.usr.deleteRecursively()
            throw e
        }
        emit(1f)
    }

    private fun open() = try {
        context.assets.open(ASSET)
    } catch (e: IOException) {
        throw IOException("$ASSET is missing from this build. Run scripts/fetch-termux-runtime.sh and build again.", e)
    }

    private fun countEntries(): Int {
        var count = 0
        open().use { input ->
            ZipInputStream(BufferedInputStream(input)).use { zip ->
                while (zip.nextEntry != null) count++
            }
        }
        return count
    }

    /** [name] inside [root], or `null` when it would leave it (a malicious `../` entry). */
    private fun inside(root: File, name: String): File? {
        val file = File(root, name).canonicalFile
        return file.takeIf { it.path.startsWith(root.path + File.separator) }
    }

    /** Lines of `SYMLINKS.txt`: `target←path` (the path is relative to the prefix). */
    private fun parseSymlinks(text: String): List<Pair<String, String>> {
        return text.lineSequence()
            .filter { it.contains(ARROW) }
            .map { it.substringBefore(ARROW) to it.substringAfter(ARROW) }
            .toList()
    }

    private companion object {
        const val ASSET = "termux/bootstrap-aarch64.zip"
        const val SYMLINKS = "SYMLINKS.txt"
        const val ARROW = "\u2190"
        const val PROGRESS_STEP = 40
        const val EXTRACT_SHARE = 0.95f
    }
}
