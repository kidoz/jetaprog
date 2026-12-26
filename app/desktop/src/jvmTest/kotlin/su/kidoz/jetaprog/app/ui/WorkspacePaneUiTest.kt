package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.WorkspaceSplit
import su.kidoz.jetaprog.app.ui.components.IntelliJEditorTabs
import su.kidoz.jetaprog.app.ui.panels.TerminalPanel
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.editor.document.DocumentUri
import su.kidoz.jetaprog.editor.state.EditorTab
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class WorkspacePaneUiTest {
    private fun SemanticsNodeInteraction.dragOnto(to: SemanticsNodeInteraction) {
        val delta = to.fetchSemanticsNode().boundsInRoot.center - fetchSemanticsNode().boundsInRoot.center
        performMouseInput {
            updatePointerTo(center)
            press()
            moveTo(center + delta)
            release()
        }
    }

    @Test
    fun nestResizeAndExchangeToolsAcrossBranches() =
        runDesktopComposeUiTest(1440, 960) {
            val state = mutableStateOf(WorkspaceSplit(SplitTool.AGENT))
            setContent {
                JetaProgTheme {
                    WorkspaceSplitLayout(
                        state.value,
                        Modifier.fillMaxSize(),
                        { state.value = it },
                        {},
                        { Text("${it.label} content") },
                    ) { Text("Editor") }
                }
            }
            onNodeWithContentDescription("Split Agent pane").performClick()
            onNodeWithText("Open Terminal below").performClick()
            val handle = onNodeWithContentDescription("Resize Agent and Terminal")
            handle.performSemanticsAction(SemanticsActions.RequestFocus)
            handle.performKeyInput { pressKey(Key.DirectionUp) }
            assertTrue(checkNotNull(state.value.group).percent > 50)
            onNodeWithContentDescription("Split Terminal pane").performClick()
            onNodeWithText("Open Diff on right").performClick()
            onNodeWithContentDescription("Move Agent pane").dragOnto(onNodeWithText("Diff content"))
            assertEquals(listOf(SplitTool.DIFF, SplitTool.TERMINAL, SplitTool.AGENT), state.value.group?.tools)
            onNodeWithContentDescription("Move Diff pane").dragOnto(onNodeWithText("Agent content"))
            assertEquals(listOf(SplitTool.AGENT, SplitTool.TERMINAL, SplitTool.DIFF), state.value.group?.tools)
            onNodeWithContentDescription("Close Terminal pane").performClick()
            assertEquals(listOf(SplitTool.AGENT, SplitTool.DIFF), state.value.group?.tools)
            onNodeWithContentDescription("Close Agent pane").performClick()
            assertEquals(WorkspaceSplit(SplitTool.DIFF), state.value)
        }

    @Test
    fun dragFileAndTerminalTabsByIdentity() =
        runDesktopComposeUiTest(1000, 640) {
            val files = listOf("Left.kt", "Right.kt").map { EditorTab(DocumentUri("file:///$it"), it) }
            val tabs = listOf(TerminalTab(7, "Build", "/"), TerminalTab(4, "Server", "/"))
            val moves = mutableListOf<Pair<DocumentUri, DocumentUri>>()
            val actions = mutableListOf<TerminalIntent>()
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Column {
                        IntelliJEditorTabs(files, 0, {}, {}, onTabMove = { a, b -> moves.add(a to b) })
                        TerminalPanel(TerminalState(tabs, 0), { actions.add(it) }, embedded = true)
                    }
                }
            }
            onNodeWithText("Left.kt").dragOnto(onNodeWithText("Right.kt"))
            assertEquals(listOf(files.first().uri to files.last().uri), moves)
            onNodeWithText("Server").dragOnto(onNodeWithText("Build"))
            assertEquals(listOf(TerminalIntent.MoveTab(4, 7)), actions.filterIsInstance<TerminalIntent.MoveTab>())
        }
}
