package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Class
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.NavigationPopupPosition
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.navigation.MatchRange
import su.kidoz.jetaprog.editor.navigation.NavigationSearchResult
import su.kidoz.jetaprog.editor.navigation.NavigationSymbolKind

/**
 * Search mode for the popup.
 */
public enum class SearchMode {
    ALL,
    CLASSES,
    FILES,
    SYMBOLS,

    /** Project windows, tools, live sessions, running tasks and files. */
    WORKSPACE,
}

/**
 * Search popup for navigation (Go to Class, File, Symbol, Search Everywhere).
 */
@Composable
public fun SearchPopup(
    isVisible: Boolean,
    mode: SearchMode,
    query: String,
    results: List<NavigationSearchResult>,
    onQueryChange: (String) -> Unit,
    onResultSelect: (NavigationSearchResult) -> Unit,
    onDismiss: () -> Unit,
    onModeChange: (SearchMode) -> Unit,
    modifier: Modifier = Modifier,
    projectPath: String = "",
    showTabs: Boolean = false,
    canShowMore: Boolean = false,
    onExpand: () -> Unit = {},
    onOpenCommands: (() -> Unit)? = null,
    isSearching: Boolean = false,
    workspace: WorkspaceMatches? = null,
) {
    if (!isVisible) return

    var selectedIndex by remember(query, mode) { mutableIntStateOf(0) }
    val jumps = workspace?.rows.orEmpty()
    val indexed =
        when {
            workspace == null -> {
                results
            }

            mode == SearchMode.WORKSPACE -> {
                emptyList()
            }

            else -> {
                results.filterNot { result ->
                    result.target.kind == NavigationSymbolKind.FILE &&
                        jumps.any { item ->
                            item.target.project == projectPath && item.target.kind == JumpKind.FILE &&
                                item.target.key == result.target.filePath
                        }
                }
            }
        }
    val count = jumps.size + indexed.size
    val more = canShowMore || workspace?.more == true
    val loading = isSearching || workspace?.loading == true
    val lastRow = if (more) count else count - 1
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()

    // A pin moves the row to the top. Do not anchor the viewport to the previous first result.
    LaunchedEffect(workspace?.history?.favorites) {
        if (workspace != null) {
            selectedIndex = 0
            listState.scrollToItem(0)
        }
    }

    // The first newly loaded result takes the place of the Show more row.
    LaunchedEffect(lastRow) {
        selectedIndex = selectedIndex.coerceAtMost(lastRow.coerceAtLeast(0))
    }

    // Focus the text field when popup opens
    LaunchedEffect(isVisible, mode) {
        if (isVisible) {
            focusRequester.requestFocus()
        }
    }

    Popup(
        popupPositionProvider = NavigationPopupPosition,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier =
                modifier
                    .padding(Spacing.sm.dp)
                    .width(Dimensions.popupSearchWidth.dp)
                    .popupChrome(),
        ) {
            // Mode tabs stay visible for the whole Search Everywhere session so the
            // user can move between modes; single-mode popups (Go to Class etc.)
            // never show them.
            if (showTabs) {
                SearchModeTabs(
                    currentMode = mode,
                    onModeChange = onModeChange,
                    onOpenCommands = onOpenCommands,
                )
            }

            // Search input
            SearchInput(
                query = query,
                placeholder = getPlaceholder(mode),
                focusRequester = focusRequester,
                onQueryChange = onQueryChange,
                onKeyEvent = { keyEvent ->
                    // Compose delivers both KeyDown and KeyUp; without this guard
                    // every arrow press moves the selection twice.
                    if (keyEvent.type != KeyEventType.KeyDown) {
                        false
                    } else {
                        when (keyEvent.key) {
                            Key.DirectionDown, Key.DirectionUp, Key.PageDown, Key.PageUp -> {
                                val page = (listState.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
                                val step =
                                    when (keyEvent.key) {
                                        Key.DirectionDown -> 1
                                        Key.DirectionUp -> -1
                                        Key.PageDown -> page
                                        else -> -page
                                    }
                                selectedIndex = (selectedIndex + step).coerceIn(0, lastRow.coerceAtLeast(0))
                                true
                            }

                            Key.Enter -> {
                                val fileIndex = selectedIndex - jumps.size
                                if (selectedIndex in jumps.indices) {
                                    workspace?.select?.invoke(jumps[selectedIndex].target)
                                } else if (fileIndex in indexed.indices) {
                                    onResultSelect(indexed[fileIndex])
                                } else if (more && !loading) {
                                    onExpand()
                                }
                                true
                            }

                            Key.Escape -> {
                                onDismiss()
                                true
                            }

                            Key.Tab -> {
                                if (showTabs) {
                                    val modes = SearchMode.entries
                                    val step = if (keyEvent.isShiftPressed) -1 else 1
                                    val next = (modes.indexOf(mode) + step + modes.size) % modes.size
                                    onModeChange(modes[next])
                                    true
                                } else {
                                    false
                                }
                            }

                            else -> {
                                false
                            }
                        }
                    }
                },
            )

            // Results list
            if (count > 0) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = Dimensions.popupListMaxHeight.dp),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = Spacing.xs.dp),
                    ) {
                        if (workspace != null) {
                            itemsIndexed(jumps, key = { _, row -> row.target }) { index, item ->
                                WorkspaceResultRow(item, workspace, index == selectedIndex)
                            }
                        }
                        itemsIndexed(indexed) { index, result ->
                            SearchResultItem(
                                result = result,
                                projectPath = projectPath,
                                isSelected = index + jumps.size == selectedIndex,
                                onClick = { onResultSelect(result) },
                            )
                        }
                        if (more) {
                            item(key = "show-more") {
                                ShowMoreRow(selectedIndex == count, loading, onExpand)
                            }
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        VerticalScrollbar(
                            adapter = rememberScrollbarAdapter(listState),
                            modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
                }

                // Scroll to selected item
                LaunchedEffect(selectedIndex, lastRow, query, mode) {
                    if (selectedIndex in 0..lastRow) {
                        listState.revealSelection(selectedIndex)
                    }
                }
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(Spacing.xl.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text =
                            when {
                                loading -> "Searching…"
                                query.isBlank() -> getEmptyHint(mode)
                                else -> "No matches found"
                            },
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 13.sp,
                    )
                }
            }

            // Footer with shortcut hints
            SearchFooter(showTabs = showTabs)
        }
    }
}

