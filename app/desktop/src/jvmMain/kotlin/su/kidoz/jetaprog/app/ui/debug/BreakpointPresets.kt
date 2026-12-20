package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ListDragHandle
import su.kidoz.jetaprog.app.ui.components.ListDragKey
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.listDrag
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private val moveFavoriteUp = KeyboardShortcut(Key.DirectionUp, alt = true)
private val moveFavoriteDown = KeyboardShortcut(Key.DirectionDown, alt = true)
private val digits = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)

internal data class BreakpointPresetItem(
    val name: String,
    val filter: BreakpointFilter,
    val favorite: Boolean,
    val shortcut: KeyboardShortcut?,
)

@Composable
internal fun DebugUiState.presetItems(): List<BreakpointPresetItem> {
    val bindings = editorBindings()
    return remember(breakpointFilters, favoriteBreakpointFilters, bindings) { presetItems(bindings) }
}

/** Starred presets keep their slots across renames. Never intercept a keymap command or chord prefix. */
internal fun DebugUiState.presetItems(bindings: ResolvedKeymap): List<BreakpointPresetItem> {
    val favorites = favoriteBreakpointFilters.filterTo(linkedSetOf()) { it in breakpointFilters }
    val others = (breakpointFilters.keys - favorites).sortedBy { it.lowercase() }
    return (favorites + others).mapIndexed { index, name ->
        val shortcut =
            digits.getOrNull(index)?.let {
                primaryShortcut(it, shift = !bindings.mac, alt = bindings.mac, mac = bindings.mac)
            }
        BreakpointPresetItem(
            name,
            breakpointFilters.getValue(name),
            name in favorites,
            shortcut?.takeIf { bindings.owner(it) == null && !bindings.isPrefix(it) },
        )
    }
}

internal fun List<BreakpointPresetItem>.shortcutTarget(event: KeyEvent): BreakpointPresetItem? =
    getOrNull(digits.indexOf(event.key))?.takeIf { it.shortcut?.matches(event) == true }

private enum class PresetAction(
    val label: String,
) {
    CREATE("Save"),
    RENAME("Rename"),
    REPLACE("Replace"),
    DELETE("Delete"),
}

private data class PresetEdit(
    val action: PresetAction,
    val item: BreakpointPresetItem? = null,
)

