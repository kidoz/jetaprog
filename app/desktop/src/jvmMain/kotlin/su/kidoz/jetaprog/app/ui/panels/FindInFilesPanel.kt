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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FindReplace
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
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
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
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.ToolWindowPath
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.ReplaceInFilesSummary
import su.kidoz.jetaprog.app.viewmodel.TextSearchState
import su.kidoz.jetaprog.app.viewmodel.TextSearchViewModel
import su.kidoz.jetaprog.editor.search.FileTextMatches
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
                                    viewModel.setQuery("")
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        },
                trailingContent = {
                    if (state.query.isNotEmpty()) {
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
                    maxLines = 1,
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
                    resultsFocus = resultsFocus,
                    onOpenMatch = onOpenMatch,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }

    if (state.awaitingReplaceConfirmation) {
        ReplaceConfirmationDialog(
            state = state,
            onConfirm = { viewModel.confirmReplaceAll(dirtyOpenPaths) },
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
        }
    }

@Composable
private fun ReplaceConfirmationDialog(
    state: TextSearchState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fileCount = state.results.size
    val message =
        buildString {
            append("Replace ${state.totalMatches} occurrence")
            if (state.totalMatches != 1) append("s")
            append(" of \"${state.query}\" with \"${state.replacement}\"")
            append(" in $fileCount file")
            if (fileCount != 1) append("s")
            append("?")
        }
    ConfirmationDialog(
        title = "Replace in Files",
        message = message,
        confirmLabel = "Replace All",
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

@Composable
private fun SearchOptionToggle(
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
    resultsFocus: FocusRequester,
    state: TextSearchState,
    onOpenMatch: (String, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        when {
            state.isSearching -> Unit
            state.results.isNotEmpty() -> SearchResults(state, resultsFocus, onOpenMatch)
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
    val focus = LocalFocusManager.current
    LazyColumn(
        state = list,
        modifier =
            Modifier.fillMaxSize().focusRequester(resultsFocus).onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                    Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                    else -> false
                }
            },
    ) {
        results.forEach { file ->
            val expanded = collapsed[file.filePath] != true
            item(key = file.filePath) {
                SearchFileRow(file, expanded) { collapsed[file.filePath] = expanded }
            }
            if (expanded) {
                items(file.matches) { match ->
                    SearchMatchRow(match) { onOpenMatch(file.filePath, match.line, match.startColumn) }
                }
            }
        }
    }
}

@Composable
private fun SearchFileRow(
    file: FileTextMatches,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val path = file.filePath.replace('\\', '/')
    val parent = path.substringBeforeLast('/', "").substringAfterLast('/')
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    Row(
        modifier =
            Modifier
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

private const val MATCH_CONTEXT = 6

@Composable
private fun SearchMatchRow(
    match: TextSearchMatch,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val preview =
        buildAnnotatedString {
            withStyle(SpanStyle(color = colors.textMuted)) { append("${match.line + 1}  ") }
            val prefix = match.lineText.substring(0, match.startColumn).trimStart()
            if (prefix.length > MATCH_CONTEXT) append("…")
            append(prefix.takeLast(MATCH_CONTEXT))
            withStyle(
                SpanStyle(background = colors.accentSubtle, color = colors.textPrimary, fontWeight = FontWeight.Bold),
            ) {
                append(match.lineText.substring(match.startColumn, match.endColumn))
            }
            append(match.lineText.substring(match.endColumn).trimEnd())
        }
    Text(
        text = preview,
        color = colors.textSecondary,
        fontSize = 12.sp,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            Modifier
                .fillMaxWidth()
                .background(if (isHovered) colors.treeHoverBackground else Color.Transparent)
                .hoverable(interactionSource)
                .focusOutline()
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.xs.dp, horizontal = Spacing.md.dp),
    )
}
