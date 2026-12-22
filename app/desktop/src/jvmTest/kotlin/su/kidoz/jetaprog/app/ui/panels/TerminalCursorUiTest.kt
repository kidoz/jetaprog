package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.height
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.terminal.TerminalScreenSnapshot
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.IntelliJColors
import su.kidoz.jetaprog.app.ui.theme.IntelliJLightColors
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.settings.model.AppearanceSettings
import su.kidoz.jetaprog.settings.model.TerminalCursor
import su.kidoz.jetaprog.settings.model.TerminalOptions
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class TerminalCursorUiTest {
    @Test
    fun claudeCodeCursorFollowsInputInDarkTheme() = checkClaudePrompt(darkTheme = true)

    @Test
    fun claudeCodeCursorFollowsInputInLightTheme() = checkClaudePrompt(darkTheme = false)

    private fun checkClaudePrompt(darkTheme: Boolean) =
        runComposeUiTest {
            val foreground = (if (darkTheme) IntelliJColors else IntelliJLightColors).terminalForeground
            val emulator = TerminalEmulator()
            // Claude Code hides the terminal cursor and prints a reverse-video space at the caret.
            val prompt = "❯\u00a0"
            val frame = mutableStateOf(emulator.accept("\u001b[?25l$prompt\u001b[7m \u001b[27m\u001b[1;3H"))
            setContent { Terminal(frame.value, appearance = AppearanceSettings(), darkTheme = darkTheme) }
            assertCursor(prompt, 2, color = foreground)
            runOnIdle { frame.value = emulator.accept("xyz\u001b[7m \u001b[27m\u001b[1;6H") }
            assertCursor(prompt, 5, color = foreground)
            onRoot().saveUiArtifacts(if (darkTheme) "terminal-claude-dark" else "terminal-claude-light")
            runOnIdle { frame.value = emulator.accept("\u001b[1;5H\u001b[7mz\u001b[27m\u001b[K\u001b[1;5H") }
            assertCursor(prompt, 4, color = foreground)
        }

    @Test
    fun reverseVideoPaintsOnlyTheStyledSpacesWhenTheTextStaysTheSame() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val frame = mutableStateOf(emulator.accept("\u001b[?25lrow \u001b[7m  \u001b[27m "))
            setContent { Terminal(frame.value) }
            val row = onNodeWithText("row ", substring = true, useUnmergedTree = true)

            fun assertBackgrounds(reversed: IntRange) {
                val layouts = mutableListOf<TextLayoutResult>()
                row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
                val pixels = row.captureToImage().toPixelMap()
                for (offset in 3..6) {
                    val cell = layouts.single().getBoundingBox(offset)
                    val expected =
                        if (offset in reversed) IntelliJColors.terminalForeground else IntelliJColors.terminalBackground
                    assertEquals(expected, pixels[cell.center.x.toInt(), pixels.height / 2], "Cell $offset")
                }
            }

            assertBackgrounds(4..5)
            runOnIdle { frame.value = emulator.accept("\u001b[4G   \u001b[7m \u001b[27m") }
            assertBackgrounds(6..6)
        }

    @Test
    fun powerShellCursorSurvivesConPtyRepaintAndEditorFont() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val prompt = "PS D:\\projects\\jetaprog> "
            val frame = mutableStateOf(emulator.accept("\u001b[?1004h\u001b[?9001h$prompt"))
            setContent { Terminal(frame.value, appearance = AppearanceSettings()) }
            assertCursor("PS D:", prompt.length)
            runOnIdle {
                frame.value = emulator.accept("\u001b[?25l\u001b[1;26H\u001b[93mabc\u001b[0m\u001b[1;29H\u001b[?25h")
            }
            assertCursor("PS D:", 28)
            runOnIdle { frame.value = emulator.accept("\u001b[1;28H") }
            assertCursor("PS D:", 27)
            onNodeWithText("Row 1, Col 28").assertIsDisplayed()
            onRoot().saveUiArtifacts("terminal-powershell-cursor")
        }

    @Test
    fun barCursorMovesOverColoredTextWithoutChangingTheLine() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val frame = mutableStateOf(emulator.accept("\u001b[44mabc\u001b[0m def\r"))
            setContent { Terminal(frame.value, options = TerminalOptions(cursor = TerminalCursor.BAR)) }
            val row = onNodeWithText("abc def", substring = true, useUnmergedTree = true)
            for (index in 0..2) {
                runOnIdle { frame.value = emulator.accept("\u001b[${index + 1}G") }
                val layouts = mutableListOf<TextLayoutResult>()
                row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
                val cell = layouts.single().getBoundingBox(index)
                val pixels = row.captureToImage().toPixelMap()
                assertEquals(IntelliJColors.terminalForeground, pixels[cell.left.toInt() + 1, pixels.height / 2])
            }
        }

    @Test
    fun codexHeaderStaysVisibleWhenTypingAndClearingThePrompt() =
        runComposeUiTest {
            var rows = 0
            val emulator = TerminalEmulator()
            val frame = mutableStateOf(emulator.snapshot())
            setContent {
                Terminal(frame.value) {
                    if (it is TerminalIntent.ResizeTerminal) rows = it.rows
                }
            }
            runOnIdle { emulator.resize(100, rows) }

            // Codex paints the header on row two and the shortcuts on the last reported row.
            val header = onNodeWithText("  >_ OpenAI Codex", useUnmergedTree = true)
            val footer = onNodeWithText("shortcuts", useUnmergedTree = true)
            val promptRow = rows - 3
            val start = "\u001b[?1049h\u001b[2;1H  >_ \u001b[1mOpenAI Codex\u001b[0m\u001b[$rows;1Hshortcuts"
            val empty = "\u001b[$promptRow;1H› \u001b[2mAsk Codex\u001b[0m\u001b[$promptRow;3H"
            val typed = "\u001b[$promptRow;4H\u001b[K\u001b[$promptRow;3Hx"
            for (output in listOf(start + empty, typed, empty)) {
                runOnIdle { frame.value = emulator.accept(output) }
                header.assertIsDisplayed()
                footer.assertIsDisplayed()
                assertEquals(footer.getBoundsInRoot().height, header.getBoundsInRoot().height)
                assertCursor("› ", if (output == typed) 3 else 2)
            }
        }

    @Test
    fun ctrlVReachesTheTerminalApplicationAsOneControlCharacter() =
        runComposeUiTest {
            val frame = TerminalEmulator().accept("\u001b[?2004h› Ask Codex to do anything")
            val inputs = mutableListOf<String>()
            lateinit var focus: FocusManager
            setContent {
                focus = LocalFocusManager.current
                Terminal(frame) {
                    if (it is TerminalIntent.SendInput) inputs.add(it.text)
                }
            }

            runOnIdle { focus.clearFocus(force = true) }
            onNodeWithText("Ask Codex", substring = true, useUnmergedTree = true).performMouseInput { click(center) }
            onNodeWithContentDescription("Terminal input", useUnmergedTree = true)
                .assertIsFocused()
                .performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            waitForIdle()

            assertEquals(listOf("\u0016"), inputs)
        }

    @Test
    fun clickingOutputRestoresInputFocusWithoutARipple() =
        runComposeUiTest {
            val frame = TerminalEmulator().accept("shell % ")
            lateinit var focus: FocusManager
            var focusEvents = 0
            setContent {
                focus = LocalFocusManager.current
                Terminal(frame, onShellFocus = { focusEvents++ })
            }
            val input = onNodeWithContentDescription("Terminal input", useUnmergedTree = true)
            runOnIdle { focus.clearFocus(force = true) }
            input.assertIsNotFocused()

            val previousEvents = focusEvents
            // Sample the background while a default Material ripple would still be visible.
            mainClock.autoAdvance = false
            onRoot().performMouseInput { click(center) }
            mainClock.advanceTimeBy(64)
            input.assertIsFocused()
            assertEquals(previousEvents + 1, focusEvents)
            val pixels = onRoot().captureToImage().toPixelMap()
            assertEquals(IntelliJColors.terminalBackground, pixels[pixels.width / 2, pixels.height / 2])
        }

    @Test
    fun cursorFollowsTypingAndMovingLeftOnLongCommands() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val command = "developer@localhost project % ./gradlew :app:desktop:uiTest --tests TerminalCursorUiTest"
            val frame = mutableStateOf(emulator.accept(command))
            setContent { Terminal(frame.value) }
            onRoot().saveUiArtifacts("terminal-long-command")
            assertCursor(command, command.length)
            runOnIdle { frame.value = emulator.accept("s") }
            assertCursor(command, command.length + 1)
            runOnIdle { frame.value = emulator.accept("\u001b[4D") }
            assertCursor(command, command.length - 3)
        }

    @Test
    fun cursorTracksNarrowPromptAndBothColumnsOfAnEmoji() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val prompt = "❯ ⚠\ufe0f!"
            val frame = mutableStateOf(emulator.accept("$prompt\u001b[3G"))
            setContent { Terminal(frame.value) }

            assertCursor(prompt, 2, 2)
            runOnIdle { frame.value = emulator.accept("\u001b[C") }
            assertCursor(prompt, 2, 2)
            runOnIdle { frame.value = emulator.accept("\u001b[C") }
            assertCursor(prompt, 4)
        }

    @Test
    fun cursorCoversWholeCellsAndPreservesEmptyColumnsAfterUnicode() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val prefix = "界e\u0301"
            val emoji = "🧑\u200d💻"
            val frame = mutableStateOf(emulator.accept("\u001b[32m$prefix\u001b[0m$emoji\u001b[2D"))
            setContent { Terminal(frame.value) }
            assertCursor(prefix, prefix.length, emoji.length)
            runOnIdle { frame.value = emulator.accept("\u001b[5C") }
            assertCursor(prefix, prefix.length + emoji.length + 3)
        }

    @Test
    fun cursorFollowsBackspaceAndRespectsShellVisibility() =
        runComposeUiTest {
            val emulator = TerminalEmulator()
            val frame = mutableStateOf(emulator.accept("shell % ab"))
            setContent { Terminal(frame.value) }
            runOnIdle { frame.value = emulator.accept("\b \b") }
            assertCursor("shell %", 9)
            runOnIdle { frame.value = emulator.accept("\b \b") }
            assertCursor("shell %", 8)
            runOnIdle { frame.value = emulator.accept("\u001b[?25l") }
            val row = onNodeWithText("shell %", substring = true, useUnmergedTree = true)
            val text = row.fetchSemanticsNode().config[SemanticsProperties.Text].single()
            assertEquals(0, text.spanStyles.count { it.item.background == IntelliJColors.terminalForeground })
            runOnIdle { frame.value = emulator.accept("\u001b[?25h") }
            assertCursor("shell %", 8)
        }

    @Test
    fun cursorStaysInLastCellUntilNextCharacterWraps() =
        runComposeUiTest {
            val emulator = TerminalEmulator(columns = 8)
            val frame = mutableStateOf(emulator.accept("12345678"))
            setContent { Terminal(frame.value) }
            assertCursor("12345678", 7)
            runOnIdle { frame.value = emulator.accept("9") }
            assertCursor("9", 1)
        }

    @Composable
    private fun Terminal(
        frame: TerminalScreenSnapshot,
        appearance: AppearanceSettings? = null,
        options: TerminalOptions = TerminalOptions(),
        darkTheme: Boolean = true,
        onShellFocus: () -> Unit = {},
        onIntent: (TerminalIntent) -> Unit = {},
    ) {
        val tab =
            TerminalTab(
                1,
                "Shell",
                ".",
                lines = frame.lines,
                styledLines = frame.styledLines,
                cursorColumn = frame.cursorColumn,
                cursorLineIndex = frame.cursorLineIndex,
                isCursorVisible = frame.isCursorVisible,
                bracketedPaste = frame.inputMode.bracketedPaste,
                editorAppearance = appearance,
                options = options,
            )
        JetaProgTheme(darkTheme = darkTheme) {
            TerminalPanel(TerminalState(listOf(tab), 0), onIntent, embedded = true, onShellFocus = onShellFocus)
        }
    }

    private fun ComposeUiTest.assertCursor(
        line: String,
        offset: Int,
        length: Int = 1,
        color: Color = IntelliJColors.terminalForeground,
    ) {
        val row = onNodeWithText(line, substring = true, useUnmergedTree = true)
        val text = row.fetchSemanticsNode().config[SemanticsProperties.Text].single()
        val cursor = text.spanStyles.single { it.item.background == color }
        assertEquals(offset until offset + length, cursor.start until cursor.end)
        if (text[offset] == ' ') {
            val layouts = mutableListOf<TextLayoutResult>()
            row.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
            val cell = layouts.single().getBoundingBox(offset)
            val pixels = row.captureToImage().toPixelMap()
            assertEquals(
                color,
                pixels[cell.center.x.toInt(), pixels.height / 2],
                "Expected a visible block cursor in blank cell $cell",
            )
        }
    }
}
