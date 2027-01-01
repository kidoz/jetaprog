package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.ContextMenuArea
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import androidx.compose.ui.text.TextLayoutResult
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.terminal.PersistentShell
import su.kidoz.jetaprog.app.terminal.TerminalColor
import su.kidoz.jetaprog.app.terminal.TerminalInputMode
import su.kidoz.jetaprog.app.terminal.TerminalLines
import su.kidoz.jetaprog.app.terminal.TerminalMouseCell
import su.kidoz.jetaprog.app.terminal.TerminalRowFilter
import su.kidoz.jetaprog.app.terminal.TerminalRows
import su.kidoz.jetaprog.app.terminal.TerminalStyledLine
import su.kidoz.jetaprog.app.terminal.availableProfiles
import su.kidoz.jetaprog.app.terminal.detectTerminalProfiles
import su.kidoz.jetaprog.app.terminal.focusChanged
import su.kidoz.jetaprog.app.terminal.paste
import su.kidoz.jetaprog.app.terminal.terminalCellWidth
import su.kidoz.jetaprog.app.terminal.terminalInputForKey
import su.kidoz.jetaprog.app.terminal.terminalWheelInput
import su.kidoz.jetaprog.app.terminal.toTerminalInput
import su.kidoz.jetaprog.app.ui.WorkspaceViewports
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.TabDrag
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.tabDrag
import su.kidoz.jetaprog.app.ui.components.tabDrop
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.rememberWorkspaceViewports
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.app.viewmodel.TerminalIntent
import su.kidoz.jetaprog.app.viewmodel.TerminalState
import su.kidoz.jetaprog.app.viewmodel.TerminalTab
import su.kidoz.jetaprog.app.viewmodel.TerminalViewModel
import su.kidoz.jetaprog.common.text.TextPosition
import su.kidoz.jetaprog.settings.model.TerminalCursor
import su.kidoz.jetaprog.settings.model.TerminalProfile
import su.kidoz.jetaprog.settings.model.TerminalSettings
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.text.BreakIterator
import java.util.Locale

/** Observe terminal output only while the panel is shown. Restoring a layout must not start a shell. */
@Composable
internal fun WorkspaceTerminalPanel(
    model: TerminalViewModel,
    focusRequest: Int,
    projectPath: String? = null,
    onOpenFile: ((String, TextPosition?) -> Unit)? = null,
    onShellFocus: () -> Unit = {},
    onSettings: (() -> Unit)? = null,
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
    TerminalPanel(
        state,
        model::dispatch,
        embedded = true,
        focusRequest = focusRequest,
        settings = model::terminalSettings,
        projectPath = projectPath,
        onOpenFile = onOpenFile,
        onShellFocus = onShellFocus,
        onSettings = onSettings,
    )
}

/**
 * Terminal panel with tabs and search.
 *
 * @param projectPath Root for local file links. Omit to disable file navigation.
 * @param onOpenFile Opens a verified project path and optional zero-based position.
 * @param onShellFocus Called when the shell input gains focus.
 * @param focusRequest Increment to focus the active shell or its filter when the panel is already visible.
 */
