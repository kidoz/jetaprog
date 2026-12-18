package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FindReplace
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.ToolWindowPath
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.ReplaceInFilesSummary
import su.kidoz.jetaprog.app.viewmodel.TextSearchState
import su.kidoz.jetaprog.app.viewmodel.TextSearchViewModel
import su.kidoz.jetaprog.editor.search.FileReplacementPreview
import su.kidoz.jetaprog.editor.search.FileTextMatches
import su.kidoz.jetaprog.editor.search.ProjectReplacementPreview
import su.kidoz.jetaprog.editor.search.ReplacementMatch
import su.kidoz.jetaprog.editor.search.TextSearchMatch
import su.kidoz.jetaprog.editor.search.TextSearchMatcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery

/**
 * Project-wide full-text search and replacement ("Find in Files").
 *
 * @param viewModel the search view model.
 * @param onOpenMatch invoked with (filePath, line, column) when a match is clicked.
 * @param modifier the layout modifier.
 * @param dirtyOpenPaths open files with unsaved changes; they are excluded
 *   from Replace in Files so their buffers cannot clobber the replacements.
 * @param onFilesReplaced invoked with the rewritten paths once a replace run
 *   finishes, so open editors can reload their buffers from disk.
 */
@Composable
public fun FindInFilesPanel(
    viewModel: TextSearchViewModel,
    onOpenMatch: (String, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
    dirtyOpenPaths: Set<String> = emptySet(),
    onFilesReplaced: (List<String>) -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val viewports = rememberWorkspaceViewports()
    var replaceMode by viewports::replaceMode
    val queryFocus = remember { FocusRequester() }
    val resultsFocus = remember { FocusRequester() }
    LaunchedEffect(viewModel) { queryFocus.requestFocus() }
    val query = TextSearchQuery(state.query, state.caseSensitive, state.regex, state.wholeWord)
    LaunchedEffect(query) {
        if (viewports.search?.query != query) viewports.search = null
    }
    val invalidRegex =
        remember(query) {
            state.regex && state.query.isNotEmpty() && TextSearchMatcher.compile(query) == null
        }

    state.replaceSummary?.let { summary ->
        if (summary.replacedPaths.isNotEmpty()) {
            LaunchedEffect(summary) { onFilesReplaced(summary.replacedPaths) }
        }
    }

    Column(modifier = modifier.fillMaxSize().background(LocalIntelliJColors.current.background)) {
        ToolWindowHeader("Find in Files") {
            ToolWindowButton(
                icon = Icons.Default.FindReplace,
                onClick = { replaceMode = !replaceMode },
                contentDescription = "Toggle replace in files",
                enabled = !state.isReplacing,
                tint = if (replaceMode) LocalIntelliJColors.current.accent else LocalIntelliJColors.current.iconDefault,
            )
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJTextField(
                value = state.query,
                onValueChange = viewModel::setQuery,
                singleLine = true,
                placeholder = "Search text",
                error = if (invalidRegex) "Invalid regular expression" else null,
                inputModifier =
                    Modifier
                        .focusRequester(queryFocus)
                        .semantics { contentDescription = "Search project text" }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.DirectionDown -> {
                                    if (state.results.isNotEmpty() && !state.isSearching && !invalidRegex) {
                                        resultsFocus.requestFocus()
                                    } else {
                                        false
                                    }
                                }

                                Key.Enter -> {
                                    if (!invalidRegex) viewModel.search()
                                    true
                                }

                                Key.Escape -> {
                                    if (state.query.isEmpty()) return@onPreviewKeyEvent false
                                    if (state.isSearching &&
                                        !invalidRegex
                                    ) {
                                        viewModel.cancelSearch()
                                    } else {
                                        viewModel.setQuery("")
                                    }
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        },
                trailingContent = {
                    if (state.isSearching && !invalidRegex) {
                        ToolWindowButton(Icons.Default.Stop, {
                            viewModel.cancelSearch()
                            queryFocus.requestFocus()
                        }, "Stop search")
                    } else if (state.query.isNotEmpty()) {
                        ToolWindowButton(Icons.Default.Close, {
                            viewModel.setQuery("")
                            queryFocus.requestFocus()
                        }, "Clear search")
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (replaceMode) {
                IntelliJTextField(
                    value = state.replacement,
                    onValueChange = viewModel::setReplacement,
                    singleLine = true,
                    placeholder = "Replace with",
                    inputModifier = Modifier.semantics { contentDescription = "Replace with" },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                SearchOptionToggle(
                    label = "Aa",
                    description = "Match case",
                    selected = state.caseSensitive,
                    onToggle = viewModel::toggleCaseSensitive,
                )
                SearchOptionToggle(
                    label = "W",
                    description = "Whole words",
                    selected = state.wholeWord,
                    onToggle = viewModel::toggleWholeWord,
                )
                SearchOptionToggle(
                    label = ".*",
                    description = "Regular expression",
                    selected = state.regex,
                    onToggle = viewModel::toggleRegex,
                )
            }

            val statusText = if (invalidRegex) null else replaceStatusText(state)
            statusText?.let {
                Text(
                    text = it,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 11.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = if (state.replaceSummary == null) 1 else 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (replaceMode && state.results.isNotEmpty() && !invalidRegex) {
                IntelliJButton(
                    text = "Replace All…",
                    onClick = viewModel::requestReplaceAll,
                    enabled = !state.isSearching && !state.isReplacing,
                    style = ButtonStyle.PRIMARY,
                )
            }

            if (!invalidRegex) {
                SearchPanelContent(
                    state = state,
                    queryFocus = queryFocus,
                    resultsFocus = resultsFocus,
                    onOpenMatch = onOpenMatch,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }

    if (state.awaitingReplaceConfirmation) {
        ReplaceConfirmationDialog(
            preview = state.preview,
            dirtyPaths = dirtyOpenPaths,
            viewModel = viewModel,
            onDismiss = viewModel::cancelReplaceAll,
        )
    }
}

/** One-line status for the search header, or null when there is nothing to report. */
@Composable
private fun replaceStatusText(state: TextSearchState): String? {
    val summary = state.replaceSummary
    return when {
        state.isReplacing -> {
            "Replacing…"
        }

        summary != null -> {
            replaceSummaryText(summary)
        }

        state.isSearching -> {
            "Searching files…"
        }

        state.truncated -> {
            "Showing first ${state.totalMatches} matches"
        }

        state.totalMatches > 0 -> {
            val matches = if (state.totalMatches == 1) "match" else "matches"
            val files = if (state.results.size == 1) "file" else "files"
            "${state.totalMatches} $matches in ${state.results.size} $files"
        }

        else -> {
            null
        }
    }
}

private fun replaceSummaryText(summary: ReplaceInFilesSummary): String =
    buildString {
        append("Replaced ${summary.occurrences} occurrence")
        if (summary.occurrences != 1) append("s")
        append(" in ${summary.replacedPaths.size} file")
        if (summary.replacedPaths.size != 1) append("s")
        if (summary.skippedPaths.isNotEmpty()) {
            append(", ${summary.skippedPaths.size} skipped (unsaved changes)")
        }
        if (summary.failures.isNotEmpty()) {
            append(", ${summary.failures.size} failed")
            val (path, reason) = summary.failures.entries.first()
            append("\n")
            append(path.substringAfterLast('/').substringAfterLast('\\'))
            append(" · ")
            append(reason)
        }
    }

@Composable
private fun ReplaceConfirmationDialog(
    preview: ProjectReplacementPreview?,
    dirtyPaths: Set<String>,
    viewModel: TextSearchViewModel,
    onDismiss: () -> Unit,
) {
    IntelliJDialog(
        onDismissRequest = onDismiss,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogMinWidth.dp,
    ) {
        val cancel = remember { FocusRequester() }
        LaunchedEffect(Unit) { cancel.requestFocus() }
        val colors = LocalIntelliJColors.current
        val files = preview?.files.orEmpty()
        var excluded by remember(preview) { mutableStateOf(emptySet<String>()) }
        var omitted by remember(preview) { mutableStateOf(emptyMap<String, Set<Int>>()) }
        var expanded by remember(preview) { mutableStateOf<String?>(null) }
        val eligible =
            files.filterNot {
                it.path in dirtyPaths || it.path in excluded ||
                    omitted[it.path]?.size == it.occurrences
            }
        val count = eligible.sumOf { it.occurrences.toLong() - omitted[it.path].orEmpty().size }
        val status =
            when {
                preview == null -> {
                    "Preparing preview…"
                }

                files.isEmpty() -> {
                    "No matches remain on disk."
                }

                files.all { it.path in dirtyPaths } -> {
                    "All matching files have unsaved changes."
                }

                else -> {
                    val changes = if (count == 1L) "change" else "changes"
                    val targets = if (eligible.size == 1) "file" else "files"
                    "$count $changes in ${eligible.size} $targets"
                }
            }
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.xl.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text("Replace in Files", color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(status, color = colors.textPrimary, fontSize = 13.sp)
            if (preview?.truncated == true) {
                Text("Only the first ${files.size} matching files are included.", color = colors.warning)
            }
            if (files.isNotEmpty()) {
                Text(
                    "Expand a file to choose matches. Unsaved files are skipped.",
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
                LazyColumn(
                    modifier = Modifier.weight(1f, fill = false).heightIn(max = Dimensions.popupListMaxHeight.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    items(files, key = { it.path }) { file ->
                        val path = file.path
                        val skipped = path in dirtyPaths
                        val open = expanded == path
                        val included = path !in excluded
                        val ignored = omitted[path].orEmpty()
                        val relative = path.removePrefix(preview?.root.orEmpty()).trimStart('/', '\\')
                        Column(Modifier.fillMaxWidth().background(colors.toolWindowHeader).padding(Spacing.sm.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                            ) {
                                if (!skipped) {
                                    IntelliJCheckbox(
                                        accessibleLabel = "Include $relative",
                                        checked = included && ignored.size < file.occurrences,
                                        onCheckedChange = { checked ->
                                            excluded = if (checked) excluded - path else excluded + path
                                            if (checked) omitted = omitted - path
                                        },
                                    )
                                }
                                Text(
                                    if (skipped) relative else (if (open) "▾ " else "▸ ") + relative,
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .focusOutline()
                                            .clickable(enabled = !skipped) {
                                                expanded = if (open) null else path
                                            }.padding(vertical = Spacing.xs.dp),
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                )
                                val selected = if (included) file.occurrences - ignored.size else 0
                                Text(
                                    if (skipped) "Skipped · unsaved" else "$selected of ${file.occurrences}",
                                    color = if (skipped) colors.warning else colors.textSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                            if (!skipped && included && open && preview != null) {
                                ReplacementPage(viewModel, preview, file, ignored) { index ->
                                    omitted =
                                        omitted + (path to if (index in ignored) ignored - index else ignored + index)
                                }
                            } else if (!skipped && included && ignored.isEmpty()) {
                                ReplacementExample(file.before, file.after, "Line ${file.line}")
                            }
                        }
                    }
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
            ) {
                IntelliJButton(text = "Cancel", onClick = onDismiss, modifier = Modifier.focusRequester(cancel))
                IntelliJButton(
                    text = if (count == 1L) "Replace 1 match" else "Replace $count matches",
                    onClick = { viewModel.confirmReplaceAll(dirtyPaths, excluded, omitted, preview) },
                    style = ButtonStyle.DANGER,
                    enabled = count > 0,
                )
            }
        }
    }
}

private const val MATCH_PAGE_SIZE = 8

@Composable
private fun ReplacementPage(
    viewModel: TextSearchViewModel,
    preview: ProjectReplacementPreview,
    file: FileReplacementPreview,
    ignored: Set<Int>,
    toggle: (Int) -> Unit,
) {
    var first by remember(preview, file) { mutableStateOf(0) }
    var page by remember(preview, file, first) { mutableStateOf<List<ReplacementMatch>?>(null) }
    LaunchedEffect(preview, file, first) {
        page = viewModel.matchPage(preview, file.path, first, MATCH_PAGE_SIZE)
    }
    val colors = LocalIntelliJColors.current
    if (file.occurrences > MATCH_PAGE_SIZE) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
            IntelliJButton("Previous", enabled = first > 0, onClick = { first -= MATCH_PAGE_SIZE })
            Text("${first + 1}–${minOf(first + MATCH_PAGE_SIZE, file.occurrences)}", color = colors.textSecondary)
            IntelliJButton(
                "Next",
                enabled = first + MATCH_PAGE_SIZE < file.occurrences,
                onClick = { first += MATCH_PAGE_SIZE },
            )
        }
    }
    if (page == null) Text("Loading matches…", color = colors.textMuted)
    if (page?.isEmpty() == true) Text("File changed or unavailable. Refresh the preview.", color = colors.warning)
    page.orEmpty().forEach { match ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJCheckbox(
                accessibleLabel = "Include match ${match.index + 1} in ${file.path}",
                checked = match.index !in ignored,
                onCheckedChange = { toggle(match.index) },
            )
            ReplacementExample(match.before, match.after, "${match.line}:${match.column}")
        }
    }
}

@Composable
private fun ReplacementExample(
    before: String,
    after: String,
    location: String,
) {
    val colors = LocalIntelliJColors.current
    val example =
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.textSecondary)) { append("$location  ") }
            withStyle(SpanStyle(background = colors.errorMuted)) { append(before) }
            append(" → ")
            withStyle(SpanStyle(background = colors.successMuted)) { append(after.ifEmpty { "Delete match" }) }
        }
    Text(example, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont, fontSize = 12.sp)
}

@Composable
internal fun SearchOptionToggle(
    label: String,
    description: String,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Dimensions.cornerRadius.dp)
    val backgroundColor =
        when {
            selected -> LocalIntelliJColors.current.accentSubtle
            isHovered -> LocalIntelliJColors.current.surfaceHover
            else -> LocalIntelliJColors.current.inputBackground
        }
    val borderColor =
        if (selected || isFocused) {
            LocalIntelliJColors.current.accent
        } else {
            LocalIntelliJColors.current.inputBorder
        }

    ToolWindowTooltip(description) {
        Box(
            modifier =
                Modifier
                    .height(Dimensions.chipHeight.dp)
                    .clip(shape)
                    .background(backgroundColor)
                    .border(Dimensions.splitterThickness.dp, borderColor, shape)
                    .hoverable(interactionSource)
                    .onFocusChanged { isFocused = it.isFocused }
                    .toggleable(
                        value = selected,
                        role = Role.Checkbox,
                        onValueChange = { onToggle() },
                    ).semantics { contentDescription = description }
                    .padding(horizontal = Spacing.sm.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                color =
                    if (selected) {
                        LocalIntelliJColors.current.textPrimary
                    } else {
                        LocalIntelliJColors.current.textSecondary
                    },
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
    }
}

@Composable
private fun SearchPanelContent(
    queryFocus: FocusRequester,
    resultsFocus: FocusRequester,
    state: TextSearchState,
    onOpenMatch: (String, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            state.isSearching -> Unit
            state.cancelled -> SearchPanelMessage("Search stopped. Press Enter to retry.")
            state.results.isNotEmpty() -> SearchResults(state, queryFocus, resultsFocus, onOpenMatch)
            state.searched -> SearchPanelMessage("No matches found")
            else -> SearchPanelMessage("Search across project files")
        }
    }
}

@Composable
private fun SearchPanelMessage(text: String) {
    Text(
        text = text,
        color = LocalIntelliJColors.current.textMuted,
        fontSize = 11.sp,
        fontFamily = JetaProgFonts.codeFont,
    )
}

@Composable
private fun SearchResults(
    state: TextSearchState,
    queryFocus: FocusRequester,
    resultsFocus: FocusRequester,
    onOpenMatch: (String, Int, Int) -> Unit,
) {
    val results = state.results
    val viewports = rememberWorkspaceViewports()
    val query = TextSearchQuery(state.query, state.caseSensitive, state.regex, state.wholeWord)
    val saved =
        remember(viewports, query) {
            viewports.search?.takeIf { it.query == query } ?: WorkspaceViewports.Search(query)
        }
    val collapsed = saved.collapsed
    val list = remember(saved) { LazyListState(saved.line, saved.offset) }
    DisposableEffect(saved) {
        viewports.search = saved
        onDispose {
            saved.line = list.firstVisibleItemIndex
            saved.offset = list.firstVisibleItemScrollOffset
        }
    }
    val rows =
        remember(results, collapsed.toMap()) {
            buildList {
                for (file in results) {
                    val header = size
                    add(SearchRow(file, header, null))
                    if (collapsed[file.filePath] != true) {
                        file.matches.forEach { add(SearchRow(file, header, it)) }
                    }
                }
            }
        }
    var target by remember(rows) { mutableStateOf<Int?>(null) }
    LaunchedEffect(target) {
        val index = target ?: return@LaunchedEffect
        val layout = list.layoutInfo
        if (layout.visibleItemsInfo.none { it.index == index }) {
            val last = layout.visibleItemsInfo.lastOrNull()
            val offset =
                if (last != null && index == last.index + 1) {
                    (last.size - layout.viewportEndOffset).coerceAtMost(0)
                } else {
                    0
                }
            list.scrollToItem(index, offset)
        }
    }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().focusRequester(resultsFocus)) {
        itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
            val file = row.file
            val match = row.match
            val expanded = collapsed[file.filePath] != true
            val focus = remember { FocusRequester() }
            if (target == index) {
                LaunchedEffect(Unit) {
                    focus.requestFocus()
                    target = null
                }
            }
            val modifier =
                Modifier.focusRequester(focus).onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val next =
                        row.destination(it.key, index, rows.lastIndex, expanded)
                            ?: return@onPreviewKeyEvent false
                    if (next < 0) queryFocus.requestFocus() else target = next
                    true
                }
            if (match == null) {
                SearchFileRow(file, expanded, modifier) { collapsed[file.filePath] = expanded }
            } else {
                SearchMatchRow(match, modifier) { onOpenMatch(file.filePath, match.line, match.startColumn) }
            }
        }
    }
}

private class SearchRow(
    val file: FileTextMatches,
    val header: Int,
    val match: TextSearchMatch?,
) {
    fun destination(
        key: Key,
        index: Int,
        last: Int,
        expanded: Boolean,
    ): Int? =
        when (key) {
            Key.MoveHome -> 0
            Key.MoveEnd -> last
            Key.DirectionUp -> index - 1
            Key.DirectionDown -> (index + 1).coerceAtMost(last)
            Key.Escape -> -1
            Key.DirectionLeft -> header.takeIf { match != null }
            Key.DirectionRight -> (index + 1).takeIf { match == null && expanded }
            else -> null
        }

    val key = if (match == null) "file:${file.filePath}" else "${match.line}:${match.startColumn}:${file.filePath}"
}

@Composable
private fun SearchFileRow(
    file: FileTextMatches,
    expanded: Boolean,
    modifier: Modifier,
    onToggle: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val path = file.filePath.replace('\\', '/')
    val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(Dimensions.toolWindowHeaderHeight.dp)
                .background(if (hovered) colors.treeHoverBackground else colors.toolWindowHeader)
                .hoverable(interactions)
                .focusOutline()
                .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }
                .onPreviewKeyEvent {
                    if (it.type == KeyEventType.KeyDown &&
                        it.key == (if (expanded) Key.DirectionLeft else Key.DirectionRight)
                    ) {
                        onToggle()
                        true
                    } else {
                        false
                    }
                }.clickable(onClick = onToggle)
                .padding(horizontal = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
            contentDescription = null,
            tint = colors.iconDefault,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
        ToolWindowPath(
            path = path,
            parent = parent,
            color = colors.textPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        Text(file.matches.size.toString(), color = colors.textSecondary, fontSize = 11.sp)
    }
}

private const val MATCH_CONTEXT = 12
private const val MAX_SNIPPET = 160

@Composable
private fun SearchMatchRow(
    match: TextSearchMatch,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val preview =
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.textMuted)) { append("${match.line + 1}  ") }
            val text = match.lineText
            val start = (match.startColumn - MATCH_CONTEXT).coerceAtLeast(0)
            val end = minOf(text.length, match.startColumn + MAX_SNIPPET)
            if (start > 0) append("…")
            append(text.substring(start, match.startColumn).trimStart())
            withStyle(
                SpanStyle(background = colors.accentSubtle, color = colors.textPrimary, fontWeight = FontWeight.Bold),
            ) {
                append(text.substring(match.startColumn, minOf(match.endColumn, end)))
            }
            if (match.endColumn < end) append(text.substring(match.endColumn, end).trimEnd())
            if (end < text.length) append("…")
        }
    Text(
        text = preview,
        color = colors.textSecondary,
        fontSize = 12.sp,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .fillMaxWidth()
                .background(if (isHovered) colors.treeHoverBackground else Color.Transparent)
                .hoverable(interactionSource)
                .focusOutline()
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.xs.dp, horizontal = Spacing.md.dp),
    )
}
