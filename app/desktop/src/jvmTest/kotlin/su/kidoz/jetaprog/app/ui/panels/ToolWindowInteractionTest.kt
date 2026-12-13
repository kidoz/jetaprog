package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** End-to-end Compose interactions for the project tree and embedded terminal. */
@OptIn(ExperimentalTestApi::class)
class ToolWindowInteractionTest {
    @Test
    fun revealReopensCollapsedAncestorsAndSelectsFullWidthRow() =
        runComposeUiTest {
            val root = createTempDirectory("tree").toFile()
            try {
                val active = root.resolve("src/main/Application.kt")
                active.parentFile.mkdirs()
                active.writeText("package sample")
                setContent {
                    JetaProgTheme {
                        ProjectPanel(
                            projectPath = root.path,
                            onFileOpen = {},
                            activePath = active.path,
                            modifier = Modifier.width(Dimensions.projectPanelWidth.dp),
                        )
                    }
                }
                onNodeWithText(root.name).performClick()
                onNodeWithText("src").assertDoesNotExist()
                onNodeWithContentDescription("Reveal active file").performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(active.name).fetchSemanticsNodes().isNotEmpty() }
                val row = onNodeWithText(active.name)
                row.assertIsDisplayed().assertIsSelected()
                assertEquals(Dimensions.projectPanelWidth.dp, row.getBoundsInRoot().let { it.right - it.left })
                onNodeWithContentDescription("Collapse all folders").performClick()
                row.assertDoesNotExist()
                onNodeWithText("src").assertIsDisplayed()
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun emptyTerminalCanStartASessionDirectly() =
        runComposeUiTest {
            val intents = mutableListOf<TerminalIntent>()
            setContent { JetaProgTheme { TerminalPanel(TerminalState(), intents::add, embedded = true) } }
            onNodeWithText("New Terminal").performClick()
            assertTrue(intents.single() is TerminalIntent.CreateTerminal)
            onNodeWithContentDescription("Clear terminal output").assertDoesNotExist()
        }

    @Test
    fun filterShowsNoMatchesAndEscapeRestoresTerminalFocus() =
        runComposeUiTest {
            val tab = TerminalTab(1, "Shell", ".", errorMessages = listOf("Failed to start"))
            val state = mutableStateOf(TerminalState(listOf(tab), 0, isSearchVisible = true, searchQuery = "other"))
            setContent {
                JetaProgTheme {
                    TerminalPanel(state.value, { intent ->
                        if (intent == TerminalIntent.ToggleSearch) {
                            state.value = state.value.copy(isSearchVisible = false, searchQuery = "")
                        }
                    }, embedded = true)
                }
            }
            onNodeWithText("No matches").assertIsDisplayed()
            onNodeWithText("Failed to start").assertDoesNotExist()
            onNodeWithContentDescription("Filter output").assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNodeWithContentDescription("Terminal input").assertIsFocused()
            onNodeWithText("Failed to start", substring = true).assertIsDisplayed()
        }

    @Test
    fun terminalTabsKeepIndependentScrollbackAndFollowNewOutputAtTheEnd() =
        runComposeUiTest {
            val first = TerminalTab(1, "First", ".", errorMessages = List(150) { "first $it." })
            val second = TerminalTab(2, "Second", ".", errorMessages = List(150) { "second $it." })
            val state = mutableStateOf(TerminalState(listOf(first, second), 0))
            setContent { JetaProgTheme { TerminalPanel(state.value, {}, embedded = true) } }
            onNode(hasScrollToIndexAction()).performScrollToIndex(20)
            onNodeWithText("first 21.", substring = true).assertIsDisplayed()
            runOnIdle { state.value = state.value.copy(activeTabIndex = 1) }
            onNodeWithText("second 149.", substring = true).assertIsDisplayed()
            runOnIdle {
                val more = second.copy(errorMessages = second.errorMessages + "new diagnostic", revision = 1)
                state.value = state.value.copy(tabs = listOf(first, more))
            }
            onNodeWithText("new diagnostic", substring = true).assertIsDisplayed()
            runOnIdle { state.value = state.value.copy(activeTabIndex = 0) }
            onNodeWithText("first 21.", substring = true).assertIsDisplayed()
            onNodeWithContentDescription("Terminal input").assertIsFocused()
        }

    @Test
    fun newActiveTerminalIsRevealedAfterResize() =
        runComposeUiTest {
            val tabs = (1..8).map { TerminalTab(it, "Shell $it", ".") }
            val narrow = mutableStateOf(false)
            setContent {
                JetaProgTheme {
                    TerminalPanel(
                        state = TerminalState(tabs, tabs.lastIndex),
                        onIntent = {},
                        embedded = true,
                        modifier = Modifier.width(if (narrow.value) 340.dp else 780.dp),
                    )
                }
            }
            val last = onNodeWithText("Shell 8")
            last.assertIsDisplayed().assertIsSelected()
            runOnIdle { narrow.value = true }
            last.assertIsDisplayed()
            val newTerminal = onNodeWithContentDescription("New terminal")
            assertTrue(last.getBoundsInRoot().right <= newTerminal.getBoundsInRoot().left)
        }
}
