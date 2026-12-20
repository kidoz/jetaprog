package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import su.kidoz.jetaprog.app.ui.saveUiArtifacts
import su.kidoz.jetaprog.app.ui.theme.JetaProgTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ConfirmationDialogUiTest {
    private val title = "Discard unsaved changes?"
    private val files = (1..36).joinToString("\n") { "/project/src/feature/Editor$it.kt" }
    private val bar = "Confirmation message scrollbar"
    private val hint = "PgUp / PgDn"
    private val actions = mutableListOf<String>()

    private fun ComposeUiTest.open(
        dark: Boolean,
        message: () -> String = { files },
    ) {
        setContent {
            JetaProgTheme(darkTheme = dark) {
                ConfirmationDialog(
                    title = title,
                    message = message(),
                    confirmLabel = "Discard",
                    onConfirm = { actions += "discard" },
                    onDismiss = { actions += "cancel" },
                    onReview = { actions += "review" },
                    alternateLabel = "Save all",
                    onAlternate = { actions += "save" },
                )
            }
        }
        onNodeWithText("Cancel").assertIsFocused()
    }

    private fun ComposeUiTest.capture(name: String) {
        onNode(isRoot() and hasAnyDescendant(hasText(title)), useUnmergedTree = true)
            .saveUiArtifacts("confirmation-$name")
    }

    private fun ComposeUiTest.press(
        button: String,
        key: Key,
    ) {
        onNodeWithText(button).assertIsFocused().performKeyInput { pressKey(key) }
        waitForIdle()
    }

    private fun ComposeUiTest.range() =
        onNodeWithText(files).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    @Test
    fun confirmationPagingShowsAScrollbarOnlyInTheMessageGutter() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            capture("start")
            val text = onNodeWithText(files).fetchSemanticsNode().boundsInWindow
            val track = onNodeWithContentDescription(bar).assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue(track.left > text.right)
            assertEquals(text.top, track.top)
            assertEquals(text.bottom, track.bottom)
            assertTrue(track.bottom < onNodeWithText("Cancel").fetchSemanticsNode().boundsInWindow.top)
            onNodeWithText(hint).assertIsDisplayed()
            onNodeWithContentDescription(
                "Up and Down scroll one line. Page Up and Page Down scroll one page.",
            ).assertIsDisplayed()
            assertEquals(0f, range().value())
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationPagingMovesInBothDirectionsAndPreservesCancel() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = false)
            val axis = range()
            val cancel = onNodeWithText("Cancel")
            val bounds = cancel.fetchSemanticsNode().boundsInWindow
            val height = onNodeWithText(files).fetchSemanticsNode().boundsInWindow.height
            capture("light")
            press("Cancel", Key.PageDown)
            assertTrue(axis.value() > height / 2 && axis.value() < height)
            capture("page")
            press("Cancel", Key.PageUp)
            assertEquals(0f, axis.value())
            press("Cancel", Key.PageUp)
            assertEquals(0f, axis.value())
            repeat(8) { press("Cancel", Key.PageDown) }
            assertEquals(axis.maxValue(), axis.value())
            assertEquals(bounds, cancel.assertIsFocused().fetchSemanticsNode().boundsInWindow)
            assertTrue(actions.isEmpty())
            capture("end")
            press("Cancel", Key.Enter)
            assertEquals(listOf("cancel"), actions)
        }

    @Test
    fun confirmationPagingPreservesReviewDiscardAndSaveFocus() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            press("Cancel", Key.Tab)
            press("Review", Key.PageDown)
            capture("review")
            val first = range().value()
            assertTrue(first > 0f)
            press("Review", Key.Tab)
            press("Discard", Key.PageDown)
            assertTrue(range().value() > first)
            capture("discard")
            press("Discard", Key.Tab)
            press("Save all", Key.PageUp)
            assertEquals(first, range().value())
            capture("save")
            assertTrue(actions.isEmpty())
            press("Save all", Key.Enter)
            assertEquals(listOf("save"), actions)
        }

    @Test
    fun confirmationPagingSharesTheThumbWheelAndKeyboardPosition() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            val axis = range()
            val scrollbar = onNodeWithContentDescription(bar).assertIsDisplayed()
            scrollbar.performMouseInput {
                updatePointerTo(Offset(center.x, center.y / 8))
                press()
                moveTo(center)
                release()
            }
            waitForIdle()
            val dragged = axis.value()
            assertTrue(dragged > 0f && dragged < axis.maxValue())
            capture("drag")
            press("Cancel", Key.PageUp)
            val paged = axis.value()
            assertTrue(paged < dragged)
            val message = onNodeWithText(files)
            message.performMouseInput { moveTo(center) }
            waitForIdle()
            message.performMouseInput { scroll(120f) }
            waitForIdle()
            assertTrue(axis.value() > paged, "Wheel over text must advance from $paged, got ${axis.value()}")
            onNodeWithText("Cancel").assertIsFocused()
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationPagingResetsForNewContentAndHidesForShortMessages() =
        runDesktopComposeUiTest(480, 340) {
            val current = mutableStateOf(files)
            open(dark = false) { current.value }
            press("Cancel", Key.PageDown)
            assertTrue(range().value() > 0f)
            runOnIdle { current.value = "Another project\n$files" }
            val replacement = onNodeWithText(current.value).assertIsDisplayed()
            val axis = replacement.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            assertEquals(0f, axis.value())
            onNodeWithContentDescription(bar).assertIsDisplayed()
            capture("changed")
            runOnIdle { current.value = "Editor.kt contains unsaved changes." }
            onNodeWithText(current.value).assertIsDisplayed()
            onNodeWithContentDescription(bar).assertDoesNotExist()
            onNodeWithText(hint).assertDoesNotExist()
            onNodeWithText("Home / End").assertDoesNotExist()
            capture("short")
            press("Cancel", Key.DirectionUp)
            press("Cancel", Key.DirectionDown)
            press("Cancel", Key.MoveHome)
            press("Cancel", Key.MoveEnd)
            press("Cancel", Key.PageDown)
            onNodeWithText("Cancel").assertIsFocused()
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationJumpEndAndHomeKeepCancelFocused() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            val axis = range()
            val cancel = onNodeWithText("Cancel")
            val bounds = cancel.fetchSemanticsNode().boundsInWindow
            press("Cancel", Key.MoveEnd)
            capture("jump-end")
            assertTrue(axis.maxValue() > 0f)
            assertEquals(axis.maxValue(), axis.value())
            press("Cancel", Key.MoveEnd)
            assertEquals(axis.maxValue(), axis.value())
            press("Cancel", Key.PageUp)
            assertTrue(axis.value() > 0f && axis.value() < axis.maxValue())
            capture("jump-page")
            press("Cancel", Key.MoveHome)
            assertEquals(0f, axis.value())
            press("Cancel", Key.MoveHome)
            assertEquals(0f, axis.value())
            capture("jump-home")
            assertEquals(bounds, cancel.assertIsFocused().fetchSemanticsNode().boundsInWindow)
            assertTrue(actions.isEmpty())
            press("Cancel", Key.Enter)
            assertEquals(listOf("cancel"), actions)
        }

    @Test
    fun confirmationJumpHomeFromDiscardLeavesActionsUntouched() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = false)
            press("Cancel", Key.Tab)
            press("Review", Key.PageDown)
            val axis = range()
            assertTrue(axis.value() > 0f)
            press("Review", Key.Tab)
            press("Discard", Key.MoveHome)
            capture("jump-discard")
            assertEquals(0f, axis.value())
            press("Discard", Key.MoveEnd)
            assertEquals(axis.maxValue(), axis.value())
            capture("jump-last")
            press("Discard", Key.Tab)
            press("Save all", Key.MoveHome)
            assertEquals(0f, axis.value())
            assertTrue(actions.isEmpty())
            press("Save all", Key.Enter)
            assertEquals(listOf("save"), actions)
        }

    @Test
    fun confirmationJumpHintsFitBesideTheTitleInANarrowDialog() =
        runDesktopComposeUiTest(360, 340) {
            open(dark = true)
            capture("jump-narrow")
            val heading = onNodeWithText(title).assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            val paging = onNodeWithText(hint).assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            val jump = onNodeWithText("Home / End").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            assertTrue(jump.left > heading.right && paging.left > heading.right)
            assertTrue(jump.top >= paging.bottom)
            assertTrue(jump.bottom < onNodeWithText(files).fetchSemanticsNode().boundsInWindow.top)
            onNodeWithContentDescription("Home scrolls to the top. End scrolls to the bottom.").assertIsDisplayed()
            press("Cancel", Key.MoveEnd)
            assertEquals(range().maxValue(), range().value())
            onNodeWithText("Cancel").assertIsFocused()
            capture("jump-narrow-end")
            assertTrue(actions.isEmpty())
        }

    private fun ComposeUiTest.lineStep(text: String): Float {
        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(layouts)) }
        val layout = layouts.single()
        assertTrue(layout.lineCount > 1)
        return layout.getLineTop(1) - layout.getLineTop(0)
    }

    @Test
    fun confirmationLineDownMovesExactlyOneRowPerPress() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            val axis = range()
            val step = lineStep(files)
            val cancel = onNodeWithText("Cancel")
            press("Cancel", Key.DirectionDown)
            capture("line-down")
            assertEquals(step, axis.value())
            cancel.assertIsFocused().performKeyInput {
                pressKey(Key.DirectionDown)
                pressKey(Key.DirectionDown)
            }
            waitForIdle()
            assertEquals(3 * step, axis.value())
            capture("line-three")
            press("Cancel", Key.DirectionUp)
            assertEquals(2 * step, axis.value())
            capture("line-up")
            press("Cancel", Key.MoveHome)
            press("Cancel", Key.DirectionUp)
            assertEquals(0f, axis.value())
            assertTrue(actions.isEmpty())
            press("Cancel", Key.Enter)
            assertEquals(listOf("cancel"), actions)
        }

    @Test
    fun confirmationLineUpFromEndPreservesDiscardAndSaveFocus() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = false)
            val axis = range()
            val step = lineStep(files)
            press("Cancel", Key.Tab)
            press("Review", Key.MoveEnd)
            press("Review", Key.Tab)
            press("Discard", Key.DirectionUp)
            capture("line-discard")
            assertEquals(axis.maxValue() - step, axis.value())
            press("Discard", Key.Tab)
            press("Save all", Key.DirectionDown)
            assertEquals(axis.maxValue(), axis.value())
            press("Save all", Key.DirectionDown)
            assertEquals(axis.maxValue(), axis.value())
            capture("line-save")
            assertTrue(actions.isEmpty())
            press("Save all", Key.Enter)
            assertEquals(listOf("save"), actions)
        }

    @Test
    fun confirmationLineScrollFollowsWrappedTextAfterPaging() =
        runDesktopComposeUiTest(360, 340) {
            val path = "/project/" + "services/configuration/".repeat(36) + "Editor.kt"
            open(dark = true) { path }
            val axis = onNodeWithText(path).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val step = lineStep(path)
            press("Cancel", Key.Tab)
            press("Review", Key.PageDown)
            val paged = axis.value()
            assertTrue(paged > step && paged + step < axis.maxValue())
            capture("line-wrapped")
            press("Review", Key.DirectionDown)
            capture("line-wrap-down")
            assertEquals(paged + step, axis.value())
            press("Review", Key.DirectionUp)
            assertEquals(paged, axis.value())
            onNodeWithText("Review").assertIsFocused()
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationLineScrollUsesTheCurrentMessageTypography() =
        runDesktopComposeUiTest(480, 340) {
            setContent {
                JetaProgTheme(darkTheme = false) {
                    val type = MaterialTheme.typography
                    val taller = type.bodyLarge.copy(lineHeight = type.titleLarge.lineHeight)
                    MaterialTheme(typography = type.copy(bodyLarge = taller)) {
                        ConfirmationDialog(
                            title = title,
                            message = files,
                            confirmLabel = "Discard",
                            onConfirm = { actions += "discard" },
                            onDismiss = { actions += "cancel" },
                        )
                    }
                }
            }
            val step = lineStep(files)
            press("Cancel", Key.DirectionDown)
            assertEquals(step, range().value())
            capture("line-tall")
            press("Cancel", Key.DirectionUp)
            assertEquals(0f, range().value())
            onNodeWithText("Cancel").assertIsFocused()
            assertTrue(actions.isEmpty())
        }

    private fun ComposeUiTest.hoverHint(label: String = hint) {
        onNodeWithText(label).performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(500)
        waitForIdle()
    }

    @Test
    fun confirmationHelpWaitsForHoverAndLeavesLayoutAlone() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            val cancel = onNodeWithText("Cancel")
            val bounds = cancel.fetchSemanticsNode().boundsInWindow
            val track = onNodeWithContentDescription(bar).fetchSemanticsNode().boundsInWindow
            val help = onNodeWithText("Up / Down")
            onNodeWithText(hint).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(100)
            help.assertDoesNotExist()
            onNodeWithText(title).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            help.assertDoesNotExist()
            hoverHint()
            capture("help-dark")
            help.assertIsDisplayed()
            onNodeWithText("Page Up / Page Down").assertIsDisplayed()
            for (label in listOf("One line", "One page", "Top / bottom")) {
                onNodeWithText(label).assertIsDisplayed()
            }
            assertEquals(track, onNodeWithContentDescription(bar).fetchSemanticsNode().boundsInWindow)
            assertEquals(bounds, cancel.assertIsFocused().fetchSemanticsNode().boundsInWindow)
            assertEquals(0f, range().value())
            onNodeWithText(files).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            help.assertDoesNotExist()
            capture("help-exit")
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationHelpFromStackedHintsClearsOnNavigation() =
        runDesktopComposeUiTest(360, 340) {
            open(dark = false)
            press("Cancel", Key.Tab)
            press("Review", Key.Tab)
            hoverHint("Home / End")
            capture("help-narrow")
            val help = onNodeWithText("Up / Down").assertIsDisplayed()
            val bottom = onNodeWithText("Top / bottom").assertIsDisplayed().fetchSemanticsNode().boundsInWindow
            val track = onNodeWithContentDescription(bar).fetchSemanticsNode().boundsInWindow
            assertTrue(bottom.bottom < track.bottom && bottom.right < track.left)
            press("Discard", Key.DirectionDown)
            mainClock.advanceTimeBy(500)
            help.assertDoesNotExist()
            assertEquals(lineStep(files), range().value())
            capture("help-scroll")
            press("Discard", Key.Tab)
            onNodeWithText("Save all").assertIsFocused()
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationHelpDismissesWithoutDismissingTheDialog() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = false)
            hoverHint()
            capture("help-light")
            val help = onNodeWithText("Up / Down").assertIsDisplayed()
            press("Cancel", Key.Escape)
            mainClock.advanceTimeBy(500)
            help.assertDoesNotExist()
            assertTrue(actions.isEmpty())
            capture("help-escape")
            onNodeWithText(title).performMouseInput { moveTo(center) }
            waitForIdle()
            hoverHint()
            help.assertIsDisplayed()
            press("Cancel", Key.Tab)
            help.assertDoesNotExist()
            press("Review", Key.Enter)
            assertEquals(listOf("review"), actions)
        }

    @Test
    fun confirmationHelpStaysReadableWhileCrossingToTheTooltip() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            hoverHint()
            val help = onNodeWithText("Up / Down").assertIsDisplayed()
            onNodeWithText(title).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(100)
            help.performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(1000)
            help.assertIsDisplayed()
            capture("help-hover")
            onNodeWithText("Cancel").performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(500)
            help.assertDoesNotExist()
            onNodeWithText("Cancel").assertIsFocused()
            assertTrue(actions.isEmpty())
        }

    @Test
    fun confirmationHelpCancelsPendingHoverAndClearsWhenTheMessageFits() =
        runDesktopComposeUiTest(480, 340) {
            val current = mutableStateOf(files)
            open(dark = true) { current.value }
            onNodeWithText(hint).performMouseInput { moveTo(center) }
            mainClock.advanceTimeBy(100)
            press("Cancel", Key.PageDown)
            mainClock.advanceTimeBy(500)
            val help = onNodeWithText("Up / Down")
            help.assertDoesNotExist()
            assertTrue(range().value() > 0f)
            onNodeWithText(title).performMouseInput { moveTo(center) }
            waitForIdle()
            hoverHint()
            help.assertIsDisplayed()
            runOnIdle { current.value = "Editor.kt contains unsaved changes." }
            mainClock.advanceTimeBy(500)
            onNodeWithText(hint).assertDoesNotExist()
            help.assertDoesNotExist()
            onNodeWithText("Cancel").assertIsFocused()
            assertTrue(actions.isEmpty())
            capture("help-short")
        }

    @Test
    fun confirmationPagingIgnoresModifiedNavigationKeys() =
        runDesktopComposeUiTest(480, 340) {
            open(dark = true)
            press("Cancel", Key.PageDown)
            val initial = range().value()
            assertTrue(initial > 0f)
            val keys = listOf(Key.PageUp, Key.PageDown, Key.MoveHome, Key.MoveEnd, Key.DirectionUp, Key.DirectionDown)
            for (modifier in listOf(Key.CtrlLeft, Key.ShiftLeft, Key.AltLeft, Key.MetaLeft)) {
                for (key in keys) {
                    onNodeWithText("Cancel").performKeyInput {
                        withKeyDown(modifier) { pressKey(key) }
                    }
                    waitForIdle()
                    assertEquals(initial, range().value(), "Unexpected scroll for $modifier + $key")
                }
            }
            onNodeWithText("Cancel").assertIsFocused()
            assertTrue(actions.isEmpty())
        }
}
