package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.workspacePanelSize
import su.kidoz.jetaprog.app.ui.components.workspaceResize
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.common.filePath
import su.kidoz.jetaprog.editor.state.WorkspaceDiagnostic
import kotlin.math.roundToInt

/** The tool shown in the unified bottom panel. */
public enum class BottomTab {
    TERMINAL,
    RUN,
    BUILD,
    TESTS,
    PYTHON,
    DOTNET,
    PROBLEMS,
    DEBUGGER,
    VCS,
    DATABASE,
    LIBRARY,
}

private val editorMinimum = (Dimensions.tabHeight + Dimensions.lineHeightCode).dp
private val inspectionMinimum =
    (
        Dimensions.tabHeight + Dimensions.splitterHandleHitArea +
            Dimensions.panelHeaderHeight * 2 + Dimensions.treeNodeHeight
    ).dp

/** Use one breakpoint for all tabs so switching tools never moves the panel between layouts. */
internal fun needsPanelWorkspace(height: Dp): Boolean {
    val chrome =
        Dimensions.menuBarHeight + Dimensions.mainToolbarHeightFilled +
            Dimensions.splitterThickness + Dimensions.statusBarHeight
    return height < chrome.dp + editorMinimum + inspectionMinimum
}

/** Share of the available height for tools with a text editor. */
private const val EDITOR_TAB_HEIGHT_FRACTION = 0.5f

/**
 * Unified bottom tool window with a shared **Terminal / Build / Problems** tab strip.
 *
 * Replaces the previously stacked panels with a single resizable container whose
 * tab strip switches the foreground tool. The Problems tab shows a live count badge.
 * Query Results and Scratches & Notes start at half the available height.
 *
 * @param selectedTab The currently foreground tab.
 * @param problemsCount Total workspace diagnostics for the Problems badge.
 * @param failedTestsCount Failed tests shown on the Tests badge.
 * @param onSelectTab Invoked when a tab is clicked.
 * @param onClose Invoked when the panel close button is pressed.
 * @param initialHeight Last height chosen in this workspace in dp, or null for automatic sizing.
 * @param onHeightChange Persists a user resize in dp, or null when reset.
 * @param reserveForAgent Leave room for the visible prompt before allocating space to output.
 * @param content Renders the body for the given [BottomTab].
 */
@Composable
public fun BottomPanel(
    selectedTab: BottomTab,
    problemsCount: Int,
    failedTestsCount: Int = 0,
    onSelectTab: (BottomTab) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    initialHeight: Int? = null,
    onHeightChange: (Int?) -> Unit = {},
    reserveForAgent: Boolean = false,
    content: @Composable (BottomTab) -> Unit,
) {
    var preferredHeight by remember(initialHeight) { mutableStateOf(initialHeight?.dp) }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        // The shell grants the panel a fixed slot between the menu and status bar in short windows.
        val expanded = constraints.hasFixedHeight
        val available = (maxHeight - Dimensions.statusBarHeight.dp).coerceAtLeast(Spacing.none.dp)
        val preferredMinimum =
            when (selectedTab) {
                BottomTab.LIBRARY, BottomTab.BUILD, BottomTab.DEBUGGER, BottomTab.PROBLEMS -> inspectionMinimum
                else -> Dimensions.bottomPanelMinHeight.dp
            }
        // Leave room for a full terminal or a larger history view.
        val requested = if (reserveForAgent) Dimensions.bottomPanelInitialHeight.dp else editorMinimum
        val reserved = minOf(requested, (available - preferredMinimum).coerceAtLeast(editorMinimum))
        val room = (available - reserved).coerceAtLeast(Spacing.none.dp)
        val limit =
            when (selectedTab) {
                BottomTab.TERMINAL, BottomTab.VCS -> room
                else -> minOf(room, Dimensions.bottomPanelMaxHeight.dp)
            }
        val minimum = minOf(preferredMinimum, limit)
        val largeTab =
            selectedTab == BottomTab.DATABASE || selectedTab == BottomTab.LIBRARY
        val automatic =
            if (largeTab && constraints.hasBoundedHeight) {
                maxOf(Dimensions.bottomPanelInitialHeight.dp, maxHeight * EDITOR_TAB_HEIGHT_FRACTION)
            } else {
                Dimensions.bottomPanelInitialHeight.dp
            }
        val defaultHeight = minOf(automatic, available / 2)
        val resize: (Dp) -> Unit = { delta ->
            val shown = (preferredHeight ?: defaultHeight).coerceIn(minimum, limit)
            val next = (shown - delta).coerceIn(minimum, limit)
            if (next != shown) {
                preferredHeight = next
                onHeightChange(next.value.roundToInt())
            }
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .workspacePanelSize(sidebar = false) {
                        if (expanded) maxHeight else (preferredHeight ?: defaultHeight).coerceIn(minimum, limit)
                    }.background(LocalIntelliJColors.current.background),
        ) {
            // Top resize handle: 1dp visible line centered in the shared wide hit area.
            if (!expanded && limit > minimum) {
                HorizontalDragHandle(
                    onDelta = resize,
                    modifier =
                        Modifier.workspaceResize(
                            sidebar = false,
                            onDelta = resize,
                            onReset = {
                                preferredHeight = null
                                onHeightChange(null)
                            },
                        ),
                )
            }

            // Tab strip.
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.tabHeight.dp)
                        .background(LocalIntelliJColors.current.surface),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BoxWithConstraints(Modifier.weight(1f)) {
                    BottomTools(selectedTab, onSelectTab, problemsCount, failedTestsCount, constraints.maxWidth)
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(Dimensions.tabHeight.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = "Close panel",
                        tint = LocalIntelliJColors.current.textSecondary,
                        modifier = Modifier.size(Dimensions.iconMd.dp),
                    )
                }
            }

            // Content for the selected tab.
            Box(modifier = Modifier.fillMaxSize()) {
                content(selectedTab)
            }
        }
    }
}

