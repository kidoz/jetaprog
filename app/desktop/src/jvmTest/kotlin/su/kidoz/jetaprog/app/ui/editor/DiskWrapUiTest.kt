package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class DiskWrapUiTest {
    private val left = "    val request = client.fetch(region, cache, headers, timeout = 3000, retries = 3)"
    private val right = left.replace("3000", "5000").replace("= 3)", "= 5)")
    private val source = "package atlas\n\nfun load() {\n$left\n    trace(request)\n    send(request)\n}"
    private val revision = source.replace(left, right).replace("send(request)", "send(request, queue)")

    private fun ComposeUiTest.show(
        dark: Boolean = true,
        local: String = source,
        disk: String = revision,
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                DiskComparison("/atlas/src/Request.kt", local, disk, false, {}, {})
            }
        }
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText("On disk")), useUnmergedTree = true)
            .saveUiArtifacts(name)
    }

    private fun ComposeUiTest.x(text: String) = onNodeWithText(text).getUnclippedBoundsInRoot().left

    @Test
    fun wrapIsOnByDefaultAndCanBeRestored() =
        runComposeUiTest {
            show()
            val original = onNodeWithText(left).fetchSemanticsNode().boundsInRoot
            capture("wrap-default")
            val wrap = onNodeWithText("Wrap lines").assertIsOn()
            wrap.performClick().assertIsOff()
            assertTrue(onNodeWithText(left).fetchSemanticsNode().boundsInRoot.height < original.height)
            onNodeWithContentDescription("Scroll both panes horizontally").assertIsDisplayed()
            capture("wrap-off")
            wrap.performClick().assertIsOn()
            onNodeWithContentDescription("Scroll both panes horizontally").assertDoesNotExist()
            assertEquals(original.height, onNodeWithText(left).fetchSemanticsNode().boundsInRoot.height)
        }

    @Test
    fun keyboardPansBothSidesEquallyWithPinnedLineNumbers() =
        runComposeUiTest {
            show()
            onNodeWithText("Wrap lines").performClick()
            val startLeft = x(left)
            val startRight = x(right)
            val numbers = onAllNodesWithText("4").fetchSemanticsNodes().map { it.boundsInRoot }
            onNodeWithText("Wrap lines").performKeyInput { pressKey(Key.MoveEnd) }
            assertTrue(x(left) < startLeft)
            assertEquals(startLeft - x(left), startRight - x(right))
            assertEquals(numbers, onAllNodesWithText("4").fetchSemanticsNodes().map { it.boundsInRoot })
            capture("wrap-end")
            onNodeWithText("Wrap lines").assertIsFocused().performKeyInput { pressKey(Key.MoveHome) }
            assertEquals(startLeft, x(left))
            assertEquals(startRight, x(right))
        }

    @Test
    fun shortTextHasNoScrollbarAndKeepsSafeFocus() =
        runComposeUiTest {
            show(local = "old", disk = "new")
            onNodeWithText("Keep editing").assertIsFocused()
            onNodeWithText("Wrap lines").performClick().assertIsOff()
            onNodeWithContentDescription("Scroll both panes horizontally").assertDoesNotExist()
        }

    private fun ComposeUiTest.scrollRange() =
        onNodeWithContentDescription("Scroll both panes horizontally")
            .fetchSemanticsNode()
            .config[SemanticsProperties.HorizontalScrollAxisRange]

    @Test
    fun navigationRevealsShortChangesAndReturnsToDistantInlineEdits() =
        runComposeUiTest {
            show(dark = false)
            val toggle = onNodeWithText("Wrap lines").performClick()
            toggle.performKeyInput { pressKey(Key.MoveEnd) }
            assertTrue(scrollRange().value() > 0)
            toggle.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 2 of 2").assertIsDisplayed()
            assertEquals(0f, scrollRange().value())
            onNodeWithText("    send(request, queue)").assertIsDisplayed()
            capture("wrap-next")
            toggle.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.F7) } }
            onNodeWithText("Difference 1 of 2").assertIsDisplayed()
            assertTrue(scrollRange().value() > 0)
            toggle.assertIsFocused()
        }

    @Test
    fun draggingTheThumbPansUnequalLinesAndKeepsLineEndingsPinned() =
        runComposeUiTest {
            val wider = right.replace("retries", "retriesAfterTimeout")
            show(dark = false, disk = revision.replace(right, wider).replace("$wider\n", "$wider\r\n"))
            onNodeWithText("Wrap lines").performClick()
            onNodeWithText("Show whitespace").performClick()
            val old = left.replace(' ', '·')
            val new = wider.replace(' ', '·')
            val startLeft = x(old)
            val startRight = x(new)
            val ending = x("CRLF")
            val bar = onNodeWithContentDescription("Scroll both panes horizontally")
            bar.performMouseInput {
                updatePointerTo(Offset(width * 0.1f, center.y))
                press()
                moveTo(Offset(width * 0.35f, center.y))
                release()
            }
            waitForIdle()
            assertTrue(scrollRange().value() > 0)
            assertEquals(startLeft - x(old), startRight - x(new))
            assertEquals(ending, x("CRLF"))
            capture("wrap-marks")
            onNodeWithText("Show whitespace").performClick()
            assertEquals(0f, scrollRange().value())
            onNodeWithText("Wrap lines").performClick()
            onNodeWithContentDescription("Scroll both panes horizontally").assertDoesNotExist()
        }

    @Test
    fun changingRevisionClearsOldRangeAndRestoresWrapOnReopen() =
        runComposeUiTest {
            val open = mutableStateOf(true)
            val text = mutableStateOf(source)
            setContent {
                JetaProgTheme(darkTheme = true) {
                    if (open.value) DiskComparison("Retry.kt", text.value, "new", false, {}, {})
                }
            }
            val wrap = onNodeWithText("Wrap lines").performClick()
            wrap.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) } }
            assertTrue(scrollRange().value() > 0)
            runOnIdle { text.value = "short" }
            wrap.assertIsOff()
            onNodeWithContentDescription("Scroll both panes horizontally").assertDoesNotExist()
            onNodeWithText("short").assertIsDisplayed()
            runOnIdle { open.value = false }
            wrap.assertDoesNotExist()
            runOnIdle { open.value = true }
            wrap.assertIsOn()
        }

    @Test
    fun jumpingToAnotherPageMeasuresItsOwnRange() =
        runComposeUiTest {
            val middle = List(80) { "val row$it = $it" }.joinToString("\n")
            show(local = "$left\n$middle\nold", disk = "$right\n$middle\nnew")
            val wrap = onNodeWithText("Wrap lines").performClick()
            wrap.performKeyInput { pressKey(Key.MoveEnd) }
            assertTrue(scrollRange().value() > 0)
            wrap.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("new").assertIsDisplayed()
            onNodeWithContentDescription("Scroll both panes horizontally").assertDoesNotExist()
            wrap.performKeyInput { pressKey(Key.F7) }
            onNodeWithText("Difference 1 of 2").assertIsDisplayed()
            assertTrue(scrollRange().value() > 0)
        }

    @Test
    fun horizontalWheelOverEitherPaneMovesTheSharedViewport() =
        runComposeUiTest {
            show()
            onNodeWithText("Wrap lines").performClick()
            val old = x(left)
            val new = x(right)
            onNodeWithText(right).performMouseInput {
                updatePointerTo(center)
                scroll(3f, ScrollWheel.Horizontal)
            }
            waitForIdle()
            assertTrue(scrollRange().value() > 0)
            assertEquals(old - x(left), new - x(right))
            onNodeWithText(left).performMouseInput {
                updatePointerTo(center)
                scroll(-5f, ScrollWheel.Horizontal)
            }
            waitForIdle()
            assertEquals(0f, scrollRange().value())
        }
}
