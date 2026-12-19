package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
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
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TerminalTabBarUiTest {
    @Test
    fun restoringPanelWaitsForExplicitStartAndHidingPreservesOutput() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val backend = FakeTerminalBackend()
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
                onNodeWithText("Terminal 1").assertIsSelected()
                runOnIdle { shown.value = false }
                runOnIdle {
                    assertFalse(model.state.value.isVisible)
                    assertEquals(0, backend.disposeCount)
                    backend.emit(TerminalBackendOutput.Text("background output"))
                    val active = model.state.value.activeTab
                    assertEquals(listOf("background output"), active?.lines)
                    shown.value = true
                }
                onNodeWithText("Terminal 1").assertIsSelected()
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
                for (index in 1..2) {
                    val tab = onNodeWithText("Terminal $index").assertIsSelected().getBoundsInRoot()
                    val gap = add.getBoundsInRoot().left - tab.right
                    assertTrue(gap in 0.dp..8.dp, "Gap between the last tab and New terminal was $gap")
                    assertEquals(filterPosition, filter.getBoundsInRoot().left)
                    add.performClick()
                }
                runOnIdle { width.value = 340.dp }
                add.assertIsDisplayed().performClick()
                onNodeWithText("Terminal 4").assertIsDisplayed().assertIsSelected()
                onNodeWithContentDescription("Terminal input").assertIsFocused()
                assertEquals(4, model.state.value.tabs.size)
                onRoot().saveUiArtifacts("terminal-tabs-overflow")
            }
        } finally {
            model.dispose()
            Dispatchers.resetMain()
        }
    }
}