private data class BottomTool(
    val tab: BottomTab,
    val label: String,
    val icon: ImageVector,
    val count: Int = 0,
)

private val overflowTools = setOf(BottomTab.PYTHON, BottomTab.DOTNET, BottomTab.LIBRARY, BottomTab.DATABASE)

@Composable
private fun BottomTools(
    active: BottomTab,
    select: (BottomTab) -> Unit,
    problems: Int,
    failed: Int,
    available: Int,
) {
    val tools =
        remember(problems, failed) {
            listOf(
                BottomTool(BottomTab.TERMINAL, "Terminal", Icons.Filled.Terminal),
                BottomTool(BottomTab.VCS, "History", Icons.Filled.AccountTree),
                BottomTool(BottomTab.RUN, "Run", Icons.Filled.PlayArrow),
                BottomTool(BottomTab.BUILD, "Build", Icons.Filled.Build),
                BottomTool(BottomTab.TESTS, "Tests", Icons.Filled.Science, failed),
                BottomTool(BottomTab.PROBLEMS, "Problems", Icons.Filled.Warning, problems),
                BottomTool(BottomTab.DEBUGGER, "Debugger", Icons.Filled.BugReport),
                BottomTool(BottomTab.PYTHON, "Python", Icons.Filled.Code),
                BottomTool(BottomTab.DOTNET, ".NET", Icons.Filled.Layers),
                BottomTool(BottomTab.LIBRARY, "Scratches & Notes", Icons.Filled.EditNote),
                BottomTool(BottomTab.DATABASE, "Query Results", Icons.Filled.Storage),
            )
        }
    val measure = rememberTextMeasurer(cacheSize = tools.size + 3)
    val style = LocalTextStyle.current
    val density = LocalDensity.current
    val visible =
        remember(tools, available, active, measure, style, density) {
            with(density) {
                fun numberWidth(count: Int) =
                    measure
                        .measure(
                            count.toString(),
                            style.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                        ).size.width
                val gap = Spacing.sm.dp.roundToPx()
                val base = Spacing.md.dp.roundToPx() * 2 + Dimensions.iconMd.dp.roundToPx() + gap
                val widths =
                    tools.associateWith {
                        val badge = if (it.count > 0) gap + Spacing.xs.dp.roundToPx() * 2 + numberWidth(it.count) else 0
                        base + measure.measure(it.label, style.copy(fontSize = 12.sp)).size.width + badge
                    }
                val total = problems + failed
                val overflow = Dimensions.tabHeight.dp.roundToPx() + if (total > 0) numberWidth(total) + gap else 0
                // Keep specialized tools in More, promoting the current one while it is active.
                val selected = tools.first { it.tab == active }
                var free = available - overflow - widths.getValue(selected)
                tools.filter { it.tab !in overflowTools || it == selected }.filter {
                    val width = widths.getValue(it)
                    if (it != selected && free >= width) {
                        free -= width
                        true
                    } else {
                        it == selected
                    }
                }
            }
        }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f, fill = false)) {
            visible.forEach { tool ->
                key(tool.tab) {
                    BottomTabItem(
                        icon = tool.icon,
                        label = tool.label,
                        selected = active == tool.tab,
                        onClick = { select(tool.tab) },
                        badgeCount = tool.count,
                        badgeColor =
                            if (tool.tab ==
                                BottomTab.TESTS
                            ) {
                                LocalIntelliJColors.current.error
                            } else {
                                LocalIntelliJColors.current.warning
                            },
                    )
                }
            }
        }
        if (visible.size < tools.size) ToolOverflow(tools - visible.toSet(), select)
    }
}

