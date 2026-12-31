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

package com.blacksquircle.ui.feature.terminal

import android.graphics.Typeface
import com.blacksquircle.ui.core.settings.SettingsManager
import com.blacksquircle.ui.feature.fonts.api.interactor.FontsInteractor
import com.blacksquircle.ui.feature.terminal.api.model.ShellArgs
import com.blacksquircle.ui.feature.terminal.domain.manager.RuntimeManager
import com.blacksquircle.ui.feature.terminal.domain.manager.SessionManager
import com.blacksquircle.ui.feature.terminal.domain.model.RuntimeState
import com.blacksquircle.ui.feature.terminal.domain.model.SessionModel
import com.blacksquircle.ui.feature.terminal.ui.terminal.TerminalViewModel
import com.blacksquircle.ui.navigation.api.Navigator
import com.blacksquircle.ui.test.rule.MainDispatcherRule
import com.blacksquircle.ui.test.rule.TimberConsoleRule
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import junit.framework.TestCase.assertEquals
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class TerminalViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val timberConsoleRule = TimberConsoleRule()

    private val settingsManager = mockk<SettingsManager>(relaxed = true)
    private val fontsInteractor = mockk<FontsInteractor>(relaxed = true)
    private val sessionManager = mockk<SessionManager>(relaxed = true)
    private val runtimeManager = mockk<RuntimeManager>(relaxed = true)
    private val navigator = mockk<Navigator>(relaxed = true)

    @Test
    fun `When sessions exist and opened with folder Then show last selected session without creating new one`() = runTest {
        // Given
        val sessions = listOf(
            session(id = "s1", ordinal = 0),
            session(id = "s2", ordinal = 1),
        )
        every { sessionManager.sessions() } returns sessions
        every { sessionManager.selectedSessionId() } returns "s1"
        coEvery { fontsInteractor.loadFont(any()) } returns Typeface.MONOSPACE

        // When
        val viewModel = createViewModel(pendingCommand = ShellArgs(workingDir = "/tmp/project"))

        // Then
        assertEquals("s1", viewModel.viewState.value.selectedSession)
        assertEquals(sessions, viewModel.viewState.value.sessions)
        coVerify(exactly = 0) { sessionManager.createSession(any(), any()) }
        verify(exactly = 0) { runtimeManager.createRuntime() }
    }

    @Test
    fun `When sessions exist without remembered selection Then select last session`() = runTest {
        // Given
        val sessions = listOf(
            session(id = "s1", ordinal = 0),
            session(id = "s2", ordinal = 1),
        )
        every { sessionManager.sessions() } returns sessions
        every { sessionManager.selectedSessionId() } returns null
        coEvery { fontsInteractor.loadFont(any()) } returns Typeface.MONOSPACE

        // When
        val viewModel = createViewModel(pendingCommand = null)

        // Then
        assertEquals("s2", viewModel.viewState.value.selectedSession)
        coVerify(exactly = 0) { sessionManager.createSession(any(), any()) }
        verify(exactly = 1) { sessionManager.selectSession("s2") }
    }

    @Test
    fun `When no sessions exist Then create one session with pending folder`() = runTest {
        // Given
        val pendingCommand = ShellArgs(workingDir = "/tmp/project")
        val created = session(id = "s1", ordinal = 0)
        every { sessionManager.sessions() } returnsMany listOf(emptyList(), listOf(created))
        every { sessionManager.createSession(FakeRuntime, pendingCommand) } returns "s1"
        every { runtimeManager.createRuntime() } returns flowOf(RuntimeState.Ready(FakeRuntime))
        coEvery { fontsInteractor.loadFont(any()) } returns Typeface.MONOSPACE

        // When
        val viewModel = createViewModel(pendingCommand = pendingCommand)

        // Then
        assertEquals("s1", viewModel.viewState.value.selectedSession)
        assertEquals(listOf(created), viewModel.viewState.value.sessions)
        verify(exactly = 1) { sessionManager.createSession(FakeRuntime, pendingCommand) }
        verify(exactly = 1) { sessionManager.selectSession("s1") }
    }

    private fun createViewModel(pendingCommand: ShellArgs?): TerminalViewModel {
        return TerminalViewModel(
            settingsManager = settingsManager,
            fontsInteractor = fontsInteractor,
            sessionManager = sessionManager,
            runtimeManager = runtimeManager,
            navigator = navigator,
            pendingCommand = pendingCommand,
        )
    }

    private fun session(id: String, ordinal: Int): SessionModel {
        return SessionModel(
            id = id,
            name = "Session",
            ordinal = ordinal,
            session = mockk(relaxed = true),
            commands = flowOf(),
        )
    }
}
