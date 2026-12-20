package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.editor.withVisibleWhitespace
import su.kidoz.jetaprog.app.ui.panels.SearchOptionToggle
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val LEADING_CONTEXT = 16
private const val SNIPPET_LIMIT = 96
private val pinFilterShortcut = KeyboardShortcut(Key.P, ctrl = !DefaultKeymap.isMac, meta = DefaultKeymap.isMac)

/** A nonempty range of matches. Headers never consume a match number. */
internal data class MergeResultGroup(
    val path: String,
    val first: Int,
    val count: Int,
)

/** One occurrence, resolved on demand from the visible files' match index. */
internal class MergeSearchResult(
    val path: String,
    val sign: Char?,
    val line: Int?,
    private val source: String,
    private val start: Int,
    private val end: Int,
    val target: Int,
) {
    fun snippet(highlight: SpanStyle): AnnotatedString {
        var from = (start - LEADING_CONTEXT).coerceAtLeast(0)
        var to = minOf(source.length, from + SNIPPET_LIMIT)
        if (source.getOrNull(from)?.isLowSurrogate() == true) from++
        if (source.getOrNull(to)?.isLowSurrogate() == true) to--
        return buildAnnotatedString {
            if (from > 0) append("…")
            append(source.substring(from, start))
            withStyle(highlight) {
                val match = source.substring(start, minOf(end, to))
                if (match.isBlank()) append(AnnotatedString(match).withVisibleWhitespace()) else append(match)
            }
            if (end < to) append(source.substring(end, to))
            if (to < source.length) append("…")
        }
    }
}

@Composable
internal fun MergeResultsPicker(
    search: MergeSearch,
    results: MergeMatches,
) {
    val label = "Choose search result (${openMergeMenu.toDisplayString(DefaultKeymap.isMac)})"
    var height by remember { mutableIntStateOf(0) }
    var collapsed by remember(results) { mutableStateOf(emptySet<MergeResultGroup>()) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        SearchOptionToggle("Results", label, search.expanded) { search.expanded = !search.expanded }
        if (search.expanded) {
            ResultMenu(search, results, height, collapsed) { collapsed = it }
        }
    }
}

// The cursor stays in match coordinates. A closed file occupies one keyboard stop.
private class ResultCursor(
    val all: List<MergeResultGroup>,
    start: Int,
) {
    var query by mutableStateOf("")
        private set
    var canPin by mutableStateOf(false)
        private set
    var historyOpen by mutableStateOf(false)
    var groups by mutableStateOf(all)
        private set
    var highlights by mutableStateOf<Map<MergeResultGroup, List<IntRange>>>(emptyMap())
        private set
    var position by mutableIntStateOf(start)
        private set
    private var preferred = start
    val file: Int get() = groups.binarySearch { if (it.first <= position) -1 else 1 }.inv() - 1
    val current: MergeResultGroup get() = groups[file]

    fun filter(value: String) {
        query = value
        val filter = McpMergePathFilter(value)
        canPin = !filter.isEmpty
        highlights =
            buildMap {
                for (group in all) {
                    val spans = filter.match(group.path) ?: continue
                    put(group, spans)
                }
            }
        groups = highlights.keys.toList()
        // Keep the previous choice when clearing or broadening a temporary filter.
        position =
            if (groups.any { preferred in it.first until it.first + it.count }) {
                preferred
            } else {
                groups.firstOrNull()?.first ?: preferred
            }
    }

    fun select(index: Int) {
        preferred = index
        position = index
    }

    fun move(
        step: Int,
        collapsed: Set<MergeResultGroup>,
    ) {
        val current = file
        val group = groups[current]
        if (group !in collapsed && position + step in group.first until group.first + group.count) {
            select(position + step)
            return
        }
        val next = (current + step).mod(groups.size)
        if (next == current && group in collapsed) return
        val destination = groups[next]
        select(if (step > 0) destination.first else destination.first + destination.count - 1)
    }
}

