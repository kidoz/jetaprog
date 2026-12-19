package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.ContextMenuDataProvider
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.awtClipboard
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.terminal.TerminalColor
import su.kidoz.jetaprog.app.terminal.TerminalInputMode
import su.kidoz.jetaprog.app.terminal.TerminalLines
import su.kidoz.jetaprog.app.terminal.TerminalRowFilter
import su.kidoz.jetaprog.app.terminal.TerminalRows
import su.kidoz.jetaprog.app.terminal.TerminalStyledLine
import su.kidoz.jetaprog.app.terminal.focusChanged
import su.kidoz.jetaprog.app.terminal.paste
import su.kidoz.jetaprog.app.terminal.terminalCellWidth
import su.kidoz.jetaprog.app.terminal.terminalClickInput
import su.kidoz.jetaprog.app.terminal.terminalInputForKey
import su.kidoz.jetaprog.app.terminal.terminalWheelInput
import su.kidoz.jetaprog.app.terminal.toTerminalInput
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.text.BreakIterator
import java.util.Locale

/** Observe terminal output only while the panel is shown. Restoring a layout must not start a shell. */
@Composable
internal fun WorkspaceTerminalPanel(
    model: TerminalViewModel,
    focusRequest: Int,
) {
    val state by model.state.collectAsState()
    val viewports = rememberWorkspaceViewports()
    val terminalIds = state.tabs.map { it.id }
    LaunchedEffect(viewports, terminalIds) {
        viewports.terminals.keys.retainAll(terminalIds.toSet())
    }
    DisposableEffect(model) {
        model.dispatch(TerminalIntent.SetVisibility(true))
        onDispose { model.dispatch(TerminalIntent.SetVisibility(false)) }
    }
    TerminalPanel(state, model::dispatch, embedded = true, focusRequest = focusRequest)
}

/**
 * Terminal panel with tabs and search.
 *
 * @param focusRequest Increment to focus the active shell or its filter when the panel is already visible.
 */
@Composable
public fun TerminalPanel(
    state: TerminalState,
    onIntent: (TerminalIntent) -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    focusRequest: Int = 0,
) {
    if (!embedded && !state.isVisible) return

    val focusRequester = remember { FocusRequester() }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (embedded) Modifier.fillMaxSize() else Modifier.height(state.panelHeight.dp))
                .background(LocalIntelliJColors.current.terminalBackground),
    ) {
        // Resize handle at top (the unified bottom panel supplies its own when embedded)
        if (!embedded) {
            ResizeHandle(
                onResize = { delta -> onIntent(TerminalIntent.ResizePanel(state.panelHeight - delta.toInt())) },
            )
        }

        // Terminal tabs bar with actions
        TerminalTabBar(
            tabs = state.tabs,
            activeTabIndex = state.activeTabIndex,
            onTabClick = { index -> onIntent(TerminalIntent.SwitchTerminal(index)) },
            onTabClose = { tabId -> onIntent(TerminalIntent.CloseTerminal(tabId)) },
            onNewTerminal = { onIntent(TerminalIntent.CreateTerminal()) },
            onClear = { onIntent(TerminalIntent.ClearOutput) },
            onKill = { onIntent(TerminalIntent.KillProcess) },
            onToggleSearch = { onIntent(TerminalIntent.ToggleSearch) },
            isRunning = state.activeTab?.isRunning == true,
            isSearchVisible = state.isSearchVisible,
        )

        val activeTab = state.activeTab
        val rowFilter = remember(activeTab?.id, state.searchQuery) { TerminalRowFilter(state.searchQuery) }
        val lines = rowFilter.apply(activeTab?.styledLines.orEmpty())
        val errors = state.filteredErrors
        if (state.isSearchVisible && activeTab != null) {
            SearchBar(
                query = state.searchQuery,
                count = lines.size + errors.size,
                tabId = activeTab.id,
                focusRequest = focusRequest,
                onQueryChange = { onIntent(TerminalIntent.SetSearchQuery(it)) },
                onClose = { onIntent(TerminalIntent.ToggleSearch) },
            )
        }

        // Terminal content
        if (activeTab != null) {
            TerminalContent(
                tab = activeTab,
                lines = lines,
                errors = errors,
                searching = state.isSearchVisible,
                filter = state.searchQuery,
                showCursor = state.searchQuery.isEmpty() && activeTab.isCursorVisible,
                onInput = { input -> onIntent(TerminalIntent.SendInput(input)) },
                onViewportResize = { columns, rows -> onIntent(TerminalIntent.ResizeTerminal(columns, rows)) },
                onClear = { onIntent(TerminalIntent.ClearOutput) },
                focusRequester = focusRequester,
                focusRequest = focusRequest,
                modifier = Modifier.weight(1f),
            )
        } else {
            // Empty state
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                IntelliJButton(
                    text = "New Terminal",
                    onClick = { onIntent(TerminalIntent.CreateTerminal()) },
                    icon = Icons.Default.Add,
                )
            }
        }
    }
}