@Composable
private fun SearchModeTabs(
    currentMode: SearchMode,
    onModeChange: (SearchMode) -> Unit,
    onOpenCommands: (() -> Unit)?,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(LocalIntelliJColors.current.surfaceElevated)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        SearchMode.entries.forEach { mode ->
            TabButton(
                text = mode.displayName,
                isSelected = mode == currentMode,
                onClick = { onModeChange(mode) },
            )
        }
        if (onOpenCommands != null) {
            TabButton(text = "Commands", isSelected = false, onClick = onOpenCommands, role = Role.Button)
        }
    }
}

@Composable
private fun TabButton(
    text: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    role: Role = Role.Tab,
) {
    val backgroundColor = if (isSelected) LocalIntelliJColors.current.treeSelectionBackground else Color.Transparent
    val textColor = LocalIntelliJColors.current.textPrimary

    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                .background(backgroundColor)
                .focusOutline()
                .semantics { if (role == Role.Tab) selected = isSelected }
                .clickable(role = role, onClick = onClick)
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}

@Composable
private fun SearchInput(
    query: String,
    placeholder: String,
    focusRequester: FocusRequester,
    onQueryChange: (String) -> Unit,
    onKeyEvent: (androidx.compose.ui.input.key.KeyEvent) -> Boolean,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(Dimensions.iconLg.dp),
        )

        @Suppress("DEPRECATION")
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            textStyle =
                MaterialTheme.typography.bodyLarge.copy(
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 14.sp,
                ),
            cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
            singleLine = true,
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .onPreviewKeyEvent(onKeyEvent),
            decorationBox = { innerTextField ->
                Box {
                    if (query.isEmpty()) {
                        Text(
                            text = placeholder,
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 14.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )
    }
}

@Composable
private fun SearchResultItem(
    result: NavigationSearchResult,
    projectPath: String,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    PopupListRow(
        selected = isSelected,
        onClick = onClick,
        horizontalPadding = Spacing.md.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (result.target.kind == NavigationSymbolKind.FILE) {
                FileIcon(fileName = result.target.name)
            } else {
                Icon(
                    imageVector = result.target.kind.toIcon(),
                    contentDescription = null,
                    tint = result.target.kind.toColor(),
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }

            // Name with highlighted matches
            Text(
                text = highlightMatches(result.target.name, result.matchRanges, isSelected),
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            // Container name (e.g., class name, package)
            result.target.containerName?.let { container ->
                Text(
                    text = container,
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // File path
            Text(
                text = searchResultPath(result.target.filePath, projectPath),
                modifier = Modifier.weight(1f),
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchFooter(showTabs: Boolean) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(LocalIntelliJColors.current.surfaceElevated)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp),
    ) {
        FooterHint("↑↓", "Navigate")
        FooterHint("Enter", "Open")
        FooterHint("Esc", "Close")
        if (showTabs) {
            FooterHint("Tab", "Switch tab")
        }
    }
}

@Composable
private fun FooterHint(
    shortcut: String,
    description: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = shortcut,
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier =
                Modifier
                    .background(
                        LocalIntelliJColors.current.surfaceContainer,
                        RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                    ).padding(horizontal = Spacing.xs.dp, vertical = Spacing.xxs.dp),
        )
        Text(
            text = description,
            color = LocalIntelliJColors.current.textMuted,
            fontSize = 11.sp,
        )
    }
}

/**
 * Highlight matching characters in the text.
 */
@Composable
private fun highlightMatches(
    text: String,
    matchRanges: List<MatchRange>,
    selected: Boolean,
): AnnotatedString =
    buildAnnotatedString {
        val colors = LocalIntelliJColors.current
        var lastEnd = 0
        val sortedRanges = matchRanges.sortedBy { it.start }

        for (range in sortedRanges) {
            val start = range.start.coerceIn(0, text.length)
            val end = (range.endInclusive + 1).coerceIn(0, text.length)

            if (start > lastEnd) {
                withStyle(SpanStyle(color = colors.textPrimary)) {
                    append(text.substring(lastEnd, start))
                }
            }
            if (start < end) {
                withStyle(
                    SpanStyle(
                        color = if (selected) colors.textPrimary else colors.textLink,
                        fontWeight = FontWeight.Bold,
                    ),
                ) {
                    append(text.substring(start, end))
                }
            }
            lastEnd = end
        }

        if (lastEnd < text.length) {
            withStyle(SpanStyle(color = colors.textPrimary)) {
                append(text.substring(lastEnd))
            }
        }
    }

private val SearchMode.displayName: String
    get() =
        when (this) {
            SearchMode.WORKSPACE -> "Workspace"
            SearchMode.ALL -> "All"
            SearchMode.CLASSES -> "Classes"
            SearchMode.FILES -> "Files"
            SearchMode.SYMBOLS -> "Symbols"
        }

private fun getPlaceholder(mode: SearchMode): String =
    when (mode) {
        SearchMode.WORKSPACE -> "Search projects, files, sessions and tools…"
        SearchMode.ALL -> "Search everywhere..."
        SearchMode.CLASSES -> "Enter class name..."
        SearchMode.FILES -> "Enter file name..."
        SearchMode.SYMBOLS -> "Enter symbol name..."
    }

private fun getEmptyHint(mode: SearchMode): String =
    when (mode) {
        SearchMode.WORKSPACE -> "Open a project to see its tools and files"
        SearchMode.ALL -> "Type to search classes, files and symbols"
        SearchMode.CLASSES -> "Type a class name"
        SearchMode.FILES -> "Type a file name"
        SearchMode.SYMBOLS -> "Type a symbol name"
    }

private fun NavigationSymbolKind.toIcon(): ImageVector =
    when (this) {
        NavigationSymbolKind.CLASS,
        NavigationSymbolKind.INTERFACE,
        NavigationSymbolKind.TRAIT,
        NavigationSymbolKind.ENUM,
        NavigationSymbolKind.STRUCT,
        NavigationSymbolKind.OBJECT,
        -> Icons.Default.Class

        NavigationSymbolKind.FUNCTION,
        NavigationSymbolKind.METHOD,
        NavigationSymbolKind.CONSTRUCTOR,
        -> Icons.Default.Functions

        NavigationSymbolKind.FILE -> Icons.Default.Description

        NavigationSymbolKind.NAMESPACE,
        NavigationSymbolKind.PACKAGE,
        NavigationSymbolKind.MODULE,
        -> Icons.Default.Folder

        else -> Icons.Default.Code
    }

@Composable
private fun NavigationSymbolKind.toColor(): Color =
    when (this) {
        NavigationSymbolKind.CLASS,
        NavigationSymbolKind.INTERFACE,
        NavigationSymbolKind.TRAIT,
        -> LocalIntelliJColors.current.iconKotlin

        NavigationSymbolKind.FUNCTION,
        NavigationSymbolKind.METHOD,
        -> LocalIntelliJColors.current.iconJava

        NavigationSymbolKind.ENUM -> LocalIntelliJColors.current.iconRust

        NavigationSymbolKind.FILE -> LocalIntelliJColors.current.iconFile

        NavigationSymbolKind.NAMESPACE,
        NavigationSymbolKind.PACKAGE,
        -> LocalIntelliJColors.current.iconFolder

        else -> LocalIntelliJColors.current.textSecondary
    }

/** A trailing "Show more" row that grows the search result limit. */
@Composable
private fun ShowMoreRow(
    selected: Boolean,
    isSearching: Boolean,
    onClick: () -> Unit,
) {
    PopupListRow(
        selected = selected,
        onClick = { if (!isSearching) onClick() },
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text = if (isSearching) "Searching…" else "Show more results",
            color = LocalIntelliJColors.current.textLink,
            fontSize = 12.sp,
        )
    }
}

/** Keeps module directories visible so equal filenames can be distinguished. */
internal fun searchResultPath(
    filePath: String,
    projectPath: String,
): String {
    val normalized = filePath.replace('\\', '/')
    val root = projectPath.replace('\\', '/').trimEnd('/')
    return if (root.isEmpty()) normalized else normalized.removePrefix("$root/")
}
