package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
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

/** One occurrence, resolved on demand from the visible files' match index. */
internal class MergeSearchResult(
    val path: String,
    val sign: Char?,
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
    Box(Modifier.onSizeChanged { height = it.height }) {
        SearchOptionToggle("Results", label, search.expanded) { search.expanded = !search.expanded }
        if (search.expanded) {
            key(results) {
                ResultMenu(results, height) { position ->
                    if (position != null) results.choose(position)
                    search.expanded = false
                    search.field.requestFocus()
                }
            }
        }
    }
}

@Composable
private fun ResultMenu(
    results: MergeMatches,
    height: Int,
    finish: (Int?) -> Unit,
) {
    var cursor by remember { mutableIntStateOf(results.index) }
    Popup(
        alignment = Alignment.TopCenter,
        offset = IntOffset(0, height + with(LocalDensity.current) { Spacing.sm.dp.roundToPx() }),
        onDismissRequest = { finish(null) },
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            when (event.key) {
                Key.DirectionDown -> cursor = (cursor + 1).mod(results.count)
                Key.DirectionUp -> cursor = (cursor - 1).mod(results.count)
                Key.MoveHome -> cursor = 0
                Key.MoveEnd -> cursor = results.count - 1
                Key.Escape, Key.Tab -> finish(null)
                Key.Enter, Key.NumPadEnter, Key.Spacebar -> finish(cursor)
                else -> return@Popup false
            }
            true
        },
    ) {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = cursor)
        LaunchedEffect(cursor) { list.revealSelection(cursor) }
        Box(
            Modifier
                .width(Dimensions.popupListWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(vertical = Spacing.xs.dp),
        ) {
            LazyColumn(state = list) {
                items(results.count) { position ->
                    ResultRow(results, position, cursor == position) { finish(position) }
                }
            }
            Box(Modifier.matchParentSize()) {
                VerticalScrollbar(rememberScrollbarAdapter(list), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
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
                    result.path,
                    modifier = Modifier.weight(1f),
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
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