@Composable
private fun ResultMenu(
    search: MergeSearch,
    results: MergeMatches,
    height: Int,
    collapsed: Set<MergeResultGroup>,
    onCollapse: (Set<MergeResultGroup>) -> Unit,
) {
    val cursor = remember(results) { ResultCursor(results.resultGroups(), results.index) }
    val focus = remember { FocusRequester() }
    val multiple = cursor.all.size > 1

    fun finish(position: Int?) {
        if (position != null) {
            results.choose(position)
            search.recordFilter(cursor.query)
        }
        search.expanded = false
        search.field.requestFocus()
    }

    fun clear() {
        cursor.filter("")
        focus.requestFocus()
    }

    fun toggle(group: MergeResultGroup) {
        onCollapse(if (group in collapsed) collapsed - group else collapsed + group)
        if (multiple) focus.requestFocus()
    }

    fun setAll(close: Boolean) {
        val visible = cursor.groups.toSet()
        onCollapse(if (close) collapsed + visible else collapsed - visible)
        if (multiple) focus.requestFocus()
    }

    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, height + with(LocalDensity.current) { Spacing.sm.dp.roundToPx() }),
        onDismissRequest = { finish(null) },
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            val filtering = cursor.query.isNotEmpty()
            when {
                multiple && openMergeMenu.matches(event) -> {
                    cursor.historyOpen = search.hasFilterHistory
                }

                multiple && pinFilterShortcut.matches(event) -> {
                    if (cursor.canPin) search.toggleFilterPin(cursor.query)
                }

                event.key == Key.Escape && filtering -> {
                    clear()
                }

                event.key == Key.Escape || event.key == Key.Tab -> {
                    finish(null)
                }

                event.key == Key.Spacebar && multiple -> {
                    return@Popup false
                }

                cursor.groups.isEmpty() -> {
                    return@Popup event.key == Key.Enter || event.key == Key.NumPadEnter ||
                        event.key == Key.DirectionUp || event.key == Key.DirectionDown
                }

                event.key == Key.DirectionDown -> {
                    cursor.move(1, collapsed)
                }

                event.key == Key.DirectionUp -> {
                    cursor.move(-1, collapsed)
                }

                event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Spacebar -> {
                    if (cursor.current in collapsed) toggle(cursor.current) else finish(cursor.position)
                }

                // Leave caret movement and selection to the text field while editing.
                filtering -> {
                    return@Popup false
                }

                event.key == Key.MoveHome -> {
                    cursor.select(0)
                }

                event.key == Key.MoveEnd -> {
                    cursor.select(results.count - 1)
                }

                event.key == Key.DirectionLeft -> {
                    if (event.isShiftPressed) setAll(true) else onCollapse(collapsed + cursor.current)
                }

                event.key == Key.DirectionRight -> {
                    if (event.isShiftPressed) setAll(false) else onCollapse(collapsed - cursor.current)
                }

                else -> {
                    return@Popup false
                }
            }
            true
        },
    ) {
        Column(
            Modifier
                .width(Dimensions.popupListWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(vertical = Spacing.xs.dp),
        ) {
            val groups = cursor.groups
            if (multiple) ResultFileFilter(search, cursor, focus, collapsed, ::clear, ::setAll)
            if (groups.isEmpty()) {
                Text(
                    "No files match this filter.",
                    Modifier.padding(Spacing.md.dp),
                    color = LocalIntelliJColors.current.textSecondary,
                    fontSize = 12.sp,
                )
            } else {
                key(groups) { ResultList(results, cursor, collapsed, ::toggle) { finish(it) } }
            }
        }
    }
}

