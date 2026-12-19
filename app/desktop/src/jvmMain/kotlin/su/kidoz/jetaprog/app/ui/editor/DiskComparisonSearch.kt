package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.panels.SearchOptionToggle
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.search.TextSearchMatcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery

internal enum class DiskSearchScope {
    ALL,
    CHANGES,
    CHANGES_WITH_ENDINGS,
}

internal data class DiskHit(
    val row: Int,
    val disk: Boolean,
    val match: FindMatch,
)

/** Search the source text before whitespace rendering. Visit each aligned row from left to right. */
internal fun findDiskMatches(
    diff: DiskDiff,
    query: TextSearchQuery,
    scope: DiskSearchScope = DiskSearchScope.ALL,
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
    val includeEndings = scope == DiskSearchScope.CHANGES_WITH_ENDINGS
    for (row in diff.editor.indices) {
        if (row % 256 == 0) checkActive()
        if (scope != DiskSearchScope.ALL && !diff.isChanged(row, includeEndings)) continue
        scan(row, false, diff.editor[row].text)
        scan(row, true, diff.disk[row].text)
    }
    return hits
}

/** One reveal per navigation command, even when the selected row is recycled by the lazy list. */
internal class DiskSearchTarget(
    val hit: DiskHit,
    val keepFolded: Boolean = false,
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

    fun selectFold(destination: Int) {
        index = destination
        target = DiskSearchTarget(hits[index], keepFolded = true)
    }

    fun countIn(rows: IntRange): Int {
        val indices = indicesIn(rows)
        return indices.last - indices.first + 1
    }

    /** Occurrences on both sides of the hidden rows, without scanning or copying the hit list. */
    fun indicesIn(rows: IntRange): IntRange {
        if (rows.isEmpty()) return IntRange.EMPTY
        val first = hits.binarySearch { if (it.row < rows.first) -1 else 1 }.inv()
        val end = hits.binarySearch { if (it.row <= rows.last) -1 else 1 }.inv()
        return first until end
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

internal enum class FoldDirection(
    val label: String,
    val shortcut: KeyboardShortcut,
) {
    PREVIOUS("Previous matching fold", KeyboardShortcut(Key.F3, alt = true, shift = true)),
    NEXT("Next matching fold", KeyboardShortcut(Key.F3, alt = true)),
}

@Composable
internal fun MatchingFoldButtons(
    position: Int?,
    total: Int,
    backShortcut: KeyboardShortcut?,
    onMove: (FoldDirection) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            when {
                position != null -> "Fold $position of $total"
                total == 1 -> "1 matching fold"
                else -> "$total matching folds"
            },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            maxLines = 1,
            style = MaterialTheme.typography.labelMedium,
            color = LocalIntelliJColors.current.textSecondary,
        )
        for (direction in FoldDirection.entries) {
            val label = direction.label
            val key = direction.shortcut.takeUnless { it == backShortcut }?.toDisplayString(DefaultKeymap.isMac)
            ToolWindowButton(
                if (direction == FoldDirection.NEXT) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                { onMove(direction) },
                label,
                tooltipText = if (key == null) label else "$label ($key)",
            )
        }
    }
}

internal class DiskSearch {
    var query by mutableStateOf<TextSearchQuery?>(null)
    var changesOnly by mutableStateOf(false)
    val field = FocusRequester()
    var focused by mutableStateOf(false)

    fun open() {
        if (query == null) query = TextSearchQuery("") else field.requestFocus()
    }