@Composable
private fun ResizeHandle(onResize: (Float) -> Unit) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .background(LocalIntelliJColors.current.borderSubtle)
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        onResize(dragAmount.y)
                    }
                },
    )
}

@Composable
private fun TerminalTabBar(
    tabs: List<TerminalTab>,
    activeTabIndex: Int,
    onTabClick: (Int) -> Unit,
    onTabClose: (Int) -> Unit,
    onNewTerminal: () -> Unit,
    onClear: () -> Unit,
    onKill: () -> Unit,
    onToggleSearch: () -> Unit,
    isRunning: Boolean,
    isSearchVisible: Boolean,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(LocalIntelliJColors.current.terminalHeader),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            val scroll = rememberScrollState()
            // Let short tab lists wrap their content, but keep the add button outside the scroll area.
            Row(Modifier.weight(1f, fill = false).horizontalScroll(scroll)) {
                tabs.forEachIndexed { index, tab ->
                    key(tab.id) {
                        TerminalTabItem(
                            tab = tab,
                            viewport = scroll.viewportSize,
                            isActive = index == activeTabIndex,
                            onClick = { onTabClick(index) },
                            onClose = { onTabClose(tab.id) },
                        )
                    }
                }
            }
            val accent = LocalIntelliJColors.current.accent
            ToolWindowButton(
                icon = Icons.Default.Add,
                onClick = onNewTerminal,
                contentDescription = "New terminal",
                modifier =
                    Modifier.background(
                        color = accent.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                    ),
                tint = accent,
            )
        }

        Row(
            modifier = Modifier.padding(horizontal = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            if (tabs.isNotEmpty()) {
                ToolWindowButton(
                    Icons.Default.Search,
                    onToggleSearch,
                    "Filter terminal output",
                    tint =
                        if (isSearchVisible) {
                            LocalIntelliJColors.current.accent
                        } else {
                            LocalIntelliJColors.current.iconDefault
                        },
                )
                ToolWindowButton(Icons.Default.DeleteSweep, onClear, "Clear terminal output")
            }
            if (isRunning) {
                ToolWindowButton(Icons.Default.Stop, onKill, "Kill process", tint = LocalIntelliJColors.current.error)
            }
        }
    }
}

