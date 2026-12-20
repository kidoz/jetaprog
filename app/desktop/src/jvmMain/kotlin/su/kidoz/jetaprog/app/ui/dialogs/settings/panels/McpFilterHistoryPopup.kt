package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ListDragHandle
import su.kidoz.jetaprog.app.ui.components.ListDragKey
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.listDrag
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private val moveUp = KeyboardShortcut(Key.DirectionUp, alt = true)
private val moveDown = KeyboardShortcut(Key.DirectionDown, alt = true)
private const val PREVIEW_ROWS = 4

@Composable
internal fun McpFilterHistoryPopup(
    search: MergeSearch,
    anchor: IntSize,
    groups: List<MergeResultGroup>,
    applyFilter: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val visible = remember(search.pins, query) { search.matchingPins(query) }
    val pins = remember(visible) { visible.map { it.pattern } }
    val recent = remember(search.recentFilters, query) { search.recentFilters.matchingFilters(query) }
    val showClear = query.isEmpty() && recent.isNotEmpty()
    val showRecentHeading = pins.isNotEmpty() || query.isNotEmpty()
    // Select by pattern so it stays selected across moves. Null denotes the clear action.
    val choices = remember(pins, recent, showClear) { if (showClear) pins + recent + listOf(null) else pins + recent }
    var selected by remember { mutableStateOf(choices.firstOrNull()) }
    var editing by remember { mutableStateOf<PinnedFileFilter?>(null) }
    var dragging by remember { mutableStateOf<String?>(null) }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }

    fun move(step: Int) {
        // Key repeat can deliver multiple moves before the next composition.
        val source = selected ?: return
        val order = search.matchingPins(query).map { it.pattern }
        val from = order.indexOf(source)
        if (from < 0) return
        val target = order.getOrNull(from + step) ?: return
        search.movePinnedFilter(source, target, order)
    }

    fun choose(pattern: String?) {
        if (pattern == null && !showClear) return
        onDismiss()
        if (pattern == null) search.clearRecentFilters() else applyFilter(pattern)
    }

    fun changeQuery(value: String) {
        query = value
        selected = search.pins.firstOrNull { it.matches(value) }?.pattern
            ?: search.recentFilters.firstOrNull { it.contains(value, ignoreCase = true) }
    }

    fun clearQuery() {
        changeQuery("")
        focus.requestFocus()
    }

    Popup(
        offset = IntOffset(0, anchor.height),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            if (editing != null) {
                if (event.key != Key.Escape) return@Popup false
                editing = null
                return@Popup true
            }
            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
            val arrow = event.key == Key.DirectionUp || event.key == Key.DirectionDown
            val index = choices.indexOf(selected)
            when {
                event.key == Key.Escape && query.isNotEmpty() -> clearQuery()
                event.key == Key.Escape || event.key == Key.Tab -> onDismiss()
                dragging != null -> return@Popup true
                event.key == Key.F2 -> editing = visible.firstOrNull { it.pattern == selected }
                choices.isEmpty() -> return@Popup enter || arrow
                moveUp.matches(event) -> move(-1)
                moveDown.matches(event) -> move(1)
                event.key == Key.DirectionUp -> selected = choices[(index - 1).mod(choices.size)]
                event.key == Key.DirectionDown -> selected = choices[(index + 1).mod(choices.size)]
                query.isEmpty() && event.key == Key.MoveHome -> selected = choices.first()
                query.isEmpty() && event.key == Key.MoveEnd -> selected = choices.last()
                enter -> choose(selected)
                else -> return@Popup false
            }
            true
        },
    ) {
        val width = with(LocalDensity.current) { anchor.width.toDp() }
        val editor = editing
        if (editor != null) {
            PinEditor(
                original = editor,
                search = search,
                groups = groups,
                modifier = Modifier.width(width).popupChrome(Dimensions.cornerRadius.dp),
                cancel = { editing = null },
            ) { saved ->
                if (!saved.matches(query)) query = ""
                selected = saved.pattern
                editing = null
            }
            return@Popup
        }
        val colors = LocalIntelliJColors.current
        LaunchedEffect(focus) { focus.requestFocus() }
        LaunchedEffect(choices, selected, showRecentHeading) {
            val index = choices.indexOf(selected)
            if (index < 0) return@LaunchedEffect
            // The two headings are list items but never keyboard stops.
            val headers = (if (pins.isEmpty()) 0 else 1) + (if (index >= pins.size && showRecentHeading) 1 else 0)
            if (index == 0) list.scrollToItem(0) else list.revealSelection(index + headers)
        }
        Column(
            Modifier
                .width(width)
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(bottom = Spacing.xs.dp),
        ) {
            HistorySearch(query, ::changeQuery, pins.size + recent.size, focus, ::clearQuery)
            if (choices.isEmpty()) {
                Text(
                    "No matching filters",
                    Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            }
            LazyColumn(
                state = list,
                modifier =
                    Modifier.fillMaxWidth().weight(1f, fill = false).listDrag(
                        list,
                        pins,
                        lastDropIndex = pins.size,
                        onDragSource = { dragging = it },
                    ) { source, target ->
                        selected = source
                        search.movePinnedFilter(source, target, pins)
                        focus.requestFocus()
                    },
            ) {
                if (pins.isNotEmpty()) {
                    item { HistoryHeading("Pinned filters", movable = pins.size > 1) }
                    items(visible, key = { ListDragKey(it.pattern) }) { pin ->
                        val pattern = pin.pattern
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (pins.size > 1) ListDragHandle("Reorder pin $pattern")
                            Box(Modifier.weight(1f)) {
                                HistoryChoice(
                                    pattern,
                                    query,
                                    (dragging ?: selected) == pattern,
                                    pin.name,
                                ) { choose(pattern) }
                            }
                            ToolWindowButton(
                                Icons.Filled.Edit,
                                { editing = pin },
                                "Edit pinned filter $pattern",
                                modifier = Modifier.padding(end = Spacing.sm.dp),
                                tooltipText = "Edit pinned filter (F2)",
                            )
                        }
                    }
                }
                if (recent.isNotEmpty()) {
                    if (showRecentHeading) item { HistoryHeading("Recent filters") }
                    items(recent) { pattern ->
                        HistoryChoice(pattern, query, dragging == null && selected == pattern) { choose(pattern) }
                    }
                    if (showClear) {
                        item {
                            HorizontalDivider(color = colors.divider, thickness = Dimensions.splitterThickness.dp)
                            PopupListRow(
                                dragging == null && selected == null,
                                { choose(null) },
                                horizontalPadding = Spacing.md.dp,
                            ) {
                                Text("Clear recent filters", color = colors.textPrimary, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinEditor(
    original: PinnedFileFilter,
    search: MergeSearch,
    groups: List<MergeResultGroup>,
    modifier: Modifier,
    cancel: () -> Unit,
    onSave: (PinnedFileFilter) -> Unit,
) {
    var name by remember(original) { mutableStateOf(original.name) }
    var pattern by remember(original) { mutableStateOf(original.pattern) }
    val filter = remember(pattern) { McpMergePathFilter(pattern) }
    val error = search.pinEditError(original, filter)
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }

    fun save() {
        search.editPin(original, pattern, name)?.let(onSave)
    }

    Column(modifier.padding(Spacing.md.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text(
            "Edit pinned filter",
            Modifier.semantics { heading() },
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = LocalIntelliJColors.current.textPrimary,
        )
        val submit =
            Modifier.onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || (event.key != Key.Enter && event.key != Key.NumPadEnter)) {
                    return@onPreviewKeyEvent false
                }
                save()
                true
            }
        IntelliJTextField(
            value = name,
            onValueChange = { name = it },
            label = "Name (optional)",
            inputModifier = submit.focusRequester(focus),
        )
        IntelliJTextField(
            value = pattern,
            onValueChange = { pattern = it },
            label = "File pattern",
            inputModifier = submit,
            error = error,
        )
        PinPreview(groups, filter.takeIf { error == null })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Cancel", cancel)
            IntelliJButton("Save", ::save, enabled = error == null, style = ButtonStyle.PRIMARY)
        }
    }
}

@Composable
private fun PinPreview(
    groups: List<MergeResultGroup>,
    filter: McpMergePathFilter?,
) {
    var expanded by remember { mutableStateOf(false) }
    if (filter == null) return
    val matches = remember(groups, filter) { filter.matchingFiles(groups) }
    val summary = "Preview · ${matches.keys.resultSummary(groups.size)}"
    val live = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
    val colors = LocalIntelliJColors.current
    if (matches.isEmpty()) {
        Text(summary, live, color = colors.textSecondary, fontSize = 12.sp)
        return
    }
    // Reset on a pattern change, but keep the position while renaming or folding the list.
    val list = remember(filter) { LazyListState() }
    PopupListRow(
        selected = false,
        onClick = { expanded = !expanded },
        modifier =
            live
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .onPreviewKeyEvent { event ->
                    if (!expanded || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val target =
                        when (event.key) {
                            Key.PageDown -> list.firstVisibleItemIndex + PREVIEW_ROWS
                            Key.PageUp -> list.firstVisibleItemIndex - PREVIEW_ROWS
                            Key.MoveHome -> 0
                            Key.MoveEnd -> matches.size - 1
                            else -> return@onPreviewKeyEvent false
                        }
                    list.requestScrollToItem(target.coerceIn(0, matches.size - 1))
                    true
                },
        horizontalPadding = Spacing.xs.dp,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            if (expanded) Icons.Outlined.ExpandMore else Icons.Outlined.ChevronRight,
            contentDescription = null,
            modifier = Modifier.size(Dimensions.iconMd.dp),
            tint = colors.textPrimary,
        )
        Text(summary, color = colors.textPrimary, fontSize = 12.sp)
    }
    if (expanded) PinPreviewFiles(matches, list)
}

@Composable
private fun PinPreviewFiles(
    matches: Map<MergeResultGroup, List<IntRange>>,
    list: LazyListState,
) {
    val files = remember(matches) { matches.entries.toList() }
    Box(Modifier.fillMaxWidth().heightIn(max = (Dimensions.popupRowHeight * PREVIEW_ROWS).dp)) {
        LazyColumn(state = list, modifier = Modifier.semantics { contentDescription = "Matching files" }) {
            items(files) { (group, spans) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.popupRowHeight.dp)
                        .padding(start = Dimensions.iconMd.dp + Spacing.md.dp, end = Spacing.sm.dp)
                        .semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MergeResultFile(group, spans)
                }
            }
        }
        Box(Modifier.matchParentSize()) {
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun HistorySearch(
    query: String,
    change: (String) -> Unit,
    count: Int,
    focus: FocusRequester,
    clear: () -> Unit,
) {
    IntelliJTextField(
        value = query,
        onValueChange = change,
        placeholder = "Search filters",
        modifier = Modifier.fillMaxWidth().padding(Spacing.sm.dp),
        inputModifier = Modifier.focusRequester(focus).semantics { contentDescription = "Search filters" },
        trailingContent = {
            if (query.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (count == 1) "1 filter" else "$count filters",
                        Modifier.padding(end = Spacing.sm.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        fontSize = 12.sp,
                        color = LocalIntelliJColors.current.textSecondary,
                    )
                    ToolWindowButton(Icons.Filled.Close, clear, "Clear filter search")
                }
            }
        },
    )
}

@Composable
private fun HistoryHeading(
    label: String,
    movable: Boolean = false,
) {
    val colors = LocalIntelliJColors.current
    Row(
        Modifier.fillMaxWidth().height(Dimensions.popupRowHeight.dp).padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f).semantics { heading() }, color = colors.textSecondary, fontSize = 12.sp)
        if (movable) {
            val up = moveUp.toDisplayString(DefaultKeymap.isMac)
            val down = moveDown.toDisplayString(DefaultKeymap.isMac)
            Text("Move pin ($up / $down)", color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}

@Composable
private fun HistoryChoice(
    label: String,
    query: String,
    selected: Boolean,
    name: String = "",
    onClick: () -> Unit,
) {
    val height = if (name.isEmpty()) Dimensions.popupRowHeight else Dimensions.popupRowHeightCompact * 2
    PopupListRow(selected, onClick, height = height.dp, horizontalPadding = Spacing.md.dp) {
        Column(Modifier.weight(1f)) {
            if (name.isNotEmpty()) {
                val highlights = remember(name, query) { literalFilterMatches(name, query) }
                MergePathLabel(
                    name,
                    highlights,
                    Modifier.fillMaxWidth(),
                    style = LocalTextStyle.current.copy(fontWeight = FontWeight.Medium, fontSize = 13.sp),
                )
            }
            val highlights = remember(label, query) { literalFilterMatches(label, query) }
            MergePathLabel(label, highlights, Modifier.fillMaxWidth())
        }
    }
}