    fun close(safe: FocusRequester) {
        query = null
        changesOnly = false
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
    search: DiskSearch,
    large: Boolean,
    showWhitespace: Boolean,
): DiskMatches? {
    val query = search.query ?: return null
    if (diff == null || query.query.isEmpty()) return null
    val scope =
        when {
            !search.changesOnly -> DiskSearchScope.ALL
            showWhitespace && diff.hasEndingChanges -> DiskSearchScope.CHANGES_WITH_ENDINGS
            else -> DiskSearchScope.CHANGES
        }
    var matches by remember(diff, query, scope) {
        mutableStateOf(if (large) null else DiskMatches(findDiskMatches(diff, query, scope)))
    }
    LaunchedEffect(diff, query, scope) {
        if (large) {
            matches =
                withContext(Dispatchers.Default) {
                    DiskMatches(findDiskMatches(diff, query, scope) { ensureActive() })
                }
        }
    }
    return matches
}

// Do not advertise a binding owned by Find, difference navigation or normal typing.
@Composable
internal fun diskBackShortcut(multipleChanges: Boolean): KeyboardShortcut? {
    val overrides =
        LocalKeymapManager.current
            ?.customShortcuts
            ?.collectAsState()
            ?.value
    val back = overrides?.get(NavigationActions.BACK) ?: DefaultKeymap.shortcuts.getValue(NavigationActions.BACK)
    return back.takeIf {
        when {
            it.alt -> true
            it.ctrl || it.meta -> it.key != Key.F || it.shift
            it.key == Key.F3 || (multipleChanges && it.key == Key.F7) -> false
            else -> it.key.keyCode in Key.F1.keyCode..Key.F12.keyCode
        }
    }
}

@Composable
internal fun DiskSearchBar(
    search: DiskSearch,
    matches: DiskMatches?,
    safe: FocusRequester,
    foldedLine: Int? = null,
    onReturn: (() -> Unit)? = null,
    backShortcut: KeyboardShortcut? = null,
    onGoToFold: (() -> Unit)? = null,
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
                if (search.changesOnly) "No matches in changes" else "No matches"
            }

            else -> {
                val pane = if (matches.target?.hit?.disk == true) "Disk" else "Editor"
                val location = if (foldedLine == null) pane else "$pane line\u00A0$foldedLine · Folded"
                "${matches.index + 1} of $count · $location"
            }
        }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        IntelliJTextField(
            value = query,
            onValueChange = { search.query = request.copy(query = it) },
            modifier = Modifier.weight(1f).widthIn(min = Dimensions.popupSearchWidth.dp / 2),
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
                        Modifier
                            .semantics { liveRegion = LiveRegionMode.Polite }
                            .layout { measurable, constraints ->
                                // Reserve a third of the input for typing even with large line numbers.
                                val reserve = if (constraints.hasBoundedWidth) constraints.maxWidth / 3 else 0
                                val label = measurable.measure(constraints.offset(horizontal = -reserve))
                                layout(label.width, label.height) { label.placeRelative(0, 0) }
                            },
                        color = colors.textSecondary,
                        textAlign = TextAlign.End,
                    )
                }
            },
        )
        if (foldedLine != null && matches?.target != null) {
            IntelliJButton("Reveal match", {
                matches.reveal()
                search.field.requestFocus()
            })
            if (onGoToFold != null) {
                ToolWindowButton(Icons.Filled.MyLocation, onGoToFold, "Go to folded section")
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onReturn != null) {
                val label = "Return to previous position"
                val shortcut = backShortcut?.toDisplayString(DefaultKeymap.isMac)
                ToolWindowButton(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    onReturn,
                    label,
                    modifier = Modifier.semantics { if (shortcut != null) stateDescription = shortcut },
                    tooltipText = if (shortcut == null) label else "Return to position ($shortcut)",
                )
            } else if (foldedLine != null && onGoToFold != null) {
                // Keep Go under the pointer when the return action appears.
                Spacer(Modifier.width(Dimensions.compactActionSize.dp))
            }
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
            IntelliJCheckbox(
                checked = search.changesOnly,
                onCheckedChange = { search.changesOnly = it },
                label = "Changes only",
                modifier = Modifier.padding(horizontal = Spacing.xs.dp),
            )
            ToolWindowButton(
                Icons.Filled.KeyboardArrowUp,
                { matches?.move(-1) },
                "Previous match (Shift+F3)",
                enabled = count > 0,
            )
            ToolWindowButton(
                Icons.Filled.KeyboardArrowDown,
                { matches?.move(1) },
                "Next match (F3)",
                enabled = count > 0,
            )
            ToolWindowButton(Icons.Filled.Close, { search.close(safe) }, "Close find (Esc)")
        }
    }
}
