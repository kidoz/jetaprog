package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import su.kidoz.jetaprog.app.terminal.TerminalBackendOutput
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.FakeTerminalBackend
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class TerminalScrollUiTest {
    @Test
    fun wheelScrollsCodexThenReturnsToShellHistory() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val backend = FakeTerminalBackend()
        val model = TerminalViewModel(backendFactory = { Result.success(backend) }, ioDispatcher = dispatcher)
        try {
            model.dispatch(TerminalIntent.CreateTerminal())
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        TerminalPanel(model.state.collectAsState().value, model::dispatch, embedded = true)
                    }
                }
                runOnIdle {
                    backend.emit(TerminalBackendOutput.Text("history\r\n".repeat(150)))
                    // Codex enters the alternate screen and requests SGR mouse reports.
                    val start = "\u001b[?1049h\u001b[?1007l\u001b[?1000h\u001b[?1002h\u001b[?1003h\u001b[?1006h"
                    backend.emit(TerminalBackendOutput.Text(start))
                    val rows = checkNotNull(model.state.value.activeTab).rows
                    backend.emit(TerminalBackendOutput.Text("Codex\u001b[$rows;1Hprompt"))
                }
                onNodeWithText("Codex", useUnmergedTree = true).performMouseInput {
                    moveTo(Offset(1f, 1f))
                    scroll(-1f)
                    scroll(0.25f)
                    scroll(0.75f)
                }
                waitForIdle()
                assertEquals(listOf("\u001b[<64;1;1M", "\u001b[<65;1;1M"), backend.writes)
                onNodeWithContentDescription("Jump to latest output").assertDoesNotExist()

                runOnIdle {
                    val stop = "\u001b[?1006l\u001b[?1003l\u001b[?1002l\u001b[?1000l\u001b[?1049l"
                    backend.emit(TerminalBackendOutput.Text(stop))
                }
                onRoot().performMouseInput {
                    moveTo(center)
                    scroll(-3f)
                }
                onNodeWithContentDescription("Jump to latest output").assertIsDisplayed()
                assertEquals(2, backend.writes.size)
            }
        } finally {
            model.dispose()
            Dispatchers.resetMain()
        }
    }
}