@Composable
private fun TerminalTabItem(
    tab: TerminalTab,
    viewport: Int,
    isActive: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val reveal = remember { BringIntoViewRequester() }
    LaunchedEffect(isActive, viewport, tab.terminalTitle) {
        if (isActive && viewport > 0) reveal.bringIntoView()
    }
    val backgroundColor =
        when {
            isActive -> LocalIntelliJColors.current.terminalBackground
            isHovered -> LocalIntelliJColors.current.surfaceHover
            else -> Color.Transparent
        }
    val textColor = if (isActive) LocalIntelliJColors.current.textPrimary else LocalIntelliJColors.current.textSecondary

    Row(
        modifier =
            Modifier
                .height(Dimensions.panelHeaderHeight.dp)
                .bringIntoViewRequester(reveal)
                .semantics { selected = isActive }
                .focusOutline()
                .clip(
                    RoundedCornerShape(
                        topStart = Dimensions.cornerRadiusSmall.dp,
                        topEnd = Dimensions.cornerRadiusSmall.dp,
                    ),
                ).background(backgroundColor)
                .hoverable(interactionSource)
                .clickable(onClick = onClick)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Terminal icon
        Icon(
            imageVector = Icons.Default.Terminal,
            contentDescription = null,
            tint = LocalIntelliJColors.current.terminalGreen,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )

        Box(modifier = Modifier.width(6.dp))

        // Running indicator
        if (tab.isRunning) {
            Box(
                modifier =
                    Modifier
                        .size(6.dp)
                        .background(LocalIntelliJColors.current.terminalGreen, RoundedCornerShape(3.dp)),
            )
            Box(modifier = Modifier.width(4.dp))
        }

        Text(
            text = tab.terminalTitle ?: tab.name,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.widthIn(max = Dimensions.toolWindowMinWidth.dp),
            color = textColor,
            style = MaterialTheme.typography.bodySmall,
        )

        // Exit code badge
        tab.exitCode?.let { exitCode ->
            val badgeColor =
                if (exitCode ==
                    0
                ) {
                    LocalIntelliJColors.current.terminalGreen
                } else {
                    LocalIntelliJColors.current.terminalRed
                }
            Text(
                text = "[$exitCode]",
                color = badgeColor,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(start = Spacing.xs.dp),
            )
        }

        // Close button (visible on hover or when active)
        if (isActive || isHovered) {
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Close ${tab.name}",
                tint = textColor.copy(alpha = 0.6f),
                modifier =
                    Modifier
                        .size(Dimensions.compactActionSize.dp)
                        .focusOutline()
                        .clickable(onClick = onClose)
                        .padding(Spacing.xs.dp),
            )
        } else {
            Box(modifier = Modifier.width(Dimensions.compactActionSize.dp))
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    count: Int,
    tabId: Int,
    focusRequest: Int,
    onQueryChange: (String) -> Unit,
    onClose: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(tabId, focusRequest) {
        focusRequester.requestFocus()
    }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(LocalIntelliJColors.current.surfaceElevated)
                .padding(horizontal = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = LocalIntelliJColors.current.textSecondary,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )

        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            textStyle =
                TextStyle(
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 13.sp,
                    color = LocalIntelliJColors.current.textPrimary,
                ),
            cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
            singleLine = true,
            modifier =
                Modifier
                    .weight(1f)
                    .focusRequester(focusRequester)
                    .semantics { contentDescription = "Filter output" }
                    .onPreviewKeyEvent { keyEvent ->
                        if (keyEvent.type == KeyEventType.KeyDown && keyEvent.key == Key.Escape) {
                            onClose()
                            true
                        } else {
                            false
                        }
                    },
            decorationBox = { innerTextField ->
                Box {
                    if (query.isEmpty()) {
                        Text(
                            text = "Filter terminal output",
                            color = LocalIntelliJColors.current.textMuted,
                            fontSize = 13.sp,
                        )
                    }
                    innerTextField()
                }
            },
        )

        if (query.isNotEmpty()) {
            Text(
                text =
                    when (count) {
                        0 -> "No matches"
                        1 -> "1 line"
                        else -> "$count lines"
                    },
                color = LocalIntelliJColors.current.textSecondary,
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 12.sp,
            )
        }
        ToolWindowButton(Icons.Default.Close, onClose, "Close filter")
    }
}

/**
 * The terminal's output area and its input capture.
 *
 * A right-click opens the context menu: the selection container's own Copy, then
 * Paste and Clear. The rows are built when the menu opens, so Paste knows whether
 * the clipboard holds text or an image and both act on the tab as it is then.
 *
 * @param onClear Clears the output, the tab-bar button's action.
 */
