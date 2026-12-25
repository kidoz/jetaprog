package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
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
    fun typingFromScrollbackRevealsThePromptAgain() =
        withTerminal { backend, _ ->
            runOnIdle { backend.emit(TerminalBackendOutput.Text("history\r\n".repeat(150) + "PS D:\\Code> ")) }
            onRoot().performMouseInput {
                moveTo(center)
                scroll(-12f)
            }
            onNodeWithContentDescription("Jump to latest output").assertIsDisplayed()
            onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            runOnIdle { backend.emit(TerminalBackendOutput.Text("echo hello")) }
            onNodeWithText("echo hello", substring = true, useUnmergedTree = true).assertIsDisplayed()
            onNodeWithContentDescription("Jump to latest output").assertDoesNotExist()
        }

    @Test
    fun clickingClaudeJumpToBottomReportsTheRenderedCell() =
        withTerminal { backend, model ->
            val label = "Jump to bottom (click) ↓"
            val row = checkNotNull(model.state.value.activeTab).rows - 3
            runOnIdle {
                backend.emit(TerminalBackendOutput.Text("history\r\n".repeat(150)))
                val start = "\u001b[?1049h\u001b[?1000h\u001b[?1002h\u001b[?1003h\u001b[?1006h"
                backend.emit(TerminalBackendOutput.Text("$start\u001b[$row;61H$label"))
            }
            val button = onNodeWithText(label, substring = true, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            button.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
            // Click the last letter of "Jump" at column 64, using the actual glyph position.
            val target = layouts.single().getBoundingBox(63).center
            val adjacent = layouts.single().getBoundingBox(64).center
            button.performMouseInput { click(target) }
            waitForIdle()
            val click = "\u001b[<0;64;${row}M\u001b[<0;64;${row}m"
            assertEquals(click, backend.writes.joinToString(""))

            button.performMouseInput {
                moveTo(target)
                press()
                moveTo(target + Offset(0.1f, 0f))
                moveTo(adjacent)
                release()
            }
            val drag = "\u001b[<0;64;${row}M\u001b[<32;65;${row}M\u001b[<0;65;${row}m"
            runOnIdle { backend.emit(TerminalBackendOutput.Text("\u001b[?1006l")) }
            button.performMouseInput { click(target) }
            waitForIdle()
            assertEquals(click + drag, backend.writes.joinToString(""))
        }

    @Test
    fun draggingAcrossAnApplicationRedrawKeepsTheButtonDownAndClampsToTheGrid() =
        withTerminal { backend, model ->
            val tab = checkNotNull(model.state.value.activeTab)
            runOnIdle {
                val start = "\u001b[?1049h\u001b[?1002;1006h"
                backend.emit(TerminalBackendOutput.Text("$start\u001b[3;1Hanswer"))
            }
            onNodeWithText("answer", substring = true, useUnmergedTree = true).performMouseInput {
                moveTo(Offset(1f, center.y))
                press()
                moveTo(Offset(1f, -1000f))
                moveTo(Offset(1f, center.y - height * 2))
                scroll(-1f)
            }
            waitForIdle()
            assertEquals(listOf("\u001b[<0;1;3M", "\u001b[<32;1;1M", "\u001b[<64;1;1M"), backend.writes)
            runOnIdle { backend.emit(TerminalBackendOutput.Text("\u001b[2J\u001b[1;1Hprevious page")) }
            onNodeWithText("previous page", substring = true, useUnmergedTree = true).performMouseInput {
                moveTo(Offset(1f, center.y))
                scroll(1f)
                moveTo(Offset(10000f, 10000f))
                release()
            }
            waitForIdle()
            val last = "${tab.columns};${tab.rows}"
            assertEquals(
                listOf("\u001b[<64;1;1M", "\u001b[<65;1;1M", "\u001b[<32;${last}M", "\u001b[<0;${last}m"),
                backend.writes.drop(2),
            )
        }

    @Test
    fun switchingTabsReleasesTheButtonOnlyInTheOriginalApplication() {
        val other = FakeTerminalBackend()
        withTerminal(other) { backend, model ->
            runOnIdle { backend.emit(TerminalBackendOutput.Text("\u001b[?1002;1006hfirst\r\n")) }
            onNodeWithText("first", useUnmergedTree = true).performMouseInput {
                moveTo(Offset(1f, 1f))
                press()
            }
            runOnIdle {
                model.dispatch(TerminalIntent.CreateTerminal())
                other.emit(TerminalBackendOutput.Text("\u001b[?1002;1006hsecond\r\n"))
            }
            onNodeWithText("second", useUnmergedTree = true).performMouseInput { release() }
            waitForIdle()
            assertEquals(listOf("\u001b[<0;1;1M", "\u001b[<0;1;1m"), backend.writes)
            assertEquals(emptyList(), other.writes)
        }
    }

    @Test
    fun disablingMouseTrackingDuringADragDoesNotSendAReleaseToTheShell() =
        withTerminal { backend, _ ->
            runOnIdle { backend.emit(TerminalBackendOutput.Text("\u001b[?1002;1006hfirst\r\n")) }
            onNodeWithText("first", useUnmergedTree = true).performMouseInput {
                moveTo(Offset(1f, 1f))
                press()
            }
            runOnIdle { backend.emit(TerminalBackendOutput.Text("\u001b[?1002;1006lshell\r\n")) }
            onNodeWithText("shell", useUnmergedTree = true).performMouseInput { release() }
            waitForIdle()
            assertEquals(listOf("\u001b[<0;1;1M"), backend.writes)
        }

    @Test
    fun wheelScrollsCodexThenReturnsToShellHistory() =
        withTerminal { backend, model ->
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

    private fun withTerminal(
        other: FakeTerminalBackend? = null,
        block: ComposeUiTest.(FakeTerminalBackend, TerminalViewModel) -> Unit,
    ) {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        val backend = FakeTerminalBackend()
        val backends = listOfNotNull(backend, other).iterator()
        val model = TerminalViewModel(backendFactory = { Result.success(backends.next()) }, ioDispatcher = dispatcher)
        try {
            model.dispatch(TerminalIntent.CreateTerminal())
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = true) {
                        TerminalPanel(model.state.collectAsState().value, model::dispatch, embedded = true)
                    }
                }
                waitForIdle()
                block(backend, model)
            }
        } finally {
            model.dispose()
            Dispatchers.resetMain()
        }
    }
}
