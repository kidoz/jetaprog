package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

/** Coordinates are shared only within one strip or tool group. Drops outside it cancel. */
internal class TabDrag<T : Any> {
    val slots = mutableMapOf<T, LayoutCoordinates>()
    var target by mutableStateOf<T?>(null)

    fun hit(point: Offset): T? =
        slots.entries.firstOrNull { (_, slot) -> slot.isAttached && point in slot.boundsInRoot() }?.key
}

@Composable
internal fun <T : Any> Modifier.tabDrop(
    drag: TabDrag<T>,
    id: T,
): Modifier {
    val accent = LocalIntelliJColors.current.accent
    DisposableEffect(drag, id) {
        onDispose { drag.slots.remove(id) }
    }
    return onGloballyPositioned { drag.slots[id] = it }.drawWithContent {
        drawContent()
        if (drag.target == id) {
            drawRect(accent.copy(alpha = 0.12f))
            drawRect(accent, style = Stroke(Dimensions.splitterThickness.dp.toPx() * 2))
        }
    }
}

@Composable
internal fun <T : Any> Modifier.tabDrag(
    drag: TabDrag<T>,
    id: T,
    move: ((T, T) -> Unit)?,
): Modifier {
    if (move == null) return this
    val drop by rememberUpdatedState(move)
    var source by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onGloballyPositioned { source = it }.pointerInput(drag, id) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            var dragging = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!dragging && (pointer.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        pointer.consume()
                        val slot = source?.takeIf { it.isAttached } ?: break
                        val target = drag.hit(slot.localToRoot(pointer.position))?.takeUnless { it == id }
                        drag.target = target
                        if (!pointer.pressed && event.type == PointerEventType.Release &&
                            target != null
                        ) {
                            drop(id, target)
                        }
                    }
                    if (!pointer.pressed) break
                }
            } finally {
                drag.target = null
            }
        }
    }
}
