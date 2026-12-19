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

// Store only the matching columns, even for a frequent single-character query.
internal class MergeMatchRow(
    val item: Int,
    val first: Int,
    val starts: IntArray,
    val ends: IntArray,
    val left: Int,
)

internal class MergeMatches(
    private val rows: List<MergeMatchRow>,
    val count: Int,
    val error: String? = null,
) {
    var index by mutableIntStateOf(0)
        private set
    var reveal by mutableStateOf(Any())
        private set
    var revealed = false

    fun move(step: Int) {
        if (count == 0) return
        index = (index + step).mod(count)
        reveal = Any()
        revealed = false
    }

    fun row(item: Int): MergeMatchRow? = rows.getOrNull(rows.binarySearchBy(item) { it.item })

    // A match spanning continuation rows appears in each row. Jump to the first one.
    fun target(): Int? {
        val active = index
        val first = rows.binarySearch { if (it.first + it.starts.size <= active) -1 else 1 }.inv()
        return rows.getOrNull(first)?.item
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
    if (query.query.isEmpty()) return MergeMatches(emptyList(), 0)
    val matcher =
        TextSearchMatcher.compile(query)?.toPattern()?.matcher("")
            ?: return MergeMatches(emptyList(), 0, "Invalid regular expression")
    val rows = mutableListOf<MergeMatchRow>()
    var count = 0
    var item = 0

    fun scan(
        text: String,
        parts: List<String>,
        path: Boolean = false,
    ) {
        matcher.reset(if (query.regex) RegexInput(text, checkActive) else text)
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
                while (found && matcher.start() < end) {
                    // A continued match keeps its ordinal until its final fragment.
                    starts.add(left + matcher.start() - start)
                    ends.add(minOf(right, left + matcher.end() - start))
                    if (matcher.end() > end) break
                    count++
                    found = matcher.findNonEmpty()
                }
                rows += MergeMatchRow(item, first, starts.build().toArray(), ends.build().toArray(), left)
            }
            start = end
            item++
        }
    }

    for (file in files) {
        scan(file.relative, listOf(file.relative), path = true)
        val lines = file.lines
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
    }
    return MergeMatches(rows, count)
}

internal class MergeSearch {
    var query by mutableStateOf<TextSearchQuery?>(null)
    val field = FocusRequester()
    var focused by mutableStateOf(false)

    fun open() {
        if (query == null) query = TextSearchQuery("") else field.requestFocus()
    }

    fun close(focus: FocusRequester) {
        focus.requestFocus()
        focused = false
        query = null
    }

    fun handle(
        event: KeyEvent,
        matches: MergeMatches?,
        focus: FocusRequester,
    ): Boolean {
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
                        ?: MergeMatches(emptyList(), 0, "Search timed out. Simplify the expression.")
                } catch (_: StackOverflowError) {
                    MergeMatches(emptyList(), 0, "Regular expression is too complex")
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
    val row = results?.row(item)
    val active = if (row != null) results.index - row.first else -1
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
    if (column != null && column >= row.left) {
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
