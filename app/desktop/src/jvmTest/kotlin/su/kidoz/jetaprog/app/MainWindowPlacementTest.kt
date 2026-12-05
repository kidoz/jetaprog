package su.kidoz.jetaprog.app

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import su.kidoz.jetaprog.settings.window.WindowBounds
import java.awt.HeadlessException
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MainWindowPlacementTest {
    private val laptop = ScreenBounds(x = 0, y = 0, width = 1512, height = 982)
    private val monitorOnTheLeft = ScreenBounds(x = -1920, y = -200, width = 1920, height = 1080)
    private val displays = listOf(laptop, monitorOnTheLeft)

    // Fitting stored bounds to the connected displays

    @Test
    fun aVisibleWindowKeepsItsBounds() {
        val saved = WindowBounds(x = 100, y = 60, width = 1200, height = 800)

        assertEquals(saved, fitToScreens(saved, displays, MIN_WIDTH, MIN_HEIGHT))
    }

    @Test
    fun aWindowOnADisconnectedDisplayFallsBackToTheDefaultPlacement() {
        val saved = WindowBounds(x = 3000, y = 200, width = 1200, height = 800)

        assertNull(fitToScreens(saved, listOf(laptop), MIN_WIDTH, MIN_HEIGHT))
    }

    @Test
    fun nothingIsRestoredWithoutADisplay() {
        assertNull(fitToScreens(WindowBounds(0, 0, 1200, 800), emptyList(), MIN_WIDTH, MIN_HEIGHT))
    }

    @Test
    fun aWindowLargerThanItsDisplayIsShrunkToFit() {
        val saved = WindowBounds(x = -1800, y = -100, width = 3800, height = 2100)

        val fitted = fitToScreens(saved, displays, MIN_WIDTH, MIN_HEIGHT)

        // It overlaps the left monitor the most, so that monitor's size is the cap.
        assertEquals(WindowBounds(x = -1800, y = -100, width = 1920, height = 1080), fitted)
    }

    @Test
    fun aWindowSmallerThanTheMinimumIsRaisedToIt() {
        val saved = WindowBounds(x = 200, y = 100, width = 10, height = 10)

        assertEquals(
            WindowBounds(x = 200, y = 100, width = MIN_WIDTH, height = MIN_HEIGHT),
            fitToScreens(saved, listOf(laptop), MIN_WIDTH, MIN_HEIGHT),
        )
    }

    @Test
    fun aWindowWhoseCornerIsOffScreenIsMovedByTheLeastAmount() {
        // Hangs over the left and top edges, hiding the controls in its title bar.
        val saved = WindowBounds(x = -300, y = -50, width = 1200, height = 800)

        assertEquals(
            WindowBounds(x = 0, y = 0, width = 1200, height = 800),
            fitToScreens(saved, listOf(laptop), MIN_WIDTH, MIN_HEIGHT),
        )
    }

    @Test
    fun aWindowOnASecondaryDisplayKeepsItsNegativeCoordinates() {
        val saved = WindowBounds(x = -1500, y = 100, width = 1200, height = 800)

        assertEquals(saved, fitToScreens(saved, displays, MIN_WIDTH, MIN_HEIGHT))
    }

    @Test
    fun theMaximizedFlagIsKept() {
        val saved = WindowBounds(x = 100, y = 60, width = 1200, height = 800, maximized = true)

        assertTrue(fitToScreens(saved, displays, MIN_WIDTH, MIN_HEIGHT)?.maximized == true)
    }

    @Test
    fun extremeStoredValuesAreRejectedWithoutOverflowing() {
        val saved = WindowBounds(x = Int.MAX_VALUE - 10, y = 0, width = 100, height = 100)

        assertNull(fitToScreens(saved, displays, MIN_WIDTH, MIN_HEIGHT))
    }

    @Test
    fun displaysWithoutAnAreaAreIgnored() {
        val bounds =
            screensOf {
                listOf(
                    Rectangle(0, 0, 1512, 982),
                    Rectangle(0, 0, 0, 0),
                    Rectangle(-1920, -100, 1920, 1080),
                )
            }

        assertEquals(
            listOf(ScreenBounds(0, 0, 1512, 982), ScreenBounds(-1920, -100, 1920, 1080)),
            bounds,
        )
    }

    @Test
    fun displaysThatCannotBeQueriedYieldNothing() {
        assertEquals(emptyList(), screensOf { throw HeadlessException() })
    }

    @Test
    fun aDisplayContainsPointsUpToButExcludingItsEdges() {
        assertTrue(laptop.contains(0, 0))
        assertTrue(laptop.contains(1511, 981))
        assertFalse(laptop.contains(1512, 500))
        assertFalse(laptop.contains(500, 982))
    }

    // Reading the live window

    @Test
    fun theWindowStateIsReadAsOneObservation() {
        val state =
            WindowState(
                placement = WindowPlacement.Maximized,
                isMinimized = true,
                position = WindowPosition.Absolute(10.dp, 20.dp),
                size = DpSize(800.dp, 600.dp),
            )

        val observation = windowObservationOf(state)

        assertEquals(WindowPlacement.Maximized, observation.placement)
        assertTrue(observation.isMinimized)
        assertEquals(DpSize(800.dp, 600.dp), observation.size)
        assertEquals(WindowPosition.Absolute(10.dp, 20.dp), observation.position)
    }

    @Test
    fun aFloatingWindowReportsItsBounds() {
        val moved = floating(x = 120, y = 48, width = 1024, height = 700)

        assertEquals(WindowBounds(120, 48, 1024, 700), recorded(previous = null, moved))
    }

    @Test
    fun aMaximizedWindowKeepsTheFloatingBoundsAndIsRecordedAsMaximized() {
        assertEquals(floatingBounds.copy(maximized = true), recorded(floatingBounds, maximized))
    }

    @Test
    fun aMinimizedMaximizedWindowStillRestoresMaximized() {
        val minimized = maximized.copy(isMinimized = true)

        assertEquals(floatingBounds.copy(maximized = true), recorded(floatingBounds, minimized))
    }

    @Test
    fun aMinimizedFloatingWindowKeepsTheFloatingBounds() {
        val minimized = floating(x = 0, y = 900, width = 160, height = 40).copy(isMinimized = true)

        assertEquals(floatingBounds, recorded(floatingBounds, minimized))
    }

    @Test
    fun aFullscreenWindowIsNotRestoredFullscreen() {
        val fullscreen =
            observation(WindowPlacement.Fullscreen, isMinimized = false, x = 0, y = 0, width = 1512, height = 982)

        assertEquals(floatingBounds, recorded(floatingBounds, fullscreen))
    }

    @Test
    fun nothingIsRecordedBeforeTheWindowHasFloated() {
        assertNull(recorded(previous = null, maximized))
    }

    @Test
    fun aWindowThatIsNotPositionedYetHasNoBounds() {
        val unpositioned =
            floating(x = 10, y = 10, width = 0, height = 0).copy(position = WindowPosition.PlatformDefault)
        val unsized = floating(x = 10, y = 10, width = 0, height = 0).copy(size = DpSize.Unspecified)

        assertNull(floatingBoundsAfter(previous = null, unpositioned))
        assertNull(floatingBoundsAfter(previous = null, unsized))
    }

    // Persisting

    @Test
    fun boundsArePersistedOnlyOnceTheWindowSettles() =
        runTest {
            val observations = Channel<WindowObservation>(Channel.UNLIMITED)
            val persisted = mutableListOf<WindowBounds>()
            val tracker = FloatingBoundsTracker(initial = null)
            val recording = launch { recordSettled(observations, tracker, persisted) }
            runCurrent()

            // Two changes inside the settle time: only the last one is ever persisted.
            observations.send(floating(x = 0, y = 0, width = 800, height = 600))
            runCurrent()
            observations.send(floating(x = 10, y = 20, width = 900, height = 700))
            advanceTimeBy(SETTLE_MILLIS - 1)
            assertEquals(emptyList(), persisted)

            advanceUntilIdle()
            assertEquals(listOf(WindowBounds(10, 20, 900, 700)), persisted)

            observations.send(maximized)
            advanceUntilIdle()
            assertEquals(
                listOf(WindowBounds(10, 20, 900, 700), WindowBounds(10, 20, 900, 700, maximized = true)),
                persisted,
            )
            recording.cancel()
        }

    @Test
    fun closingRightAfterAMaximizeStillRecordsIt() =
        runTest {
            val observations = Channel<WindowObservation>(Channel.UNLIMITED)
            val persisted = mutableListOf<WindowBounds>()
            val tracker = FloatingBoundsTracker(initial = floatingBounds)
            val recording = launch { recordSettled(observations, tracker, persisted) }
            runCurrent()

            observations.send(maximized)
            runCurrent()
            recording.cancel()
            assertEquals(emptyList(), persisted)

            // Closing the window cancels the settled write, so it records the final state itself.
            assertEquals(floatingBounds.copy(maximized = true), tracker.record(maximized))
        }

    private suspend fun recordSettled(
        observations: Channel<WindowObservation>,
        tracker: FloatingBoundsTracker,
        persisted: MutableList<WindowBounds>,
    ) {
        observations.receiveAsFlow().persistWhenSettled(tracker, SETTLE_MILLIS) { persisted += it }
    }

    private val floatingBounds = WindowBounds(x = 120, y = 48, width = 1024, height = 700)

    private val maximized: WindowObservation
        get() = observation(WindowPlacement.Maximized, isMinimized = false, x = 0, y = 25, width = 1512, height = 957)

    /** What would be persisted once [observation] settles, given the floating bounds known before. */
    private fun recorded(
        previous: WindowBounds?,
        observation: WindowObservation,
    ): WindowBounds? = FloatingBoundsTracker(previous).record(observation)

    private fun floating(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): WindowObservation = observation(WindowPlacement.Floating, isMinimized = false, x, y, width, height)

    private fun observation(
        placement: WindowPlacement,
        isMinimized: Boolean,
        x: Int,
        y: Int,
        width: Int,
        height: Int,
    ): WindowObservation =
        WindowObservation(
            placement = placement,
            isMinimized = isMinimized,
            size = DpSize(width.dp, height.dp),
            position = WindowPosition.Absolute(x.dp, y.dp),
        )

    private companion object {
        const val MIN_WIDTH = 640
        const val MIN_HEIGHT = 420
        const val SETTLE_MILLIS = 1_000L
    }
}
