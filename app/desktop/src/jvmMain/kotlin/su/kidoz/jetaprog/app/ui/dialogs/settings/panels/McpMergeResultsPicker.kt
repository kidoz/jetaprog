package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.PopupListRow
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

/** A nonempty range of matches. Headers never consume a match number. */
internal class MergeResultGroup(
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
    shortcut: KeyboardShortcut,
) {
    val label = "Choose search result (${shortcut.toDisplayString(DefaultKeymap.isMac)})"
    var height by remember { mutableIntStateOf(0) }
    var collapsed by remember(results) { mutableStateOf(emptySet<Int>()) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        SearchOptionToggle("Results", label, search.expanded) { search.expanded = !search.expanded }
        if (search.expanded) {
            ResultMenu(results, height, collapsed, { collapsed = it }) { position ->
                if (position != null) results.choose(position)
                search.expanded = false
                search.field.requestFocus()
            }
        }
    }
}

// The cursor stays in match coordinates. A closed file occupies one keyboard stop.
private class ResultCursor(
    val groups: List<MergeResultGroup>,
    start: Int,
) {
    var position by mutableIntStateOf(start)
    val file: Int get() = groups.binarySearch { if (it.first <= position) -1 else 1 }.inv() - 1

    fun move(
        step: Int,
        collapsed: Set<Int>,
    ) {
        val current = file
        val group = groups[current]
        if (current !in collapsed && position + step in group.first until group.first + group.count) {
            position += step
            return
        }
        val next = (current + step).mod(groups.size)
        if (next == current && current in collapsed) return
        val destination = groups[next]
        position = if (step > 0) destination.first else destination.first + destination.count - 1
    }
}

@Composable
private fun ResultMenu(
    results: MergeMatches,
    height: Int,
    collapsed: Set<Int>,
    onCollapse: (Set<Int>) -> Unit,
    finish: (Int?) -> Unit,
) {
    val cursor = remember(results) { ResultCursor(results.resultGroups(), results.index) }
    val groups = cursor.groups

    fun toggle(file: Int) {
        onCollapse(if (file in collapsed) collapsed - file else collapsed + file)
    }

    fun setAll(close: Boolean) {
        onCollapse(if (close) groups.indices.toSet() else emptySet())
    }

    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, height + with(LocalDensity.current) { Spacing.sm.dp.roundToPx() }),
        onDismissRequest = { finish(null) },
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            when (event.key) {
                Key.DirectionDown -> {
                    cursor.move(1, collapsed)
                }

                Key.DirectionUp -> {
                    cursor.move(-1, collapsed)
                }

                Key.MoveHome -> {
                    cursor.position = 0
                }

                Key.MoveEnd -> {
                    cursor.position = results.count - 1
                }

                Key.DirectionLeft -> {
                    if (event.isShiftPressed) setAll(true) else onCollapse(collapsed + cursor.file)
                }

                Key.DirectionRight -> {
                    if (event.isShiftPressed) setAll(false) else onCollapse(collapsed - cursor.file)
                }

                Key.Escape, Key.Tab -> {
                    finish(null)
                }

                Key.Enter, Key.NumPadEnter, Key.Spacebar -> {
                    if (cursor.file in collapsed) toggle(cursor.file) else finish(cursor.position)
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
            if (groups.size > 1) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${groups.size} files · ${results.count} matches",
                        Modifier.weight(1f),
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 12.sp,
                    )
                    IntelliJButton("Expand all", { setAll(false) }, enabled = collapsed.isNotEmpty())
                    IntelliJButton("Collapse all", { setAll(true) }, enabled = collapsed.size < groups.size)
                }
            }
            ResultList(results, cursor, collapsed, ::toggle) { finish(it) }
        }
    }
}

@Composable
private fun ResultList(
    results: MergeMatches,
    cursor: ResultCursor,
    collapsed: Set<Int>,
    toggle: (Int) -> Unit,
    choose: (Int) -> Unit,
) {
    val groups = cursor.groups
    // Keep a single offset per file, including its heading, even for very frequent matches.
    val offsets =
        remember(groups, collapsed) {
            groups.indices.runningFold(0) { start, file ->
                start + 1 + if (file in collapsed) 0 else groups[file].count
            }
        }
    val file = cursor.file
    val closed = file in collapsed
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
                val folded = index in collapsed
                stickyHeader(key = -index - 1) {
                    ResultHeader(group, folded, folded && index == cursor.file) { toggle(index) }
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
        Text(
            group.path,
            modifier = Modifier.weight(1f),
            fontFamily = JetaProgFonts.codeFont,
            fontSize = 12.sp,
            color = colors.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
        )
        Text(
            if (group.count == 1) "1 match" else "${group.count} matches",
            modifier = Modifier.padding(end = Spacing.sm.dp),
            color = if (selected) colors.textPrimary else colors.textSecondary,
            fontSize = 12.sp,
        )
    }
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
