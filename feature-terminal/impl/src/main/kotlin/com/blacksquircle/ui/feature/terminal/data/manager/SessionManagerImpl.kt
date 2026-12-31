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

package com.blacksquircle.ui.feature.terminal.data.manager

import com.blacksquircle.ui.feature.terminal.api.model.ShellArgs
import com.blacksquircle.ui.feature.terminal.domain.manager.SessionManager
import com.blacksquircle.ui.feature.terminal.domain.model.SessionModel
import com.blacksquircle.ui.feature.terminal.domain.runtime.BridgedRuntime
import com.blacksquircle.ui.feature.terminal.domain.runtime.TerminalRuntime
import com.blacksquircle.ui.feature.terminal.ui.terminal.model.TerminalCommand
import com.blacksquircle.ui.feature.terminal.ui.terminal.view.TerminalSessionClientImpl
import com.termux.shared.shell.command.environment.ShellEnvironmentUtils.convertEnvironmentToEnviron
import com.termux.shared.shell.command.environment.ShellEnvironmentUtils.putToEnvIfInSystemEnv
import com.termux.shared.shell.command.environment.UnixShellEnvironment.ENV_COLORTERM
import com.termux.shared.shell.command.environment.UnixShellEnvironment.ENV_HOME
import com.termux.shared.shell.command.environment.UnixShellEnvironment.ENV_LANG
import com.termux.shared.shell.command.environment.UnixShellEnvironment.ENV_PATH
import com.termux.shared.shell.command.environment.UnixShellEnvironment.ENV_TERM
import com.termux.shared.shell.command.environment.UnixShellEnvironment.ENV_TMPDIR
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal class SessionManagerImpl : SessionManager {

    private val sessions = ConcurrentHashMap<String, SessionModel>()
    private val counter = AtomicInteger(0)

    @Volatile
    private var selectedSessionId: String? = null

    override fun sessions(): List<SessionModel> {
        return sessions.values.sortedBy(SessionModel::ordinal)
    }

    override fun createSession(runtime: TerminalRuntime, args: ShellArgs?): String {
        val sessionId = UUID.randomUUID().toString()
        val commands = MutableSharedFlow<TerminalCommand>(extraBufferCapacity = 64)
        val client = TerminalSessionClientImpl(
            onUpdate = { commands.tryEmit(TerminalCommand.Update) },
            onCopy = { text -> commands.tryEmit(TerminalCommand.Copy(text)) },
            onPaste = { commands.tryEmit(TerminalCommand.Paste) }
        )
        val environment = HashMap<String, String>()

        environment[ENV_HOME] = runtime.homeDir
        environment[ENV_LANG] = DEFAULT_LANG
        environment[ENV_PATH] = System.getenv(ENV_PATH).orEmpty()
        environment[ENV_TMPDIR] = runtime.tmpDir
        environment[ENV_COLORTERM] = DEFAULT_COLOR
        environment[ENV_TERM] = DEFAULT_TERM

        putToEnvIfInSystemEnv(environment, "ANDROID_ASSETS")
        putToEnvIfInSystemEnv(environment, "ANDROID_DATA")
        putToEnvIfInSystemEnv(environment, "ANDROID_ROOT")
        putToEnvIfInSystemEnv(environment, "ANDROID_STORAGE")

        putToEnvIfInSystemEnv(environment, "EXTERNAL_STORAGE")
        putToEnvIfInSystemEnv(environment, "ASEC_MOUNTPOINT")
        putToEnvIfInSystemEnv(environment, "LOOP_MOUNTPOINT")

        putToEnvIfInSystemEnv(environment, "ANDROID_RUNTIME_ROOT")
        putToEnvIfInSystemEnv(environment, "ANDROID_ART_ROOT")
        putToEnvIfInSystemEnv(environment, "ANDROID_I18N_ROOT")
        putToEnvIfInSystemEnv(environment, "ANDROID_TZDATA_ROOT")

        putToEnvIfInSystemEnv(environment, "BOOTCLASSPATH")
        putToEnvIfInSystemEnv(environment, "DEX2OATBOOTCLASSPATH")
        putToEnvIfInSystemEnv(environment, "SYSTEMSERVERCLASSPATH")

        val bridge = (runtime as? BridgedRuntime)?.createBridge(args?.workingDir)
        val terminalSession = TerminalSession(
            /* shellPath = */ runtime.shellPath,
            /* cwd = */ if (bridge != null) runtime.homeDir else args?.workingDir ?: runtime.homeDir,
            /* args = */ bridge?.shellArgs ?: emptyArray(),
            /* env = */ convertEnvironmentToEnviron(environment).toTypedArray(),
            /* transcriptRows = */ TerminalEmulator.DEFAULT_TERMINAL_TRANSCRIPT_ROWS,
            /* client = */ client,
        )
        bridge?.start(terminalSession)

        sessions[sessionId] = SessionModel(
            id = sessionId,
            name = runtime.name,
            ordinal = counter.getAndIncrement(),
            session = terminalSession,
            commands = commands.asSharedFlow(),
            bridge = bridge,
        )
        return sessionId
    }

    override fun closeSession(sessionId: String) {
        val model = sessions[sessionId] ?: return
        val terminalSession = model.session
        model.bridge?.close()
        if (terminalSession.pid > 0) {
            terminalSession.finishIfRunning()
        }
        sessions.remove(sessionId)
        if (selectedSessionId == sessionId) {
            selectedSessionId = null
        }

        if (sessions.isEmpty()) {
            counter.set(0)
        }
    }

    override fun selectedSessionId(): String? = selectedSessionId

    override fun selectSession(sessionId: String) {
        if (sessions.containsKey(sessionId)) {
            selectedSessionId = sessionId
        }
    }

    companion object {
        private const val DEFAULT_LANG = "en_US.UTF-8"
        private const val DEFAULT_COLOR = "truecolor"
        private const val DEFAULT_TERM = "xterm-256color"
    }
}