@Composable
private fun TerminalContent(
    tab: TerminalTab,
    lines: TerminalRows,
    errors: List<String>,
    searching: Boolean,
    filter: String,
    showCursor: Boolean,
    onInput: (String) -> Unit,
    onViewportResize: (Int, Int) -> Unit,
    onClear: () -> Unit,
    focusRequester: FocusRequester,
    focusRequest: Int,
    modifier: Modifier = Modifier,
) {
    val viewports = rememberWorkspaceViewports()
    val saved =
        remember(viewports, tab.id, filter) {
            if (filter.isEmpty()) viewports.terminals[tab.id] else null
        }
    val listState =
        remember(viewports, tab.id, filter) {
            val line =
                saved?.lineId?.let { id ->
                    if (id >= ERROR_KEY_BASE) {
                        lines.size + (id - ERROR_KEY_BASE).toInt()
                    } else {
                        (id - lines.firstLine).coerceIn(0L, lines.size.toLong()).toInt()
                    }
                }
            LazyListState(line ?: saved?.line ?: 0, saved?.offset ?: 0)
        }
    val horizontalScrollState = remember(viewports, tab.id, filter) { ScrollState(saved?.x ?: 0) }
    DisposableEffect(viewports, tab.id, filter) {
        onDispose {
            if (filter.isEmpty()) {
                viewports.terminals[tab.id] =
                    WorkspaceViewports.Terminal(
                        listState.firstVisibleItemIndex,
                        listState.layoutInfo.visibleItemsInfo
                            .firstOrNull {
                                it.index == listState.firstVisibleItemIndex
                            }?.key as? Long,
                        listState.firstVisibleItemScrollOffset,
                        horizontalScrollState.value,
                        !listState.canScrollForward,
                    )
            }
        }
    }
    val terminalTextStyle =
        remember {
            TextStyle(
                fontFamily = JetaProgFonts.codeFont,
                fontSize = TERMINAL_FONT_SIZE.sp,
                lineHeight = TERMINAL_LINE_HEIGHT.em,
            )
        }
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val cellSize =
        remember(terminalTextStyle, textMeasurer) {
            val measurement = textMeasurer.measure(AnnotatedString("M"), style = terminalTextStyle)
            TerminalCellSize(
                // Keep the fractional advance so hit testing stays aligned on long rows.
                width = measurement.getBoundingBox(0).width.coerceAtLeast(1f),
                height = measurement.size.height.coerceAtLeast(1),
            )
        }
    val rowHeight = with(density) { cellSize.height.toDp() }
    val inputMode =
        TerminalInputMode(
            applicationCursorKeys = tab.applicationCursorKeys,
            bracketedPaste = tab.bracketedPaste,
            focusReporting = tab.focusReporting,
            applicationKeypad = tab.applicationKeypad,
        )

    LaunchedEffect(tab.id, searching, focusRequest) {
        if (!searching) focusRequester.requestFocus()
    }

    val totalItems = lines.size + errors.size
    val clipboard = LocalClipboard.current
    // Diagnostic rows follow the grid and use a separate, higher range of stable keys.
    val selection =
        listState.rememberOutputSelection(totalItems, saved?.following != false) { index ->
            if (index < lines.size) lines.lineId(index) else ERROR_KEY_BASE + (index - lines.size)
        }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .onSizeChanged { size ->
                    val horizontalPadding = with(density) { (Spacing.sm * 2).dp.roundToPx() }
                    val verticalPadding = with(density) { (Spacing.sm * 2).dp.roundToPx() }
                    val columns = ((size.width - horizontalPadding) / cellSize.width).toInt().coerceAtLeast(1)
                    val rows = ((size.height - verticalPadding) / cellSize.height).coerceAtLeast(1)
                    if (columns != tab.columns || rows != tab.rows) {
                        onViewportResize(columns, rows)
                    }
                }.onPreviewKeyEvent { event ->
                    // The output selection and input field can each hold keyboard focus.
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (event.key == Key.C && event.isMetaPressed && !event.isCtrlPressed && !event.isAltPressed) {
                        val text = selection.selectedTexts.joinToString("\n") { it.text }
                        if (text.isNotEmpty()) clipboard.copyText(text)
                        return@onPreviewKeyEvent true
                    }

                    val input =
                        when {
                            event.isTerminalPasteShortcut() -> clipboard.terminalPasteInput(inputMode)
                            event.isTerminalControlV() -> event.toTerminalInput(inputMode)
                            else -> return@onPreviewKeyEvent false
                        }
                    if (input != null) {
                        focusRequester.requestFocus()
                        onInput(input)
                    }
                    true
                }.clickable(interactionSource = null, indication = null) { focusRequester.requestFocus() },
    ) {
        // The selection container brings the menu's Copy row; these complete the menu.
        ContextMenuDataProvider(
            items = {
                val pasteInput = clipboard.terminalPasteInput(inputMode)
                listOf(
                    if (pasteInput == null) {
                        IdeContextMenuItem("Paste", onClick = {}, enabled = false)
                    } else {
                        IdeContextMenuItem("Paste", onClick = { onInput(pasteInput) })
                    },
                    IdeContextMenuItem("Clear", onClick = onClear, startsGroup = true),
                )
            },
        ) {
            SelectionContainer(selection) {
                LazyColumn(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(Spacing.sm.dp)
                            .horizontalScroll(horizontalScrollState)
                            .terminalMouse(tab, cellSize, listState, searching, onInput),
                    state = listState,
                ) {
                    items(lines.size, key = { lines.lineId(it) }) { index ->
                        TerminalOutputLine(
                            line = lines[index],
                            rowHeight = rowHeight,
                            cursorColumn = if (showCursor && index == tab.cursorLineIndex) tab.cursorColumn else -1,
                        )
                    }
                    items(errors.size, key = { ERROR_KEY_BASE + it }) { index ->
                        TerminalErrorLine(text = errors[index])
                    }
                }
            }
        }

        if (listState.canScrollForward && totalItems > 0) {
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.sm.dp)
                    .background(
                        LocalIntelliJColors.current.surfaceElevated,
                        RoundedCornerShape(Dimensions.cornerRadius.dp),
                    ),
            ) {
                ToolWindowButton(
                    Icons.Default.KeyboardArrowDown,
                    onClick = {
                        selection.clear()
                        listState.requestScrollToItem(totalItems - 1)
                        if (!searching) focusRequester.requestFocus()
                    },
                    contentDescription = "Jump to latest output",
                )
            }
        }

        TerminalInputCapture(
            onInput = onInput,
            inputMode = inputMode,
            focusRequester = focusRequester,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.terminalMouse(
    tab: TerminalTab,
    cellSize: TerminalCellSize,
    listState: LazyListState,
    searching: Boolean,
    onInput: (String) -> Unit,
): Modifier {
    if (!tab.isRunning || !tab.reportWheel || searching) return this
    val send by rememberUpdatedState(onInput)
    val columns = tab.columns
    val rows = tab.rows
    val historySize = (tab.styledLines as? TerminalLines)?.history?.size ?: 0
    return pointerInput(tab.id, cellSize, columns, rows, historySize, listState) {
        awaitPointerEventScope {
            // The default touch threshold can span several characters on a desktop.
            val dragThreshold = minOf(viewConfiguration.touchSlop, cellSize.width / 2)
            var press: Offset? = null
            var remainder = 0f
            while (true) {
                // Intercept before the list can scroll into the shell history behind the application.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                val position = change.position
                val column = (position.x / cellSize.width).toInt() + 1
                // Wait for a completed click so a text selection drag never activates a control.
                val start = press
                if (start != null && (position - start).getDistance() > dragThreshold) press = null
                when (event.type) {
                    PointerEventType.Press -> {
                        val primary = event.button == PointerButton.Primary && !event.keyboardModifiers.isShiftPressed
                        press = if (primary && !change.isConsumed) position else null
                        continue
                    }

                    PointerEventType.Release -> {
                        if (press == null) continue
                        press = null
                        if (event.button != PointerButton.Primary || column !in 1..columns) continue
                        // Shell history can appear above a partially filled application screen.
                        val offset = position.y.toInt() + listState.firstVisibleItemScrollOffset
                        val index = listState.firstVisibleItemIndex + offset / cellSize.height
                        val row = index - historySize + 1
                        if (row in 1..rows) send(terminalClickInput(column, row))
                        continue
                    }
                }
                if (event.type != PointerEventType.Scroll) continue
                val delta = change.scrollDelta.y
                if (change.isConsumed || delta == 0f) continue
                change.consume()

                // Trackpads can send several fractional deltas for a single wheel step.
                if (delta * remainder < 0) remainder = 0f
                remainder += delta
                val steps = remainder.toInt()
                if (steps == 0) continue
                remainder -= steps
                val row = (change.position.y.toInt() / cellSize.height + 1).coerceIn(1, rows)
                send(terminalWheelInput(steps, column.coerceIn(1, columns), row))
            }
        }
    }
}

@Composable
private fun TerminalInputCapture(
    onInput: (String) -> Unit,
    inputMode: TerminalInputMode,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    var inputValue by remember { mutableStateOf(TextFieldValue()) }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(inputMode.focusReporting) {
        if (inputMode.focusReporting && hasFocus) {
            inputMode.focusChanged(focused = true)?.let(onInput)
        }
    }
    BasicTextField(
        value = inputValue,
        onValueChange = { value ->
            inputValue = value
            if (value.text.isNotEmpty() && value.composition == null) {
                onInput(value.text)
                inputValue = TextFieldValue()
            }
        },
        textStyle =
            TextStyle(
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 1.sp,
                color = Color.Transparent,
            ),
        cursorBrush = SolidColor(Color.Transparent),
        singleLine = true,
        modifier =
            modifier
                .size(Dimensions.dividerThickness.dp)
                .semantics { contentDescription = "Terminal input" }
                .focusRequester(focusRequester)
                .onFocusChanged { focusState ->
                    if (hasFocus != focusState.isFocused) {
                        hasFocus = focusState.isFocused
                        inputMode.focusChanged(focusState.isFocused)?.let(onInput)
                    }
                }.onPreviewKeyEvent { keyEvent ->
                    val input = keyEvent.toTerminalInput(inputMode, includePlainText = false)
                    if (input != null) {
                        onInput(input)
                        true
                    } else {
                        false
                    }
                },
        decorationBox = { innerTextField ->
            Box {
                innerTextField()
            }
        },
    )
}

/**
 * A single grid row. When [cursorColumn] is non-negative the cell at that column is drawn in
 * reverse video so the character beneath the cursor stays visible.
 */
@Composable
private fun TerminalOutputLine(
    line: TerminalStyledLine,
    rowHeight: Dp,
    cursorColumn: Int,
) {
    val colors = LocalIntelliJColors.current
    val cursor = remember(line, cursorColumn) { if (cursorColumn >= 0) line.cursorTextRange(cursorColumn) else null }
    // Paint a solid ANSI row once, including line spacing and gaps between differently colored runs.
    val fill = remember(line, cursorColumn) { line.uniformBackground(cursorColumn) }
    val annotated = remember(line, cursor, colors, fill) { line.toAnnotatedString(cursor, colors, fill) }
    // Skia measures trailing spaces but omits their span backgrounds.
    val blankCursor = cursor?.takeIf { it.start >= line.plainText.length }
    val bounds = if (blankCursor != null) remember { mutableStateOf(Rect.Zero) } else null
    // A full PTY screen must fit exactly. Extra padding per row scrolls the top of the grid out of view.
    val lineModifier = Modifier.height(rowHeight).then(if (fill == null) Modifier else Modifier.background(fill))
    Text(
        text = annotated,
        color = LocalIntelliJColors.current.terminalForeground,
        fontFamily = JetaProgFonts.codeFont,
        fontSize = TERMINAL_FONT_SIZE.sp,
        lineHeight = TERMINAL_LINE_HEIGHT.em,
        maxLines = 1,
        overflow = TextOverflow.Clip,
        softWrap = false,
        onTextLayout = { layout ->
            if (blankCursor != null && bounds != null) bounds.value = layout.getBoundingBox(blankCursor.start)
        },
        modifier =
            if (bounds != null) {
                lineModifier.drawBehind {
                    val cell = bounds.value
                    drawRect(colors.terminalForeground, cell.topLeft, cell.size)
                }
            } else {
                lineModifier
            },
    )
}

@Composable
private fun TerminalErrorLine(text: String) {
    Text(
        text = text.ifEmpty { " " },
        color = LocalIntelliJColors.current.terminalRed,
        fontFamily = JetaProgFonts.codeFont,
        fontSize = TERMINAL_FONT_SIZE.sp,
        lineHeight = TERMINAL_LINE_HEIGHT.em,
        maxLines = 1,
        overflow = TextOverflow.Clip,
        softWrap = false,
        modifier = Modifier.padding(vertical = Spacing.xxs.dp / 2),
    )
}

private fun TerminalStyledLine.uniformBackground(cursorColumn: Int): Color? {
    val color = segments.firstOrNull()?.style?.background ?: return null
    // The cursor may pad the text with unstyled cells past the last printed character.
    val last = segments.last()
    if (cursorColumn >= last.cellStart + last.cellWidth) return null
    return if (segments.all { it.style.background == color && !it.style.isInverse }) color.toComposeColor() else null
}

// Platform fallback fonts can draw inactive dots and use a different cell advance than JetBrains Mono.
private val brailleRun = Regex("[\u2800-\u28ff]+")
private val brailleStyle by lazy {
    SpanStyle(fontFamily = FontFamily(Font(resource = "fonts/JetaProgBraille-Regular.ttf")))
}

private fun TerminalStyledLine.toAnnotatedString(
    cursor: TextRange?,
    colors: IntelliJPalette,
    fill: Color?,
): AnnotatedString =
    buildAnnotatedString {
        segments.forEach { segment ->
            val start = length
            append(segment.text)
            val foreground =
                segment.style.foreground?.toComposeColor() ?: colors.terminalForeground
            val background = segment.style.background?.toComposeColor()
            val effectiveForeground =
                if (segment.style.isInverse) {
                    background ?: colors.terminalBackground
                } else {
                    foreground
                }
            val effectiveBackground =
                when {
                    fill != null -> Color.Unspecified
                    segment.style.isInverse -> foreground
                    else -> background ?: Color.Unspecified
                }
            val decorations =
                buildList {
                    if (segment.style.isUnderlined) add(TextDecoration.Underline)
                    if (segment.style.isStrikethrough) add(TextDecoration.LineThrough)
                }
            addStyle(
                SpanStyle(
                    color =
                        if (segment.style.isDim) {
                            effectiveForeground.copy(
                                alpha = DIM_TEXT_ALPHA,
                            )
                        } else {
                            effectiveForeground
                        },
                    background = effectiveBackground,
                    fontWeight = if (segment.style.isBold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (segment.style.isItalic) FontStyle.Italic else FontStyle.Normal,
                    textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
                ),
                start,
                length,
            )
            segment.hyperlink?.let { destination ->
                addLink(LinkAnnotation.Url(destination), start, length)
            }
        }
        brailleRun.findAll(plainText).forEach { run ->
            addStyle(brailleStyle, run.range.first, run.range.last + 1)
        }
        if (length == 0) append(" ")
        if (cursor != null) {
            while (length < cursor.end) append(" ")
            addStyle(
                SpanStyle(
                    color = colors.terminalBackground,
                    background = colors.terminalForeground,
                ),
                cursor.start,
                cursor.end,
            )
        }
    }

/** Convert grid columns to UTF-16 offsets, keeping a whole grapheme under the block cursor. */
private fun TerminalStyledLine.cursorTextRange(targetColumn: Int): TextRange {
    var offset = 0
    for (segment in segments) {
        if (targetColumn < segment.cellStart + segment.cellWidth) {
            val breaks = BreakIterator.getCharacterInstance(Locale.ROOT)
            breaks.setText(segment.text)
            var column = segment.cellStart
            var start = breaks.first()
            var end = breaks.next()
            while (end != BreakIterator.DONE) {
                column += terminalCellWidth(segment.text, start)
                if (column > targetColumn) return TextRange(offset + start, offset + end)
                start = end
                end = breaks.next()
            }
        }
        offset += segment.text.length
    }
    // Empty cells beyond the last segment are implicit in the grid.
    val width = segments.lastOrNull()?.let { it.cellStart + it.cellWidth } ?: 0
    val start = offset + (targetColumn - width).coerceAtLeast(0)
    return TextRange(start, start + 1)
}

private fun TerminalColor.toComposeColor(): Color = Color(red, green, blue)

private fun KeyEvent.isTerminalControlV(): Boolean =
    key == Key.V && isCtrlPressed && !isShiftPressed && !isMetaPressed && !isAltPressed

private fun KeyEvent.isTerminalPasteShortcut(): Boolean =
    (key == Key.V && (isMetaPressed || (isCtrlPressed && isShiftPressed))) ||
        (key == Key.Insert && isShiftPressed)

@OptIn(ExperimentalComposeUiApi::class)
private fun Clipboard.copyText(text: String) {
    runCatching { awtClipboard?.setContents(StringSelection(text), null) }.onFailure {
        // Clipboard may be unavailable.
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private fun Clipboard.terminalPasteInput(mode: TerminalInputMode): String? =
    runCatching {
        val board = awtClipboard ?: return null
        if (board.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
            (board.getData(DataFlavor.stringFlavor) as? String)?.let(mode::paste)
        } else if (board.isDataFlavorAvailable(DataFlavor.imageFlavor)) {
            // Image-aware CLIs read the clipboard themselves on Ctrl+V, outside bracketed paste.
            terminalInputForKey(Key.V, KeyEventType.KeyDown, isCtrlPressed = true)
        } else {
            null
        }
    }.getOrNull()

private data class TerminalCellSize(
    val width: Float,
    val height: Int,
)

private const val ERROR_KEY_BASE = Long.MAX_VALUE / 2
private const val TERMINAL_FONT_SIZE = 13
private const val TERMINAL_LINE_HEIGHT = 1.25f
private const val DIM_TEXT_ALPHA = 0.65f
