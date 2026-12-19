package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskFoldMarkerUiTest {
    private val current = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Contains current match")
    private val policy =
        """
        const val attempts = 3
        const val jitter = true
        const val cacheWindow = 30
        const val retryTimeouts = true
        const val retryDisconnects = true
        const val retryConflicts = false
        const val checkNetwork = true
        const val logRetries = true
        const val traceRequests = false
        const val warnAfter = 2
        const val backoff = true
        const val minDelayMs = 50
        const val maxDelayMs = 5000
        const val connectMs = 2000
        const val readMs = 3000
        const val writeMs = 3000
        const val idleMs = 12000
        const val resetMs = 100
        const val reportErrors = true
        const val cacheLimit = 64
        const val cacheExpiry = 60
        const val cacheFallback = true
        const val cancelOnClose = true
        const val retryDns = false
        const val maxRedirects = 5
        """.trimIndent()

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("marker-$name")
    }

    private fun ComposeUiTest.show(lower: Boolean = false) {
        val disk = policy.replace("minDelayMs = 50", "minDelayMs = 200")
        setContent {
            JetaProgTheme(darkTheme = !lower) {
                DiskComparison("/atlas/src/RetryPolicy.kt", policy, disk, false, {}, {})
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
        onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
        onAllNodesWithText(if (lower) "Show last 5" else "Show first 5")[if (lower) 1 else 0].performClick()
        onNodeWithText("Find").performClick()
        val field = onNodeWithContentDescription("Find in both panes")
        field.performTextInput("cache")
        onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
        if (lower) {
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            onNodeWithText("8 of 8 · Disk").assertIsDisplayed()
        }
        onAllNodes(current).assertCountEquals(0)
        onNodeWithText("Reset section").performClick()
        val pane = if (lower) "8 of 8 · Disk line\u00A022" else "1 of 8 · Editor line\u00A03"
        onNodeWithText("$pane · Folded").assertIsDisplayed()
    }

    @Test
    fun marksOnlyTheUpperSectionEvenWhenBothContainResults() =
        runComposeUiTest {
            show()
            capture("upper")
            onNode(current).assertIsDisplayed().assertIsFocused().assertTextEquals("Show 8 unchanged lines")
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            onNodeWithText("Reveal match").performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            capture("revealed")
        }

    @Test
    fun marksTheLowerSectionForTheSelectedDiskMatch() =
        runComposeUiTest {
            show(lower = true)
            capture("lower")
            onNode(current).assertIsDisplayed().assertIsFocused().assertTextEquals("Show 10 unchanged lines")
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("closed")
        }

    @Test
    fun manualExpansionClearsTheMarkerAsSoonAsTheHitAppears() =
        runComposeUiTest {
            show()
            onNode(current).assertIsDisplayed()
            onAllNodesWithText("Show first 5")[0].performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 3 unchanged lines").assertIsDisplayed()
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            capture("manual")
        }

    @Test
    fun openingTheOtherEdgeKeepsTheMarkerUntilKeyboardExpansion() =
        runComposeUiTest {
            show()
            onAllNodesWithText("Show last 5")[0].performClick()
            val marked = onNode(current).assertIsFocused().assertTextEquals("Show 3 unchanged lines")
            capture("partial")
            marked.performKeyInput { pressKey(Key.Spacebar) }
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Hide 8 unchanged lines").assertIsFocused()
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            capture("opened")
            onNodeWithText("Hide 8 unchanged lines").performClick()
            onNode(current).assertIsFocused().assertTextEquals("Show 8 unchanged lines")
        }

    @Test
    fun f3WrapsToTheEditorAndClearsTheDiskMarker() =
        runComposeUiTest {
            show(lower = true)
            onNode(current).performKeyInput { pressKey(Key.F3) }
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("1 of 8 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            capture("next")
        }

    @Test
    fun restrictingSearchToChangesClearsTheMarkerWithoutOpeningEitherFold() =
        runComposeUiTest {
            show()
            onNode(current).assertIsDisplayed()
            onNodeWithText("Changes only").performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("scope")
        }

    @Test
    fun clickingTheMarkerUsesTheExistingFoldButton() =
        runComposeUiTest {
            show(lower = true)
            onNodeWithText("Current match", useUnmergedTree = true).assertIsDisplayed().performMouseInput { click() }
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Hide 10 unchanged lines").assertIsFocused()
            onNodeWithText("8 of 8 · Disk").assertIsDisplayed()
            onAllNodesWithText("const val cacheFallback = true")[1].assertIsDisplayed()
            capture("clicked")
        }

    @Test
    fun openingAMarkedSectionScrollsToADistantMatchAndKeepsItOpenAfterFind() =
        runComposeUiTest {
            val text = List(100) { if (it == 97) "cache(key)" else "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text, text.replace("entry 0", "updated"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cache")
            onNodeWithText("Reset section").performClick()
            onNode(current).assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            onAllNodesWithText("cache(key)")[0].assertIsDisplayed()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            onAllNodesWithText("cache(key)")[0].assertIsDisplayed()
            capture("distant")
        }

    @Test
    fun compactMarkerLeavesRoomForSixDigitsAndReset() =
        runComposeUiTest {
            val fold = mutableStateOf(DiskFold(0 until 123456).showLast())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskFoldButton(fold.value, hasCurrentMatch = 1 in fold.value.hidden) { fold.value = it }
                    }
                }
            }
            onNode(current).assertIsDisplayed().assertTextEquals("Show 123451 lines")
            onNodeWithText("Current match", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithContentDescription("Reset section").assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val label = onNodeWithText("Show 123451 lines", useUnmergedTree = true)
            label.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            assertFalse(layouts.single().isLineEllipsized(0))
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("marker-compact")
            onNodeWithText("Show first 5").performClick()
            onAllNodes(current).assertCountEquals(0)
            onNodeWithText("Show 123446 lines").assertIsDisplayed()
        }
}
