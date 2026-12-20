package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ListDragScroll
import su.kidoz.jetaprog.app.ui.components.dragKeyAt
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

/** Transient feedback only. The project model receives one edit on a valid release. */
internal class BreakpointDrag(
    private val list: LazyListState,
) {
    var header = Rect.Zero
    private var origin = Offset.Zero
    var source by mutableStateOf<BreakpointView?>(null)
        private set
    private var position by mutableStateOf(Offset.Zero)
    private var options = emptyMap<String, BreakpointView>()

    private fun insideList(point: Offset): Boolean {
        val size = list.layoutInfo.viewportSize
        return point.x >= 0 && point.x < size.width && point.y >= 0 && point.y < size.height
    }

    private fun rowAt(point: Offset): String? = if (insideList(point)) list.layoutInfo.dragKeyAt(point.y)?.id else null

    val target by derivedStateOf { if (source == null) null else rowAt(position) }
    val clearing by derivedStateOf { source?.dependsOn != null && header.contains(origin + position) }

    fun canLink(id: String): Boolean {
        val candidate = options[id] ?: return false
        return candidate.triggerKey == null || candidate.triggerKey != source?.dependsOn
    }

    private fun cancel() {
        source = null
        options = emptyMap()
    }

    @Composable
    fun Header() {
        val colors = LocalIntelliJColors.current
        Text(
            text = if (source?.dependsOn == null) "Drop on a trigger" else "Drop here to clear trigger",
            color = if (clearing) colors.treeForeground else colors.textLink,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }

    @Composable
    fun gesture(
        markers: List<BreakpointView>,
        commit: (BreakpointView, BreakpointView?) -> Unit,
    ): Modifier {
        val focus = remember { FocusRequester() }
        val drop by rememberUpdatedState(commit)
        val active = source != null
        LaunchedEffect(active) { if (active) focus.requestFocus() }
        ListDragScroll(list, if (active && insideList(position)) position.y else null)
        return Modifier
            .onGloballyPositioned { origin = it.positionInWindow() }
            .onPreviewKeyEvent {
                if (source == null || it.type != KeyEventType.KeyDown || it.key != Key.Escape) {
                    return@onPreviewKeyEvent false
                }
                cancel()
                true
            }.focusRequester(focus)
            .focusable(enabled = active)
            // Keep the gesture on the viewport, since scrolling can dispose the source row.
            .pointerInput(markers) {
                val grip = Dimensions.compactActionSize.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!currentEvent.buttons.isPrimaryPressed || down.position.x >= grip) return@awaitEachGesture
                    val id = rowAt(down.position) ?: return@awaitEachGesture
                    val bp = markers.firstOrNull { it.id == id } ?: return@awaitEachGesture
                    if (bp.logMessage != null) return@awaitEachGesture
                    down.consume()
                    var started = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (started && source == null) break
                            if (!change.pressed) {
                                if (started && currentEvent.type == PointerEventType.Release) {
                                    val hit = rowAt(change.position)
                                    if (hit != null && canLink(hit)) {
                                        drop(bp, options.getValue(hit))
                                    } else if (bp.dependsOn != null && header.contains(origin + change.position)) {
                                        drop(bp, null)
                                    }
                                }
                                break
                            }
                            change.consume()
                            if (!started) {
                                val distance = (change.position - down.position).getDistance()
                                if (distance < viewConfiguration.touchSlop) continue
                                started = true
                                options = bp.triggerOptions(markers).associateBy { it.id }
                                source = bp
                            }
                            position = change.position
                        }
                    } finally {
                        cancel()
                    }
                }
            }
    }
}
