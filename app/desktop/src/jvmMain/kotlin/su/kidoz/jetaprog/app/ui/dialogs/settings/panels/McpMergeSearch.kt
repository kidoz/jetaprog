package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.mcp.McpMergeDiff
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.panels.SearchOptionToggle
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.TextSearchMatcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import java.util.regex.Matcher
import java.util.stream.IntStream
import kotlin.time.Duration.Companion.seconds

// Keep the logical text once per matching line, shared by every fragment and occurrence.
internal class MergeMatchRow(
    val item: Int,
    val first: Int,
    val starts: IntArray,
    val ends: IntArray,
    val left: Int,
    val source: String,
    val offset: Int,
    val continuedEnd: Int?,
) {
    fun result(
        file: McpMergeDiff,
        column: Int,
        target: Int,
    ): MergeSearchResult {
        val start = offset + starts[column]
        val end = if (column == ends.lastIndex && continuedEnd != null) continuedEnd else offset + ends[column]
        return MergeSearchResult(
            file.relative,
            file.lines.getOrNull(item - 1)?.firstOrNull(),
            file.lineNumber(item - 1, starts[column]),
            source,
            start,
            end,
            target,
        )
    }
}

/** Local row and match positions let a filtered preview reuse a single search. */
internal class MergeFileHits(
    val rows: List<MergeMatchRow>,
    val count: Int,
)

internal class MergeMatches(
    private val hits: Map<McpMergeDiff, MergeFileHits> = emptyMap(),
    val error: String? = null,
    private val cursor: MutableIntState = mutableIntStateOf(0),
) {
    private val files = hits.keys.toList()
    private val groups = hits.values.toList()
    private val items = files.runningFold(0) { start, file -> start + file.lines.size + 1 }
    private val ordinals = groups.runningFold(0) { first, group -> first + group.count }
    val count = ordinals.last()
    var index by cursor
        private set
    var reveal by mutableStateOf(Any())
        private set
    var revealed = false

    fun move(step: Int) {
        if (count > 0) choose((index + step).mod(count))
    }

    fun choose(position: Int) {
        require(position in 0 until count)
        index = position
        reveal = Any()
        revealed = false
    }

    fun countIn(file: McpMergeDiff): Int = hits[file]?.count ?: 0

    fun resultGroups(): List<MergeResultGroup> =
        files.mapIndexedNotNull { index, file ->
            val total = groups[index].count
            if (total == 0) null else MergeResultGroup(file.relative, ordinals[index], total)
        }

    fun showing(files: List<McpMergeDiff>): MergeMatches {
        if (hits.isEmpty() || files.size == hits.size) return this
        val selected = files.associateWith { hits.getValue(it) }
        // Hiding files without hits leaves the match order unchanged.
        val preserve = selected.values.sumOf { it.count } == count
        return MergeMatches(selected, cursor = if (preserve) cursor else mutableIntStateOf(0))
    }

    // Take the last equal offset because files with no matches share an ordinal.
    private fun List<Int>.fileAt(position: Int): Int = binarySearch { if (it <= position) -1 else 1 }.inv() - 1

    fun row(item: Int): MergeMatchRow? {
        val file = items.fileAt(item)
        val rows = groups.getOrNull(file)?.rows ?: return null
        val row = rows.getOrNull(rows.binarySearchBy(item - items[file]) { it.item }) ?: return null
        return MergeMatchRow(
            item,
            row.first + ordinals[file],
            row.starts,
            row.ends,
            row.left,
            row.source,
            row.offset,
            row.continuedEnd,
        )
    }

    // A match spanning continuation rows appears in each row. Jump to the first one.
    fun target(): Int? = if (count == 0) null else result(index).target

    fun result(position: Int): MergeSearchResult {
        require(position in 0 until count)
        val file = ordinals.fileAt(position)
        val active = position - ordinals[file]
        val rows = groups[file].rows
        val first = rows.binarySearch { if (it.first + it.starts.size <= active) -1 else 1 }.inv()
        val row = rows[first]
        return row.result(files[file], active - row.first, items[file] + row.item)
    }
}

