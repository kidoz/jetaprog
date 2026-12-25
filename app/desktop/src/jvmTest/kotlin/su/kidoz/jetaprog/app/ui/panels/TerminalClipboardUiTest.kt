package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.settings.model.TerminalOptions
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class TerminalClipboardUiTest {
    private class TestClipboard(
        initial: Transferable = StringSelection("existing"),
    ) : Clipboard {
        private val contents =
            java.awt.datatransfer.Clipboard("terminal").apply {
                setContents(initial, null)
            }

        @Deprecated("Use awtClipboard")
        override val nativeClipboard: Any = contents

        override suspend fun getClipEntry(): ClipEntry? = contents.getContents(null)?.let { ClipEntry(it) }

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            contents.setContents(checkNotNull(clipEntry?.asAwtTransferable), null)
        }

        val text: String?
            get() = contents.getContents(null)?.getTransferData(DataFlavor.stringFlavor) as? String
    }

    private val screenshot =
        object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)

            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor

            override fun getTransferData(flavor: DataFlavor): Any {
                require(isDataFlavorSupported(flavor))
                return BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB)
            }
        }

    private fun ComposeUiTest.showTerminal(
        board: TestClipboard,
        options: TerminalOptions = TerminalOptions(),
        output: String = "hello world\r\nshell % ",
    ): List<String> {
        val inputs = mutableListOf<String>()
        val frame = TerminalEmulator().accept(output)
        val tab =
            TerminalTab(
                1,
                "Shell",
                ".",
                lines = frame.lines,
                styledLines = frame.styledLines,
                isRunning = true,
                reportWheel = frame.inputMode.reportWheel,
                reportDrag = frame.inputMode.reportDrag,
                bracketedPaste = true,
                options = options,
            )
        setContent {
            JetaProgTheme {
                CompositionLocalProvider(LocalClipboard provides board) {
                    TerminalPanel(
                        state = TerminalState(listOf(tab), 0),
                        onIntent = {
                            if (it is TerminalIntent.SendInput) inputs.add(it.text)
                            if (it is TerminalIntent.SendMouseInput) inputs.add(it.text)
                        },
                        embedded = true,
                    )
                }
            }
        }
        return inputs
    }

    private fun ComposeUiTest.selectOutput() {
        onNodeWithText("hello world", useUnmergedTree = true).performMouseInput {
            updatePointerTo(Offset(1f, center.y))
            press()
            moveTo(Offset(2f, center.y))
            moveTo(Offset(width - 1f, center.y))
            release()
        }
    }

    @Test
    fun applicationDragLeavesClipboardAloneAndShiftDragCopiesLocally() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs =
                showTerminal(
                    board,
                    TerminalOptions(copyOnSelection = true),
                    "\u001b[?1049h\u001b[?1003;1006hhello world",
                )
            selectOutput()
            waitForIdle()
            val drag = listOf("\u001b[<0;1;1M", "\u001b[<32;11;1M", "\u001b[<0;11;1m")
            assertEquals(drag, inputs)
            assertEquals("existing", board.text)
            onNodeWithText("hello world", useUnmergedTree = true).performMultiModalInput {
                key { keyDown(Key.ShiftLeft) }
                mouse {
                    moveTo(Offset(1f, center.y))
                    press()
                    moveTo(Offset(2f, center.y))
                    moveTo(Offset(width - 1f, center.y))
                    release()
                }
                key { keyUp(Key.ShiftLeft) }
            }
            waitForIdle()
            assertEquals(drag, inputs)
            assertEquals("hello world", board.text)
        }

    @Test
    fun clickOnlyTrackingStillAllowsNativeSelection() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs = showTerminal(board, TerminalOptions(copyOnSelection = true), "\u001b[?1000;1006hhello world")
            selectOutput()
            waitForIdle()
            assertEquals(emptyList(), inputs)
            assertEquals("hello world", board.text)
        }

    @Test
    fun draggingBeyondTheViewportCopiesTheEntireShellRange() =
        runComposeUiTest {
            val board = TestClipboard()
            val records = (1..150).map { "record $it output" }
            val inputs = showTerminal(board, TerminalOptions(copyOnSelection = true), records.joinToString("\r\n"))
            onNodeWithText(records[145], useUnmergedTree = true).performMouseInput {
                moveTo(Offset(width - 1f, center.y))
                press()
                moveTo(Offset(width - 2f, center.y))
                moveTo(Offset(10f, center.y))
            }
            onRoot().performMouseInput { moveTo(Offset(12f, -30f)) }
            mainClock.advanceTimeBy(1200)
            waitForIdle()
            onRoot().performMouseInput {
                moveTo(Offset(10f, -32f))
                release()
            }
            waitForIdle()
            assertEquals(records.take(146), board.text?.lines())
            assertEquals(emptyList(), inputs)
        }

    @Test
    fun copyOnSelectionAndRightClickPasteRespectBracketedMode() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs = showTerminal(board, TerminalOptions(copyOnSelection = true, pasteOnRightClick = true))
            selectOutput()
            waitForIdle()
            assertEquals("hello world", board.text)
            onNodeWithText("hello world", useUnmergedTree = true).performMouseInput { rightClick(center) }
            waitForIdle()
            assertEquals(listOf("\u001b[200~hello world\u001b[201~"), inputs)
            onNodeWithText("Paste").assertDoesNotExist()
        }

    @Test
    fun plainControlShortcutsCopyAndPasteOnlyWhenConfigured() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs = showTerminal(board, TerminalOptions(ctrlCopy = true, ctrlPaste = true))
            onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.C) } }
            selectOutput()
            onRoot().performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    pressKey(Key.C)
                    pressKey(Key.V)
                }
            }
            waitForIdle()
            assertEquals("hello world", board.text)
            assertEquals(listOf("\u0003", "\u001b[200~hello world\u001b[201~"), inputs)
        }

    @Test
    fun commandCCopiesSelectedOutputAndCommandVPastesOnceWithoutClickingThePrompt() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs = showTerminal(board)
            selectOutput()
            onRoot().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.C) } }
            waitForIdle()
            assertEquals("hello world", board.text)
            onRoot().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.V) } }
            waitForIdle()
            assertEquals(listOf("\u001b[200~hello world\u001b[201~"), inputs)
            onNodeWithContentDescription("Terminal input", useUnmergedTree = true).assertIsFocused()
        }

    @Test
    fun commandVWithScreenshotRequestsImagePasteFromTheCliOnce() =
        runComposeUiTest {
            val inputs = showTerminal(TestClipboard(screenshot))
            onRoot().performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.V) } }
            waitForIdle()
            assertEquals(listOf("\u0016"), inputs)
        }

    @Test
    fun contextMenuPasteWithScreenshotRequestsImagePasteFromTheCliOnce() =
        runComposeUiTest {
            val inputs = showTerminal(TestClipboard(screenshot))
            onNodeWithText("hello world", useUnmergedTree = true).performMouseInput { rightClick(center) }
            onNodeWithText("Paste").performClick()
            waitForIdle()
            assertEquals(listOf("\u0016"), inputs)
        }

    @Test
    fun shiftEnterInsertsOneLineFeedWithInputOrOutputFocused() =
        runComposeUiTest {
            val inputs = showTerminal(TestClipboard())
            onRoot().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            selectOutput()
            onRoot().performKeyInput {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) }
                pressKey(Key.Enter)
            }
            waitForIdle()
            assertEquals(listOf("\n", "\n", "\r"), inputs)
            onNodeWithContentDescription("Terminal input", useUnmergedTree = true).assertIsFocused()
        }

    @Test
    fun historyKeysReachTheShell() =
        runComposeUiTest {
            val inputs = showTerminal(TestClipboard())
            onRoot().performKeyInput {
                pressKey(Key.DirectionUp)
                pressKey(Key.DirectionDown)
                withKeyDown(Key.CtrlLeft) { pressKey(Key.R) }
            }
            waitForIdle()
            assertEquals(listOf("\u001b[A", "\u001b[B", "\u0012"), inputs)
        }

    @Test
    fun historyKeysAfterOutputSelectionRestoreInputFocus() =
        runComposeUiTest {
            val inputs = showTerminal(TestClipboard())
            selectOutput()
            onRoot().performKeyInput { pressKey(Key.DirectionUp) }
            selectOutput()
            onRoot().performKeyInput { pressKey(Key.DirectionDown) }
            selectOutput()
            onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.R) } }
            waitForIdle()
            assertEquals(listOf("\u001b[A", "\u001b[B", "\u0012"), inputs)
            onNodeWithContentDescription("Terminal input", useUnmergedTree = true).assertIsFocused()
        }

    @Test
    fun controlVAfterSelectionReachesTheProgramEvenWithClipboardText() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs = showTerminal(board)
            selectOutput()
            onRoot().performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            waitForIdle()
            assertEquals(listOf("\u0016"), inputs)
            onNodeWithContentDescription("Terminal input", useUnmergedTree = true).assertIsFocused()
        }

    @Test
    fun copyWithoutSelectionKeepsClipboardAndControlCStillInterrupts() =
        runComposeUiTest {
            val board = TestClipboard()
            val inputs = showTerminal(board)
            onRoot().performKeyInput {
                withKeyDown(Key.MetaLeft) { pressKey(Key.C) }
                withKeyDown(Key.CtrlLeft) { pressKey(Key.C) }
                withKeyDown(Key.MetaLeft) { pressKey(Key.V) }
            }
            waitForIdle()
            assertEquals("existing", board.text)
            assertEquals(listOf("\u0003", "\u001b[200~existing\u001b[201~"), inputs)
        }
}
