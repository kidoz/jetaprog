package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ArrowRightAlt
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DataArray
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.DoNotDisturbOn
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Functions
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SubdirectoryArrowRight
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.dap.service.DebugOutput
import su.kidoz.jetaprog.dap.service.DotNetExceptionFilter
import java.awt.datatransfer.StringSelection

/** The left debug tool window: Frames (thread + call stack) over Breakpoints. */
@Composable
public fun DebugSidePanel(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    modifier: Modifier = Modifier,
    onShowBreakpoints: (() -> Unit)? = null,
    onOpenLocation: ((SourceLocation) -> Unit)? = null,
    onConfigure: (() -> Unit)? = null,
    onStart: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxHeight().background(LocalIntelliJColors.current.surface)) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(
                        Dimensions.panelHeaderHeight.dp,
                    ).padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Frames", color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            DebugStateChip(state.status)
        }
        if (state.threads.isNotEmpty()) ThreadSelector(state, dispatch)
        BoxWithConstraints(Modifier.weight(1f)) {
            val search = remember { BreakpointSearch() }
            val extra = if (search.open) Dimensions.inputHeight + Dimensions.treeNodeHeight else 0
            val cap = (maxHeight / 2).coerceAtMost((Dimensions.breakpointListMaxHeight + extra).dp)
            Column {
                Box(Modifier.weight(1f)) {
                    if (!state.hasSession && onConfigure != null) {
                        Column(Modifier.padding(Spacing.sm.dp)) {
                            if (onStart == null) {
                                Text(
                                    "Choose a runnable target to debug.",
                                    color = LocalIntelliJColors.current.textSecondary,
                                    fontSize = 12.sp,
                                )
                            }
                            IntelliJButton(
                                if (onStart == null) "Set up Run…" else "Start debugging",
                                onClick = onStart ?: onConfigure,
                            )
                        }
                    } else {
                        CallStack(state, dispatch, onOpenLocation)
                    }
                }
                BreakpointsSection(
                    state,
                    dispatch,
                    onShowBreakpoints,
                    onOpenLocation,
                    search,
                    Modifier.heightIn(max = cap),
                )
            }
        }
    }
}

@Composable
private fun DebugStateChip(status: DebugStatus) {
    val colors =
        when (status) {
            DebugStatus.PAUSED -> {
                StateChipColors(
                    "PAUSED",
                    LocalIntelliJColors.current.warning,
                    LocalIntelliJColors.current.debugPausedText,
                    LocalIntelliJColors.current.warning.copy(alpha = 0.16f),
                )
            }

            DebugStatus.RUNNING -> {
                StateChipColors(
                    "RUNNING",
                    LocalIntelliJColors.current.success,
                    LocalIntelliJColors.current.debugRunningText,
                    LocalIntelliJColors.current.success.copy(alpha = 0.16f),
                )
            }

            DebugStatus.TERMINATED -> {
                StateChipColors(
                    "IDLE",
                    LocalIntelliJColors.current.textMuted,
                    LocalIntelliJColors.current.textMuted,
                    LocalIntelliJColors.current.surfaceElevated,
                )
            }
        }
    Row(
        modifier =
            Modifier
                .clip(
                    RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                ).background(colors.bg)
                .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp + 1.dp),
    ) {
        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(colors.dot))
        Text(colors.label, color = colors.text, fontSize = 10.sp)
    }
}

private data class StateChipColors(
    val label: String,
    val dot: Color,
    val text: Color,
    val bg: Color,
)

