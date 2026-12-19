package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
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
class DiskReturnPositionUiTest {
    private val current = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Contains current match")

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts("return-$name")
    }

    private fun ComposeUiTest.go() = onNodeWithContentDescription("Go to folded section")

    private fun ComposeUiTest.show(
        lower: Boolean = false,
        wide: Boolean = false,
    ) {
        val lines =
            List(100) {
                when (it) {
                    2 -> "cacheWindow = 30"
                    47 -> if (wide) "retry.schedule = " + "100, ".repeat(30) + "250" else "retry.delay.47 = 100"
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
        if (wide) onNodeWithText("Wrap lines").performClick()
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

    private fun ComposeUiTest.back() = onNodeWithContentDescription("Return to previous position")

    @Test
    fun returnsToTheLowerViewportAndConsumesTheJump() =
        runComposeUiTest {
            show()
            back().assertDoesNotExist()
            capture("origin")
            val button = go().getUnclippedBoundsInRoot()
            go().performClick()
            assertEquals(button, go().getUnclippedBoundsInRoot())
            onNode(current).assertIsFocused().assertTextEquals("Show 12 unchanged lines")
            capture("jump")
            back().assertIsDisplayed().performClick()
            onNodeWithText("Show 17 unchanged lines").assertIsDisplayed()
            onNodeWithText("1 of 2 · Editor line\u00A03 · Folded").assertIsDisplayed()
            onNodeWithContentDescription("Find in both panes").assertIsFocused()
            back().assertDoesNotExist()
            onNode(current).assertDoesNotExist()
            capture("back")
        }

    @Test
    fun keyboardReturnRestoresTheUpperFoldAndKeepsTheDiskSelection() =
        runComposeUiTest {
            show(lower = true)
            go().performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performClick().performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Reveal match").assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            go().assertIsFocused().performKeyInput { pressKey(Key.Tab) }
            back().assertIsFocused()
            capture("keyboard")
            back().performKeyInput { pressKey(Key.Spacebar) }
            field.assertIsFocused()
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            onNodeWithText("2 of 2 · Disk line\u00A098 · Folded").assertIsDisplayed()
            onNodeWithText("cacheLimit = 64").assertDoesNotExist()
            capture("upper")
        }

    @Test
    fun restoresTheSameSourceRowAfterOpeningTheDestination() =
        runComposeUiTest {
            show()
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(35)
            val row = onNodeWithText("retry.delay.47 = 100")
            val initial = row.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, initial.height / 2).let { } }
            val top = row.fetchSemanticsNode().boundsInRoot.top
            assertTrue(top < initial.top)
            capture("middle")
            go().performClick()
            onNode(current).performKeyInput { pressKey(Key.Spacebar) }
            onNodeWithText("Hide 12 unchanged lines").assertIsDisplayed()
            back().performClick()
            assertEquals(
                top,
                row
                    .assertIsDisplayed()
                    .fetchSemanticsNode()
                    .boundsInRoot.top,
            )
            capture("remapped")
            list.performScrollToIndex(0)
            onNodeWithText("Hide 12 unchanged lines").assertIsDisplayed()
        }

    @Test
    fun focusingAVisibleFoldDoesNotCreateOrReplaceTheReturnPoint() =
        runComposeUiTest {
            show()
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToIndex(0)
            go().performClick()
            onNode(current).assertIsFocused()
            back().assertDoesNotExist()
            list.performScrollToIndex(72)
            go().performClick()
            go().performClick()
            back().performClick()
            onNodeWithText("Show 17 unchanged lines").assertIsDisplayed()
        }

    @Test
    fun aLaterJumpReplacesTheOriginAndRevealPreservesIt() =
        runComposeUiTest {
            show()
            go().performClick()
            onNode(hasScrollToIndexAction()).performScrollToIndex(35)
            go().performClick()
            onNodeWithText("Reveal match").performClick()
            go().assertDoesNotExist()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            back().assertIsDisplayed()
            capture("reveal")
            back().performClick()
            onNodeWithText("retry.delay.47 = 100").assertIsDisplayed()
            onNodeWithText("retry.delay.47 = 200").assertIsDisplayed()
            back().assertDoesNotExist()
        }

    @Test
    fun newQueryDiscardsTheOrigin() =
        runComposeUiTest {
            show()
            go().performClick()
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextReplacement("cacheLimit")
            back().assertDoesNotExist()
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
        }

    @Test
    fun closingFindDiscardsTheOriginAndLeavesTheFoldClosed() =
        runComposeUiTest {
            show()
            go().performClick()
            back().assertIsDisplayed()
            onNode(current).performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Show 12 unchanged lines").assertIsDisplayed()
            onNodeWithText("Keep editing").assertIsFocused()
            capture("closed")
            onNodeWithText("Find").performClick()
            onNodeWithContentDescription("Find in both panes").performTextInput("cacheWindow")
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            back().assertDoesNotExist()
        }

    @Test
    fun returnRestoresTheHorizontalOffsetOfAnUnwrappedLine() =
        runComposeUiTest {
            show(wide = true)
            onNode(hasScrollToIndexAction()).performScrollToIndex(35)
            onNodeWithContentDescription("Find in both panes").performKeyInput { pressKey(Key.Tab) }
            onNodeWithText("Reveal match").assertIsFocused().performKeyInput { pressKey(Key.MoveEnd) }
            val bar = onNodeWithContentDescription("Scroll both panes horizontally")
            val axis = SemanticsProperties.HorizontalScrollAxisRange
            val offset = bar.fetchSemanticsNode().config[axis].value()
            assertTrue(offset > 0)
            go().performClick()
            bar.assertDoesNotExist()
            back().performClick()
            assertEquals(offset, bar.fetchSemanticsNode().config[axis].value())
            capture("wide")
        }

    @Test
    fun compactSearchKeepsReturnReachable() =
        runComposeUiTest {
            val search = DiskSearch().apply { open() }
            val safe = FocusRequester()
            val query = TextSearchQuery("cacheWindow")
            val hits = findDiskMatches(compareDiskText("cacheWindow", "cacheWindow"), query)
            val matches = DiskMatches(hits)
            val original = matches.target
            var returned = false
            setContent {
                JetaProgTheme(darkTheme = true) {
                    Column(Modifier.width(Dimensions.dialogMinWidth.dp).padding(Spacing.lg.dp)) {
                        DiskSearchBar(search, matches, safe, foldedLine = 123456, onReturn = { returned = true }) {}
                    }
                }
            }
            val field = onNodeWithContentDescription("Find in both panes")
            field.performTextInput("cacheWindow")
            val reveal = onNodeWithText("Reveal match").assertIsDisplayed()
            val locate = go().assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").assertIsDisplayed()
            onNode(isRoot(), useUnmergedTree = true).saveUiArtifacts("return-compact")
            assertTrue(locate.getUnclippedBoundsInRoot().left >= reveal.getUnclippedBoundsInRoot().right)
            back().assertIsDisplayed().performClick()
            runOnIdle {
                assertTrue(returned)
                assertEquals(original, matches.target)
            }
        }
}