// Let cancellation interrupt backtracking inside Matcher.find(), even on a single long line.
private class RegexInput(
    private val text: String,
    private val checkActive: () -> Unit,
) : CharSequence by text {
    private var reads = 0

    override fun get(index: Int): Char {
        if (++reads % 4096 == 0) checkActive()
        return text[index]
    }

    override fun toString(): String = text
}

// Like Find in Files, only count matches that can be highlighted.
private fun Matcher.findNonEmpty(): Boolean {
    while (find()) {
        if (start() < end()) return true
    }
    return false
}

/** Search the displayed path and escaped text, skipping diff metadata and joining continued fragments. */
internal fun findMergeMatches(
    files: List<McpMergeDiff>,
    query: TextSearchQuery,
    checkActive: () -> Unit = {},
): MergeMatches {
    if (query.query.isEmpty()) return MergeMatches()
    val matcher =
        TextSearchMatcher.compile(query)?.toPattern()?.matcher("")
            ?: return MergeMatches(error = "Invalid regular expression")
    return MergeMatches(files.associateWith { it.findHits(matcher, query.regex, checkActive) })
}

private fun McpMergeDiff.findHits(
    matcher: Matcher,
    regex: Boolean,
    checkActive: () -> Unit,
): MergeFileHits {
    val rows = mutableListOf<MergeMatchRow>()
    var count = 0
    var item = 0

    fun scan(
        text: String,
        parts: List<String>,
        path: Boolean = false,
    ) {
        matcher.reset(if (regex) RegexInput(text, checkActive) else text)
        var found = matcher.findNonEmpty()
        var start = 0
        for (part in parts) {
            checkActive()
            val left = if (path) 0 else part.indexOf('"') + 1
            val right = if (left == 0) part.length else part.lastIndex
            val end = start + right - left
            val first = count
            if (found && matcher.start() < end) {
                val starts = IntStream.builder()
                val ends = IntStream.builder()
                var continuedEnd: Int? = null
                while (found && matcher.start() < end) {
                    // A continued match keeps its ordinal until its final fragment.
                    starts.add(left + matcher.start() - start)
                    ends.add(minOf(right, left + matcher.end() - start))
                    if (matcher.end() > end) {
                        continuedEnd = matcher.end()
                        break
                    }
                    count++
                    found = matcher.findNonEmpty()
                }
                rows +=
                    MergeMatchRow(
                        item,
                        first,
                        starts.build().toArray(),
                        ends.build().toArray(),
                        left,
                        text,
                        start - left,
                        continuedEnd,
                    )
            }
            start = end
            item++
        }
    }

    scan(relative, listOf(relative), path = true)
    var line = 0
    while (line < lines.size) {
        checkActive()
        val first = line++
        if (lines[first].startsWith("@@")) {
            item++
            continue
        }
        while (line < lines.size && lines[line].startsWith("↳ ", 2)) line++
        val parts = lines.subList(first, line)
        val text = parts.joinToString("") { it.substringAfter('"').substringBeforeLast('"') }
        scan(text, parts)
    }
    return MergeFileHits(rows, count)
}

private const val MAX_RECENT_FILTERS = 10
internal val openMergeMenu = KeyboardShortcut(Key.DirectionDown, alt = true)

internal fun List<String>.matchingFilters(query: String): List<String> =
    if (query.isEmpty()) this else filter { it.contains(query, ignoreCase = true) }

internal data class PinnedFileFilter(
    val pattern: String,
    val name: String = "",
) {
    fun matches(query: String): Boolean =
        pattern.contains(query, ignoreCase = true) || name.contains(query, ignoreCase = true)
}

internal class MergeSearch {
    var query by mutableStateOf<TextSearchQuery?>(null)
    val field = FocusRequester()
    var focused by mutableStateOf(false)
    var expanded by mutableStateOf(false)
    var recentFilters by mutableStateOf(emptyList<String>())
        private set
    var pins by mutableStateOf(emptyList<PinnedFileFilter>())
        private set
    val pinnedFilters by derivedStateOf { pins.map { it.pattern } }
    val hasFilterHistory: Boolean get() = pinnedFilters.isNotEmpty() || recentFilters.isNotEmpty()