@Composable
public fun TerminalPanel(
    state: TerminalState,
    onIntent: (TerminalIntent) -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    focusRequest: Int = 0,
    settings: () -> TerminalSettings = { TerminalSettings() },
    projectPath: String? = null,
    onOpenFile: ((String, TextPosition?) -> Unit)? = null,
    onShellFocus: () -> Unit = {},
    onSettings: (() -> Unit)? = null,
) {
    if (!embedded && !state.isVisible) return

    val focusRequester = remember { FocusRequester() }
    var pendingClose by remember { mutableStateOf<Int?>(null) }
    state.tabs.firstOrNull { it.id == pendingClose }?.let { tab ->
        ConfirmationDialog(
            title = "Close ${tab.displayName}?",
            message =
                if (tab.persistentId != null && !PersistentShell.available) {
                    "GNU Screen is unavailable. Removing this tab cannot stop its shell."
                } else {
                    "Closing this tab stops its shell and any running command."
                },
            confirmLabel = "Close terminal",
            onConfirm = {
                pendingClose = null
                onIntent(TerminalIntent.CloseTerminal(tab.id))
            },
            onDismiss = { pendingClose = null },
        )
    }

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
            onTabMove = { from, to -> onIntent(TerminalIntent.MoveTab(from, to)) },
            onTabRename = { id, name -> onIntent(TerminalIntent.RenameTerminal(id, name)) },
            onTabClose = { tabId ->
                val tab = state.tabs.first { it.id == tabId }
                if (tab.persistentId != null || (tab.isRunning && tab.options.confirmClose)) {
                    pendingClose = tabId
                } else {
                    onIntent(TerminalIntent.CloseTerminal(tabId))
                }
            },
            onNewTerminal = { onIntent(TerminalIntent.CreateTerminal()) },
            profilePicker = {
                TerminalProfilePicker(settings, onSettings, { onIntent(TerminalIntent.CreatePersistent) }) {
                    onIntent(TerminalIntent.CreateTerminal(profile = it))
                }
            },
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
        if (activeTab?.restored == true) {
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(Spacing.md.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.CenterVertically),
            ) {
                Text(
                    activeTab.workingDirectory,
                    color = LocalIntelliJColors.current.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                val persistent = activeTab.persistentId != null
                val hint =
                    if (persistent) {
                        "Reconnect to the existing GNU Screen session."
                    } else {
                        "Session ended. No commands will be replayed."
                    }
                Text(hint, color = LocalIntelliJColors.current.textSecondary)
                activeTab.errorMessages.lastOrNull()?.let { Text(it, color = LocalIntelliJColors.current.error) }
                IntelliJButton(
                    if (persistent) "Reconnect" else "Start new shell",
                    onClick = { onIntent(TerminalIntent.StartRestored(activeTab.id)) },
                )
            }
        } else if (activeTab != null) {
            TerminalContent(
                projectPath = projectPath.takeIf { onOpenFile != null },
                onOpenFile = onOpenFile,
                tab = activeTab,
                lines = lines,
                errors = errors,
                searching = state.isSearchVisible,
                filter = state.searchQuery,
                showCursor = state.searchQuery.isEmpty() && activeTab.isCursorVisible,
                onShellFocus = onShellFocus,
                onInput = { input -> onIntent(TerminalIntent.SendInput(input)) },
                onMouseInput = { id, input -> onIntent(TerminalIntent.SendMouseInput(id, input)) },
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
private fun TerminalProfilePicker(
    settings: () -> TerminalSettings,
    onSettings: (() -> Unit)?,
    onPersistent: () -> Unit,
    onSelect: (TerminalProfile) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ToolWindowButton(Icons.Default.KeyboardArrowDown, { open = true }, "Choose terminal profile")
        if (open) {
            val saved = remember { settings() }
            val detected by produceState<List<TerminalProfile>?>(null) { value = detectTerminalProfiles() }
            // Inserting discovered shells under the pointer can launch a different profile mid-click.
            val profiles = detected?.let { saved.availableProfiles(it) }
            val entries =
                profiles
                    .orEmpty()
                    .map { profile ->
                        IdeContextMenuItem(
                            label = profile.name,
                            onClick = { onSelect(profile) },
                            shortcut = if (profile.id == saved.defaultProfileId) "Default" else null,
                        )
                    }.toMutableList()
            if (PersistentShell.available) {
                entries +=
                    IdeContextMenuItem(
                        "Persistent shell",
                        onPersistent,
                        shortcut = "Survives IDE exit",
                        startsGroup = true,
                    )
            }
            if (profiles == null) {
                entries += IdeContextMenuItem("Looking for shells…", {}, enabled = false)
            } else if (onSettings != null) {
                entries += IdeContextMenuItem("Terminal Settings…", onSettings, startsGroup = true)
            }
            val y = with(LocalDensity.current) { Dimensions.panelHeaderHeight.dp.roundToPx() }
            IdeContextMenu(IntOffset(0, y), entries, onDismiss = { open = false })
        }
    }
}

@Composable
private fun TerminalTabBar(
    tabs: List<TerminalTab>,
    activeTabIndex: Int,
    onTabClick: (Int) -> Unit,
    onTabMove: (Int, Int) -> Unit,
    onTabRename: (Int, String) -> Unit,
    onTabClose: (Int) -> Unit,
    onNewTerminal: () -> Unit,
    profilePicker: @Composable () -> Unit,
    onClear: () -> Unit,
    onKill: () -> Unit,
    onToggleSearch: () -> Unit,
    isRunning: Boolean,
    isSearchVisible: Boolean,
) {
    val minWidth = with(LocalDensity.current) { 480.dp.roundToPx() }
    var showPosition by remember { mutableStateOf(false) }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .onSizeChanged { showPosition = it.width >= minWidth }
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
            val drag = remember { TabDrag<Int>() }
            // Let short tab lists wrap their content, but keep the add button outside the scroll area.
            Row(Modifier.weight(1f, fill = false).horizontalScroll(scroll)) {
                tabs.forEachIndexed { index, tab ->
                    key(tab.id) {
                        var editing by remember { mutableStateOf(false) }
                        if (editing) {
                            TerminalNameField(tab.displayName) { name ->
                                editing = false
                                if (name != null) onTabRename(tab.id, name)
                            }
                        } else {
                            ContextMenuArea(items = {
                                listOf(
                                    IdeContextMenuItem("Rename tab…", { editing = true }),
                                    IdeContextMenuItem(
                                        "Reset tab title",
                                        { onTabRename(tab.id, "") },
                                        enabled = tab.customName != null,
                                    ),
                                )
                            }) {
                                TerminalTabItem(
                                    dragModifier = Modifier.tabDrop(drag, tab.id).tabDrag(drag, tab.id, onTabMove),
                                    tab = tab,
                                    viewport = scroll.viewportSize,
                                    isActive = index == activeTabIndex,
                                    onClick = { onTabClick(index) },
                                    onClose = { onTabClose(tab.id) },
                                )
                            }
                        }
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
            profilePicker()
        }

        Row(
            modifier = Modifier.padding(horizontal = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tabs.isNotEmpty()) {
                val active = tabs.getOrNull(activeTabIndex)
                if (showPosition && active != null && !isSearchVisible) {
                    Text(
                        text = "Row ${active.lastVisibleCursorRow + 1}, Col ${active.lastVisibleCursorColumn + 1}",
                        color = LocalIntelliJColors.current.textSecondary,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = Spacing.sm.dp),
                        maxLines = 1,
                    )
                }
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
private fun TerminalNameField(
    initial: String,
    finish: (String?) -> Unit,
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, initial.length))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    @Suppress("DEPRECATION")
    BasicTextField(
        value = value,
        onValueChange = { value = it },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodySmall.copy(color = LocalIntelliJColors.current.textPrimary),
        cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
        modifier =
            Modifier
                .width(Dimensions.toolWindowMinWidth.dp)
                .background(LocalIntelliJColors.current.terminalBackground)
                .padding(Spacing.xs.dp)
                .semantics { contentDescription = "Terminal tab name" }
                .focusRequester(focus)
                .onFocusChanged {
                    if (focused && !it.isFocused) finish(null)
                    focused = it.isFocused
                }.onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.Enter, Key.NumPadEnter -> finish(value.text)
                        Key.Escape -> finish(null)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
    )
}

@Composable
private fun TerminalTabItem(
    dragModifier: Modifier,
    tab: TerminalTab,
    viewport: Int,
    isActive: Boolean,
    onClick: () -> Unit,
    onClose: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val reveal = remember { BringIntoViewRequester() }
    LaunchedEffect(isActive, viewport, tab.displayName) {
        if (isActive && viewport > 0) reveal.bringIntoView()
    }
    val backgroundColor =
        when {
            isActive -> LocalIntelliJColors.current.terminalBackground
            isHovered -> LocalIntelliJColors.current.surfaceHover
            else -> Color.Transparent
        }
    val colors = LocalIntelliJColors.current
    val textColor = if (isActive) colors.textPrimary else colors.textSecondary

    Row(
        modifier =
            dragModifier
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
                .drawBehind {
                    if (isActive) {
                        val thickness = 2.dp.toPx()
                        drawRect(colors.tabUnderline, Offset(0f, size.height - thickness), Size(size.width, thickness))
                    }
                }.hoverable(interactionSource)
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
            text = tab.displayName,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.widthIn(max = Dimensions.toolWindowMinWidth.dp),
            color = textColor,
            style = MaterialTheme.typography.bodySmall,
        )

        // Exit code badge
        (tab.exitCode ?: tab.lastCommandExit?.takeIf { it != 0 })?.let { exitCode ->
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
                contentDescription = "Close ${tab.displayName}",
                tint = colors.textSecondary,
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

        @Suppress("DEPRECATION")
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
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TerminalContent(
    projectPath: String?,
    onOpenFile: ((String, TextPosition?) -> Unit)?,
    tab: TerminalTab,
    lines: TerminalRows,
    errors: List<String>,
    searching: Boolean,
    filter: String,
    showCursor: Boolean,
    onShellFocus: () -> Unit,
    onInput: (String) -> Unit,
    onMouseInput: (Int, String) -> Unit,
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
        if (tab.editorAppearance != null) {
            editorTextStyle(tab.editorAppearance)
        } else {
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
    val symbolStyle =
        remember(cellSize, density) {
            // The symbol font advances 0.6 em. Match the active editor font's grid.
            SpanStyle(fontFamily = terminalSymbols, fontSize = with(density) { (cellSize.width / 0.6f).toSp() })
        }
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
    val options = tab.options

    fun sendUserInput(text: String) {
        if (!searching && lines.size > 0) {
            selection.clear()
            if (listState.canScrollForward) listState.requestScrollToItem(lines.size - 1)
        }
        onInput(text)
    }

    val send by rememberUpdatedState(::sendUserInput)
    var cursorOn by remember(tab.id, tab.revision) { mutableStateOf(true) }
    if (showCursor && options.blinkCursor && tab.isRunning) {
        LaunchedEffect(tab.id, tab.revision) {
            while (true) {
                delay(550)
                cursorOn = !cursorOn
            }
        }
    }

    val links =
        remember(tab.id, projectPath, filter, options.shellIntegration) {
            projectPath?.let { TerminalLinkState(it, tab.workingDirectory, options.shellIntegration) }
        }

    fun copySelection(): Boolean {
        val text = selection.selectedTexts.joinToString("\n") { it.text }
        if (text.isNotEmpty()) clipboard.copyText(text)
        return text.isNotEmpty()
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
                }.pointerInput(tab.id, options, selection, clipboard, inputMode) {
                    if (!options.copyOnSelection && !options.pasteOnRightClick) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (options.pasteOnRightClick && event.button == PointerButton.Secondary) {
                                event.changes.forEach { it.consume() }
                                if (event.type == PointerEventType.Press) {
                                    focusRequester.requestFocus()
                                    clipboard.terminalPasteInput(inputMode)?.let(send)
                                }
                            }
                            if (options.copyOnSelection && event.type == PointerEventType.Release &&
                                event.button == PointerButton.Primary
                            ) {
                                awaitPointerEvent(PointerEventPass.Final)
                                copySelection()
                            }
                        }
                    }
                }.onPreviewKeyEvent { event ->
                    // The output selection and input field can each hold keyboard focus.
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (event.key == Key.C && !event.isAltPressed) {
                        val copy =
                            event.isMetaPressed || (event.isCtrlPressed && event.isShiftPressed != options.ctrlCopy)
                        if (copy && (copySelection() || event.isMetaPressed || event.isShiftPressed)) {
                            return@onPreviewKeyEvent true
                        }
                    }

                    val input =
                        when {
                            event.isTerminalPasteShortcut(options.ctrlPaste) -> clipboard.terminalPasteInput(inputMode)
                            event.isTerminalInputShortcut() -> event.toTerminalInput(inputMode)
                            else -> return@onPreviewKeyEvent false
                        }
                    if (input != null) {
                        focusRequester.requestFocus()
                        sendUserInput(input)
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
                        IdeContextMenuItem("Paste", onClick = { sendUserInput(pasteInput) })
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
                            .terminalFileLinks(links, lines, cellSize, listState, horizontalScrollState)
                            .terminalMouse(tab, cellSize, listState, searching, onMouseInput) {
                                selection.clear()
                                focusRequester.requestFocus()
                            }.terminalImages(
                                if (filter.isEmpty()) tab.images else emptyList(),
                                listState,
                                lines.size,
                                cellSize.width,
                                cellSize.height,
                            ),
                    state = listState,
                ) {
                    items(lines.size, key = { lines.lineId(it) }) { index ->
                        TerminalOutputLine(
                            line = lines[index],
                            underline = links?.range(lines.lineId(index), lines[index]),
                            rowHeight = rowHeight,
                            cursorColumn =
                                if (showCursor && index == tab.cursorLineIndex && cursorOn) tab.cursorColumn else -1,
                            shape = options.cursor,
                            textStyle = terminalTextStyle,
                            symbolStyle = symbolStyle,
                        )
                    }
                    items(errors.size, key = { ERROR_KEY_BASE + it }) { index ->
                        TerminalErrorLine(text = errors[index])
                    }
                }
            }
        }

        if (links != null && onOpenFile != null) {
            TerminalFileOverlay(links, lines, listState, onOpenFile)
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
            onInput = ::sendUserInput,
            onShellFocus = onShellFocus,
            onFocusInput = onInput,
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
    onInput: (Int, String) -> Unit,
    onCapture: () -> Unit,
): Modifier {
    if (!tab.isRunning || !tab.reportWheel || searching) return this
    val send by rememberUpdatedState(onInput)
    val capture by rememberUpdatedState(onCapture)
    val historySize by rememberUpdatedState((tab.styledLines as? TerminalLines)?.history?.size ?: 0)
    val tabId = tab.id
    val columns = tab.columns
    val rows = tab.rows
    val reportDrag = tab.reportDrag
    return pointerInput(tabId, cellSize, columns, rows, reportDrag, listState) {
        awaitPointerEventScope {
            val dragThreshold = minOf(viewConfiguration.touchSlop, cellSize.width / 2)
            var click: Offset? = null
            var held: TerminalMouseCell? = null
            var localSelection = false
            var remainder = 0f
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull() ?: continue
                    if (event.type == PointerEventType.Move && held == null && click == null) continue
                    val position = change.position
                    val column = (position.x / cellSize.width).toInt() + 1
                    val offset = position.y.toInt() + listState.firstVisibleItemScrollOffset
                    val row = listState.firstVisibleItemIndex + offset / cellSize.height - historySize + 1
                    val cell = TerminalMouseCell(column.coerceIn(1, columns), row.coerceIn(1, rows))
                    val start = click
                    if (start != null && (position - start).getDistance() > dragThreshold) click = null
                    when (event.type) {
                        PointerEventType.Press -> {
                            if (event.button != PointerButton.Primary || change.isConsumed) continue
                            // Choose one owner at press time, even if Shift changes during the drag.
                            localSelection =
                                event.keyboardModifiers.isShiftPressed || row !in 1..rows || column !in 1..columns
                            if (localSelection) continue
                            if (reportDrag) {
                                change.consume()
                                capture()
                                held = cell
                                send(tabId, cell.press())
                            } else {
                                // Click-only programs must not activate a control when selecting text.
                                click = position
                            }
                        }

                        PointerEventType.Move, PointerEventType.Enter, PointerEventType.Exit -> {
                            if (held == null) continue
                            change.consume()
                            if (cell != held) {
                                held = cell
                                send(tabId, cell.drag())
                            }
                        }

                        PointerEventType.Release -> {
                            if (event.button != PointerButton.Primary) continue
                            localSelection = false
                            if (held != null) {
                                change.consume()
                                held = null
                                send(tabId, cell.release())
                            } else if (click != null && column in 1..columns && row in 1..rows) {
                                send(tabId, cell.press() + cell.release())
                            }
                            click = null
                        }

                        PointerEventType.Scroll -> {
                            val delta = change.scrollDelta.y
                            if (localSelection || change.isConsumed || delta == 0f) continue
                            change.consume()
                            // Trackpads can send several fractional deltas for a single wheel step.
                            if (delta * remainder < 0) remainder = 0f
                            remainder += delta
                            val steps = remainder.toInt()
                            if (steps == 0) continue
                            remainder -= steps
                            send(tabId, terminalWheelInput(steps, cell.column, cell.row))
                        }
                    }
                }
            } finally {
                held?.let { send(tabId, it.release()) }
            }
        }
    }
}

@Composable
private fun TerminalInputCapture(
    onInput: (String) -> Unit,
    onShellFocus: () -> Unit,
    onFocusInput: (String) -> Unit,
    inputMode: TerminalInputMode,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    var inputValue by remember { mutableStateOf(TextFieldValue()) }
    var hasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(inputMode.focusReporting) {
        if (inputMode.focusReporting && hasFocus) {
            inputMode.focusChanged(focused = true)?.let(onFocusInput)
        }
    }
    @Suppress("DEPRECATION")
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
                        if (focusState.isFocused) onShellFocus()
                        inputMode.focusChanged(focusState.isFocused)?.let(onFocusInput)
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
    underline: IntRange?,
    line: TerminalStyledLine,
    rowHeight: Dp,
    cursorColumn: Int,
    shape: TerminalCursor,
    textStyle: TextStyle,
    symbolStyle: SpanStyle,
) {
    val colors = LocalIntelliJColors.current
    val cursor = remember(line, cursorColumn) { if (cursorColumn >= 0) line.cursorTextRange(cursorColumn) else null }
    // Paint a solid ANSI row once, including line spacing and gaps between differently colored runs.
    val fill = remember(line, cursorColumn) { line.uniformBackground(cursorColumn) }
    val annotated =
        remember(line, cursor, colors, fill, shape, symbolStyle, underline) {
            line.toAnnotatedString(cursor, colors, fill, shape == TerminalCursor.BLOCK, symbolStyle, underline)
        }
    // A cursor move need not trigger text layout. Resolve its current bounds while drawing.
    val overlay = cursor?.takeIf { shape != TerminalCursor.BLOCK }
    val trailingStart = line.plainText.length
    val hasTrailingBackground =
        annotated.length > trailingStart &&
            annotated.spanStyles.any { it.end > trailingStart && it.item.background != Color.Unspecified }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    // A full PTY screen must fit exactly. Extra padding per row scrolls the top of the grid out of view.
    val lineModifier = Modifier.height(rowHeight).then(if (fill == null) Modifier else Modifier.background(fill))
    Text(
        text = annotated,
        color = LocalIntelliJColors.current.terminalForeground,
        style = textStyle,
        maxLines = 1,
        overflow = TextOverflow.Clip,
        softWrap = false,
        onTextLayout = { layout = it },
        modifier =
            if (overlay != null || hasTrailingBackground) {
                lineModifier.drawWithContent {
                    val result = layout
                    if (hasTrailingBackground && result != null) {
                        drawTrailingBackgrounds(result, annotated, trailingStart)
                    }
                    drawContent()
                    if (overlay == null || result == null) return@drawWithContent
                    if (overlay.start >= result.layoutInput.text.length) return@drawWithContent
                    val cell = result.getBoundingBox(overlay.start)
                    val stroke = Spacing.xxs.dp.toPx()
                    val rect =
                        if (shape == TerminalCursor.BAR) {
                            Rect(cell.topLeft, Size(stroke, cell.height))
                        } else {
                            Rect(cell.left, cell.bottom - stroke, cell.right, cell.bottom)
                        }
                    drawRect(colors.terminalForeground, rect.topLeft, rect.size)
                }
            } else {
                lineModifier
            },
    )
}

// Skia measures trailing spaces but omits their span backgrounds. Both the native block cursor
// and applications such as Claude Code use a reverse-video space at the end of the prompt.
private fun DrawScope.drawTrailingBackgrounds(
    layout: TextLayoutResult,
    text: AnnotatedString,
    trailingStart: Int,
) {
    if (layout.layoutInput.text.length != text.length) return
    for (span in text.spanStyles) {
        val start = maxOf(span.start, trailingStart)
        if (start >= span.end || span.item.background == Color.Unspecified) continue
        val first = layout.getBoundingBox(start)
        val last = if (start == span.end - 1) first else layout.getBoundingBox(span.end - 1)
        val bounds = Rect(minOf(first.left, last.left), first.top, maxOf(first.right, last.right), first.bottom)
        drawRect(span.item.background, bounds.topLeft, bounds.size)
    }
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

// Fallback fonts can draw inactive Braille dots or shift columns after spinners and check marks.
// Leave explicit emoji presentation (e.g. ✳️) to the platform.
private val terminalSymbolRun = Regex("[\u2800-\u28ff]+|[·⋅⸬⁙✔✢✳✶✻✽](?!\ufe0f)")
private val terminalSymbols by lazy { FontFamily(Font(resource = "fonts/JetaProgBraille-Regular.ttf")) }

private fun TerminalStyledLine.toAnnotatedString(
    cursor: TextRange?,
    colors: IntelliJPalette,
    fill: Color?,
    block: Boolean,
    symbolStyle: SpanStyle,
    underline: IntRange?,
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
                if (!destination.startsWith("file:", ignoreCase = true)) {
                    addLink(LinkAnnotation.Url(destination), start, length)
                }
            }
        }
        if (underline != null) {
            addStyle(SpanStyle(textDecoration = TextDecoration.Underline), underline.first, underline.last + 1)
        }
        terminalSymbolRun.findAll(plainText).forEach { run ->
            addStyle(symbolStyle, run.range.first, run.range.last + 1)
        }
        if (length == 0) append(" ")
        if (cursor != null) {
            while (length < cursor.end) append(" ")
            if (!block) return@buildAnnotatedString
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
internal fun TerminalStyledLine.cursorTextRange(targetColumn: Int): TextRange {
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

// Keep multiline input, history navigation, reverse search and literal Ctrl+V available while output has focus.
private fun KeyEvent.isTerminalInputShortcut(): Boolean {
    if (isMetaPressed || isAltPressed) return false
    if (isShiftPressed) return !isCtrlPressed && (key == Key.Enter || key == Key.NumPadEnter)
    if (isCtrlPressed) return key == Key.R || key == Key.V
    return key == Key.DirectionUp || key == Key.DirectionDown
}

private fun KeyEvent.isTerminalPasteShortcut(ctrlPaste: Boolean): Boolean =
    (key == Key.V && (isMetaPressed || (isCtrlPressed && !isAltPressed && isShiftPressed != ctrlPaste))) ||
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

internal data class TerminalCellSize(
    val width: Float,
    val height: Int,
)

private const val ERROR_KEY_BASE = Long.MAX_VALUE / 2
private const val TERMINAL_FONT_SIZE = 13
private const val TERMINAL_LINE_HEIGHT = 1.25f
private const val DIM_TEXT_ALPHA = 0.65f