@Composable
private fun ResultFileFilter(
    search: MergeSearch,
    cursor: ResultCursor,
    focus: FocusRequester,
    collapsed: Set<MergeResultGroup>,
    clear: () -> Unit,
    setAll: (Boolean) -> Unit,
) {
    val groups = cursor.groups
    val count = groups.sumOf { it.count }
    val files = if (cursor.query.isEmpty()) "${groups.size} files" else "${groups.size} of ${cursor.all.size} files"
    val hits = if (count == 1) "1 match" else "$count matches"
    LaunchedEffect(focus) { focus.requestFocus() }
    var anchor by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp)) {
        IntelliJTextField(
            value = cursor.query,
            onValueChange = cursor::filter,
            modifier = Modifier.fillMaxWidth().onSizeChanged { anchor = it },
            inputModifier = Modifier.focusRequester(focus).semantics { contentDescription = "Filter files" },
            placeholder = "Filter by filename or path (e.g. *.kt, !*Test.kt)",
            trailingContent = {
                Row {
                    if (cursor.query.isNotEmpty()) {
                        ToolWindowButton(Icons.Filled.Close, clear, "Clear file filter")
                    }
                    if (cursor.canPin) {
                        val pinned = cursor.query.trim() in search.pinnedFilters
                        val action = if (pinned) "Unpin file filter" else "Pin file filter"
                        val colors = LocalIntelliJColors.current
                        ToolWindowButton(
                            if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin,
                            {
                                search.toggleFilterPin(cursor.query)
                                focus.requestFocus()
                            },
                            action,
                            tint = if (pinned) colors.accent else colors.iconDefault,
                            tooltipText = "$action (${pinFilterShortcut.toDisplayString(DefaultKeymap.isMac)})",
                        )
                    }
                    if (search.hasFilterHistory) {
                        ToolWindowButton(
                            Icons.Filled.History,
                            { cursor.historyOpen = true },
                            "Recent file filters",
                            tooltipText = "Recent file filters (${openMergeMenu.toDisplayString(DefaultKeymap.isMac)})",
                        )
                    }
                }
            },
        )
        if (cursor.historyOpen) {
            val entries = filterHistoryEntries(search, cursor::filter)
            CommandPopup(
                offset = IntOffset(0, anchor.height),
                modifier = Modifier.width(with(LocalDensity.current) { anchor.width.toDp() }),
                entries = entries,
                initialIndex = entries.indexOfFirst { it.enabled },
                onDismiss = {
                    cursor.historyOpen = false
                    focus.requestFocus()
                },
            )
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$files · $hits",
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 12.sp,
        )
        IntelliJButton("Expand all", { setAll(false) }, enabled = groups.any { it in collapsed })
        IntelliJButton("Collapse all", { setAll(true) }, enabled = groups.any { it !in collapsed })
    }
}

private fun filterHistoryEntries(
    search: MergeSearch,
    applyFilter: (String) -> Unit,
): List<IdeContextMenuItem> =
    buildList {
        if (search.pinnedFilters.isNotEmpty()) {
            add(IdeContextMenuItem("Pinned filters", {}, enabled = false))
            for (pattern in search.pinnedFilters) add(IdeContextMenuItem(pattern, { applyFilter(pattern) }))
        }
        if (search.recentFilters.isNotEmpty()) {
            if (search.pinnedFilters.isNotEmpty()) {
                add(IdeContextMenuItem("Recent filters", {}, enabled = false, startsGroup = true))
            }
            for (pattern in search.recentFilters) add(IdeContextMenuItem(pattern, { applyFilter(pattern) }))
            add(IdeContextMenuItem("Clear recent filters", search::clearRecentFilters, startsGroup = true))
        }
    }

