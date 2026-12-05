package su.kidoz.jetaprog.editor.state

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The placements follow IntelliJ IDEA's scroll types. Lines are 20px and the viewport 600px, so
 * it shows thirty lines and a third of it is ten.
 */
class CaretScrollTest {
    private val lineHeight = 20
    private val viewportHeight = 600

    /** The viewport starts at [viewportTop] and the caret sits on (0-based) [line]. */
    private fun offset(
        scroll: CaretScroll,
        line: Int,
        viewportTop: Int,
        height: Int = viewportHeight,
    ): Int =
        caretScrollOffset(
            scroll = scroll,
            lineTop = line * lineHeight,
            lineHeight = lineHeight,
            viewportTop = viewportTop,
            viewportHeight = height,
        )

    @Test
    fun aJumpKeepsAThirdOfTheViewportAboveItsLine() {
        assertEquals(1800, offset(CaretScroll.Center, line = 100, viewportTop = 0))
        // Already on screen near the bottom: a jump still moves it.
        assertEquals(1800, offset(CaretScroll.Center, line = 100, viewportTop = 1500))
    }

    @Test
    fun aJumpStopsAtTheStartOfTheDocument() {
        assertEquals(0, offset(CaretScroll.Center, line = 2, viewportTop = 500))
    }

    @Test
    fun aViewportTooShortForTheLineAboveGetsTheRealMiddle() {
        // Two and a half lines: a third is less than the line the caret keeps above it.
        assertEquals(985, offset(CaretScroll.Center, line = 50, viewportTop = 0, height = 50))
        // Five lines leave room for the usual third.
        assertEquals(967, offset(CaretScroll.Center, line = 50, viewportTop = 0, height = 100))
    }

    @Test
    fun aStepDownLeavesATargetOnScreenAboveTheThirdLine() {
        // Lines 50 to 79 are on screen; line 55 sits above the third one.
        assertEquals(1000, offset(CaretScroll.Forward, line = 55, viewportTop = 1000))
    }

    @Test
    fun aStepDownMovesATargetBelowTheThirdLineUpToIt() {
        assertEquals(1200, offset(CaretScroll.Forward, line = 70, viewportTop = 1000))
    }

    @Test
    fun aStepDownPlacesAnOffScreenTargetAThirdDown() {
        assertEquals(1600, offset(CaretScroll.Forward, line = 90, viewportTop = 1000))
        // Wrapping around to one above the viewport goes there as well.
        assertEquals(0, offset(CaretScroll.Forward, line = 10, viewportTop = 1000))
    }

    @Test
    fun aStepCountsAFirstLineWithoutTheLineAboveItAsOffScreen() {
        // Line 50 is the first one on screen, so nothing of the line above it shows.
        assertEquals(800, offset(CaretScroll.Forward, line = 50, viewportTop = 1000))
    }

    @Test
    fun aStepUpLeavesATargetOnScreenBelowTheThirdLine() {
        // Lines 50 to 79 are on screen; line 75 sits below the third one, with line 76.
        assertEquals(1000, offset(CaretScroll.Backward, line = 75, viewportTop = 1000))
    }

    @Test
    fun aStepUpMovesATargetAboveTheThirdLineDownToIt() {
        assertEquals(820, offset(CaretScroll.Backward, line = 51, viewportTop = 1000))
    }

    @Test
    fun aStepUpPlacesAnOffScreenTargetAThirdDown() {
        assertEquals(0, offset(CaretScroll.Backward, line = 10, viewportTop = 1000))
    }

    @Test
    fun aStepCountsALastLineWithoutTheLineBelowItAsOffScreen() {
        // Line 79 is the last one on screen, so nothing of the line below it shows.
        assertEquals(1380, offset(CaretScroll.Backward, line = 79, viewportTop = 1000))
    }

    @Test
    fun aKeptCaretLeavesTheViewportWhereItIs() {
        assertEquals(1000, offset(CaretScroll.Keep, line = 60, viewportTop = 1000))
        assertEquals(1000, offset(CaretScroll.Keep, line = 51, viewportTop = 1000))
        assertEquals(1000, offset(CaretScroll.Keep, line = 78, viewportTop = 1000))
    }

    @Test
    fun aKeptCaretBelowTheViewportKeepsALineBelowIt() {
        // The viewport ends with line 91, right under the caret on line 90.
        assertEquals(1240, offset(CaretScroll.Keep, line = 90, viewportTop = 1000))
    }

    @Test
    fun aKeptCaretAboveTheViewportKeepsALineAboveIt() {
        // The viewport starts with line 9, right over the caret on line 10.
        assertEquals(180, offset(CaretScroll.Keep, line = 10, viewportTop = 1000))
    }

    @Test
    fun aKeptCaretOnTheEdgeLineTakesItsContextLineWithIt() {
        // Line 50 shows alone at the top: one more line is uncovered above it.
        assertEquals(980, offset(CaretScroll.Keep, line = 50, viewportTop = 1000))
        // The viewport ends inside line 79, so the line below line 78 does not show: one more is.
        assertEquals(1000, offset(CaretScroll.Keep, line = 78, viewportTop = 990))
    }

    @Test
    fun aViewportTooShortForTheContextLinesPlacesAKeptCaretLikeAJump() {
        assertEquals(990, offset(CaretScroll.Keep, line = 50, viewportTop = 0, height = 40))
    }
}
