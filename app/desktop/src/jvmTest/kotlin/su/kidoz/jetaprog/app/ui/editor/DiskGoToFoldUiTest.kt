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
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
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
class DiskGoToFoldUiTest {
    private val current = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Contains current match")

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("goto-$name")
    }

    private fun ComposeUiTest.go() = onNodeWithContentDescription("Go to folded section")

    private fun ComposeUiTest.show(lower: Boolean = false) {
        val lines =
            List(100) {
                when (it) {
                    2 -> "cacheWindow = 30"
                    97 -> "cacheLimit = 64"
                    else -> "retry.delay.$it = 100"
                }
            }
        val disk = lines.mapIndexed { i, line -> if (i in 15..79) "retry.delay.$i = 200" else line }
        setContent {
            JetaProgTheme(darkTheme = !lower) {
                DiskComparison("Retry.properties", lines.joinToString("\n"), disk.joinToString("\n"), false, {}, {})
            }
        }
        onNodeWithText("Collapse unchanged lines").performClick()
        val list = onNode(hasScrollToIndexAction())
        list.performScrollToIndex(if (lower) 72 else 0)
        onNodeWithText(if (lower) "Show last 5" else "Show first 5").performClick()
        onNodeWithText("Find").performClick()
        val field = onNodeWithContentDescription("Find in both panes")
        field.performTextInput(if (lower) "cacheLimit" else "cacheWindow")
        onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
        if (lower) field.performKeyInput { pressKey(Key.F3) }
        go().assertDoesNotExist()
        onNodeWithText("Reset section").performClick()
        onNode(current).assertIsDisplayed()
        field.performClick()
        list.performScrollToIndex(if (lower) 0 else 72)
        onNode(current).assertDoesNotExist()
        onNodeWithText(if (lower) "Show 12 unchanged lines" else "Show 17 unchanged lines").assertIsDisplayed()
    }

    @Test
    fun returnsToTheUpperSectionWithoutOpeningIt() =
        runComposeUiTest {
            show()
            capture("away")
            go().assertIsDisplayed().performClick()
            onNode(current).assertIsFocused().assertIsDisplayed().assertTextEquals("Show 12 unchanged lines")
            onNodeWithText("1 of 2 · Editor line\u00A03 · Folded").assertIsDisplayed()
            onNodeWithText("cacheWindow = 30").assertDoesNotExist()
            capture("upper")
        }

    @Test
    fun keyboardFindsTheLowerSectionWithoutAdvancingTheDiskMatch() =
        runComposeUiTest {
            show(lower = true)
            val field = onNodeWithContentDescription("Find in both panes")
            field.performClick().performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Reveal match").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            go().assertIsFocused()
            capture("keyboard")
            go().performKeyInput { pressKey(Key.Spacebar) }
            onNode(current).assertIsFocused().assertIsDisplayed().assertTextEquals("Show 17 unchanged lines")
            onNodeWithText("2 of 2 · Disk line\u00A098 · Folded").assertIsDisplayed()
            onNodeWithText("cacheLimit = 64").assertDoesNotExist()
            capture("lower")
        }

    @Test
    fun revealStillOpensTheOriginalMatchAfterLocatingTheFold() =
        runComposeUiTest {
            show(lower = true)
            go().performClick()
            onNodeWithText("Reveal match").performClick()
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            onAllNodesWithText("cacheLimit = 64")[1].assertIsDisplayed()
            go().assertDoesNotExist()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            capture("revealed")
        }

    @Test
    fun repeatedJumpsPreservePartiallyOpenedEdgesAndDoNotStealFocusOnScroll() =
        runComposeUiTest {
            show(lower = true)
            go().performClick()
            onNodeWithText("Show first 5").performClick()
            onNode(current).assertTextEquals("Show 12 unchanged lines")
            val field = onNodeWithContentDescription("Find in both panes")
            val list = onNode(hasScrollToIndexAction())
            field.performClick()
            list.performScrollToIndex(0)
            onNode(current).assertDoesNotExist()
            go().performClick()
            onNode(current).assertIsDisplayed().assertIsFocused().assertTextEquals("Show 12 unchanged lines")
            onNodeWithText("Reset section").assertIsDisplayed()
            onNodeWithText("cacheLimit = 64").assertDoesNotExist()
            capture("partial")
            field.performClick()
            list.performScrollToIndex(0)
            list.performScrollToIndex(77)
            onNode(current).assertIsDisplayed()
            field.assertIsFocused()
        }

    @Test
    fun visibleSectionGetsFocusWithoutMovingTheViewport() =
        runComposeUiTest {
            val text = List(90) { if (it == 37) "cache(key)" else "entry $it" }
            val disk = text.mapIndexed { i, line -> if (i in 32..55) line else "updated $i" }
            setContent {
                JetaProgTheme(darkTheme = true) {
                    DiskComparison("Entries.txt", text.joinToString("\n"), disk.joinToString("\n"), false, {}, {})
                }
            }
            onNodeWithText("Collapse unchanged lines").performClick()
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(30)
            onNodeWithText("Show first 5").performClick()
            onNodeWithText("Find").performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cache")
            onNodeWithText("Reset section").performClick()
            field.performClick()
            list.performScrollToIndex(30)
            val fold = onNode(current).assertIsDisplayed()
            val top = fold.fetchSemanticsNode().boundsInRoot.top
            go().performClick()
            assertEquals(
                top,
                fold
                    .assertIsFocused()
                    .fetchSemanticsNode()
                    .boundsInRoot.top,
            )
            fold.assertTextEquals("Show 18 unchanged lines")
            capture("visible")
            fold.performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            onAllNodesWithText("cache(key)")[0].assertIsDisplayed()
            go().assertDoesNotExist()
            capture("opened")
        }

    @Test
    fun f3FromTheLocatedSectionStillMovesToTheNextResult() =
        runComposeUiTest {
            show()
            go().performClick()
            onNode(current).assertIsFocused().performKeyInput { pressKey(Key.F3) }
            onNodeWithText("2 of 2 · Disk").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            go().assertDoesNotExist()
            capture("next")
        }

    @Test
    fun escapeAfterLocatingTheFoldKeepsItClosed() =
        runComposeUiTest {
            show()
            go().performClick()
            onNode(current).assertIsFocused().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            go().assertDoesNotExist()
            onNode(current).assertDoesNotExist()
            capture("closed")
        }

    @Test
    fun compactSearchKeepsBothActionsUsable() =
        runComposeUiTest {
            val search = DiskSearch().apply { open() }
            val safe = FocusRequester()
            val query = TextSearchQuery("cacheWindow")
            val hits = findDiskMatches(compareDiskText("cacheWindow", "cacheWindow"), query)
            val matches = DiskMatches(hits)
            val original = matches.target
            var located = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskSearchBar(search, matches, safe, foldedLine = 123456) { located = true }
                    }
                }
            }
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            val reveal = onNodeWithText("Reveal match").assertIsDisplayed()
            val locate = go().assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").assertIsDisplayed()
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("goto-compact")
            assertTrue(locate.getUnclippedBoundsInRoot().left >= reveal.getUnclippedBoundsInRoot().right)
            locate.performClick()
            runOnIdle {
                assertTrue(located)
                assertEquals(original, matches.target)
            }
        }
}
