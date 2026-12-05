package su.kidoz.jetaprog.app

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import su.kidoz.jetaprog.settings.window.WindowBounds
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * One connected display, in the coordinates AWT reports windows in (virtual-screen
 * coordinates, where the primary display starts at the origin).
 */
internal data class ScreenBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
) {
    /** Whether the point ([pointX], [pointY]) lies on the display; its right and bottom edges are outside. */
    fun contains(
        pointX: Int,
        pointY: Int,
    ): Boolean =
        pointX >= x &&
            pointY >= y &&
            pointX.toLong() < x.toLong() + width &&
            pointY.toLong() < y.toLong() + height
}

/** The window attributes that decide what to persist, read together so they describe one moment. */
internal data class WindowObservation(
    val placement: WindowPlacement,
    val isMinimized: Boolean,
    val size: DpSize,
    val position: WindowPosition,
)

/** Bounds of every connected display; empty when they cannot be queried, as on a headless system. */
internal fun currentScreens(): List<ScreenBounds> =
    screensOf {
        GraphicsEnvironment
            .getLocalGraphicsEnvironment()
            .screenDevices
            .map { it.defaultConfiguration.bounds }
    }

/** The displays [query] reports, without the ones that have no area; nothing when the query fails. */
internal fun screensOf(query: () -> List<Rectangle>): List<ScreenBounds> =
    runCatching { query() }
        .getOrDefault(emptyList())
        .filter { it.width > 0 && it.height > 0 }
        .map { ScreenBounds(it.x, it.y, it.width, it.height) }

/**
 * Adapts [saved] to the displays that are connected now.
 *
 * Returns null when the window would not be visible at all, so the caller can fall back to the
 * default placement; a disconnected display is the usual reason. A visible window keeps its
 * position, unless its top-left corner, where the window controls are, is off-screen. It then
 * moves by the least amount that brings that corner onto the display it overlaps most. Its size
 * is capped to that display and raised to at least [minWidth] by [minHeight].
 */
internal fun fitToScreens(
    saved: WindowBounds,
    screens: List<ScreenBounds>,
    minWidth: Int,
    minHeight: Int,
): WindowBounds? {
    val mostOverlapped = screens.map { it to overlap(saved, it) }.maxByOrNull { it.second } ?: return null
    val (screen, overlap) = mostOverlapped
    if (overlap == 0L) {
        return null
    }
    val cornerIsOnScreen = screens.any { it.contains(saved.x, saved.y) }
    return WindowBounds(
        x = if (cornerIsOnScreen) saved.x else saved.x.coerceIn(screen.x, screen.x + screen.width - 1),
        y = if (cornerIsOnScreen) saved.y else saved.y.coerceIn(screen.y, screen.y + screen.height - 1),
        width = saved.width.coerceIn(minWidth, max(minWidth, screen.width)),
        height = saved.height.coerceIn(minHeight, max(minHeight, screen.height)),
        maximized = saved.maximized,
    )
}

/**
 * The floating bounds to remember once the window settles in [observation].
 *
 * Only a floating window reports where it floats: when it is maximized, fullscreen or
 * minimized, its reported size and position describe that other state, so [previous] is kept.
 */
internal fun floatingBoundsAfter(
    previous: WindowBounds?,
    observation: WindowObservation,
): WindowBounds? {
    val position = observation.position
    if (
        observation.placement != WindowPlacement.Floating ||
        observation.isMinimized ||
        position !is WindowPosition.Absolute ||
        !observation.size.isSpecified
    ) {
        return previous
    }
    val size = observation.size
    return WindowBounds(
        x = position.x.value.roundToInt(),
        y = position.y.value.roundToInt(),
        width = size.width.value.roundToInt(),
        height = size.height.value.roundToInt(),
    )
}

/** The record to persist for [observation]: the floating bounds plus whether the window is maximized. */
internal fun restorableBounds(
    floating: WindowBounds?,
    observation: WindowObservation,
): WindowBounds? = floating?.copy(maximized = observation.placement == WindowPlacement.Maximized)

/** What [state] currently says about the window, for the code that decides what to persist. */
internal fun windowObservationOf(state: WindowState): WindowObservation =
    WindowObservation(state.placement, state.isMinimized, state.size, state.position)

/**
 * Remembers the floating bounds across the states the window goes through.
 *
 * Used from one thread only: Compose reports window changes there, and the window is closed there.
 *
 * @param initial The bounds the window opened with, if they were restored.
 */
internal class FloatingBoundsTracker(
    initial: WindowBounds?,
) {
    private var floating: WindowBounds? = initial

    /**
     * Applies [observation] and returns the bounds to persist, or null while the window has not
     * floated yet.
     */
    fun record(observation: WindowObservation): WindowBounds? {
        floating = floatingBoundsAfter(floating, observation)
        return restorableBounds(floating, observation)
    }
}

/**
 * Persists the window's bounds each time it has settled: [settleMillis] after its last change.
 *
 * Changes that follow each other faster are skipped, so the transient sizes and positions of a
 * maximize or fullscreen transition are never recorded.
 *
 * @param tracker Remembers the floating bounds across the states the window goes through.
 * @param settleMillis How long the window must stay unchanged before its bounds are persisted.
 * @param persist Receives the bounds to store.
 */
internal suspend fun Flow<WindowObservation>.persistWhenSettled(
    tracker: FloatingBoundsTracker,
    settleMillis: Long,
    persist: suspend (WindowBounds) -> Unit,
) {
    collectLatest { observation ->
        delay(settleMillis)
        tracker.record(observation)?.let { persist(it) }
    }
}

/** Area shared by [bounds] and [screen], computed in longs so extreme stored values cannot overflow. */
private fun overlap(
    bounds: WindowBounds,
    screen: ScreenBounds,
): Long {
    val left = max(bounds.x.toLong(), screen.x.toLong())
    val right = min(bounds.x.toLong() + bounds.width, screen.x.toLong() + screen.width)
    val top = max(bounds.y.toLong(), screen.y.toLong())
    val bottom = min(bounds.y.toLong() + bounds.height, screen.y.toLong() + screen.height)
    return (right - left).coerceAtLeast(0) * (bottom - top).coerceAtLeast(0)
}