/** Only preset edits reach the project. Choosing a preset changes the local search. */
@Composable
internal fun BreakpointPresets(
    presets: List<BreakpointPresetItem>,
    filter: BreakpointFilter,
    files: Map<String, String>,
    dispatch: (DebugIntent) -> Unit,
    select: (BreakpointFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    val colors = LocalIntelliJColors.current
    val current = presets.any { it.filter == filter }
    Box(Modifier.onSizeChanged { height = it.height }) {
        ToolWindowButton(
            if (current) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
            { open = true },
            "Breakpoint filter presets",
            tint = if (current) colors.textLink else colors.iconDefault,
            showTooltip = !open,
        )
        PopupChromeMenu(
            open,
            { open = false },
            Modifier.width(Dimensions.popupCompletionWidth.dp),
            alignment = Alignment.TopEnd,
            offsetY = height,
        ) {
            var editing by remember { mutableStateOf<PresetEdit?>(null) }
            val edit = editing
            if (edit != null) {
                PresetEditor(presets, filter, files, edit, { editing = null }) {
                    dispatch(it)
                    open = false
                }
                return@PopupChromeMenu
            }
            val favorites = remember(presets) { presets.filter { it.favorite }.map { it.name } }
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }

            fun apply(item: BreakpointPresetItem) {
                open = false
                select(item.filter)
            }
            Column(
                Modifier
                    .onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val item = presets.shortcutTarget(it) ?: return@onPreviewKeyEvent false
                        apply(item)
                        true
                    }.focusRequester(focus)
                    .focusable(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Filter presets",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (favorites.size > 1) {
                        val mac = editorBindings().mac
                        val up = moveFavoriteUp.toDisplayString(mac)
                        val down = moveFavoriteDown.toDisplayString(mac)
                        Text(
                            "Move favorite  $up / $down",
                            Modifier.padding(end = Spacing.sm.dp),
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    ToolWindowButton(
                        Icons.Default.Add,
                        { editing = PresetEdit(PresetAction.CREATE) },
                        "Save current filter",
                        enabled = filter.active,
                    )
                }
                if (presets.isEmpty()) {
                    Text(
                        if (filter.active) {
                            "Save this search to reuse it in this project."
                        } else {
                            "Search or filter breakpoints to save a preset."
                        },
                        Modifier.padding(Spacing.sm.dp),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    PresetList(presets, favorites, filter, files, dispatch, ::apply) { editing = it }
                }
            }
        }
    }
}

private data class FavoriteMove(
    val name: String,
    val firstIndex: Int,
    val scrollOffset: Int,
)

@Composable
private fun PresetList(
    presets: List<BreakpointPresetItem>,
    favorites: List<String>,
    filter: BreakpointFilter,
    files: Map<String, String>,
    dispatch: (DebugIntent) -> Unit,
    select: (BreakpointPresetItem) -> Unit,
    edit: (PresetEdit) -> Unit,
) {
    val list = rememberLazyListState()
    var pending by remember { mutableStateOf<FavoriteMove?>(null) }
    val move = { name: String, target: String ->
        pending = FavoriteMove(name, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        dispatch(DebugIntent.MoveBreakpointFilterFavorite(name, target, favorites))
    }
    LaunchedEffect(favorites) {
        val moved = pending ?: return@LaunchedEffect
        pending = null
        val index = favorites.indexOf(moved.name)
        if (index < 0) return@LaunchedEffect
        // LazyColumn follows the first visible key when it moves. Keep the viewport at the drop position.
        list.scrollToItem(moved.firstIndex, moved.scrollOffset)
        list.revealSelection(index)
    }
    // Leave room for the fixed header and menu padding inside the scrollable popup.
    val maxHeight = Dimensions.popupListMaxHeight - Dimensions.panelHeaderHeight - Spacing.sm
    LazyColumn(
        modifier =
            Modifier.heightIn(max = maxHeight.dp).listDrag(
                list,
                favorites,
                lastDropIndex = favorites.lastIndex,
                onMove = move,
            ),
        state = list,
    ) {
        itemsIndexed(
            presets,
            key = { _, item -> if (item.favorite) ListDragKey(item.name) else item.name },
        ) { index, item ->
            val movable = item.favorite && favorites.size > 1
            Row(
                Modifier.onPreviewKeyEvent { event ->
                    if (!movable || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val target =
                        when {
                            moveFavoriteUp.matches(event) -> index - 1
                            moveFavoriteDown.matches(event) -> index + 1
                            else -> return@onPreviewKeyEvent false
                        }
                    favorites.getOrNull(target)?.let { move(item.name, it) }
                    true
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (movable) {
                    ListDragHandle("Reorder favorite ${item.name}")
                } else if (favorites.size > 1) {
                    Spacer(Modifier.width(Dimensions.compactActionSize.dp))
                }
                PresetRow(item, filter, files, { select(item) }, { edit(PresetEdit(it, item)) }) {
                    dispatch(DebugIntent.SetBreakpointFilterFavorite(item.name, !item.favorite, item.filter))
                }
            }
        }
    }
}

@Composable
private fun PresetRow(
    item: BreakpointPresetItem,
    filter: BreakpointFilter,
    files: Map<String, String>,
    select: () -> Unit,
    edit: (PresetAction) -> Unit,
    favorite: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val name = item.name
    PopupListRow(
        selected = item.filter == filter,
        onClick = select,
        height = (Dimensions.inputHeight + Spacing.sm).dp,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        ToolWindowButton(
            if (item.favorite) Icons.Default.Star else Icons.Default.StarBorder,
            favorite,
            if (item.favorite) "Remove $name from favorites" else "Add $name to favorites",
            tint = if (item.favorite) colors.warning else colors.iconDefault,
        )
        Column(Modifier.weight(1f)) {
            Text(
                name,
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            PresetSummary(item.filter, files)
        }
        item.shortcut?.let {
            Text(
                it.toDisplayString(editorBindings().mac),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        ToolWindowButton(Icons.Default.Edit, { edit(PresetAction.RENAME) }, "Rename preset $name")
        if (filter.active) {
            ToolWindowButton(
                Icons.Default.Save,
                { edit(PresetAction.REPLACE) },
                "Replace preset $name",
                enabled = filter != item.filter,
            )
        }
        ToolWindowButton(Icons.Default.DeleteOutline, { edit(PresetAction.DELETE) }, "Delete preset $name")
    }
}

@Composable
private fun PresetSummary(
    filter: BreakpointFilter,
    files: Map<String, String>,
) {
    Text(
        filter.summary(files, includeText = true),
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PresetEditor(
    presets: List<BreakpointPresetItem>,
    filter: BreakpointFilter,
    files: Map<String, String>,
    edit: PresetEdit,
    cancel: () -> Unit,
    commit: (DebugIntent) -> Unit,
) {
    val item = edit.item
    val action = edit.action
    val naming = action == PresetAction.CREATE || action == PresetAction.RENAME
    var draft by remember { mutableStateOf(item?.name.orEmpty()) }
    val name = draft.trim()
    val duplicate = naming && presets.any { it.name != item?.name && it.name.equals(name, ignoreCase = true) }
    val stale = item != null && presets.none { it.name == item.name && it.filter == item.filter }
    val allowed = name.isNotEmpty() && !duplicate && !stale && (!naming || name != item?.name)

    fun submit() {
        if (!allowed) return
        val intent =
            when (action) {
                PresetAction.CREATE -> DebugIntent.SaveBreakpointFilter(name, filter)
                PresetAction.RENAME -> DebugIntent.RenameBreakpointFilter(checkNotNull(item).name, name, item.filter)
                PresetAction.REPLACE -> DebugIntent.SaveBreakpointFilter(name, filter, checkNotNull(item).filter)
                PresetAction.DELETE -> DebugIntent.RemoveBreakpointFilter(name, checkNotNull(item).filter)
            }
        commit(intent)
    }
    Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (naming) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            IntelliJTextField(
                draft,
                { draft = it },
                label = "Preset name",
                error = if (duplicate) "A preset with this name already exists" else null,
                inputModifier =
                    Modifier.focusRequester(focus).onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || (it.key != Key.Enter && it.key != Key.NumPadEnter)) {
                            return@onPreviewKeyEvent false
                        }
                        submit()
                        true
                    },
            )
        } else {
            Text(
                "${action.label} “$name”?",
                color = LocalIntelliJColors.current.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        val summary = if (action == PresetAction.REPLACE) filter else item?.filter ?: filter
        PresetSummary(summary, files)
        if (stale) Text("This preset changed. Reopen it to try again.", color = LocalIntelliJColors.current.error)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Cancel", cancel)
            IntelliJButton(
                action.label,
                ::submit,
                enabled = allowed,
                style = if (action == PresetAction.DELETE) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
            )
        }
    }
}
