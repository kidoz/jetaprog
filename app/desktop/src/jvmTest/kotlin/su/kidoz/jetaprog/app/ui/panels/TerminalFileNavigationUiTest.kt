package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performMultiModalInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.terminal.TerminalEmulator
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.common.text.TextPosition
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TerminalFileNavigationUiTest {
    private val name = "DEV-3479-payment-methods.md"
    private val path = "Integration.Application/$name"
    private val header = "• Added $path (+1 -0)"
    private val primary = if (DefaultKeymap.isMac) Key.MetaLeft else Key.CtrlLeft
    private val opened = CopyOnWriteArrayList<Pair<String, TextPosition?>>()
    private val sent = mutableListOf<String>()
    private val dark = mutableStateOf(true)

    @Test
    fun codexReceivesOnlyOrdinaryClicks() =
        terminal(header, mouse = true) { root ->
            val row = onNodeWithText(header, useUnmergedTree = true)
            val point = row.layout().getBoundingBox(10).center
            row.performMouseInput { click(point) }
            assertEquals(listOf("\u001b[<0;11;1M\u001b[<0;11;1m"), sent)
            row.performMultiModalInput {
                key { keyDown(primary) }
                mouse {
                    moveTo(point)
                    press()
                    moveTo(point + Offset(20f, 0f))
                    release()
                }
                key { keyUp(primary) }
            }
            row.navigate(point)
            waitUntil(timeoutMillis = 5000) { opened.isNotEmpty() }
            assertEquals(root.resolve(path).toString() to null, opened.single())
            assertEquals(1, sent.size)
        }

    @Test
    fun previewShowsOnlyTheTargetAndOpensInBothThemes() =
        terminal(header) { root ->
            val row = onNodeWithText(header, useUnmergedTree = true)
            val point = row.layout().getBoundingBox(13).center
            row.performMouseInput { moveTo(point) }
            waitUntilExactlyOneExists(hasText("Open in Editor"), timeoutMillis = 5000)
            val range =
                row
                    .layout()
                    .layoutInput.text.spanStyles
                    .single { it.item.textDecoration == TextDecoration.Underline }
            assertEquals(path, header.substring(range.start, range.end))
            row.saveUiArtifacts("terminal-file-link-dark")
            onNodeWithText("Open in Editor").saveUiArtifacts("terminal-file-action-dark")
            runOnIdle { dark.value = false }
            row.saveUiArtifacts("terminal-file-link-light")
            onNodeWithText("Open in Editor").saveUiArtifacts("terminal-file-action-light")
            onNodeWithText("Open in Editor").performClick()
            waitUntil(timeoutMillis = 5000) { opened.isNotEmpty() }
            assertEquals(root.resolve(path).toString() to null, opened.single())
        }

    @Test
    fun duplicateFilenameOffersRelativePathsAndPreservesLocation() =
        terminal("$name:42:7") { root ->
            Files.createFile(root.resolve(name))
            val row = onNodeWithText("$name:42:7", useUnmergedTree = true)
            row.navigate(row.layout().getBoundingBox(3).center)
            val choice = Path.of(path).toString()
            waitUntilExactlyOneExists(hasText(choice), timeoutMillis = 5000)
            assertTrue(opened.isEmpty())
            onNodeWithText(choice).performClick()
            waitUntil(timeoutMillis = 5000) { opened.isNotEmpty() }
            assertEquals(root.resolve(path).toString() to TextPosition(41, 6), opened.single())
        }

    @Test
    fun uniqueNameAfterWideCharactersOpensFromFilteredHistory() =
        terminal("before\r\n界 $name", filter = name) { root ->
            val row = onNodeWithText("界 $name", useUnmergedTree = true)
            row.navigate(row.layout().getBoundingBox(6).center)
            waitUntil(timeoutMillis = 5000) { opened.isNotEmpty() }
            assertEquals(root.resolve(path).toString() to null, opened.single())
        }

    private fun SemanticsNodeInteraction.navigate(point: Offset) {
        performMultiModalInput {
            key { keyDown(primary) }
            mouse { click(point) }
            key { keyUp(primary) }
        }
    }

    private fun SemanticsNodeInteraction.layout(): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts).let { } }
        return layouts.single()
    }

    private fun terminal(
        output: String,
        mouse: Boolean = false,
        filter: String = "",
        test: ComposeUiTest.(Path) -> Unit,
    ) {
        val root = Files.createTempDirectory("terminal-ui").toRealPath()
        try {
            Files.createDirectories(root.resolve(path).parent)
            Files.createFile(root.resolve(path))
            val screen = TerminalEmulator().accept(output)
            val tab =
                TerminalTab(
                    1,
                    "Shell",
                    root.toString(),
                    screen.lines,
                    screen.styledLines,
                    isRunning = true,
                    isCursorVisible = false,
                    reportWheel = mouse,
                )
            runComposeUiTest {
                setContent {
                    JetaProgTheme(darkTheme = dark.value) {
                        TerminalPanel(
                            TerminalState(listOf(tab), 0, searchQuery = filter),
                            { if (it is TerminalIntent.SendMouseInput) sent.add(it.text) },
                            embedded = true,
                            projectPath = root.toString(),
                            onOpenFile = { file, position -> opened.add(file to position) },
                        )
                    }
                }
                waitForIdle()
                test(root)
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
