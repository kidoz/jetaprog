package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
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
