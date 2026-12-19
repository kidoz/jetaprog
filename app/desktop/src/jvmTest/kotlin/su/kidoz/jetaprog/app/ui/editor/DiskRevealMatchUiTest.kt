package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskRevealMatchUiTest {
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

    private fun ComposeUiTest.foldMatch(diskSide: Boolean = false) {
        show(dark = !diskSide)
        onNodeWithText("Show first 5").performClick()
        onNodeWithText("Find").performClick()
        val field = onNodeWithContentDescription("Find in both panes")
        field.performTextInput("cacheWindow")
        onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
        if (diskSide) {
            field.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
        }
        onNodeWithText("Reveal match").assertDoesNotExist()
        onNodeWithText("Reset section").performClick()
        val location = if (diskSide) "2 of 2 · Disk line\u00A09" else "1 of 2 · Editor line\u00A09"
        onNodeWithText("$location · Folded").assertIsDisplayed()
        onNodeWithText("const val cacheWindow = 30").assertDoesNotExist()
    }

    @Test
    fun revealsTheCurrentEditorResultAndRestoresTheFoldOnEscape() =
        runComposeUiTest {
            foldMatch()
            capture("match-folded")
            onNodeWithText("Reveal match").assertIsDisplayed().performClick()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithText("Reveal match").assertDoesNotExist()
            assertAligned("const val cacheWindow = 30")
            val field = onNodeWithContentDescription("Find in both panes").assertIsFocused()
            capture("match-editor")
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            onNodeWithText("Keep editing").assertIsFocused()
            capture("match-close")
        }

    @Test
    fun tabFromFindRevealsTheDiskResultAndKeepsNavigationInOrder() =
        runComposeUiTest {
            foldMatch(diskSide = true)
            val center = onNodeWithText("Show 12 unchanged lines").assertIsFocused()
            center.performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.F) } }
            val field = onNodeWithContentDescription("Find in both panes").assertIsFocused()
            field.performKeyInput { pressKey(Key.Tab) }
            val reveal = onNodeWithText("Reveal match").assertIsFocused()
            capture("match-keyboard")
            reveal.performKeyInput { pressKey(Key.Spacebar) }
            field.assertIsFocused()
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            assertAligned("const val cacheWindow = 30")
            capture("match-disk")
            field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
        }

    @Test
    fun changesOnlyClearsTheFoldedActionWithTheResult() =
        runComposeUiTest {
            foldMatch()
            onNodeWithText("Reveal match").assertIsDisplayed()
            onNodeWithText("Changes only").performClick()
            onNodeWithText("No matches in changes").assertIsDisplayed()
            onNodeWithText("Reveal match").assertDoesNotExist()
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            capture("match-scope")
        }

    @Test
    fun manualExpansionRemovesTheActionUntilTheResultIsHiddenAgain() =
        runComposeUiTest {
            foldMatch()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Reveal match").assertDoesNotExist()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithText("Show 7 unchanged lines").assertIsDisplayed()
            capture("match-manual")
            onNodeWithText("Reset section").performClick()
            onNodeWithText("Reveal match").performClick()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            assertAligned("const val cacheWindow = 30")
        }

    @Test
    fun revealLeavesTheOtherPartiallyOpenedSectionAlone() =
        runComposeUiTest {
            val text = List(25) { "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("Entries.txt", text, text.replace("entry 11", "updated"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onAllNodesWithText("Show last 5")[0].performClick()
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("ry 6")
            onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            onAllNodesWithText("Reset section")[0].performClick()
            onNodeWithText("Reveal match").performClick()
            assertAligned("entry 6")
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            onNodeWithText("Show 8 unchanged lines").assertIsDisplayed()
            onNodeWithText("Show 5 unchanged lines").assertIsDisplayed()
            onNodeWithText("Reset section").assertIsDisplayed()
            assertAligned("entry 15")
            capture("match-independent")
        }

    @Test
    fun revealScrollsToTheOriginalOccurrenceInALongSection() =
        runComposeUiTest {
            val text = List(100) { if (it == 97) "cache(key) ?: cache(fallback)" else "entry $it" }.joinToString("\n")
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text, text.replace("entry 0", "updated"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            onNodeWithText("Show last 5").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cache")
            field.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 4 · Editor").assertIsDisplayed()
            onNodeWithText("Reset section").performClick()
            onNodeWithText("2 of 4 · Editor line\u00A098 · Folded").assertIsDisplayed()
            onNodeWithText("Reveal match").performClick()
            onNodeWithText("2 of 4 · Editor").assertIsDisplayed()
            val line = "cache(key) ?: cache(fallback)"
            val rows = onAllNodesWithText(line, useUnmergedTree = true)
            rows[0].assertIsDisplayed()
            rows[1].assertIsDisplayed()
            val textOnLeft = rows[0].fetchSemanticsNode().config[SemanticsProperties.Text].single()
            val selected = textOnLeft.spanStyles.single { it.item.textDecoration == TextDecoration.Underline }
            assertEquals(line.lastIndexOf("cache"), selected.start)
            capture("match-distant")
            field.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("3 of 4 · Disk").assertIsDisplayed()
        }

    @Test
    fun minimumWidthKeepsTheQueryActionAndOptionsReachable() =
        runComposeUiTest {
            val search = DiskSearch().apply { open() }
            val safe = FocusRequester()
            val matches = DiskMatches(findDiskMatches(compareDiskText(local, disk), TextSearchQuery("cacheWindow")))
            val original = matches.target
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskSearchBar(search, matches, safe, foldedLine = if (matches.target === original) 9 else null)
                    }
                }
            }
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            val reveal = onNodeWithText("Reveal match").assertIsDisplayed()
            val scope = onNodeWithText("Changes only").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").assertIsDisplayed()
            onNodeWithText("1 of 2 · Editor line\u00A09 · Folded").assertIsDisplayed()
            assertTrue(scope.getUnclippedBoundsInRoot().top >= field.getUnclippedBoundsInRoot().bottom)
            assertTrue(reveal.getUnclippedBoundsInRoot().left >= field.getUnclippedBoundsInRoot().right)
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("match-compact")
            reveal.performClick()
            field.assertIsFocused()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            reveal.assertDoesNotExist()
        }
}
