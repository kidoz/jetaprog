package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.panels.SearchOptionToggle
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.search.TextSearchMatcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery

internal data class DiskHit(
    val row: Int,
    val disk: Boolean,
    val match: FindMatch,
)

/** Search the source text before whitespace rendering. Visit each aligned row from left to right. */
internal fun findDiskMatches(
    diff: DiskDiff,
    query: TextSearchQuery,
    checkActive: () -> Unit = {},
): List<DiskHit> {
    // Compile once per search, using the same literal escaping and word boundaries as Find in Files.
    val matcher = TextSearchMatcher.compile(query)?.toPattern()?.matcher("") ?: return emptyList()
    val hits = mutableListOf<DiskHit>()

    fun scan(
        row: Int,
        disk: Boolean,
        text: String,
    ) {
        matcher.reset(text)
        while (matcher.find()) {
            hits += DiskHit(row, disk, FindMatch(matcher.start(), matcher.end()))
            if (hits.size % 512 == 0) checkActive()
        }
    }
    for (row in diff.editor.indices) {
        if (row % 256 == 0) checkActive()
        scan(row, false, diff.editor[row].text)
        scan(row, true, diff.disk[row].text)
    }
    return hits
}

/** One reveal per navigation command, even when the selected row is recycled by the lazy list. */
internal class DiskSearchTarget(
    val hit: DiskHit,
) {
    var revealed = false
}

internal class DiskMatches(
    val hits: List<DiskHit>,
) {
    var index by mutableStateOf(0)
        private set
    var target by mutableStateOf(hits.firstOrNull()?.let(::DiskSearchTarget))
        private set

    fun move(step: Int) {
        if (hits.isEmpty()) return
        index = (index + step + hits.size) % hits.size
        reveal()
    }

    fun reveal() {
        target = hits.getOrNull(index)?.let(::DiskSearchTarget)
    }

    /** Binary search keeps row rendering independent of the number of matches above the viewport. */
    fun cell(
        row: Int,
        disk: Boolean,
    ): List<DiskHit> {
        val first =
            hits
                .binarySearch { hit ->
                    if (hit.row < row || (hit.row == row && !hit.disk && disk)) -1 else 1
                }.inv()
        var end = first
        while (end < hits.size && hits[end].row == row && hits[end].disk == disk) end++
        return hits.subList(first, end)
    }
}

internal class DiskSearch {
    var query by mutableStateOf<TextSearchQuery?>(null)
    val field = FocusRequester()
    var focused by mutableStateOf(false)

    fun open() {
        if (query == null) query = TextSearchQuery("") else field.requestFocus()
    }

    fun close(safe: FocusRequester) {
        query = null
        focused = false
        safe.requestFocus()
    }

    fun handleKey(
        event: KeyEvent,
        matches: DiskMatches?,
        safe: FocusRequester,
    ): Boolean {
        val down = event.type == KeyEventType.KeyDown
        if (event.isAltPressed) return false
        if (event.isCtrlPressed || event.isMetaPressed) {
            if (event.key != Key.F || event.isShiftPressed) return false
            if (down) open()
            return true
        }
        if (query == null) return false
        if (event.key == Key.Escape) {
            if (event.type == KeyEventType.KeyUp) close(safe)
            return true
        }
        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
        if (event.key == Key.F3 || (focused && enter)) {
            if (down) matches?.move(if (event.isShiftPressed) -1 else 1)
            return true
        }
        return false
    }
}

@Composable
internal fun rememberDiskMatches(
    diff: DiskDiff?,
    query: TextSearchQuery?,
    large: Boolean,
    list: LazyListState,
): DiskMatches? {
    if (diff == null || query == null || query.query.isEmpty()) return null
    var matches by remember(diff, query) {
        mutableStateOf(if (large) null else DiskMatches(findDiskMatches(diff, query)))
    }
    LaunchedEffect(diff, query) {
        if (large) {
            matches = withContext(Dispatchers.Default) { DiskMatches(findDiskMatches(diff, query) { ensureActive() }) }
        }
    }
    val target = matches?.target
    LaunchedEffect(target, list) {
        val row = target?.hit?.row ?: return@LaunchedEffect
        if (list.layoutInfo.visibleItemsInfo.none { it.index == row }) list.scrollToItem(row)
    }
    return matches
}

@Composable
internal fun DiskSearchBar(
    search: DiskSearch,
    matches: DiskMatches?,
    safe: FocusRequester,
) {
    val request = search.query ?: return
    val query = request.query
    val colors = LocalIntelliJColors.current
    LaunchedEffect(search) { search.field.requestFocus() }
    val count = matches?.hits?.size ?: 0
    val status =
        when {
            query.isEmpty() -> {
                ""
            }

            matches == null -> {
                "Searching…"
            }

            count == 0 -> {
                "No matches"
            }

            else -> {
                val side = if (matches.target?.hit?.disk == true) "Disk" else "Editor"
                "${matches.index + 1} of $count · $side"
            }
        }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IntelliJTextField(
            value = query,
            onValueChange = { search.query = request.copy(query = it) },
            modifier = Modifier.weight(1f),
            placeholder = "Find in both panes",
            inputModifier =
                Modifier
                    .focusRequester(search.field)
                    .onFocusChanged { search.focused = it.isFocused }
                    .semantics { contentDescription = "Find in both panes" },
            trailingContent = {
                if (status.isNotEmpty()) {
                    Text(
                        status,
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = colors.textSecondary,
                    )
                }
            },
        )
        SearchOptionToggle(
            label = "Aa",
            description = "Match case",
            selected = request.caseSensitive,
            onToggle = { search.query = request.copy(caseSensitive = !request.caseSensitive) },
        )
        SearchOptionToggle(
            label = "W",
            description = "Whole words",
            selected = request.wholeWord,
            onToggle = { search.query = request.copy(wholeWord = !request.wholeWord) },
        )
        ToolWindowButton(
            Icons.Filled.KeyboardArrowUp,
            { matches?.move(-1) },
            "Previous match (Shift+F3)",
            enabled = count > 0,
        )
        ToolWindowButton(Icons.Filled.KeyboardArrowDown, { matches?.move(1) }, "Next match (F3)", enabled = count > 0)
        ToolWindowButton(Icons.Filled.Close, { search.close(safe) }, "Close find (Esc)")
    }
}
