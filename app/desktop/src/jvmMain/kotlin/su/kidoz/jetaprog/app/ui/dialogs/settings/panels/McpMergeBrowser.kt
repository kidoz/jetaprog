package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.mcp.McpMergeDiff
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.dialogs.settings.LocalPanelFindFocus
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private val previousFile = KeyboardShortcut(Key.DirectionLeft, alt = true)
private val nextFile = KeyboardShortcut(Key.DirectionRight, alt = true)
private val previousChange = KeyboardShortcut(Key.F7, shift = true)
private val nextChange = KeyboardShortcut(Key.F7)

private enum class MergeFilter(
    val label: String,
) {
    ALL("Full diff"),
    CHANGED("Changed files"),
    UNCHANGED("Unchanged files"),
    ADDED("Additions only"),
    REMOVED("Removals only"),
    ;

    fun apply(files: List<McpMergeDiff>): List<McpMergeDiff> =
        when (this) {
            ALL -> files
            CHANGED -> files.filter { it.lines.isNotEmpty() }
            UNCHANGED -> files.filter { it.lines.isEmpty() }
            ADDED -> files.mapNotNull { it.only("+ ") }
            REMOVED -> files.mapNotNull { it.only("- ") }
        }

    // Only the renderer supplies prefixes. Source text is escaped inside each signed row.
    private fun McpMergeDiff.only(prefix: String): McpMergeDiff? {
        val visible =
            buildList {
                var header: String? = null
                for (line in lines) {
                    if (line.startsWith("@@")) header = line
                    if (line.startsWith(prefix)) {
                        header?.let { add(it) }
                        header = null
                        add(line)
                    }
                }
            }
        return if (visible.isEmpty()) null else McpMergeDiff(relative, visible)
    }
}

private class MergeNavigation(
    files: List<McpMergeDiff>,
) {
    val list = LazyListState()
    val offsets = files.runningFold(0) { start, file -> start + 1 + file.lines.size }
    val changes =
        buildList {
            files.forEachIndexed { index, file ->
                file.lines.forEachIndexed { row, line ->
                    if (line.startsWith("@@")) add(offsets[index] + 1 + row)
                }
            }
        }
    var current by mutableIntStateOf(-1)
        private set
    var headerHeight = 0

    fun move(step: Int) {
        if (changes.isEmpty()) return
        current = if (current < 0 && step < 0) changes.lastIndex else (current + step).mod(changes.size)
        list.requestScrollToItem(changes[current], -headerHeight)
    }
}

/** Navigation changes only the visible rows. The footer confirms the original preview snapshot. */
@Composable
internal fun McpMergeBrowser(
    files: List<McpMergeDiff>?,
    busy: Boolean,
    footer: @Composable () -> Unit,
) {
    if (files == null) {
        footer()
        return
    }
    var filter by remember(files) { mutableStateOf(MergeFilter.ALL) }
    val candidates = remember(files, filter) { filter.apply(files) }
    val search = remember(files) { MergeSearch() }
    val hasQuery = !search.query?.query.isNullOrEmpty()
    var matchingOnly by remember(search, hasQuery) { mutableStateOf(false) }
    // Count before file selection so the picker can always show the other files' totals.
    val allResults = rememberMergeMatches(candidates, search.query)
    val counts = allResults?.takeIf { it.error == null }
    val matches =
        remember(candidates, counts, matchingOnly) {
            if (matchingOnly) candidates.filter { (counts?.countIn(it) ?: 0) > 0 } else candidates
        }
    var file by remember(files, filter, matchingOnly, matches) { mutableIntStateOf(-1) }
    val visible = if (file < 0) matches else listOf(matches[file])
    val navigation = remember(visible) { MergeNavigation(visible) }
    val results = remember(allResults, visible) { allResults?.showing(visible) }
    LaunchedEffect(navigation, results?.reveal) {
        results?.target()?.let { item ->
            val margin = if (item in navigation.offsets) 0 else navigation.headerHeight
            navigation.list.requestScrollToItem(item, -margin)
        }
    }
    val focus = remember { FocusRequester() }
    val panelFindFocus = LocalPanelFindFocus.current
    DisposableEffect(panelFindFocus) { onDispose { panelFindFocus?.value = false } }
    LaunchedEffect(files) { focus.requestFocus() }

    fun moveFile(step: Int) {
        if (matches.size < 2) return
        file = if (file < 0 && step < 0) matches.lastIndex else (file + step).mod(matches.size)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .onPreviewKeyEvent { event ->
                when {
                    busy || event.type != KeyEventType.KeyDown -> return@onPreviewKeyEvent false
                    search.handle(event, results, focus) -> return@onPreviewKeyEvent true
                    previousFile.matches(event) && !search.focused -> moveFile(-1)
                    nextFile.matches(event) && !search.focused -> moveFile(1)
                    previousChange.matches(event) -> navigation.move(-1)
                    nextChange.matches(event) -> navigation.move(1)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.focusRequester(focus)
            .onFocusChanged { panelFindFocus?.value = it.hasFocus }
            .focusable(),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        val changed = files.count { it.lines.isNotEmpty() }
        val filtered = file >= 0 || filter != MergeFilter.ALL || matchingOnly
        val legend =
            if (filtered) "Confirm merge includes all files, even hidden changes." else "− Saved text   + Merged result"
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { McpNote("Files changing · $changed of ${files.size}   $legend") }
            if (search.query == null) {
                IntelliJButton("Find", search::open, enabled = !busy)
            } else {
                IntelliJCheckbox(
                    checked = matchingOnly,
                    onCheckedChange = {
                        matchingOnly = it
                        search.field.requestFocus()
                    },
                    label = "Matching files only",
                    enabled = !busy && hasQuery,
                )
            }
        }
        if (changed == 0) McpNote("The saved files already match. Only edit history will change.")
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJButton("Previous file", { moveFile(-1) }, enabled = !busy && matches.size > 1)
            IntelliJDropdown(
                file,
                (-1..matches.lastIndex).toList(),
                { file = it },
                modifier = Modifier.weight(1.6f),
                itemToString = {
                    when {
                        it >= 0 -> {
                            val entry = matches[it]
                            val suffix = if (counts == null) "" else " · ${counts.matchLabel(entry)}"
                            "${it + 1} · ${entry.relative}$suffix"
                        }

                        matchingOnly -> {
                            "Matching files (${matches.size} of ${candidates.size})"
                        }

                        else -> {
                            "All files (${matches.size})"
                        }
                    }
                },
                accessibleLabel = "Preview file",
                enabled = !busy && matches.size > 1,
            )
            IntelliJButton("Next file", { moveFile(1) }, enabled = !busy && matches.size > 1)
            IntelliJDropdown(
                filter,
                MergeFilter.entries,
                { filter = it },
                modifier = Modifier.weight(1f),
                itemToString = { it.label },
                accessibleLabel = "Filter preview",
                enabled = !busy,
            )
        }
        MergeSearchBar(search, results, focus)
        when {
            visible.isNotEmpty() -> {
                key(navigation) {
                    MergeRows(
                        visible,
                        navigation,
                        matches.size > 1,
                        results,
                        search.query != null,
                    )
                }
            }

            candidates.isEmpty() -> {
                McpNote("No files match this filter.")
            }

            counts != null -> {
                McpNote("No files match this search.")
            }
        }
        footer()
    }
}

