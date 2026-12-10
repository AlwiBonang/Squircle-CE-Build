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

package com.blacksquircle.ui.feature.terminal.domain.runtime

import com.termux.terminal.TerminalSession

/**
 * Runtime yang tidak menjalankan shell secara lokal, tetapi menyambungkan pty lokal
 * ke proses lain (misalnya Termux lewat SSH).
 */
internal interface BridgedRuntime : TerminalRuntime {
    fun createBridge(workingDir: String?): SessionBridge
}

internal interface SessionBridge {

    /** Argumen untuk [shellPath] runtime, mis. ["-c", "..."]. */
    val shellArgs: Array<String>

    /** Dipanggil setelah [TerminalSession] dibuat. Tidak boleh memblokir. */
    fun start(session: TerminalSession)

    fun close()
}
