package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.rightClick
import androidx.compose.ui.test.v2.runComposeUiTest
import su.kidoz.jetaprog.app.terminal.TerminalCellStyle
import su.kidoz.jetaprog.app.terminal.TerminalStyledLine
import su.kidoz.jetaprog.app.terminal.TerminalStyledSegment
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The terminal's context menu: Copy, Paste and Clear, with Copy disabled while
 * nothing is selected.
 */
@OptIn(ExperimentalTestApi::class)
class TerminalContextMenuUiTest {
    private val output = listOf("hello world", "second line")

    private fun terminalState() =
        TerminalState(
            tabs =
                listOf(
                    TerminalTab(
                        id = 1,
                        name = "Terminal 1",
                        workingDirectory = ".",
                        lines = output,
                        styledLines = output.map(::styled),
                    ),
                ),
            activeTabIndex = 0,
            isVisible = true,
        )

    private fun styled(text: String) =
        TerminalStyledLine(
            plainText = text,
            segments =
                listOf(
                    TerminalStyledSegment(
                        text = text,
                        cellStart = 0,
                        cellWidth = text.length,
                        style = TerminalCellStyle(),
                    ),
                ),
        )

    /** The menu's rows, top to bottom. */
    private fun ComposeUiTest.menuLabels(): List<String> =
        onAllNodes(hasClickAction() and hasAnyAncestor(isPopup()))
            .fetchSemanticsNodes()
            .mapNotNull {
                it.config
                    .getOrNull(SemanticsProperties.Text)
                    ?.first()
                    ?.text
            }

    /** Right-clicks in window coordinates, somewhere no menu is open. */
    private fun ComposeUiTest.rightClickAt(
        x: Float,
        y: Float,
    ) {
        onRoot().performMouseInput { rightClick(Offset(x, y)) }
        waitForIdle()
    }

    @Composable
    private fun Terminal(intents: MutableList<TerminalIntent>) {
        JetaProgTheme(darkTheme = true) {
            TerminalPanel(state = terminalState(), onIntent = intents::add, embedded = true)
        }
    }

    @Test
    fun rightClickListsCopyPasteAndClear() =
        runComposeUiTest {
            setContent { Terminal(mutableListOf()) }

            onNodeWithText("second line").performMouseInput { rightClick(center) }
            waitForIdle()

            assertEquals(listOf("Copy", "Paste", "Clear"), menuLabels())
        }

    @Test
    fun copyIsDisabledWhileNothingIsSelected() =
        runComposeUiTest {
            setContent { Terminal(mutableListOf()) }

            // Below the output, where there is no word to select.
            rightClickAt(x = 500f, y = 600f)

            onNodeWithText("Copy").assertIsNotEnabled()
            onNodeWithText("Clear").assertIsEnabled()
        }

    @Test
    fun clearAsksTheHostToClearTheOutput() =
        runComposeUiTest {
            val intents = mutableListOf<TerminalIntent>()
            setContent { Terminal(intents) }

            onNodeWithText("second line").performMouseInput { rightClick(center) }
            waitForIdle()
            onNodeWithText("Clear").performClick()
            waitForIdle()

            assertEquals(
                listOf<TerminalIntent>(TerminalIntent.ClearOutput),
                intents.filterNot {
                    it is TerminalIntent.ResizeTerminal
                },
            )
            onAllNodesWithText("Paste").assertCountEquals(0)
        }
}
