package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskProgressiveFoldUiTest {
    private val local =
        """
        const val attempts = 3
        const val delayMs = 100
        const val jitter = true
        const val factor = 2
        const val retryTimeouts = true
        const val retryDisconnects = true
        const val retryConflicts = false
        const val checkNetwork = true
        const val cacheWindow = 30
        const val logRetries = true
        const val traceRequests = false
        const val warnAfter = 2
        const val respectRetryAfter = true
        const val backoff = true
        const val minDelayMs = 50
        const val maxDelayMs = 5000
        const val connectMs = 2000
        const val readMs = 3000
        const val idleMs = 12000
        const val writeMs = 3000
        """.trimIndent()
    private val disk = local.replace("attempts = 3", "attempts = 5").replace("writeMs = 3000", "writeMs = 8000")

    private fun ComposeUiTest.show(dark: Boolean = true) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/RetryPolicy.kt", local, disk, false, {}, {})
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts(name)
    }

    private fun ComposeUiTest.assertAligned(text: String) {
        val nodes = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(2, nodes.size)
        assertEquals(nodes.first().boundsInRoot.top, nodes.last().boundsInRoot.top)
    }

    @Test
    fun firstFiveOpenFromTheUpperChange() =
        runComposeUiTest {
            show()
            capture("step-initial")
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show 7 unchanged lines").assertIsDisplayed()
            assertAligned("const val retryTimeouts = true")
            assertAligned("const val cacheWindow = 30")
            onNodeWithText("const val logRetries = true").assertDoesNotExist()
            capture("step-first")
        }

    @Test
    fun lastFiveOpenFromTheLowerChange() =
        runComposeUiTest {
            show(dark = false)
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Show 7 unchanged lines").assertIsDisplayed()
            assertAligned("const val warnAfter = 2")
            assertAligned("const val maxDelayMs = 5000")
            onNodeWithText("const val traceRequests = false").assertDoesNotExist()
            capture("step-last")
        }

    @Test
    fun oppositeEdgesMeetWithoutRepeatingLines() =
        runComposeUiTest {
            show()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Show 2 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show first 5").assertDoesNotExist()
            onNodeWithText("Show last 5").assertDoesNotExist()
            assertAligned("const val cacheWindow = 30")
            assertAligned("const val warnAfter = 2")
            onNodeWithText("const val logRetries = true").assertDoesNotExist()
            capture("step-both")
        }

    @Test
    fun keyboardFocusMovesToTheRemainingActionAndThenRefolds() =
        runComposeUiTest {
            show()
            val first = onNodeWithText("Show first 5").performClick()
            first.assertIsFocused().performKeyInput { pressKey(Key.Spacebar) }
            val rest = onNodeWithText("Show 2 unchanged lines").assertIsFocused()
            rest.performKeyInput { pressKey(Key.Spacebar) }
            val close = onNodeWithText("Hide 12 unchanged lines").assertIsFocused()
            assertAligned("const val logRetries = true")
            close.performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("Show 12 unchanged lines").assertIsFocused()
            onNodeWithText("const val cacheWindow = 30").assertDoesNotExist()
        }

    @Test
    fun findPreservesTheRevealedEdgeAndRestoresTheHiddenMiddle() =
        runComposeUiTest {
            show()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithText("Show 7 unchanged lines").assertIsDisplayed()
            capture("step-visible")
            field.performTextReplacement("maxDelayMs")
            onNodeWithText("Show 7 unchanged lines").assertDoesNotExist()
            field.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            assertAligned("const val maxDelayMs = 5000")
            capture("step-search")
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 7 unchanged lines").assertIsDisplayed()
            assertAligned("const val cacheWindow = 30")
            onNodeWithText("const val maxDelayMs = 5000").assertDoesNotExist()
        }

    @Test
    fun independentSectionsKeepTheirOwnCountsAndResetOnRevision() =
        runComposeUiTest {
            val text = List(25) { "entry $it" }.joinToString("\n")
            val revised = mutableStateOf(text.replace("entry 11", "updated"))
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("Entries.txt", text, revised.value, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onAllNodesWithText("Show last 5")[0].performClick()
            onNodeWithText("Show 3 unchanged lines").assertIsDisplayed()
            assertAligned("entry 3")
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
            capture("step-sections")
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show 5 unchanged lines").assertIsDisplayed()
            assertAligned("entry 15")
            runOnIdle { revised.value = text.replace("entry 11", "updated again") }
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show 10 unchanged lines").assertIsDisplayed()
        }

    @Test
    fun oneHiddenLineHasASingularLabel() =
        runComposeUiTest {
            val text = List(10) { "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("Entries.txt", text, text.replace("entry 0", "updated"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show 6 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Show 1 unchanged line").assertIsFocused()
            onNodeWithText("entry 4").assertDoesNotExist()
            assertAligned("entry 5")
            capture("step-single")
        }

    @Test
    fun repeatedStepsKeepNewCodeVisibleAtTheViewportEdges() =
        runComposeUiTest {
            val text = List(100) { "entry $it" }.joinToString("\n")
            val disk = text.replace("entry 0", "first").replace("entry 99", "last")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text, disk, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            val first = onNodeWithText("Show first 5")
            repeat(3) { first.performClick() }
            first.assertIsDisplayed()
            assertAligned("entry 18")
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(19)
            first.performClick()
            assertAligned("entry 19")
            assertAligned("entry 23")
            val last = onNodeWithText("Show last 5")
            repeat(3) { last.performClick() }
            last.assertIsDisplayed()
            assertAligned("entry 81")
            assertAligned("entry 85")
            capture("step-repeat")
            last.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            onNodeWithText("last").assertIsDisplayed()
        }

    @Test
    fun minimumDialogWidthKeepsAllLabelsReadable() =
        runComposeUiTest {
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskFoldButton(DiskFold(0 until 123456)) {}
                    }
                }
            }
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("step-compact")
            for (label in listOf("Show first 5", "Show 123456 unchanged lines", "Show last 5")) {
                val layouts = mutableListOf<TextLayoutResult>()
                val text = onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                val layout = layouts.single()
                assertTrue(layout.multiParagraph.intrinsics.maxIntrinsicWidth <= layout.size.width, label)
            }
        }
}
