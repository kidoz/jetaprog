package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskFoldedLocationUiTest {
    private val policy =
        """
        const val attempts = 3
        const val jitter = true
        const val retryTimeouts = true
        const val retryDisconnects = true
        const val retryConflicts = false
        const val checkNetwork = true
        const val cacheWindow = 30
        const val logRetries = true
        const val traceRequests = false
        const val warnAfter = 2
        const val backoff = true
        const val minDelayMs = 50
        const val maxDelayMs = 5000
        const val connectMs = 2000
        const val readMs = 3000
        """.trimIndent()
    private val longer = "const val timeoutMs = 500\nconst val delayMs = 100\n$policy"

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("location-$name")
    }

    private fun ComposeUiTest.fold(
        inserted: Boolean,
        diskSide: Boolean,
    ) {
        val local = if (inserted) policy else longer
        val disk = if (inserted) longer else policy
        setContent {
            JetaProgTheme(darkTheme = !diskSide) {
                DiskComparison("/atlas/src/RetryPolicy.kt", local, disk, false, {}, {})
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        onNodeWithText("Show first 5").performClick()
        onNodeWithText("Find").performClick()
        val field = onNodeWithContentDescription("Find in both panes")
        field.performTextInput("cacheWindow")
        onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
        if (diskSide) {
            field.performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
        }
        onNodeWithText("Reset section").performClick()
        onNodeWithText("Show 12 unchanged lines").assertIsFocused()
        onNodeWithText("const val cacheWindow = 30").assertDoesNotExist()
    }

    private fun ComposeUiTest.reveal(
        location: String,
        name: String,
    ) {
        capture(name)
        onNodeWithText("$location · Folded").assertIsDisplayed()
        onNodeWithText("Reveal match").performClick()
        onNodeWithText(location.substringBefore(" line")).assertIsDisplayed()
        onNodeWithText("$location · Folded").assertDoesNotExist()
        onNodeWithContentDescription("Find in both panes").assertIsFocused()
        onAllNodesWithText("const val cacheWindow = 30")[0].assertIsDisplayed()
        onAllNodesWithText("const val cacheWindow = 30")[1].assertIsDisplayed()
        capture("$name-open")
    }

    @Test
    fun editorLineExcludesInsertionsOnDisk() =
        runComposeUiTest {
            fold(inserted = true, diskSide = false)
            reveal("1 of 2 · Editor line\u00A07", "editor")
        }

    @Test
    fun diskLineIncludesInsertionsAboveTheResult() =
        runComposeUiTest {
            fold(inserted = true, diskSide = true)
            reveal("2 of 2 · Disk line\u00A09", "disk")
        }

    @Test
    fun diskLineExcludesDeletedEditorLines() =
        runComposeUiTest {
            fold(inserted = false, diskSide = true)
            reveal("2 of 2 · Disk line\u00A07", "deleted")
        }

    @Test
    fun editorLineIncludesLinesRemovedOnDisk() =
        runComposeUiTest {
            fold(inserted = false, diskSide = false)
            reveal("1 of 2 · Editor line\u00A09", "removed")
        }

    @Test
    fun movingToAnotherPaneReplacesTheHiddenLocation() =
        runComposeUiTest {
            fold(inserted = true, diskSide = false)
            val folded = onNodeWithText("1 of 2 · Editor line\u00A07 · Folded").assertIsDisplayed()
            onNodeWithText("Show 12 unchanged lines").performKeyInput { pressKey(Key.F3) }
            folded.assertDoesNotExist()
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            onNodeWithText("Reveal match").assertDoesNotExist()
            val field = onNodeWithContentDescription("Find in both panes").assertIsFocused()
            field.performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            onNodeWithText("Keep editing").assertIsFocused()
            capture("closed")
        }

    @Test
    fun minimumWidthLeavesRoomToTypeBesideLargeNumbers() =
        runComposeUiTest {
            val search = DiskSearch().apply { open() }
            val safe = FocusRequester()
            val hit = findDiskMatches(compareDiskText(policy, longer), TextSearchQuery("cacheWindow")).first()
            val matches = DiskMatches(Collections.nCopies(123456, hit)).apply { move(-1) }
            setContent {
                JetaProgTheme(darkTheme = false) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskSearchBar(search, matches, safe, foldedLine = 123456)
                    }
                }
            }
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            val status = onNodeWithText("123456 of 123456 · Editor line\u00A0123456 · Folded", useUnmergedTree = true)
            status.assertIsDisplayed()
            onNodeWithText("Reveal match").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").assertIsDisplayed()
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("location-compact")
            val layouts = mutableListOf<TextLayoutResult>()
            field.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            val layout = layouts.single()
            val queryWidth = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            val available = status.fetchSemanticsNode().boundsInRoot.left - field.fetchSemanticsNode().boundsInRoot.left
            assertTrue(available >= queryWidth, "Available width $available, query width $queryWidth")
        }
}
