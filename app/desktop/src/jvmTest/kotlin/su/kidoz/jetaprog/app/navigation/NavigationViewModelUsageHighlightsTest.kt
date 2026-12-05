package su.kidoz.jetaprog.app.navigation

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.app.ui.navigation.NavigationEffect
import su.kidoz.jetaprog.app.ui.navigation.NavigationIntent
import su.kidoz.jetaprog.app.ui.navigation.NavigationViewModel
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.editor.navigation.NavigationService
import su.kidoz.jetaprog.editor.navigation.UsageHighlight
import su.kidoz.jetaprog.editor.navigation.UsageKind
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Highlight Usages in File had a shortcut but highlighted nothing, and F3 / Shift+F3 had
 * no usages to step through.
 */
class NavigationViewModelUsageHighlightsTest {
    private val navigationService = mockk<NavigationService>()
    private val file = "/w/Greeter.kt"
    private val caret = TextPosition(1, 1)

    private fun usage(
        line: Int,
        start: Int,
        end: Int,
    ) = UsageHighlight(
        startLine = line,
        startColumn = start,
        endLine = line,
        endColumn = end,
        kind = UsageKind.READ,
    )

    private val usages = listOf(usage(0, 4, 5), usage(2, 8, 9), usage(4, 7, 8))

    private suspend fun highlightedViewModel(): NavigationViewModel {
        coEvery { navigationService.getUsageHighlights(file, caret) } returns usages
        return NavigationViewModel(navigationService).also { it.highlight() }
    }

    /** Ctrl+Shift+F7 with the caret at [caret]. */
    private suspend fun NavigationViewModel.highlight() {
        processIntent(
            NavigationIntent.HighlightUsages(filePath = file, line = caret.line, column = caret.column),
        )
    }

    /** F3 (or Shift+F3 with [forward] off) with the caret at [caret]. */
    private suspend fun NavigationViewModel.step(
        forward: Boolean,
        caret: TextPosition,
    ) {
        processIntent(
            NavigationIntent.StepHighlightedUsage(
                forward = forward,
                caretLine = caret.line,
                caretColumn = caret.column,
            ),
        )
    }

    @Test
    fun usagesAreHighlightedInDocumentOrderAndNothingIsSteppedToYet() =
        runTest {
            coEvery { navigationService.getUsageHighlights(file, caret) } returns usages.reversed()
            val viewModel = NavigationViewModel(navigationService)

            viewModel.highlight()

            val state = viewModel.state.value
            assertEquals(usages, state.usageHighlights)
            assertEquals(file, state.usageHighlightsFile)
            assertEquals(-1, state.currentUsageHighlightIndex)
        }

    @Test
    fun noUsagesAreReportedAndReplaceWhatWasHighlighted() =
        runTest {
            val viewModel = highlightedViewModel()
            coEvery { navigationService.getUsageHighlights(file, TextPosition(9, 0)) } returns emptyList()

            viewModel.processIntent(NavigationIntent.HighlightUsages(file, 9, 0))

            val notification = viewModel.effects.first() as NavigationEffect.ShowNotification
            assertEquals("No usages found", notification.message)
            assertEquals(emptyList(), viewModel.state.value.usageHighlights)
            assertEquals(null, viewModel.state.value.usageHighlightsFile)
        }

    @Test
    fun steppingForwardTakesTheUsageAfterTheCaretAndWrapsAround() =
        runTest {
            val viewModel = highlightedViewModel()

            viewModel.step(forward = true, caret = TextPosition(0, 0))
            assertEquals(0, viewModel.state.value.currentUsageHighlightIndex)

            // The caret sits at the end of the usage selected last; the one after it follows.
            viewModel.step(forward = true, caret = TextPosition(0, 5))
            assertEquals(1, viewModel.state.value.currentUsageHighlightIndex)

            viewModel.step(forward = true, caret = TextPosition(2, 9))
            assertEquals(2, viewModel.state.value.currentUsageHighlightIndex)

            // Past the last usage, stepping wraps around to the first.
            viewModel.step(forward = true, caret = TextPosition(4, 8))
            assertEquals(0, viewModel.state.value.currentUsageHighlightIndex)
        }

    @Test
    fun steppingBackTakesTheUsageBeforeTheCaretAndWrapsAround() =
        runTest {
            val viewModel = highlightedViewModel()

            // Stepped forward onto the second usage, so the caret is at its end: stepping back
            // returns to the first, not to the one the caret still touches.
            viewModel.step(forward = false, caret = TextPosition(2, 9))
            assertEquals(0, viewModel.state.value.currentUsageHighlightIndex)

            // Before the first usage there is none behind the caret: the last one wraps around.
            viewModel.step(forward = false, caret = TextPosition(0, 2))
            assertEquals(2, viewModel.state.value.currentUsageHighlightIndex)
        }

    @Test
    fun aStepThatLandsOnTheSameUsageAgainSelectsItOnceMore() =
        runTest {
            coEvery { navigationService.getUsageHighlights(file, caret) } returns listOf(usages.first())
            val viewModel = NavigationViewModel(navigationService)
            viewModel.highlight()
            val firstStep = TextPosition(0, 0)

            viewModel.step(forward = true, caret = firstStep)
            assertEquals(0, viewModel.state.value.currentUsageHighlightIndex)
            assertEquals(1, viewModel.state.value.usageHighlightStepVersion)

            // The user clicked elsewhere meanwhile; F3 brings the caret back although the
            // index it lands on is the same.
            viewModel.step(forward = true, caret = firstStep)
            assertEquals(0, viewModel.state.value.currentUsageHighlightIndex)
            assertEquals(2, viewModel.state.value.usageHighlightStepVersion)
        }

    @Test
    fun clearingDropsTheUsagesAndSteppingThenDoesNothing() =
        runTest {
            val viewModel = highlightedViewModel()

            viewModel.processIntent(NavigationIntent.ClearUsageHighlights)

            assertEquals(emptyList(), viewModel.state.value.usageHighlights)
            assertEquals(null, viewModel.state.value.usageHighlightsFile)

            viewModel.step(forward = true, caret = TextPosition(0, 0))
            assertEquals(-1, viewModel.state.value.currentUsageHighlightIndex)
            assertEquals(0, viewModel.state.value.usageHighlightStepVersion)
        }
}