@Composable
private fun ResultList(
    results: MergeMatches,
    cursor: ResultCursor,
    collapsed: Set<MergeResultGroup>,
    toggle: (MergeResultGroup) -> Unit,
    choose: (Int) -> Unit,
) {
    val groups = cursor.groups
    // Keep a single offset per file, including its heading, even for very frequent matches.
    val offsets =
        remember(groups, collapsed) {
            groups.indices.runningFold(0) { start, file ->
                start + 1 + if (groups[file] in collapsed) 0 else groups[file].count
            }
        }
    val file = cursor.file
    val closed = groups[file] in collapsed
    val item = offsets[file] + if (closed) 0 else 1 + cursor.position - groups[file].first
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (item - 1).coerceAtLeast(0))
    val headerHeight = with(LocalDensity.current) { Dimensions.popupRowHeight.dp.roundToPx() }
    LaunchedEffect(cursor.position, closed, headerHeight) {
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }
        val inset = if (closed) 0 else headerHeight
        if (row == null || row.offset < inset) {
            list.scrollToItem(item, -inset)
        } else {
            list.revealSelection(item)
        }
    }
    Box {
        LazyColumn(state = list) {
            groups.forEachIndexed { index, group ->
                val folded = group in collapsed
                stickyHeader(key = -index - 1) {
                    ResultHeader(
                        group,
                        cursor.highlights[group].orEmpty(),
                        folded,
                        folded && index == cursor.file,
                    ) { toggle(group) }
                }
                if (!folded) {
                    items(group.count, key = { group.first + it }) { offset ->
                        val position = group.first + offset
                        ResultRow(results, position, cursor.position == position) { choose(position) }
                    }
                }
            }
        }
        Box(Modifier.matchParentSize()) {
            VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun ResultHeader(
    group: MergeResultGroup,
    highlights: List<IntRange>,
    collapsed: Boolean,
    selected: Boolean,
    toggle: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    PopupListRow(
        selected = selected,
        onClick = toggle,
        modifier =
            Modifier.background(colors.surfaceContainer).semantics {
                heading()
                stateDescription = if (collapsed) "Collapsed" else "Expanded"
            },
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            if (collapsed) Icons.Outlined.ChevronRight else Icons.Outlined.ExpandMore,
            contentDescription = null,
            modifier = Modifier.size(Dimensions.iconMd.dp),
            tint = colors.textPrimary,
        )
        ResultPath(group.path, highlights, Modifier.weight(1f))
        Text(
            if (group.count == 1) "1 match" else "${group.count} matches",
            modifier = Modifier.padding(end = Spacing.sm.dp),
            color = if (selected) colors.textPrimary else colors.textSecondary,
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun ResultPath(
    path: String,
    highlights: List<IntRange>,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val style = LocalTextStyle.current.copy(fontFamily = JetaProgFonts.codeFont, fontSize = 12.sp)
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val measure = rememberTextMeasurer()
        val content =
            remember(path, highlights, colors, style, width, measure) {
                if (highlights.isEmpty()) return@remember AnnotatedString(path)
                val marked =
                    buildAnnotatedString {
                        append(path)
                        val mark =
                            SpanStyle(background = colors.editorSelection, textDecoration = TextDecoration.Underline)
                        for (span in highlights) addStyle(mark, span.first, span.last + 1)
                    }

                marked.fitPath(highlights.first()) { text ->
                    measure.measure(text, style, softWrap = false, maxLines = 1).size.width <= width
                }
            }
        Text(
            content,
            style = style,
            modifier = Modifier.semantics { if (content.text != path) contentDescription = path },
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
    }
}

// Desktop text can truncate at the end even with MiddleEllipsis. Keep the matching
// component and the filename together, retaining their original highlight spans.
private fun AnnotatedString.fitPath(
    match: IntRange,
    fits: (AnnotatedString) -> Boolean,
): AnnotatedString {
    if (fits(this)) return this
    val separators = charArrayOf('/', '\\')
    val ellipsis = AnnotatedString("…")
    val start = text.lastIndexOfAny(separators, match.first - 1) + 1
    val prefix = if (start == 0) AnnotatedString("") else ellipsis
    val tail = prefix + subSequence(start, length)
    if (fits(tail)) return tail
    val end = text.indexOfAny(separators, match.last + 1)
    val filename = text.lastIndexOfAny(separators)
    if (end in 0 until filename) {
        val compact = prefix + subSequence(start, end + 1) + ellipsis + subSequence(filename, length)
        if (fits(compact)) return compact
    }
    // A single component can itself be wider than the popup.
    return if (match.first == 0) this else ellipsis + subSequence(match.first, length)
}

@Composable
private fun ResultRow(
    results: MergeMatches,
    position: Int,
    selected: Boolean,
    choose: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val result = remember(results, position) { results.result(position) }
    val snippet =
        remember(result, colors) {
            result.snippet(SpanStyle(background = colors.findMatchStripe, color = colors.buttonPrimaryForeground))
        }
    val (kind, tint) =
        when (result.sign) {
            '+' -> "+ Added" to colors.diffAddedText
            '-' -> "− Removed" to colors.diffRemovedText
            else -> "Path" to colors.textSecondary
        }
    PopupListRow(
        selected = selected,
        onClick = choose,
        modifier = Modifier.semantics { if (position == results.index) stateDescription = "Current match" },
        height = (Dimensions.popupRowHeightCompact * 2).dp,
    ) {
        Column(Modifier.weight(1f).padding(end = Spacing.sm.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text(
                    "Match ${position + 1}",
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                    fontSize = 12.sp,
                )
                Text(
                    result.line?.let { "Line $it" }.orEmpty(),
                    modifier = Modifier.weight(1f),
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                )
                Text(kind, color = if (selected) colors.textPrimary else tint, fontSize = 12.sp)
            }
            Text(
                snippet,
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 13.sp,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