@Composable
private fun ToolOverflow(
    hidden: List<BottomTool>,
    select: (BottomTab) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val count = hidden.sumOf { it.count }
    val colors = LocalIntelliJColors.current
    val hint = hidden.filter { it.count > 0 }.joinToString { "${it.label} (${it.count})" }
    Box {
        ToolWindowTooltip(if (hint.isEmpty()) "More tools" else "More tools · $hint") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { expanded = true }, modifier = Modifier.size(Dimensions.tabHeight.dp)) {
                    Icon(Icons.Filled.MoreHoriz, "More tools", tint = colors.textPrimary)
                }
                if (count > 0) {
                    Text(
                        count.toString(),
                        color = colors.warning,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        PopupChromeMenu(expanded, { expanded = false }, alignment = Alignment.TopEnd) {
            var query by remember { mutableStateOf("") }
            val focus = remember { FocusRequester() }
            val matches = hidden.filter { it.label.contains(query.trim(), ignoreCase = true) }

            fun choose(tool: BottomTool) {
                expanded = false
                select(tool.tab)
            }
            IntelliJTextField(
                query,
                { query = it },
                placeholder = "Find a tool",
                inputModifier =
                    Modifier.focusRequester(focus).onPreviewKeyEvent {
                        if (it.type == KeyEventType.KeyDown && it.key == Key.Enter) {
                            matches.firstOrNull()?.let(::choose)
                            true
                        } else {
                            false
                        }
                    },
            )
            LaunchedEffect(Unit) { focus.requestFocus() }
            if (matches.isEmpty()) Text("No matching tools", color = colors.textSecondary)
            matches.forEach { tool ->
                PopupListRow(false, { choose(tool) }, horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    Icon(tool.icon, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.textSecondary)
                    Text(tool.label, color = colors.textPrimary, fontSize = 12.sp)
                    if (tool.count > 0) Text(tool.count.toString(), color = colors.warning, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun BottomTabItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    badgeCount: Int = 0,
    badgeColor: Color = LocalIntelliJColors.current.warning,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val colors = LocalIntelliJColors.current
    val labelColor = if (selected) colors.textPrimary else colors.textSecondary
    Box(
        modifier =
            Modifier
                .focusOutline()
                .fillMaxHeightTabStrip()
                .width(IntrinsicSize.Max)
                .background(
                    if (isHovered &&
                        !selected
                    ) {
                        colors.tabBackgroundHover
                    } else {
                        Color.Transparent
                    },
                ).hoverable(interactionSource)
                .selectable(
                    selected = selected,
                    role = Role.Tab,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (!selected && badgeCount > 0) badgeColor else labelColor,
                modifier = Modifier.size(Dimensions.iconMd.dp),
            )
            Text(
                text = label,
                color = labelColor,
                fontSize = 12.sp,
                maxLines = 1,
            )
            if (badgeCount > 0) {
                Box(
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(Spacing.sm.dp))
                            .background(badgeColor)
                            .padding(horizontal = Spacing.xs.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = badgeCount.toString(),
                        color = colors.background,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        if (selected) {
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = Spacing.sm.dp)
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(colors.accent),
            )
        }
    }
}

/** A tab cell matching the shared tab strip height. */
private fun Modifier.fillMaxHeightTabStrip(): Modifier = this.height(Dimensions.tabHeight.dp)

/**
 * Problems tab content for all diagnostics retained in the current workspace.
 */
@Composable
public fun ProblemsContent(
    diagnostics: List<WorkspaceDiagnostic>,
    onOpenDiagnostic: (WorkspaceDiagnostic) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (diagnostics.isEmpty()) {
        Box(modifier = modifier.fillMaxSize().padding(Spacing.md.dp)) {
            Text(text = "No problems found.", color = LocalIntelliJColors.current.textMuted, fontSize = 13.sp)
        }
        return
    }
    val entries =
        remember(diagnostics) {
            diagnostics.map { problem ->
                val diagnostic = problem.diagnostic
                DiagnosticEntry(
                    problem,
                    diagnostic.severity,
                    problem.uri.value.filePath(),
                    diagnostic.range.start,
                    diagnostic.message,
                    diagnostic.source,
                )
            }
        }
    DiagnosticList(entries, onOpenDiagnostic, modifier)
}
