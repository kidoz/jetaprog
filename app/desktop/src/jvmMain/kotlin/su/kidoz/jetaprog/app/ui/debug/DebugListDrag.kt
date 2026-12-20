package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors

/** Only keyed roots can start a drag. A child is a drop target for its entire group. */
internal data class DebugDragKey(
    val id: String,
    val child: Int = 0,
)

private data class RowDrag(
    val id: String,
    val position: Offset,
)

internal fun LazyListLayoutInfo.dragKeyAt(
    y: Float,
    allowTrailingSpace: Boolean = false,
): DebugDragKey? {
    val hit = visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
    val row = hit ?: if (allowTrailingSpace) visibleItemsInfo.lastOrNull() else null
    return row?.key as? DebugDragKey
}

@Composable
internal fun DebugDragHandle(description: String) {
    Box(
        Modifier.size(Dimensions.compactActionSize.dp).pointerHoverIcon(PointerIcon.Hand),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.DragIndicator,
            contentDescription = description,
            tint = LocalIntelliJColors.current.iconDefault,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
    }
}

@Composable
internal fun Modifier.debugListDrag(
    list: LazyListState,
    ids: List<String>,
    editingId: String? = null,
    lastDropIndex: Int? = null,
    onDragSource: (String?) -> Unit = {},
    onMove: (String, String) -> Unit,
): Modifier {
    val colors = LocalIntelliJColors.current
    val move by rememberUpdatedState(onMove)
    val showSource by rememberUpdatedState(onDragSource)
    val grip = Dimensions.compactActionSize.dp
    var drag by remember(ids, editingId) { mutableStateOf<RowDrag?>(null) }
    DebugDragScroll(list, drag?.position?.y, lastDropIndex)
    // Own the gesture on the viewport so the source can scroll out of the lazy list.
    return this
        .pointerInput(ids, editingId) {
            if (ids.size < 2) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                if (!currentEvent.buttons.isPrimaryPressed ||
                    down.position.x >= grip.toPx()
                ) {
                    return@awaitEachGesture
                }
                val key = list.layoutInfo.dragKeyAt(down.position.y) ?: return@awaitEachGesture
                if (key.child != 0 || key.id == editingId) return@awaitEachGesture
                down.consume()
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        val position = change.position
                        if (!change.pressed) {
                            if (currentEvent.type == PointerEventType.Release && drag != null &&
                                position.x in 0f..size.width.toFloat() && position.y in 0f..size.height.toFloat()
                            ) {
                                val target = list.layoutInfo.dragKeyAt(position.y, allowTrailingSpace = true)
                                if (target != null && target.id != key.id) move(key.id, target.id)
                            }
                            break
                        }
                        change.consume()
                        if (drag == null) showSource(key.id)
                        drag = RowDrag(key.id, position)
                    }
                } finally {
                    if (drag != null) showSource(null)
                    drag = null
                }
            }
        }.drawWithContent {
            val source = drag
            if (source == null || source.position.x !in 0f..size.width || source.position.y !in 0f..size.height) {
                drawContent()
                return@drawWithContent
            }
            val layout = list.layoutInfo
            for (row in layout.visibleItemsInfo) {
                if ((row.key as? DebugDragKey)?.id == source.id) {
                    drawRect(
                        colors.treeSelectionBackground,
                        Offset(0f, row.offset.toFloat()),
                        Size(size.width, row.size.toFloat()),
                    )
                }
            }
            drawContent()
            val target = layout.dragKeyAt(source.position.y, allowTrailingSpace = true) ?: return@drawWithContent
            if (target.id == source.id) return@drawWithContent
            val below = ids.indexOf(target.id) > ids.indexOf(source.id)
            val boundary =
                if (below) {
                    layout.visibleItemsInfo.lastOrNull { (it.key as? DebugDragKey)?.id == target.id }
                } else {
                    layout.visibleItemsInfo.firstOrNull { (it.key as? DebugDragKey)?.id == target.id }
                } ?: return@drawWithContent
            val rule = Dimensions.activeRule.dp.toPx()
            val y = if (below) boundary.offset + boundary.size - rule else boundary.offset.toFloat()
            drawRect(colors.accent, Offset(0f, y), Size(size.width, rule))
        }
}

/** Scroll while the pointer stays at an edge, even after the dragged item leaves the viewport. */
@Composable
internal fun DebugDragScroll(
    list: LazyListState,
    y: Float?,
    lastDropIndex: Int? = null,
) {
    LaunchedEffect(y, lastDropIndex) {
        if (y == null) return@LaunchedEffect
        val height = list.layoutInfo.viewportSize.height
        val edge =
            list.layoutInfo.visibleItemsInfo
                .firstOrNull()
                ?.size
                ?.coerceAtMost(height / 3) ?: return@LaunchedEffect
        val speed =
            when {
                y < edge -> -edge / 4f
                y > height - edge -> edge / 4f
                else -> return@LaunchedEffect
            }
        while (true) {
            // Stop at the last movable row when fixed items follow the pins.
            val layout = list.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull() ?: break
            if (speed > 0 && lastDropIndex != null && last.index > lastDropIndex) break
            val step =
                if (speed > 0 && last.index == lastDropIndex) {
                    minOf(speed, (last.offset + last.size - height).coerceAtLeast(0).toFloat())
                } else {
                    speed
                }
            if (step == 0f || list.scrollBy(step) == 0f) break
            delay(16)
        }
    }
}
