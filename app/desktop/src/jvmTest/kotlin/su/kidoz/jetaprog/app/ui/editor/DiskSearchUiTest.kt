package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskSearchUiTest {
    private val source =
        """
        package atlas

        fun connect() {
            val timeout = 3000
            val request = client.fetch(region, cache, headers, timeout = timeout)
            send(request)
        }
        """.trimIndent()
    private val disk = source.replace("3000", "5000").replace("send(request)", "send(request, queue)")

    private fun ComposeUiTest.show(
        dark: Boolean = true,
        local: String = source,
        revision: String = disk,
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/Request.kt", local, revision, false, {}, { error("Unexpected dismiss") })
            }
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts(name)
    }

    private fun ComposeUiTest.field() = onNodeWithContentDescription("Find in both panes")

    @Test
    fun findsBothPanesInRowOrderAndKeepsKeyboardFocus() =
        runComposeUiTest {
            show()
            capture("search-closed")
            onNodeWithText("Find").performClick()
            field().assertIsFocused().performTextInput("timeout")
            onNodeWithText("1 of 6 · Editor").assertIsDisplayed()
            capture("search-dark")
            field().performKeyInput { pressKey(Key.Enter) }
            onNodeWithText("2 of 6 · Disk").assertIsDisplayed()
            field().assertIsFocused().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
            onNodeWithText("1 of 6 · Editor").assertIsDisplayed()
        }

    @Test
    fun shortcutFindsDiskOnlyTextAndEscapeReturnsToKeepEditing() =
        runComposeUiTest {
            show(dark = false)
            onNodeWithText("Keep editing").assertIsFocused().performKeyInput {
                withKeyDown(Key.MetaLeft) { pressKey(Key.F) }
            }
            field().assertIsFocused().performTextInput("QUEUE")
            onNodeWithText("1 of 1 · Disk").assertIsDisplayed()
            capture("search-light")
            field().performKeyInput { pressKey(Key.Escape) }
            field().assertDoesNotExist()
            onNodeWithText("Keep editing").assertIsFocused()
        }

    @Test
    fun reportsNoMatchesWithoutClosingTheComparison() =
        runComposeUiTest {
            show()
            onNodeWithText("Keep editing").performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.F) } }
            field().performTextInput("unavailable")
            onNodeWithText("No matches").assertIsDisplayed()
            field().performKeyInput { pressKey(Key.Enter) }
            field().assertIsFocused()
            capture("search-empty")
        }

    @Test
    fun arrowsAndF3CycleAcrossSidesWithoutChangingF7Navigation() =
        runComposeUiTest {
            show()
            onNodeWithText("Find").performClick()
            field().performTextInput("timeout")
            field().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            onNodeWithText("6 of 6 · Disk").assertIsDisplayed()
            onNodeWithContentDescription("Next match (F3)").performClick()
            onNodeWithText("1 of 6 · Editor").assertIsDisplayed()
            onNodeWithContentDescription("Previous match (Shift+F3)").performClick()
            onNodeWithText("6 of 6 · Disk").assertIsDisplayed()
            onNodeWithContentDescription("Previous match (Shift+F3)").performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            onNodeWithContentDescription("Close find (Esc)").performClick()
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText("Find").performClick()
            onNodeWithText("6 of 6 · Disk").assertDoesNotExist()
        }

    @Test
    fun scrollsHorizontallyToTheSelectedMatchWithoutStealingTextEditingKeys() =
        runComposeUiTest {
            val prefix = "    val request = client.fetch(region, cache, headers, timeout, retries, "
            val line = prefix + "activePolicy)"
            show(local = prefix + "policy)", revision = line)
            onNodeWithText("Wrap lines").performClick()
            onNodeWithText("Find").performClick()
            field().performTextInput("activePolicy")
            onNodeWithText("1 of 1 · Disk").assertIsDisplayed()
            val range =
                onNodeWithContentDescription("Scroll both panes horizontally")
                    .fetchSemanticsNode()
                    .config[SemanticsProperties.HorizontalScrollAxisRange]
            assertTrue(range.value() > 0)
            capture("search-pan")
            val offset = range.value()
            field().performKeyInput { pressKey(Key.MoveHome) }
            assertEquals(offset, range.value())
            field().performTextReplacement("val")
            onNodeWithText("1 of 2 · Editor").assertIsDisplayed()
            assertEquals(0f, range.value())
        }

    @Test
    fun changingWrapKeepsCurrentMatchVisible() =
        runComposeUiTest {
            show()
            onNodeWithText("Find").performClick()
            field().performTextInput("timeout")
            field().performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F3) } }
            onNodeWithText("6 of 6 · Disk").assertIsDisplayed()
            onNodeWithText("Wrap lines").performClick()
            val range =
                onNodeWithContentDescription("Scroll both panes horizontally")
                    .fetchSemanticsNode()
                    .config[SemanticsProperties.HorizontalScrollAxisRange]
            assertTrue(range.value() > 0)
        }

    @Test
    fun findsDistantMatchesAndDropsStaleResultsAfterRevision() =
        runComposeUiTest {
            val common = "val keep = true\n".repeat(1800)
            val diskText = mutableStateOf("updated\n" + common + "val retryLimit = 5")
            setContent {
                JetaProgTheme(darkTheme = false) {
                    DiskComparison("Retry.kt", "old\n" + common + "return", diskText.value, false, {}, {}, {})
                }
            }
            onNodeWithText("Find").performClick()
            field().performTextInput("keep")
            field().performTextReplacement("retryLimit")
            waitUntilExactlyOneExists(hasText("1 of 1 · Disk"), timeoutMillis = 5000)
            val line = onNodeWithText("val retryLimit = 5").assertIsDisplayed().fetchSemanticsNode()
            val code = line.config[SemanticsProperties.Text].single()
            val backgrounds = code.spanStyles.filter { it.item.background != Color.Unspecified }
            for (offset in "val ".length until "val retryLimit".length) {
                val style = backgrounds.single { offset in it.start until it.end }
                assertEquals(TextDecoration.Underline, style.item.textDecoration)
            }
            capture("search-distant")
            runOnIdle { diskText.value = "old\n" + common + "return" }
            waitUntilExactlyOneExists(hasText("No matches"), timeoutMillis = 5000)
            onNodeWithText("1 of 1 · Disk").assertDoesNotExist()
            field().performKeyInput { pressKey(Key.Escape) }
            onNodeWithText("Back").assertIsFocused()
        }

    @Test
    fun preservesMarksAndHighlightsTheSelectedSourceRange() =
        runComposeUiTest {
            show(local = "\tval first = 1  ", revision = "val last = 2")
            onNodeWithText("Show whitespace").performClick()
            onNodeWithText("Find").performClick()
            field().performTextInput("val first")
            onNodeWithText("1 of 1 · Editor").assertIsDisplayed()
            val node = onNodeWithText("→val·first·=·1··").fetchSemanticsNode()
            val code = node.config[SemanticsProperties.Text].single()
            val selection =
                code.spanStyles.single {
                    it.item.textDecoration == TextDecoration.Underline && it.item.background != Color.Unspecified
                }
            assertEquals("val·first", code.text.substring(selection.start, selection.end))
        }

    @Test
    fun revealsTheMatchInsideATallWrappedRow() =
        runComposeUiTest {
            val line = "item, ".repeat(260) + "lastValue"
            show(local = "first", revision = line)
            onNodeWithText("Find").performClick()
            field().performTextInput("lastValue")
            onNodeWithText("1 of 1 · Disk").assertIsDisplayed()
            val layouts = mutableListOf<TextLayoutResult>()
            val node = onNodeWithText(line)
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
            val layout = layouts.single()
            val glyph = layout.getBoundingBox(line.lastIndex)
            val bounds = node.fetchSemanticsNode()
            assertTrue(bounds.positionInRoot.y + glyph.bottom <= bounds.boundsInRoot.bottom + 1f)
        }
}