    // Keep paths local to this preview, including when Find is edited or reopened.
    fun recordFilter(value: String) {
        val filter = value.trim()
        if (filter.isEmpty() || filter in pinnedFilters || McpMergePathFilter(filter).isEmpty) return
        recentFilters = (listOf(filter) + recentFilters).distinct().take(MAX_RECENT_FILTERS)
    }

    fun toggleFilterPin(value: String) {
        val filter = value.trim()
        if (filter in pinnedFilters) {
            pins = pins.filterNot { it.pattern == filter }
            recordFilter(filter)
        } else if (!McpMergePathFilter(filter).isEmpty) {
            recentFilters = recentFilters - filter
            pins = listOf(PinnedFileFilter(filter)) + pins
        }
    }

    fun matchingPins(query: String): List<PinnedFileFilter> =
        if (query.isEmpty()) {
            pins
        } else {
            pins.filter {
                it.matches(query)
            }
        }

    fun pinEditError(
        original: PinnedFileFilter,
        filter: McpMergePathFilter,
    ): String? =
        when {
            original !in pins -> "This pin has changed. Reopen it to edit."
            filter.isEmpty -> "Enter a file pattern."
            filter.pattern != original.pattern && filter.pattern in pinnedFilters -> "This pattern is already pinned."
            else -> null
        }

    fun editPin(
        original: PinnedFileFilter,
        pattern: String,
        name: String,
    ): PinnedFileFilter? {
        val filter = McpMergePathFilter(pattern)
        if (pinEditError(original, filter) != null) return null
        val replacement = PinnedFileFilter(filter.pattern, name.trim())
        pins = pins.map { if (it == original) replacement else it }
        recentFilters = recentFilters - replacement.pattern
        return replacement
    }

    fun movePinnedFilter(
        source: String,
        target: String,
        visible: List<String> = pinnedFilters,
    ) {
        val from = visible.indexOf(source)
        val to = visible.indexOf(target)
        if (from < 0 || to < 0 || from == to) return
        // Ignore stale drops and leave hidden pins in their original positions.
        val included = visible.toSet()
        val matches = pins.filter { it.pattern in included }
        if (matches.map { it.pattern } != visible) return
        val moved = matches.toMutableList().apply { add(to, removeAt(from)) }.iterator()
        pins = pins.map { if (it.pattern in included) moved.next() else it }
    }

    fun clearRecentFilters() {
        recentFilters = emptyList()
    }

    fun open() {
        if (query == null) query = TextSearchQuery("") else field.requestFocus()
    }

    fun close(focus: FocusRequester) {
        focus.requestFocus()
        focused = false
        expanded = false
        query = null
    }

    fun handle(
        event: KeyEvent,
        matches: MergeMatches?,
        focus: FocusRequester,
    ): Boolean {
        if (openMergeMenu.matches(event) && matches != null && matches.count > 0) {
            expanded = true
            return true
        }
        if (event.isAltPressed) return false
        if (event.isCtrlPressed || event.isMetaPressed) {
            if (event.key != Key.F || event.isShiftPressed) return false
            open()
            return true
        }
        if (query == null) return false
        val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
        when {
            event.key == Key.Escape -> close(focus)
            event.key == Key.F3 || (focused && enter) -> matches?.move(if (event.isShiftPressed) -1 else 1)
            else -> return false
        }
        return true
    }
}

@Composable
internal fun rememberMergeMatches(
    files: List<McpMergeDiff>,
    query: TextSearchQuery?,
): MergeMatches? {
    if (query == null || query.query.isEmpty()) return null
    var matches by remember(files, query) { mutableStateOf<MergeMatches?>(null) }
    LaunchedEffect(files, query) {
        matches =
            withContext(Dispatchers.Default) {
                if (!query.regex) return@withContext findMergeMatches(files, query) { ensureActive() }
                try {
                    withTimeoutOrNull(2.seconds) { findMergeMatches(files, query) { ensureActive() } }
                        ?: MergeMatches(error = "Search timed out. Simplify the expression.")
                } catch (_: StackOverflowError) {
                    MergeMatches(error = "Regular expression is too complex")
                }
            }
    }
    return matches
}

