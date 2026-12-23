package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.terminal.TerminalBackendOutput
import su.kidoz.jetaprog.app.ui.WorkspaceViewportHost
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.FakeTerminalBackend
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TerminalTabBarUiTest {
    @Test
    fun headerKeepsTheLastVisibleCursorPositionPerTabDuringRedraws() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val first = FakeTerminalBackend()
        val backends = listOf(first, FakeTerminalBackend()).iterator()
        val model = TerminalViewModel(backendFactory = { Result.success(backends.next()) }, ioDispatcher = dispatcher)
        try {
            model.dispatch(TerminalIntent.CreateTerminal())
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        TerminalPanel(model.state.collectAsState().value, model::dispatch, embedded = true)
                    }
                }
                runOnIdle { first.emit(TerminalBackendOutput.Text("\u001b[16;3H")) }
                val position = onNodeWithText("Row 16, Col 3")
                val bounds = position.assertIsDisplayed().getBoundsInRoot()

                // A repaint can span several PTY reads, each of which can reach the UI.
                runOnIdle { first.emit(TerminalBackendOutput.Text("\u001b[?25l")) }
                position.assertIsDisplayed()
                runOnIdle { first.emit(TerminalBackendOutput.Text("\u001b[2;1HWorking")) }
                assertEquals(bounds, position.getBoundsInRoot())
                onRoot().saveUiArtifacts("terminal-hidden-cursor-redraw")
                runOnIdle {
                    val tab = checkNotNull(model.state.value.activeTab)
                    assertFalse(tab.isCursorVisible)
                    assertEquals(1, tab.cursorRow)
                    assertEquals(7, tab.cursorColumn)
                    model.dispatch(TerminalIntent.CreateTerminal())
                }
                onNodeWithText("Row 1, Col 1").assertIsDisplayed()
                runOnIdle { model.dispatch(TerminalIntent.SwitchTerminal(0)) }
                position.assertIsDisplayed()
                runOnIdle { model.dispatch(TerminalIntent.ToggleSearch) }
                onNodeWithText("Row 16, Col 3").assertDoesNotExist()
                runOnIdle { model.dispatch(TerminalIntent.ToggleSearch) }
                onNodeWithText("Row 16, Col 3").assertIsDisplayed()
                runOnIdle { first.emit(TerminalBackendOutput.Text("\u001b[5;9H\u001b[?25h")) }
                onNodeWithText("Row 5, Col 9").assertIsDisplayed()
            }
        } finally {
            model.dispose()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun tabMenuRenamesAndRestoresTheLiveTitle() =
        runComposeUiTest {
            val tab = mutableStateOf(TerminalTab(1, "Terminal 1", ".", terminalTitle = "Fix tests"))
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TerminalPanel(
                        TerminalState(listOf(tab.value), 0),
                        onIntent = {
                            if (it is TerminalIntent.RenameTerminal) {
                                assertEquals(1, it.tabId)
                                tab.value = tab.value.copy(customName = it.newName.ifBlank { null })
                            }
                        },
                        embedded = true,
                    )
                }
            }
            onNodeWithText("Fix tests").performMouseInput { rightClick(center) }
            onNodeWithText("Rename tab…").performClick()
            val field = onNodeWithContentDescription("Terminal tab name")
            field.assertIsFocused().performTextReplacement("Review")
            field.performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("Review").performMouseInput { rightClick(center) }
            onNodeWithText("Reset tab title").performClick()
            onNodeWithText("Fix tests").assertIsSelected()
        }

    @Test
    fun closingARunningShellRequiresConfirmation() =
        runComposeUiTest {
            val tab = TerminalTab(1, "Shell", ".", isRunning = true)
            val intents = mutableListOf<TerminalIntent>()
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TerminalPanel(TerminalState(listOf(tab), 0), intents::add, embedded = true)
                }
            }
            onNodeWithContentDescription("Close Shell").performClick()
            onNodeWithText("Cancel").performClick()
            assertTrue(intents.none { it is TerminalIntent.CloseTerminal })
            onNodeWithContentDescription("Close Shell").performClick()
            onNodeWithText("Close terminal").performClick()
            assertEquals(TerminalIntent.CloseTerminal(1), intents.last())
        }

    @Test
    fun pickerLaunchesJustTheChosenProfileAndOpensSettings() =
        runComposeUiTest {
            val custom = TerminalProfile("custom", "Project shell", "shell")
            val intents = mutableListOf<TerminalIntent>()
            var opened = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    TerminalPanel(
                        state = TerminalState(),
                        onIntent = { intents += it },
                        embedded = true,
                        settings = { TerminalSettings().withProfile(custom) },
                        onSettings = { opened = true },
                    )
                }
            }
            val picker = onNodeWithContentDescription("Choose terminal profile")
            picker.performClick()
            waitUntilExactlyOneExists(hasText("Project shell"), timeoutMillis = 5_000)
            onNodeWithText("Project shell").performClick()
            assertEquals(TerminalIntent.CreateTerminal(profile = custom), intents.single())
            picker.performClick()
            waitUntilExactlyOneExists(hasText("Terminal Settings…"), timeoutMillis = 5_000)
            onNodeWithText("Terminal Settings…").performClick()
            assertTrue(opened)
            onNodeWithContentDescription("New terminal").performClick()
            assertEquals(TerminalIntent.CreateTerminal(), intents.last())
        }

    @Test
    fun restoringPanelWaitsForExplicitStartAndHidingPreservesOutput() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val backend = FakeTerminalBackend(shellName = "cmd.exe")
        val model = TerminalViewModel(backendFactory = { Result.success(backend) }, ioDispatcher = dispatcher)
        try {
            runComposeUiTest {
                val shown = mutableStateOf(true)
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        WorkspaceViewportHost(model) {
                            if (shown.value) WorkspaceTerminalPanel(model, focusRequest = 0)
                        }
                    }
                }
                onNodeWithText("New Terminal").assertIsDisplayed()
                runOnIdle {
                    assertTrue(model.state.value.isVisible)
                    assertEquals(0, backend.collectorCount)
                }
                onNodeWithText("New Terminal").performClick()
                onNodeWithText("Command Prompt 1").assertIsSelected()
                onNodeWithContentDescription("Close Command Prompt 1").assertIsDisplayed()
                onRoot().saveUiArtifacts("terminal-windows-shell")
                runOnIdle { shown.value = false }
                runOnIdle {
                    assertFalse(model.state.value.isVisible)
                    assertEquals(0, backend.disposeCount)
                    backend.emit(TerminalBackendOutput.Text("background output"))
                    val active = model.state.value.activeTab
                    assertEquals(listOf("background output"), active?.lines)
                    shown.value = true
                }
                onNodeWithText("Command Prompt 1").assertIsSelected()
                runOnIdle {
                    val metadata = "\u001b]9;9;D:\\jetaprog\u0007\u001b]0;Codex · Fix tests\u0007"
                    backend.emit(TerminalBackendOutput.Text(metadata))
                }
                onNodeWithText("Codex · Fix tests").assertIsSelected()
                onNodeWithContentDescription("Close Codex · Fix tests").assertIsDisplayed()
                onRoot().saveUiArtifacts("terminal-agent-title")
                runOnIdle { backend.emit(TerminalBackendOutput.Text("\u001b]133;A\u0007")) }
                onNodeWithText("Command Prompt 1 · jetaprog").assertIsSelected()
                onNodeWithText("background output", substring = true, useUnmergedTree = true).assertIsDisplayed()
                runOnIdle { assertEquals(1, backend.collectorCount) }
            }
        } finally {
            model.dispose()
            Dispatchers.resetMain()
        }
        assertEquals(1, backend.disposeCount)
    }

    @Test
    fun newTerminalFollowsTheLastTabAndRemainsAvailableWhenTabsOverflow() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val model =
            TerminalViewModel(
                backendFactory = { Result.success(FakeTerminalBackend()) },
                ioDispatcher = dispatcher,
            )
        try {
            model.dispatch(TerminalIntent.CreateTerminal())
            runComposeUiTest {
                val width = mutableStateOf(780.dp)
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        TerminalPanel(
                            state = model.state.collectAsState().value,
                            onIntent = model::dispatch,
                            modifier = Modifier.size(width.value, 100.dp),
                            embedded = true,
                        )
                    }
                }
                val add = onNodeWithContentDescription("New terminal")
                val filter = onNodeWithContentDescription("Filter terminal output")
                val filterPosition = filter.getBoundsInRoot().left
                onRoot().saveUiArtifacts("terminal-tabs")
                val initial =
                    model.state.value.tabs
                        .first()
                for (index in 1..2) {
                    val tab = onNodeWithText("Terminal $index").assertIsSelected().getBoundsInRoot()
                    val gap = add.getBoundsInRoot().left - tab.right
                    assertTrue(gap in 0.dp..8.dp, "Gap between the last tab and New terminal was $gap")
                    assertEquals(filterPosition, filter.getBoundsInRoot().left)
                    add.performClick()
                    runOnIdle {
                        assertEquals(
                            initial.columns,
                            model.state.value.activeTab
                                ?.columns,
                        )
                        assertEquals(
                            initial.rows,
                            model.state.value.activeTab
                                ?.rows,
                        )
                    }
                }
                runOnIdle { width.value = 340.dp }
                onNodeWithText("Row 1, Col 1").assertDoesNotExist()
                add.assertIsDisplayed().performClick()
                onNodeWithText("Terminal 4").assertIsDisplayed().assertIsSelected()
                onNodeWithContentDescription("Terminal input").assertIsFocused()
                assertEquals(4, model.state.value.tabs.size)
                onRoot().saveUiArtifacts("terminal-tabs-overflow")
                val narrow =
                    model.state.value.tabs
                        .last()
                assertTrue(narrow.columns < initial.columns)
                runOnIdle { model.dispatch(TerminalIntent.SwitchTerminal(0)) }
                runOnIdle {
                    assertEquals(
                        narrow.columns,
                        model.state.value.activeTab
                            ?.columns,
                    )
                }
            }
        } finally {
            model.dispose()
            Dispatchers.resetMain()
        }
    }
}
