package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private val moveUp = KeyboardShortcut(Key.DirectionUp, alt = true)
private val moveDown = KeyboardShortcut(Key.DirectionDown, alt = true)

internal fun isWatchShortcut(event: KeyEvent): Boolean =
    editWatchShortcut.matches(event) || moveUp.matches(event) || moveDown.matches(event)

private data class WatchKey(
    val id: String,
    val child: Int = 0,
)

private data class WatchDrag(
    val id: String,
    val position: Offset,
)

private fun LazyListLayoutInfo.watchAt(
    y: Float,
    allowTrailingSpace: Boolean = false,
): WatchKey? {
    val hit = visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size }
    val row = hit ?: if (allowTrailingSpace) visibleItemsInfo.lastOrNull() else null
    return row?.key as? WatchKey
}

@Composable
internal fun WatchList(
    watches: List<WatchView>,
    dispatch: (DebugIntent) -> Unit,
    modifier: Modifier,
    canRefresh: Boolean,
    actions: DebugRowActions? = null,
    focusId: String? = null,
    onFocusHandled: () -> Unit = {},
) {
    val list = rememberLazyListState()
    val ids = watches.map { it.id }
    val colors = LocalIntelliJColors.current
    var editingId by remember { mutableStateOf<String?>(null) }
    var reveal by remember { mutableStateOf<String?>(null) }
    val move = { id: String, target: String ->
        if (id != target) {
            reveal = id
            dispatch(DebugIntent.MoveWatch(id, target))
        }
    }

    fun rootIndex(id: String): Int =
        watches.takeWhile { it.id != id }.sumOf { if (it.id == editingId) 1 else it.variables.size.coerceAtLeast(1) }

    LaunchedEffect(ids) {
        val moved = reveal ?: return@LaunchedEffect
        reveal = null
        if (moved in ids) list.revealSelection(rootIndex(moved))
    }
    if (focusId != null) {
        val index = if (focusId in ids) rootIndex(focusId) else -1
        LaunchedEffect(focusId, index) {
            if (index < 0) onFocusHandled() else list.revealSelection(index)
        }
    }
    val grip = Dimensions.compactActionSize.dp
    val inset = if (ids.size > 1) grip else Spacing.sm.dp
    LazyColumn(modifier = modifier.watchDrag(list, ids, editingId, move), state = list) {
        watches.forEachIndexed { index, watch ->
            val editing = editingId == watch.id
            item(key = WatchKey(watch.id)) {
                if (editing) {
                    WatchEditor(watch, watches, dispatch) {
                        if (editingId == watch.id) editingId = null
                    }
                } else {
                    Row(
                        Modifier.onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val target =
                                when {
                                    moveUp.matches(event) -> index - 1
                                    moveDown.matches(event) -> index + 1
                                    else -> return@onPreviewKeyEvent false
                                }
                            ids.getOrNull(target)?.let { move(watch.id, it) }
                            true
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (ids.size > 1) {
                            Box(
                                Modifier.size(grip).pointerHoverIcon(PointerIcon.Hand),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Default.DragIndicator,
                                    contentDescription = "Reorder watch ${watch.expr}",
                                    tint = colors.iconDefault,
                                    modifier = Modifier.size(Dimensions.iconMd.dp),
                                )
                            }
                        }
                        ToolWindowTooltip(if (watch.enabled) "Disable watch" else "Enable watch") {
                            IntelliJCheckbox(
                                checked = watch.enabled,
                                onCheckedChange = { dispatch(DebugIntent.SetWatchEnabled(watch.id, it)) },
                                accessibleLabel = "Evaluate watch ${watch.expr} automatically",
                                modifier = if (ids.size > 1) Modifier else Modifier.padding(start = inset),
                            )
                        }
                        // Off-screen roots can only receive focus once the lazy list composes them.
                        val focus = remember { FocusRequester() }
                        if (focusId == watch.id) {
                            LaunchedEffect(Unit) {
                                focus.requestFocus()
                                onFocusHandled()
                            }
                        }
                        WatchRow(
                            watch,
                            dispatch,
                            canRefresh,
                            Modifier.focusRequester(focus),
                            actions?.openQuickEvaluate,
                        ) { editingId = watch.id }
                    }
                }
            }
            if (!editing && watch.variables.size > 1) {
                items(count = watch.variables.size - 1, key = { WatchKey(watch.id, it + 1) }) { row ->
                    Box(Modifier.padding(start = inset + Dimensions.iconLg.dp)) {
                        VariableRow(watch.variables[row + 1], actions) {
                            dispatch(DebugIntent.ToggleWatchVariable(watch.id, it))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.watchDrag(
    list: LazyListState,
    ids: List<String>,
    editingId: String?,
    onMove: (String, String) -> Unit,
): Modifier {
    val colors = LocalIntelliJColors.current
    val move by rememberUpdatedState(onMove)
    val grip = Dimensions.compactActionSize.dp
    var drag by remember(ids) { mutableStateOf<WatchDrag?>(null) }
    LaunchedEffect(drag) {
        val y = drag?.position?.y ?: return@LaunchedEffect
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
        while (list.scrollBy(speed) != 0f) delay(16)
    }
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
                val key = list.layoutInfo.watchAt(down.position.y) ?: return@awaitEachGesture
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
                                val target = list.layoutInfo.watchAt(position.y, allowTrailingSpace = true)
                                if (target != null) move(key.id, target.id)
                            }
                            break
                        }
                        change.consume()
                        drag = WatchDrag(key.id, position)
                    }
                } finally {
                    drag = null
                }
            }
        }.drawBehind {
            val source = drag ?: return@drawBehind
            if (source.position.x !in 0f..size.width || source.position.y !in 0f..size.height) return@drawBehind
            val layout = list.layoutInfo
            val target = layout.watchAt(source.position.y, allowTrailingSpace = true) ?: return@drawBehind
            val below = ids.indexOf(target.id) > ids.indexOf(source.id)
            val boundary =
                if (below) {
                    layout.visibleItemsInfo.lastOrNull { (it.key as WatchKey).id == target.id }
                } else {
                    layout.visibleItemsInfo.firstOrNull { (it.key as WatchKey).id == target.id }
                }
            val rule = Dimensions.activeRule.dp.toPx()
            for (row in layout.visibleItemsInfo) {
                val key = row.key as WatchKey
                if (key.id == source.id) {
                    drawRect(
                        colors.treeSelectionBackground,
                        Offset(0f, row.offset.toFloat()),
                        Size(size.width, row.size.toFloat()),
                    )
                } else if (row == boundary) {
                    val y = if (below) row.offset + row.size - rule else row.offset.toFloat()
                    drawRect(colors.accent, Offset(0f, y), Size(size.width, rule))
                }
            }
        }
}