@Composable
internal fun MergeSearchBar(
    search: MergeSearch,
    results: MergeMatches?,
    focus: FocusRequester,
) {
    val request = search.query ?: return
    LaunchedEffect(search) { search.field.requestFocus() }
    val count = results?.count ?: 0
    val status =
        when {
            request.query.isEmpty() || results?.error != null -> ""
            results == null -> "Searching…"
            count == 0 -> "No matches"
            else -> "${results.index + 1} of $count"
        }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IntelliJTextField(
            value = request.query,
            onValueChange = { search.query = request.copy(query = it) },
            placeholder = "Find in preview",
            error = results?.error,
            modifier = Modifier.weight(1f),
            inputModifier =
                Modifier
                    .focusRequester(search.field)
                    .onFocusChanged { search.focused = it.isFocused }
                    .semantics { contentDescription = "Find in preview" },
        )
        Text(
            status,
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
            },
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )
        if (results != null && count > 0) MergeResultsPicker(search, results)
        SearchOptionToggle("Aa", "Match case", request.caseSensitive) {
            search.query = request.copy(caseSensitive = !request.caseSensitive)
            search.field.requestFocus()
        }
        SearchOptionToggle("W", "Whole words", request.wholeWord) {
            search.query = request.copy(wholeWord = !request.wholeWord)
            search.field.requestFocus()
        }
        SearchOptionToggle(".*", "Regular expression", request.regex) {
            search.query = request.copy(regex = !request.regex)
            search.field.requestFocus()
        }
        ToolWindowButton(
            Icons.Filled.KeyboardArrowUp,
            { results?.move(-1) },
            "Previous match (Shift+F3)",
            enabled = count > 0,
        )
        ToolWindowButton(Icons.Filled.KeyboardArrowDown, { results?.move(1) }, "Next match (F3)", enabled = count > 0)
        ToolWindowButton(Icons.Filled.Close, { search.close(focus) }, "Close find (Esc)")
    }
}

@Composable
internal fun MergePreviewText(
    text: String,
    item: Int,
    results: MergeMatches?,
    modifier: Modifier,
    color: Color,
    fontSize: TextUnit,
) {
    val colors = LocalIntelliJColors.current
    val row = remember(results, item) { results?.row(item) }
    val active = if (row != null && results != null) results.index - row.first else -1
    val content =
        remember(text, row, active, colors) {
            buildAnnotatedString {
                append(text)
                if (row == null) return@buildAnnotatedString
                val found = SpanStyle(background = colors.editorSelection, color = colors.textPrimary)
                val current =
                    SpanStyle(
                        background = colors.findMatchStripe,
                        color = colors.buttonPrimaryForeground,
                        textDecoration = TextDecoration.Underline,
                    )
                row.starts.forEachIndexed { index, start ->
                    val style = if (index == active) current else found
                    addStyle(style, maxOf(row.left, start), row.ends[index])
                }
            }
        }
    val requester = remember { BringIntoViewRequester() }
    var layout by remember(content) { mutableStateOf<TextLayoutResult?>(null) }
    val column = row?.starts?.getOrNull(active)
    if (column != null && column >= row.left && results != null) {
        LaunchedEffect(results.reveal, layout) {
            val rect = layout?.getBoundingBox(column) ?: return@LaunchedEffect
            if (!results.revealed) {
                requester.bringIntoView(rect)
                results.revealed = true
            }
        }
    }
    Text(
        content,
        modifier = modifier.bringIntoViewRequester(requester),
        onTextLayout = { layout = it },
        fontFamily = JetaProgFonts.codeFont,
        fontSize = fontSize,
        color = color,
    )
}