private fun MergeMatches.matchLabel(file: McpMergeDiff): String {
    val total = countIn(file)
    return if (total == 1) "1 match" else "$total matches"
}

@Composable
private fun MergeRows(
    files: List<McpMergeDiff>,
    navigation: MergeNavigation,
    multipleFiles: Boolean,
    results: MergeMatches?,
    searching: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val current = navigation.current
    val active = navigation.changes.getOrNull(current)
    val mac = DefaultKeymap.isMac
    val count = navigation.changes.size
    val hints =
        buildList {
            if (count > 0) {
                add(if (active == null) "Changes · $count" else "Change ${current + 1} of $count")
                add("Previous / next  ${previousChange.toDisplayString(mac)} / ${nextChange.toDisplayString(mac)}")
            }
            if (multipleFiles) add("Files  ${previousFile.toDisplayString(mac)} / ${nextFile.toDisplayString(mac)}")
        }
    if (!searching && hints.isNotEmpty()) McpNote(hints.joinToString("    "))
    LazyColumn(
        Modifier.fillMaxWidth().heightIn(max = Dimensions.bottomPanelInitialHeight.dp),
        state = navigation.list,
    ) {
        files.forEachIndexed { index, file ->
            stickyHeader {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceContainer)
                        .onSizeChanged { navigation.headerHeight = it.height }
                        .padding(vertical = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    MergePreviewText(
                        file.relative + if (file.lines.isEmpty()) " · Unchanged" else "",
                        navigation.offsets[index],
                        results,
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp,
                        color = colors.textPrimary,
                    )
                    if (results != null && results.error == null) {
                        Text(results.matchLabel(file), color = colors.textSecondary, fontSize = 12.sp)
                    }
                }
            }
            itemsIndexed(file.lines) { row, line ->
                val item = navigation.offsets[index] + 1 + row
                MergeDiffLine(line, item, active == item, results)
            }
        }
    }
}

@Composable
private fun MergeDiffLine(
    line: String,
    item: Int,
    active: Boolean,
    results: MergeMatches?,
) {
    val colors = LocalIntelliJColors.current
    val (background, foreground) =
        when {
            active -> colors.selectionBackground to colors.textPrimary
            line.startsWith("+ ") -> colors.diffAddedBackground to colors.diffAddedText
            line.startsWith("- ") -> colors.diffRemovedBackground to colors.diffRemovedText
            else -> colors.background to colors.textSecondary
        }
    MergePreviewText(
        line,
        item,
        results,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(background)
                .semantics { if (line.startsWith("@@")) selected = active }
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        fontSize = 12.sp,
        color = foreground,
    )
}