@Composable
private fun ThreadSelector(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var anchorHeightPx by remember { mutableStateOf(0) }
    val selected =
        state.threads.firstOrNull { it.id == state.selectedThreadId } ?: state.threads.firstOrNull()
    Box(
        modifier = Modifier.onSizeChanged { anchorHeightPx = it.height },
    ) {
        Row(
            modifier =
                Modifier
                    .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp)
                    .fillMaxWidth()
                    .height(Dimensions.treeNodeHeight.dp)
                    .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
                    .background(LocalIntelliJColors.current.background)
                    .border(
                        Dimensions.dividerThickness.dp,
                        LocalIntelliJColors.current.divider,
                        RoundedCornerShape(Dimensions.cornerRadius.dp),
                    ).focusOutline()
                    .clickable(
                        enabled = state.status == DebugStatus.PAUSED && state.threads.size > 1,
                    ) { expanded = true }
                    .padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Icon(
                Icons.Default.Lan,
                contentDescription = null,
                tint = LocalIntelliJColors.current.iconFile,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
            Text(
                selected?.name ?: "No threads",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 12.sp,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            Icon(
                Icons.Default.ExpandMore,
                contentDescription = null,
                tint = LocalIntelliJColors.current.textMuted,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
        }
        PopupChromeMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            offsetY = anchorHeightPx,
        ) {
            state.threads.forEach { thread ->
                PopupListRow(
                    selected = thread.id == selected?.id,
                    onClick = {
                        dispatch(DebugIntent.SelectThread(thread.id))
                        expanded = false
                    },
                ) {
                    Text(
                        thread.name,
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun CallStack(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    onOpenLocation: ((SourceLocation) -> Unit)?,
) {
    if (state.frames.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(Spacing.md.dp)) {
            Text(
                when (state.status) {
                    DebugStatus.RUNNING -> "Running…"
                    DebugStatus.PAUSED -> "No stack frames available"
                    DebugStatus.TERMINATED -> "No active session"
                },
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
            )
        }
        return
    }
    val list = rememberLazyListState()
    LaunchedEffect(state.selectedFrameId, state.frames) {
        val index = state.frames.indexOfFirst { it.isCurrent }
        if (index >= 0) list.revealSelection(index)
    }
    LazyColumn(modifier = Modifier.fillMaxSize(), state = list) {
        items(state.frames, key = { it.id }) { frame ->
            Box {
                if (frame.isCurrent) {
                    Box(
                        modifier =
                            Modifier
                                .width(
                                    Dimensions.selectionAccentWidth.dp,
                                ).fillMaxHeight()
                                .background(LocalIntelliJColors.current.warning),
                    )
                }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(Dimensions.treeNodeHeight.dp)
                            .background(
                                if (frame.isCurrent) {
                                    LocalIntelliJColors.current.warning.copy(
                                        alpha = 0.10f,
                                    )
                                } else {
                                    Color.Transparent
                                },
                            ).semantics { selected = frame.isCurrent }
                            .focusOutline()
                            .clickable {
                                dispatch(DebugIntent.SelectFrame(frame.id))
                                frame.source?.let { onOpenLocation?.invoke(it) }
                            }.padding(horizontal = Spacing.md.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Icon(
                        imageVector =
                            if (frame.isCurrent) {
                                Icons.AutoMirrored.Filled.ArrowRightAlt
                            } else {
                                Icons.Default.SubdirectoryArrowRight
                            },
                        contentDescription = null,
                        tint =
                            if (frame.isCurrent) {
                                LocalIntelliJColors.current.warning
                            } else {
                                LocalIntelliJColors.current.textMuted
                            },
                        modifier = Modifier.size(Dimensions.iconMd.dp),
                    )
                    Text(
                        frame.method,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = 12.5.sp,
                    )
                    Text(
                        frame.location,
                        overflow = TextOverflow.StartEllipsis,
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private val DebugUiState.canMuteBreakpoints: Boolean
    get() = breakpointsMuted || breakpoints.isNotEmpty() || dotNetExceptions.isNotEmpty()

private fun DebugUiState.triggerTooltip(
    action: String,
    change: TriggerChange?,
    shortcut: String?,
): String =
    buildString {
        append("$action trigger change")
        if (change != null) {
            breakpoints.firstOrNull { it.triggerKey == change.source }?.let { append(" for ${it.where}") }
            if (shortcut != null) append(" ($shortcut)")
        }
    }

@Composable
private fun BreakpointsSection(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    onShowBreakpoints: (() -> Unit)?,
    onOpenLocation: ((SourceLocation) -> Unit)?,
    search: BreakpointSearch,
    modifier: Modifier,
) {
    var view by remember { mutableStateOf(BreakpointListView.GROUPED) }
    val presets = state.presetItems()
    var collapsedGroups by search.collapsed()
    var collapsedTriggers by search.collapsed()
    val filter = search.filter
    val live = state.status != DebugStatus.TERMINATED
    val matches =
        remember(state.breakpoints, filter, live, state.breakpointsMuted) {
            filter.matches(state.breakpoints, live, state.breakpointsMuted)
        }
    val groupScroll = rememberLazyListState()
    val treeScroll = rememberLazyListState()
    val drag = remember(treeScroll) { BreakpointDrag(treeScroll) }
    val scroll = if (view == BreakpointListView.GROUPED) groupScroll else treeScroll
    LaunchedEffect(filter, scroll) { if (filter.active) scroll.scrollToItem(0) }
    val historyFocus = remember { FocusRequester() }
    val bindings = editorBindings()
    val keymap = LocalKeymapManager.current
    val undo = remember(state.breakpoints, state.triggerHistory) { state.triggerHistory.next(state.breakpoints, false) }
    val redo = remember(state.breakpoints, state.triggerHistory) { state.triggerHistory.next(state.breakpoints, true) }

    fun restore(
        change: TriggerChange?,
        intent: DebugIntent,
    ): Boolean {
        if (change == null || drag.source != null) return false
        historyFocus.requestFocus()
        change.to?.let { collapsedTriggers = collapsedTriggers - it }
        dispatch(intent)
        return true
    }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (drag.source == null) search.shortcuts(presets) else Modifier)
                .onPreviewKeyEvent { event ->
                    if (search.editing || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (keymap?.findAction(event) ?: bindings.findAction(event)) {
                        EditorActions.UNDO -> restore(undo, DebugIntent.UndoTrigger)
                        EditorActions.REDO -> restore(redo, DebugIntent.RedoTrigger)
                        else -> false
                    }
                }.focusRequester(historyFocus)
                .focusable(),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(LocalIntelliJColors.current.divider))
        val headerColor = if (drag.clearing) LocalIntelliJColors.current.treeSelectionBackground else Color.Transparent
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.panelHeaderHeight.dp)
                    .onGloballyPositioned { drag.header = it.boundsInWindow() }
                    .background(headerColor)
                    .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (drag.source != null) {
                drag.Header()
                return@Row
            }
            Text("Breakpoints", color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                BreakpointViewPicker(view) { view = it }
            }
            search.Toggle()
            if (undo != null || redo != null) {
                ToolWindowButton(
                    Icons.AutoMirrored.Filled.Undo,
                    { restore(undo, DebugIntent.UndoTrigger) },
                    "Undo trigger change",
                    enabled = undo != null,
                    tooltipText = state.triggerTooltip("Undo", undo, bindings.label(EditorActions.UNDO)),
                )
                ToolWindowButton(
                    Icons.AutoMirrored.Filled.Redo,
                    { restore(redo, DebugIntent.RedoTrigger) },
                    "Redo trigger change",
                    enabled = redo != null,
                    tooltipText = state.triggerTooltip("Redo", redo, bindings.label(EditorActions.REDO)),
                )
            }
            ToolWindowButton(
                Icons.Default.DoNotDisturbOn,
                { dispatch(DebugIntent.SetBreakpointsMuted(!state.breakpointsMuted)) },
                if (state.breakpointsMuted) "Unmute breakpoints" else "Mute breakpoints",
                enabled = state.canMuteBreakpoints,
                tint =
                    if (state.breakpointsMuted) {
                        LocalIntelliJColors.current.warning
                    } else {
                        LocalIntelliJColors.current.iconDefault
                    },
            )
            onShowBreakpoints?.let { ToolWindowButton(Icons.Default.Tune, it, "View breakpoints") }
        }
        search.Bar(state.breakpoints, matches.size, presets, dispatch)
        state.pausedException?.let {
            Text(it, color = LocalIntelliJColors.current.debugPausedText, modifier = Modifier.padding(Spacing.sm.dp))
        }
        if (filter.active && matches.isEmpty()) {
            NoBreakpointMatches()
        } else if (state.breakpoints.isEmpty() && state.dotNetExceptions.isEmpty()) {
            Text(
                "No breakpoints. Click the gutter to add one.",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
        } else {
            val tree =
                if (view == BreakpointListView.DEPENDENCIES) {
                    remember(state.breakpoints, collapsedTriggers, matches) {
                        breakpointTree(state.breakpoints, collapsedTriggers, matches)
                    }
                } else {
                    null
                }
            val groups = remember(matches) { matches.groupBy { it.group } }
            val gesture =
                if (tree == null) {
                    Modifier
                } else {
                    drag.gesture(state.breakpoints) { source, target ->
                        historyFocus.requestFocus()
                        target?.triggerKey?.let { collapsedTriggers = collapsedTriggers - it }
                        dispatch(source.withTrigger(target))
                    }
                }
            LazyColumn(
                modifier = Modifier.fillMaxSize().then(gesture),
                state = scroll,
            ) {
                items(if (filter.active) emptyList() else state.dotNetExceptions.toList()) { exception ->
                    Text(
                        exception.label(),
                        color = LocalIntelliJColors.current.textPrimary,
                        modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                    )
                }
                if (tree != null) {
                    dependencyRows(tree, state, drag, dispatch, onOpenLocation) { key ->
                        collapsedTriggers = collapsedTriggers.toggle(key)
                    }
                } else {
                    breakpointGroups(
                        groups,
                        collapsedGroups,
                        toggle = { collapsedGroups = collapsedGroups.toggle(it) },
                        filtered = filter.active,
                        enable = { name, members, enabled ->
                            val ids = if (filter.active) members.mapTo(mutableSetOf()) { it.id } else null
                            dispatch(DebugIntent.SetBreakpointGroupEnabled(name, enabled, ids))
                        },
                    ) { bp ->
                        val mark = bp.mark(live, state.breakpointsMuted)
                        BreakpointRow(bp, mark, state.breakpoints, dispatch, onOpenLocation)
                    }
                }
            }
        }
    }
}

private fun Set<String>.toggle(key: String): Set<String> = if (key in this) this - key else this + key

@Composable
private fun BreakpointRow(
    bp: BreakpointView,
    mark: BreakpointMark,
    markers: List<BreakpointView>,
    dispatch: (DebugIntent) -> Unit,
    onOpenLocation: ((SourceLocation) -> Unit)?,
) {
    val colors = LocalIntelliJColors.current
    val action = if (bp.enabled) "Disable" else "Enable"
    val kind =
        when {
            bp.logMessage != null -> "logpoint"
            bp.temporary -> "temporary breakpoint"
            else -> "breakpoint"
        }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(Spacing.xl.dp)
                    .semantics { contentDescription = "$action $kind at ${bp.where}" }
                    .clickable { dispatch(DebugIntent.SetBreakpointEnabled(bp.id, !bp.enabled)) },
            contentAlignment = Alignment.Center,
        ) {
            BreakpointMarker(
                mark,
                bp.condition != null,
                logpoint = bp.logMessage != null,
                temporary = bp.temporary,
                counted = bp.hitCount != null,
            )
        }
        val navigate =
            if (onOpenLocation != null) {
                Modifier.focusOutline().clickable { onOpenLocation(bp.location) }
            } else {
                Modifier
            }
        val trigger = bp.trigger(markers)
        Column(Modifier.weight(1f)) {
            Column(Modifier.fillMaxWidth().then(navigate)) {
                Text(bp.where, color = colors.textPrimary, fontSize = 12.sp, maxLines = 1)
                Text(
                    bp.description(mark, markers, showDependency = trigger == null || onOpenLocation == null),
                    color = if (mark == BreakpointMark.UNVERIFIED) colors.warning else colors.textSecondary,
                    fontSize = 11.sp,
                )
            }
            if (onOpenLocation != null) {
                if (trigger != null) {
                    val suffix = if (trigger.enabled) "" else " (disabled)"
                    BreakpointLink("Trigger · " + trigger.where + suffix, listOf(trigger), onOpenLocation)
                }
                val children = bp.dependents(markers)
                if (children.isNotEmpty()) {
                    val target = children.singleOrNull()?.where ?: "${children.size} breakpoints…"
                    BreakpointLink("Activates · $target", children, onOpenLocation)
                }
            }
        }
    }
}

/**
 * The bottom debug panel with stepping controls, variables and watches.
 * [watchFocusId] requests navigation to a saved row. [onWatchFocusHandled] consumes that request.
 */
@Composable
public fun DebugBottomContent(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    onRestart: () -> Unit,
    onShowBreakpoints: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenLocation: ((SourceLocation) -> Unit)? = null,
    onStart: (() -> Unit)? = null,
    watchFocusId: String? = null,
    onWatchFocusHandled: () -> Unit = {},
    evaluationSeed: () -> String = { "" },
) {
    var showConsole by remember { mutableStateOf(false) }
    LaunchedEffect(watchFocusId) {
        if (watchFocusId != null) showConsole = false
    }
    var localFocusId by remember { mutableStateOf<String?>(null) }
    val watched = remember(state.watches) { state.watches.map { it.expr }.toSet() }
    val openQuickEvaluate: (String) -> Unit = { dispatch(DebugIntent.OpenQuickEvaluate(it)) }
    val actions =
        DebugRowActions(
            watched,
            dispatch,
            canAdd = state.canRefreshWatches,
            openQuickEvaluate = openQuickEvaluate.takeIf { state.canEvaluate },
        ) { expression ->
            localFocusId = state.watches.firstOrNull { it.expr == expression }?.id
        }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val compact = maxHeight < (Dimensions.panelHeaderHeight * 4).dp
        Column(Modifier.fillMaxSize()) {
            DebugToolbar(
                state,
                dispatch,
                onRestart,
                onShowBreakpoints,
                onOpenLocation,
                onStart,
                evaluationSeed,
                showConsole,
            ) { showConsole = !showConsole }
            if (showConsole) {
                DebugConsole(state.console, onOpenLocation)
                return@Column
            }
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    VariablesTree(state, dispatch, compact, actions)
                }
                Box(
                    Modifier
                        .width(Dimensions.dividerThickness.dp)
                        .fillMaxHeight()
                        .background(LocalIntelliJColors.current.divider),
                )
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // Wait for the Quick Evaluate dialog to release keyboard focus.
                    val target = (watchFocusId ?: localFocusId).takeIf { state.quickEvaluation == null }
                    WatchesPanel(state, dispatch, compact, actions, target) {
                        localFocusId = null
                        if (watchFocusId != null) onWatchFocusHandled()
                    }
                }
            }
        }
    }
}

@Composable
private fun DebugConsole(
    lines: List<DebugOutput>,
    onOpenLocation: ((SourceLocation) -> Unit)?,
) {
    val colors = LocalIntelliJColors.current
    val list = rememberLazyListState(initialFirstVisibleItemIndex = lines.lastIndex.coerceAtLeast(0))
    var previousCount by remember { mutableStateOf(lines.size) }
    LaunchedEffect(lines.size, lines.lastOrNull()) {
        val visible = list.layoutInfo.visibleItemsInfo.lastOrNull()
        val follow = visible == null || visible.index >= previousCount - 1
        previousCount = lines.size
        if (follow && lines.isNotEmpty()) list.scrollToItem(lines.lastIndex)
    }
    Column(Modifier.fillMaxSize().padding(Spacing.sm.dp)) {
        Text("Debug Console", color = colors.textSecondary, fontSize = 12.sp)
        if (lines.isEmpty()) {
            Text("Logpoints and debugger output appear here.", color = colors.textMuted, fontSize = 12.sp)
        }
        SelectionContainer {
            LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                items(lines) { entry ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        val path = entry.source
                        val line = entry.line
                        if (path != null && line != null && onOpenLocation != null) {
                            val name = path.substringAfterLast('/').substringAfterLast('\\')
                            Text(
                                "$name:$line",
                                Modifier.clickable { onOpenLocation(SourceLocation(path, line)) },
                                color = colors.textLink,
                                fontSize = 12.sp,
                            )
                        }
                        Text(
                            entry.output.trimEnd('\n', '\r'),
                            fontFamily = JetaProgFonts.codeFont,
                            fontSize = 12.sp,
                            color = if (entry.category == "stderr") colors.error else colors.textPrimary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DebugToolbar(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    onRestart: () -> Unit,
    onShowBreakpoints: () -> Unit,
    onOpenLocation: ((SourceLocation) -> Unit)?,
    onStart: (() -> Unit)?,
    evaluationSeed: () -> String,
    showConsole: Boolean,
    toggleConsole: () -> Unit,
) {
    val paused = state.status == DebugStatus.PAUSED
    val running = state.status == DebugStatus.RUNNING
    val ready = state.pendingCommand == null
    val colors = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(LocalIntelliJColors.current.toolWindowHeader)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
        ) {
            if (!state.hasSession && onStart != null) {
                ToolWindowButton(
                    Icons.Default.PlayArrow,
                    onStart,
                    "Start debugging",
                    tint = LocalIntelliJColors.current.success,
                )
            } else {
                ToolbarButton(
                    Icons.Default.PlayArrow,
                    "Resume",
                    enabled = paused && ready,
                    tint = LocalIntelliJColors.current.success,
                ) {
                    dispatch(DebugIntent.Resume)
                }
            }
            ToolbarButton(
                Icons.Default.Pause,
                "Pause",
                enabled = running && ready,
                tint = LocalIntelliJColors.current.textSecondary,
            ) {
                dispatch(DebugIntent.Pause)
            }
            ToolbarButton(
                Icons.Default.Stop,
                "Stop",
                enabled = state.hasSession,
                tint = LocalIntelliJColors.current.error,
            ) {
                dispatch(DebugIntent.Stop)
            }
            ToolbarButton(
                Icons.Default.RestartAlt,
                "Restart",
                enabled = state.hasSession,
                tint = LocalIntelliJColors.current.textSecondary,
            ) { onRestart() }
            ToolbarDivider()
            ToolbarButton(
                Icons.Default.Terminal,
                if (showConsole) "Show variables and watches" else "Debug Console",
                enabled = true,
                tint = if (showConsole) colors.textLink else colors.iconDefault,
                onClick = toggleConsole,
            )
            ToolbarButton(
                Icons.AutoMirrored.Filled.ArrowForward,
                "Step over",
                enabled = paused && ready,
            ) { dispatch(DebugIntent.StepOver) }
            ToolbarButton(
                Icons.Default.ArrowDownward,
                "Step into",
                enabled = paused && ready,
            ) { dispatch(DebugIntent.StepInto) }
            ToolbarButton(
                Icons.Default.ArrowUpward,
                "Step out",
                enabled = paused && ready,
            ) { dispatch(DebugIntent.StepOut) }
            ToolbarDivider()
            if (state.dotNetSession) {
                ToolbarButton(Icons.Default.Functions, "Quick Evaluate", enabled = state.canEvaluate) {
                    dispatch(DebugIntent.OpenQuickEvaluate(evaluationSeed()))
                }
            }
            ToolbarButton(
                Icons.Default.Visibility,
                if (state.showInlineValues) "Hide inline values" else "Show inline values",
                enabled = true,
                tint = if (state.showInlineValues) colors.textLink else colors.iconDefault,
            ) { dispatch(DebugIntent.ToggleInlineValues) }
            ToolbarButton(
                Icons.Default.DoNotDisturbOn,
                if (state.breakpointsMuted) "Unmute breakpoints" else "Mute breakpoints",
                enabled = state.canMuteBreakpoints,
                tint =
                    if (state.breakpointsMuted) {
                        LocalIntelliJColors.current.warning
                    } else {
                        LocalIntelliJColors.current.textPrimary
                    },
            ) { dispatch(DebugIntent.SetBreakpointsMuted(!state.breakpointsMuted)) }
            ToolbarButton(
                Icons.AutoMirrored.Filled.FormatListBulleted,
                "View breakpoints",
                enabled = true,
            ) { onShowBreakpoints() }
        }
        val location = state.stoppedAt?.takeIf { paused }
        val error = state.commandError ?: state.conditionError ?: state.exceptionError
        val label =
            state.pendingCommand ?: error?.debugPreview() ?: state.pausedException?.debugPreview()
                ?: when {
                    location != null -> {
                        val name = location.path.substringAfterLast('/').substringAfterLast('\\')
                        "Paused · $name:${location.line}"
                    }

                    paused -> {
                        "Paused"
                    }

                    running -> {
                        "Running"
                    }

                    else -> {
                        "Idle"
                    }
                }
        val statusColor =
            when {
                error != null -> colors.error
                paused -> colors.debugPausedText
                running -> colors.debugRunningText
                else -> colors.textSecondary
            }
        val action =
            if (location != null && onOpenLocation != null && ready && state.commandError == null) {
                Modifier.focusOutline().clickable(onClickLabel = "Open paused location") {
                    state.frames.firstOrNull()?.takeUnless { it.isCurrent }?.let {
                        dispatch(DebugIntent.SelectFrame(it.id))
                    }
                    onOpenLocation(location)
                }
            } else {
                Modifier
            }
        Text(
            text = label,
            color = statusColor,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = Dimensions.toolWindowMinWidth.dp).then(action).padding(Spacing.xs.dp),
        )
    }
    HorizontalDivider(color = LocalIntelliJColors.current.divider)
}

@Composable
private fun ToolbarButton(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color = LocalIntelliJColors.current.textPrimary,
    onClick: () -> Unit,
) {
    ToolWindowButton(icon, onClick, label, enabled = enabled, tint = tint)
}

@Composable
private fun ToolbarDivider() {
    Box(
        modifier =
            Modifier
                .padding(horizontal = Spacing.xs.dp)
                .width(Dimensions.dividerThickness.dp)
                .height(Dimensions.iconMd.dp)
                .background(LocalIntelliJColors.current.divider),
    )
}

@Composable
private fun VariablesTree(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    compact: Boolean,
    actions: DebugRowActions,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (!compact) SectionLabel("VARIABLES")
        if (state.status != DebugStatus.PAUSED) {
            Row(
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Icon(
                    Icons.Default.HourglassEmpty,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textMuted,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
                Text(
                    if (state.status == DebugStatus.RUNNING) "Pause to inspect variables" else "No active session",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.sp,
                )
            }
            return
        }
        if (state.variables.isEmpty()) {
            Text(
                "No variables available",
                color = LocalIntelliJColors.current.textMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = Spacing.md.dp),
            )
        } else {
            VariableList(state.variables, Modifier.fillMaxSize(), actions) {
                dispatch(DebugIntent.ToggleVariable(it))
            }
        }
    }
}

internal class DebugRowActions(
    val watched: Set<String>,
    val dispatch: (DebugIntent) -> Unit,
    val canAdd: Boolean = true,
    val openQuickEvaluate: ((String) -> Unit)?,
    val focus: (String) -> Unit,
)

@Composable
internal fun VariableList(
    rows: List<VarView>,
    modifier: Modifier,
    actions: DebugRowActions,
    rootExpression: String? = null,
    onToggle: (Int) -> Unit,
) {
    // Different expanded objects can have identically named primitive children.
    LazyColumn(modifier = modifier) {
        items(rows) { v ->
            val expression = rootExpression?.takeIf { v.depth == 0 } ?: v.evaluateName
            VariableRow(v, actions, expression, onToggle)
        }
    }
}

private enum class CopyTarget { VALUE, EXPRESSION }

private val quickEvaluateShortcut = KeyboardShortcut(Key.F8, alt = true)
private val quickEvaluateKeys = quickEvaluateShortcut.toDisplayString(DefaultKeymap.isMac)

private fun KeyboardShortcut.matchesCopy(event: KeyEvent): Boolean =
    matches(event) || copy(ctrl = meta, meta = ctrl).matches(event)

private val copyValueShortcut = primaryShortcut(Key.C)
private val copyExpressionShortcut = primaryShortcut(Key.C, shift = true)
private val copyValueKeys = copyValueShortcut.toDisplayString(DefaultKeymap.isMac)
private val copyExpressionKeys = copyExpressionShortcut.toDisplayString(DefaultKeymap.isMac)

internal fun KeyEvent.isCopyExpressionShortcut(): Boolean = copyExpressionShortcut.matchesCopy(this)

/** Return false when the system clipboard is busy so the same action can be retried. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun Clipboard.copyDebugText(text: String): Boolean =
    try {
        setClipEntry(ClipEntry(StringSelection(text)))
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IllegalStateException) {
        false
    }

@Composable
internal fun CopyExpressionButton(
    expression: String,
    retry: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    ToolWindowButton(
        if (retry) Icons.Default.Error else Icons.Default.Code,
        onClick,
        if (retry) {
            "Clipboard busy. Retry copying expression $expression"
        } else {
            "Copy expression $expression ($copyExpressionKeys)"
        },
        tint = if (retry) colors.error else colors.iconDefault,
    )
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun DebugValueRow(
    name: String,
    value: String?,
    expression: String?,
    openQuickEvaluate: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    isWatch: Boolean = false,
    trailingActions: @Composable () -> Unit = {},
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var failed by remember(name, value, expression) { mutableStateOf<CopyTarget?>(null) }

    fun copy(target: CopyTarget) {
        val text =
            when (target) {
                CopyTarget.VALUE -> value
                CopyTarget.EXPRESSION -> expression
            } ?: return
        scope.launch {
            failed = if (clipboard.copyDebugText(text)) null else target
        }
    }

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(end = Spacing.sm.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        expression != null && openQuickEvaluate != null && quickEvaluateShortcut.matches(event) -> {
                            openQuickEvaluate(expression)
                        }

                        value != null && copyValueShortcut.matchesCopy(event) -> {
                            copy(CopyTarget.VALUE)
                        }

                        expression != null && event.isCopyExpressionShortcut() -> {
                            copy(CopyTarget.EXPRESSION)
                        }

                        else -> {
                            return@onPreviewKeyEvent false
                        }
                    }
                    true
                },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
        val copyFailed = failed == CopyTarget.VALUE
        ToolWindowButton(
            if (copyFailed) Icons.Default.Error else Icons.Default.ContentCopy,
            { copy(CopyTarget.VALUE) },
            when {
                copyFailed -> "Clipboard busy. Retry copying $name"
                isWatch -> "Copy watch value $name ($copyValueKeys)"
                else -> "Copy value of $name ($copyValueKeys)"
            },
            enabled = value != null,
            tint = if (copyFailed) colors.error else colors.iconDefault,
        )
        if (expression != null) {
            CopyExpressionButton(expression, retry = failed == CopyTarget.EXPRESSION) {
                copy(CopyTarget.EXPRESSION)
            }
            if (openQuickEvaluate != null) {
                ToolWindowButton(
                    Icons.Default.Functions,
                    { openQuickEvaluate(expression) },
                    "Open in Quick Evaluate · $expression ($quickEvaluateKeys)",
                )
            }
        }
        trailingActions()
    }
}

@Composable
internal fun VariableRow(
    v: VarView,
    actions: DebugRowActions?,
    copyExpression: String? = v.evaluateName,
    onToggle: (Int) -> Unit,
) {
    DebugValueRow(
        name = v.name,
        value = v.value,
        expression = copyExpression?.takeIf { it.isNotBlank() },
        // The Quick Evaluate root is already open. Only adapter expressions can replace it.
        openQuickEvaluate = actions?.openQuickEvaluate?.takeIf { !v.evaluateName.isNullOrBlank() },
        trailingActions = {
            val expression = v.evaluateName
            if (actions != null && !expression.isNullOrBlank()) {
                if (expression in actions.watched) {
                    ToolWindowButton(
                        Icons.Default.Visibility,
                        { actions.focus(expression) },
                        "Focus existing watch $expression",
                    )
                } else {
                    WatchAddActions(enabled = actions.canAdd, expression = expression) { enabled ->
                        actions.dispatch(DebugIntent.AddVariableWatch(v, enabled = enabled))
                    }
                }
            }
        },
    ) {
        VariableContent(v, Modifier.weight(1f), onToggle = onToggle)
    }
}

@Composable
private fun VariableContent(
    v: VarView,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    onToggle: (Int) -> Unit,
) {
    val actions =
        if (onEdit != null) {
            Modifier.watchActions(onEdit) { onToggle(v.reference) }
        } else {
            val focus = remember { FocusRequester() }
            Modifier.focusRequester(focus).clickable(indication = null, interactionSource = null) {
                focus.requestFocus()
                if (v.expandable) onToggle(v.reference)
            }
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(Dimensions.toolWindowHeaderHeight.dp)
                .focusOutline()
                .semantics {
                    if (v.expandable) {
                        stateDescription =
                            when {
                                v.loading -> "Loading children"
                                v.failure != null -> "Expansion failed"
                                v.expanded -> "Expanded"
                                else -> "Collapsed"
                            }
                    }
                }.onPreviewKeyEvent { event ->
                    if (!v.expandable || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (event.key) {
                        Key.DirectionLeft, Key.DirectionRight -> {
                            if (v.expanded == (event.key == Key.DirectionLeft)) {
                                onToggle(v.reference)
                            }
                            true
                        }

                        else -> {
                            false
                        }
                    }
                }.then(actions)
                .padding(start = (v.depth.coerceAtMost(MAX_INDENT) * Spacing.lg + Spacing.sm).dp, end = Spacing.md.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(Dimensions.iconMd.dp), contentAlignment = Alignment.Center) {
            if (v.expandable) {
                Icon(
                    imageVector =
                        if (v.expanded) {
                            Icons.Default.KeyboardArrowDown
                        } else {
                            Icons.AutoMirrored.Filled.KeyboardArrowRight
                        },
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.textSecondary,
                    modifier = Modifier.size(Dimensions.iconMd.dp),
                )
            }
        }
        Icon(
            imageVector = varIcon(v.kind),
            contentDescription = null,
            tint = varIconTint(v.kind),
            modifier = Modifier.padding(end = Spacing.xs.dp).size(Dimensions.iconSm.dp),
        )
        BoxWithConstraints(Modifier.weight(1f)) {
            val maxNameWidth = maxWidth / 2
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    v.name,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = maxNameWidth),
                    color = LocalIntelliJColors.current.debugVarName,
                    fontSize = 12.5.sp,
                    fontFamily = JetaProgFonts.codeFont,
                )
                Text(
                    " = ",
                    color = LocalIntelliJColors.current.textMuted,
                    fontSize = 12.5.sp,
                    fontFamily = JetaProgFonts.codeFont,
                )
                Text(
                    when {
                        v.loading -> "Loading…"
                        v.failure != null -> "Retry · " + v.failure.debugPreview()
                        else -> v.value.debugPreview()
                    },
                    modifier = Modifier.weight(1f),
                    overflow = TextOverflow.Ellipsis,
                    color = if (v.failure != null) LocalIntelliJColors.current.error else varValueColor(v.kind),
                    fontSize = 12.5.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 1,
                )
            }
        }
        InspectValue(v.name, v.value)
    }
}

private const val MAX_INDENT = 8

@Composable
private fun InspectValue(
    name: String,
    value: String,
) {
    if (value.length <= SHORT_VALUE && '\n' !in value && '\r' !in value) return
    var open by remember(name, value) { mutableStateOf(false) }
    ToolWindowButton(Icons.Default.OpenInFull, { open = true }, "Inspect $name")
    if (open) {
        IntelliJDialog(onDismissRequest = { open = false }) {
            Column(Modifier.fillMaxWidth().padding(Spacing.md.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name,
                        modifier = Modifier.weight(1f),
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    ToolWindowButton(Icons.Default.Close, { open = false }, "Close value")
                }
                HorizontalDivider(color = LocalIntelliJColors.current.divider)
                SelectionContainer {
                    Text(
                        value,
                        modifier =
                            Modifier
                                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(Spacing.sm.dp),
                        fontFamily = JetaProgFonts.codeFont,
                        fontSize = 12.sp,
                        color = LocalIntelliJColors.current.textPrimary,
                    )
                }
            }
        }
    }
}

private const val SHORT_VALUE = 20

@Composable
private fun WatchesPanel(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    compact: Boolean,
    actions: DebugRowActions,
    requestedFocusId: String?,
    onFocusHandled: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val inputFocus = remember { FocusRequester() }
    val expression = input.trim()
    val duplicate = expression in actions.watched

    fun focusExisting() {
        actions.focus(expression)
        input = ""
    }

    fun submit(enabled: Boolean) {
        if (duplicate) {
            focusExisting()
        } else if (expression.isNotEmpty()) {
            dispatch(DebugIntent.AddWatch(expression, enabled = enabled))
            input = ""
            inputFocus.requestFocus()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (!compact) SectionLabel("WATCHES")
        WatchList(
            state.watches,
            dispatch,
            Modifier.weight(1f),
            canRefresh = state.canRefreshWatches,
            actions = actions,
            focusId = requestedFocusId,
            onFocusHandled = onFocusHandled,
        )
        if (duplicate) DuplicateWatchNotice(::focusExisting)
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.panelHeaderHeight.dp)
                    .background(LocalIntelliJColors.current.inputBackground)
                    .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            @Suppress("DEPRECATION")
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                textStyle =
                    TextStyle(
                        color = LocalIntelliJColors.current.textPrimary,
                        fontSize = 12.sp,
                        fontFamily = JetaProgFonts.codeFont,
                    ),
                cursorBrush = SolidColor(LocalIntelliJColors.current.accent),
                modifier =
                    Modifier
                        .weight(1f)
                        .focusRequester(inputFocus)
                        .focusOutline()
                        .semantics { contentDescription = "Watch expression" }
                        .onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (event.key) {
                                Key.Enter, Key.NumPadEnter -> {
                                    submit(enabled = !event.isShiftPressed)
                                    true
                                }

                                Key.Escape -> {
                                    if (input.isEmpty()) return@onPreviewKeyEvent false
                                    input = ""
                                    true
                                }

                                else -> {
                                    false
                                }
                            }
                        }.padding(Spacing.xs.dp),
                decorationBox = { field ->
                    Box {
                        if (input.isEmpty()) {
                            Text(
                                "Watch…  Shift+Enter → disabled",
                                color = LocalIntelliJColors.current.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        field()
                    }
                },
            )
            WatchAddActions(enabled = expression.isNotEmpty() && !duplicate, submit = ::submit)
        }
    }
}

@Composable
private fun DuplicateWatchNotice(onFocus: () -> Unit) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            "Already in Watches",
            color = colors.textSecondary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            "Focus watch",
            color = colors.textLink,
            fontSize = 12.sp,
            modifier = Modifier.focusOutline().clickable(role = Role.Button, onClick = onFocus).padding(Spacing.xs.dp),
        )
    }
}

@Composable
private fun WatchAddActions(
    enabled: Boolean,
    expression: String? = null,
    submit: (Boolean) -> Unit,
) {
    // A lazy row can be reused for a different expression while the menu is open.
    var initialIndex by remember(enabled, expression) { mutableStateOf<Int?>(null) }
    var anchorHeight by remember { mutableStateOf(0) }
    Row {
        ToolWindowButton(
            Icons.Default.Add,
            { submit(true) },
            if (expression == null) "Add watch" else "Add $expression to Watches",
            enabled = enabled,
        )
        Box(Modifier.onSizeChanged { anchorHeight = it.height }) {
            ToolWindowButton(
                Icons.Default.ExpandMore,
                { initialIndex = 0 },
                if (expression == null) "Add watch options" else "Add watch options for $expression",
                enabled = enabled,
                showTooltip = initialIndex == null,
                modifier =
                    Modifier
                        .semantics { stateDescription = if (initialIndex == null) "Collapsed" else "Expanded" }
                        .onPreviewKeyEvent { event ->
                            if (!enabled || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            initialIndex =
                                when (event.key) {
                                    Key.DirectionDown -> 0
                                    Key.DirectionUp -> 1
                                    else -> return@onPreviewKeyEvent false
                                }
                            true
                        },
            )
            initialIndex?.let { index ->
                CommandPopup(
                    alignment = if (expression == null) Alignment.BottomEnd else Alignment.TopEnd,
                    offset = IntOffset(0, if (expression == null) -anchorHeight else anchorHeight),
                    entries =
                        listOf(
                            IdeContextMenuItem("Add Enabled Watch", { submit(true) }),
                            IdeContextMenuItem("Add Disabled Watch", { submit(false) }),
                        ),
                    initialIndex = index,
                    onDismiss = { initialIndex = null },
                )
            }
        }
    }
}

private val WatchView.showValue: Boolean
    get() = enabled || evaluation != WatchEvaluation.IDLE

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun WatchRow(
    w: WatchView,
    dispatch: (DebugIntent) -> Unit,
    canRefresh: Boolean,
    modifier: Modifier,
    openQuickEvaluate: ((String) -> Unit)?,
    onEdit: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val root = w.variables.firstOrNull()
    DebugValueRow(
        name = w.expr,
        expression = w.expr,
        openQuickEvaluate = openQuickEvaluate,
        value = w.value.takeIf { w.evaluation == WatchEvaluation.COMPLETE && !w.error },
        modifier = modifier,
        isWatch = true,
        trailingActions = {
            ToolWindowButton(
                Icons.Default.Refresh,
                { dispatch(DebugIntent.RefreshWatch(w.id)) },
                "Refresh watch ${w.expr}",
                enabled = canRefresh && w.evaluation != WatchEvaluation.PENDING,
            )
            ToolWindowButton(Icons.Default.Edit, onEdit, "Edit watch ${w.expr} (F2)")
            ToolWindowButton(Icons.Default.Close, { dispatch(DebugIntent.RemoveWatch(w.id)) }, "Remove watch ${w.expr}")
        },
    ) {
        TooltipArea(
            modifier = Modifier.weight(1f),
            tooltip = {
                Text(
                    if (w.showValue) "${w.expr} = ${w.value.debugPreview()}" else "${w.expr} (Disabled)",
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.popupChrome().padding(Spacing.sm.dp),
                )
            },
        ) {
            if (root != null) {
                VariableContent(root, onEdit = onEdit) { dispatch(DebugIntent.ToggleWatchVariable(w.id, it)) }
            } else {
                WatchValue(w, onEdit)
            }
        }
        if (w.showValue && root == null) InspectValue(w.expr, w.value)
    }
}

@Composable
private fun WatchValue(
    w: WatchView,
    onEdit: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.treeNodeHeight.dp)
                .focusOutline()
                .watchActions(onEdit)
                .padding(start = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val maxValueWidth = maxWidth / 2
            Row(Modifier.fillMaxWidth()) {
                Text(
                    w.expr,
                    color = if (w.enabled) colors.info else colors.textMuted,
                    fontSize = 12.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (w.showValue) Text(" = ", color = colors.textMuted, fontSize = 12.sp)
                Text(
                    if (w.showValue) w.value.debugPreview() else " (Disabled)",
                    color =
                        when {
                            !w.showValue -> colors.textMuted
                            w.error -> colors.error
                            else -> colors.debugVarNumber
                        },
                    fontSize = 12.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = maxValueWidth),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Box(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(
                    Dimensions.toolWindowHeaderHeight.dp,
                ).padding(horizontal = Spacing.md.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(text, color = LocalIntelliJColors.current.textMuted, fontSize = 11.sp)
    }
}

private fun varIcon(kind: VarKind): ImageVector =
    when (kind) {
        VarKind.OBJECT -> Icons.Default.DataObject
        VarKind.ARRAY -> Icons.Default.DataArray
        VarKind.STRING, VarKind.NUMBER, VarKind.PRIMITIVE -> Icons.Default.Tag
    }

@Composable
private fun varIconTint(kind: VarKind): Color =
    when (kind) {
        VarKind.OBJECT -> LocalIntelliJColors.current.iconFolder
        VarKind.ARRAY -> LocalIntelliJColors.current.iconFile
        else -> LocalIntelliJColors.current.iconFile
    }

@Composable
private fun varValueColor(kind: VarKind): Color =
    when (kind) {
        VarKind.STRING -> LocalIntelliJColors.current.debugVarString
        VarKind.NUMBER -> LocalIntelliJColors.current.debugVarNumber
        VarKind.OBJECT, VarKind.ARRAY -> LocalIntelliJColors.current.textSecondary
        VarKind.PRIMITIVE -> LocalIntelliJColors.current.debugVarType
    }

private fun DotNetExceptionFilter.label(): String =
    when (this) {
        DotNetExceptionFilter.THROWN -> "All thrown exceptions"
        DotNetExceptionFilter.USER_UNHANDLED -> "User-unhandled exceptions"
    }

/** Edit project breakpoints and .NET exception stops before launch or during debugging. */
@Composable
public fun BreakpointsDialog(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dotNetWorkspace: Boolean = false,
) {
    IntelliJDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogNewProjectWidth.dp,
    ) {
        BreakpointEditor(state, dispatch, onDismiss, dotNetWorkspace)
    }
}

@Composable
internal fun BreakpointEditor(
    state: DebugUiState,
    dispatch: (DebugIntent) -> Unit,
    onDismiss: () -> Unit,
    dotNetWorkspace: Boolean,
) {
    val colors = LocalIntelliJColors.current
    var edits by remember { mutableStateOf(emptyMap<String, BreakpointView>()) }
    var hitCounts by remember { mutableStateOf(emptyMap<String, String>()) }
    val search = remember { BreakpointSearch() }
    val presets = state.presetItems()
    var collapsed by search.collapsed()
    var removed by remember { mutableStateOf(emptySet<String>()) }
    val visible =
        state.breakpoints.mapNotNull { current ->
            if (current.id in removed) return@mapNotNull null
            val draft = edits[current.id] ?: return@mapNotNull current
            draft.copy(verified = current.verified, message = current.message, activated = current.activated)
        }
    val live = state.status != DebugStatus.TERMINATED
    val matches = search.filter.matches(visible, live, state.breakpointsMuted)
    val groups = matches.groupBy { it.group }
    val names = visible.mapNotNull { it.group }.distinct().sorted()
    val invalid = visible.firstOrNull { it.logMessage?.isBlank() == true || hitCounts[it.id]?.hitCountError() != null }
    var filters by remember(state.dotNetExceptions) { mutableStateOf(state.dotNetExceptions) }
    val dotNet =
        dotNetWorkspace || state.dotNetSession || state.dotNetExceptions.isNotEmpty() ||
            state.breakpoints.any { it.file.endsWith(".cs", true) }
    val scroll = rememberLazyListState()
    LaunchedEffect(search.filter) { if (search.filter.active) scroll.scrollToItem(0) }
    Column(
        Modifier.fillMaxWidth().then(search.shortcuts(presets)).padding(Spacing.lg.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Breakpoints",
                Modifier.weight(1f),
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
            search.Toggle()
        }
        search.Bar(visible, matches.size, presets, dispatch)
        HorizontalDivider(color = colors.border)
        LazyColumn(
            state = scroll,
            modifier = Modifier.fillMaxWidth().heightIn(max = Dimensions.dialogFilePickerListHeight.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            if (dotNet && !search.filter.active) {
                item {
                    Column {
                        Text(".NET exceptions", color = colors.textSecondary, fontWeight = FontWeight.Medium)
                        DotNetExceptionFilter.entries.forEach { filter ->
                            IntelliJCheckbox(
                                checked = filter in filters,
                                onCheckedChange = { filters = if (it) filters + filter else filters - filter },
                                label = filter.label(),
                            )
                        }
                        state.exceptionError?.let { Text(it, color = colors.error) }
                        state.conditionError?.let { Text(it, color = colors.error) }
                    }
                }
            }
            if (search.filter.active && matches.isEmpty()) {
                item { NoBreakpointMatches() }
            } else if (state.breakpoints.isEmpty()) {
                item { Text("Click the editor gutter to add a line breakpoint.", color = colors.textMuted) }
            }
            breakpointGroups(
                groups,
                collapsed,
                toggle = { collapsed = if (it in collapsed) collapsed - it else collapsed + it },
                enable = { _, members, enabled ->
                    edits = edits + members.associate { it.id to it.copy(enabled = enabled) }
                },
                remove = { members -> removed = removed + members.map { it.id } },
                filtered = search.filter.active,
            ) { bp ->
                val mark = bp.mark(live, state.breakpointsMuted)
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IntelliJCheckbox(
                            checked = bp.enabled,
                            onCheckedChange = { edits = edits + (bp.id to bp.copy(enabled = it)) },
                            label = bp.where,
                            modifier = Modifier.weight(1f),
                        )
                        if (live || state.breakpointsMuted || bp.dependsOn != null) {
                            Text(
                                mark.label,
                                color = if (mark == BreakpointMark.VERIFIED) colors.success else colors.textMuted,
                            )
                        }
                        MoveBreakpointButton(bp, names) { name ->
                            edits = edits + (bp.id to bp.copy(group = name))
                            if (name != null) collapsed = collapsed - name
                        }
                    }
                    bp.dependencyLabel(visible)?.let { Text(it, color = colors.textSecondary) }
                    if (bp.temporary) {
                        val removal = if (bp.hitCount == null) "Removed on first hit" else "Removed after pause"
                        Text("Temporary · $removal", color = colors.textSecondary, fontSize = 12.sp)
                    }
                    if (bp.logMessage != null) {
                        IntelliJTextField(
                            value = bp.logMessage,
                            onValueChange = { edits = edits + (bp.id to bp.copy(logMessage = it)) },
                            label = "Log message",
                            error = if (bp.logMessage.isBlank()) "Enter a log message" else null,
                            inputModifier = Modifier.semantics { contentDescription = "Log message for ${bp.where}" },
                        )
                    } else if (bp.file.endsWith(".cs", true)) {
                        IntelliJTextField(
                            value = bp.condition.orEmpty(),
                            onValueChange = { edits = edits + (bp.id to bp.copy(condition = it)) },
                            placeholder = "C# condition (optional)",
                            inputModifier = Modifier.semantics { contentDescription = "Condition for ${bp.where}" },
                        )
                    } else {
                        bp.condition?.let { Text("if $it", color = colors.debugVarName) }
                    }
                    if (bp.logMessage == null) {
                        val count = hitCounts[bp.id] ?: bp.hitCount?.toString().orEmpty()
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Hit count", color = colors.textSecondary)
                            IntelliJTextField(
                                value = count,
                                onValueChange = {
                                    hitCounts = hitCounts + (bp.id to it)
                                    edits = edits + (bp.id to bp.copy(hitCount = it.trim().toIntOrNull()))
                                },
                                placeholder = "Every hit",
                                error = count.hitCountError(),
                                inputModifier = Modifier.semantics { contentDescription = "Hit count for ${bp.where}" },
                            )
                        }
                    }
                    if (mark == BreakpointMark.UNVERIFIED) {
                        bp.message?.let { Text(it, color = colors.textSecondary) }
                    }
                }
            }
        }
        HorizontalDivider(color = colors.border)
        if (invalid != null && invalid !in matches) {
            Text("Clear filters to check ${invalid.where}", color = colors.error)
        } else if (invalid != null && invalid.group in collapsed) {
            Text("Check ${invalid.where} in ${invalid.group}", color = colors.error)
        }
        if (removed.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val noun = if (removed.size == 1) "breakpoint" else "breakpoints"
                Text("${removed.size} $noun marked for removal", Modifier.weight(1f), color = colors.warning)
                IntelliJButton("Undo", { removed = emptySet() })
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Cancel", onDismiss)
            IntelliJButton(
                "Apply",
                {
                    val changes = edits.values.filterNot { it.id in removed }
                    dispatch(DebugIntent.ApplyBreakpoints(changes, filters, removed))
                    onDismiss()
                },
                style = ButtonStyle.PRIMARY,
                enabled = invalid == null,
            )
        }
    }
}
