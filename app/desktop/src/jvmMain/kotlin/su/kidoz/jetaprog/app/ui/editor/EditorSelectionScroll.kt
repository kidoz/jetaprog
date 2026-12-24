package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Observe the drag outside the scroll container so the pointer stays in viewport coordinates.
 * BasicTextField owns the gesture and its anchor, but a stationary mouse sends no more moves.
 */
@Composable
internal fun Modifier.selectionAutoScroll(
    scroll: ScrollState,
    lineHeight: Float,
    focusGeneration: Int,
    extendSelection: (Offset) -> Unit,
): Modifier {
    val extend by rememberUpdatedState(extendSelection)
    return pointerInput(scroll, lineHeight, focusGeneration) {
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(pass = PointerEventPass.Initial)
                if (down.type != PointerType.Mouse || !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                var pointer = down.position
                var scrolling: Job? = null
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed || !event.buttons.isPrimaryPressed) break
                        if (change.position == pointer) continue
                        pointer = change.position
                        if (pointer.y > 0 && pointer.y < size.height - 1) {
                            scrolling?.cancel()
                            scrolling = null
                        } else if (scrolling?.isActive != true) {
                            scrolling = launch { scroll.followDrag(lineHeight, { pointer }) { extend(it) } }
                        }
                    }
                } finally {
                    scrolling?.cancel()
                }
            }
        }
    }
}

private suspend fun ScrollState.followDrag(
    lineHeight: Float,
    pointer: () -> Offset,
    extend: (Offset) -> Unit,
) {
    scroll(MutatePriority.UserInput) {
        while (true) {
            delay(60)
            val position = pointer()
            val bottom = (viewportSize - 1).coerceAtLeast(0).toFloat()
            val edge = position.y.coerceIn(0f, bottom)
            // One line per tick near the edge. Drag farther away to cover long distances.
            val rows = 1 + (abs(position.y - edge) / lineHeight).toInt()
            val step = rows.coerceAtMost(4) * lineHeight
            if (scrollBy(if (position.y <= 0) -step else step) == 0f) break
            extend(Offset(position.x, edge))
        }
    }
}
