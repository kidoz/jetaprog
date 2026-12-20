package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.ListDragHandle
import su.kidoz.jetaprog.app.ui.components.ListDragKey
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.listDrag
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.Spacing

private val moveUp = KeyboardShortcut(Key.DirectionUp, alt = true)
private val moveDown = KeyboardShortcut(Key.DirectionDown, alt = true)

internal fun isWatchShortcut(event: KeyEvent): Boolean =
    editWatchShortcut.matches(event) || moveUp.matches(event) || moveDown.matches(event)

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
    val inset = if (ids.size > 1) Dimensions.compactActionSize.dp else Spacing.sm.dp
    LazyColumn(modifier = modifier.listDrag(list, ids, editingId, onMove = move), state = list) {
        watches.forEachIndexed { index, watch ->
            val editing = editingId == watch.id
            item(key = ListDragKey(watch.id)) {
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
                            ListDragHandle("Reorder watch ${watch.expr}")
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
                items(count = watch.variables.size - 1, key = { ListDragKey(watch.id, it + 1) }) { row ->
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
