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
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskResetSectionUiTest {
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
    fun restoresTheOriginalContextFromTheUpperEdge() =
        runComposeUiTest {
            show()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show 7 unchanged lines").assertIsDisplayed()
            capture("reset-upper")
            onNodeWithText("Reset section").performClick()
            onNodeWithText("Show 12 unchanged lines").assertIsFocused()
            onNodeWithText("Reset section").assertDoesNotExist()
            assertAligned("const val factor = 2")
            assertAligned("const val connectMs = 2000")
            onNodeWithText("const val retryTimeouts = true").assertDoesNotExist()
            capture("reset-done")
        }

    @Test
    fun keyboardResetFromTheLowerEdgeKeepsTheFoldFocused() =
        runComposeUiTest {
            show(dark = false)
            val last = onNodeWithText("Show last 5").performClick()
            last.assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            val reset = onNodeWithText("Reset section").assertIsFocused()
            capture("reset-lower")
            reset.performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("Show 12 unchanged lines").assertIsFocused()
            onNodeWithText("const val maxDelayMs = 5000").assertDoesNotExist()
            capture("reset-keyboard")
        }

    @Test
    fun resetsBothEdgesWhenOnlyTwoLinesRemain() =
        runComposeUiTest {
            show()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Show 2 unchanged lines").assertIsFocused()
            capture("reset-both")
            onNodeWithText("Reset section").performClick()
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show first 5").assertIsDisplayed()
            onNodeWithText("Show last 5").assertIsDisplayed()
            onNodeWithText("const val cacheWindow = 30").assertDoesNotExist()
            onNodeWithText("const val warnAfter = 2").assertDoesNotExist()
        }

    @Test
    fun untouchedAndFullyOpenedSectionsKeepOneCollapseAction() =
        runComposeUiTest {
            show()
            onNodeWithText("Reset section").assertDoesNotExist()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show 7 unchanged lines").performClick()
            onNodeWithText("Reset section").assertDoesNotExist()
            onNodeWithText("Hide 12 unchanged lines").performClick()
            onNodeWithText("Show 12 unchanged lines").assertIsFocused()
        }

    @Test
    fun resetsOnlyTheSelectedSection() =
        runComposeUiTest {
            val text = List(25) { "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("Entries.txt", text, text.replace("entry 11", "updated"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onAllNodesWithText("Show last 5")[0].performClick()
            onNodeWithText("Show 3 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Show 5 unchanged lines").assertIsDisplayed()
            onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            onAllNodesWithText("Reset section")[0].performClick()
            onNodeWithText("Show 8 unchanged lines").assertIsFocused()
            onNodeWithText("Show 5 unchanged lines").assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            assertAligned("entry 15")
            onNodeWithText("entry 3").assertDoesNotExist()
            capture("reset-independent")
        }

    @Test
    fun activeSearchWaitsForNavigationBeforeReopeningTheResetSection() =
        runComposeUiTest {
            show()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithText("Reset section").performClick()
            onNodeWithText("1 of 2 · Editor line\u00A09 · Folded").assertIsDisplayed()
            onNodeWithText("const val cacheWindow = 30").assertDoesNotExist()
            capture("reset-search")
            val center = onNodeWithText("Show 12 unchanged lines").assertIsFocused()
            center.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            assertAligned("const val cacheWindow = 30")
            capture("reset-reveal")
            field.assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
        }

    @Test
    fun preservesTheSelectedDifferenceAndShortcuts() =
        runComposeUiTest {
            show(dark = false)
            onNodeWithText("Show last 5").performClick()
            val last = onNodeWithText("Show last 5")
            last.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            onNodeWithText("Reset section").performClick()
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            capture("reset-next")
            val center = onNodeWithText("Show 12 unchanged lines").assertIsFocused()
            center.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F7) } }
            onNodeWithText("Difference 1 of 2").assertIsDisplayed()
        }

    @Test
    fun resetNearTheEndOfALongChangeKeepsTheSectionInView() =
        runComposeUiTest {
            val text = List(100) { "entry $it" }.joinToString("\n")
            val disk = List(100) { if (it < 40) "updated $it" else "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text, disk, false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNode(hasScrollToIndexAction()).performScrollToIndex(43)
            val first = onNodeWithText("Show first 5")
            repeat(4) { first.performClick() }
            onNodeWithText("Show 37 unchanged lines").assertIsDisplayed()
            onNodeWithText("Reset section").performClick()
            onNodeWithText("Show 57 unchanged lines").assertIsDisplayed().assertIsFocused()
            assertAligned("entry 42")
            capture("reset-long")
        }

    @Test
    fun minimumWidthKeepsTheCountAndResetAccessible() =
        runComposeUiTest {
            val fold = mutableStateOf(DiskFold(0 until 123456).showLast())
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskFoldButton(fold.value) { fold.value = it }
                    }
                }
            }
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("reset-compact")
            for (label in listOf("Show first 5", "Show 123451 lines", "Show last 5")) {
                val layouts = mutableListOf<TextLayoutResult>()
                val text = onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
                text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
                val layout = layouts.single()
                assertTrue(layout.multiParagraph.intrinsics.maxIntrinsicWidth <= layout.size.width, label)
            }
            val reset = onNodeWithContentDescription("Reset section").assertIsDisplayed()
            reset.performClick()
            reset.assertDoesNotExist()
            onNodeWithText("Show 123456 unchanged lines").assertIsFocused()
        }
}
