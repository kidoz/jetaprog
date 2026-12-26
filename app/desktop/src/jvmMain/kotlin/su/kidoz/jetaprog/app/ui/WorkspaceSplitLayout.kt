package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.HorizontalSplit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerticalSplit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.SavedLayout
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.ToolLeaf
import su.kidoz.jetaprog.app.ToolPair
import su.kidoz.jetaprog.app.ToolPane
import su.kidoz.jetaprog.app.WorkspaceRecovery
import su.kidoz.jetaprog.app.WorkspaceSplit
import su.kidoz.jetaprog.app.exchange
import su.kidoz.jetaprog.app.replace
import su.kidoz.jetaprog.app.ui.agent.IconActionButton
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalDragHandle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ListDragHandle
import su.kidoz.jetaprog.app.ui.components.TabDrag
import su.kidoz.jetaprog.app.ui.components.VerticalDragHandle
import su.kidoz.jetaprog.app.ui.components.tabDrag
import su.kidoz.jetaprog.app.ui.components.tabDrop
import su.kidoz.jetaprog.app.ui.components.workspaceResize
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import kotlin.math.roundToInt

/** Lets navigation reveal the requested pane even when the window can only show one. */
internal class SplitVisibility {
    var single by mutableStateOf(false)
    var showTool by mutableStateOf(true)
    var focus by mutableStateOf<SplitTool?>(null)
    val visible = mutableStateMapOf<SplitTool, Boolean>()

    fun reveal(tool: SplitTool) {
        focus = tool
        showTool = true
    }
}

/** Keep the primary content in the same slot while the other tool moves or disappears. */
@Composable
internal fun WorkspaceSplitLayout(
    split: WorkspaceSplit,
    modifier: Modifier,
    change: (WorkspaceSplit) -> Unit,
    configure: () -> Unit,
    secondary: @Composable (SplitTool) -> Unit,
    visibility: SplitVisibility = remember { SplitVisibility() },
    primary: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxHeight()) {
        val tool = split.tool
        val geometry =
            paneGeometry(split.below, split.percent, "Resize split") {
                change(split.copy(percent = it))
            }
        SideEffect {
            visibility.single = tool != null && geometry.single
            if (!geometry.single) visibility.showTool = true
        }
        val drag = remember { TabDrag<SplitTool>() }
        val pane: @Composable () -> Unit = {
            val root = split.panes
            if (root != null) {
                val group = PaneGroup(split, visibility, drag, configure, change)
                NestedPanes(root, group, { change(split.withPanes(it)) }, secondary)
            }
        }
        Column(Modifier.fillMaxSize()) {
            if (geometry.single && tool != null) {
                IntelliJButton(
                    if (visibility.showTool) "Back to main pane" else "Show ${tool.label}",
                    onClick = { visibility.showTool = !visibility.showTool },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (tool != null && geometry.single && visibility.showTool) {
                pane()
            } else {
                val right = tool != null && !geometry.below && !geometry.single
                val bottom = tool != null && geometry.below
                Row(Modifier.weight(if (bottom) 1f - geometry.part else 1f).fillMaxWidth()) {
                    Column(Modifier.weight(if (right) 1f - geometry.part else 1f).fillMaxHeight(), content = primary)
                    if (right) {
                        VerticalDragHandle(geometry.resize, geometry.divider)
                        Box(Modifier.weight(geometry.part)) { pane() }
                    }
                }
                if (bottom) {
                    HorizontalDragHandle(geometry.resize, geometry.divider)
                    Box(Modifier.weight(geometry.part)) { pane() }
                }
            }
        }
    }
}

private data class PaneGeometry(
    val below: Boolean,
    val single: Boolean,
    val part: Float,
    val resize: (Dp) -> Unit,
    val divider: Modifier,
)

@Composable
private fun BoxWithConstraintsScope.paneGeometry(
    preferBelow: Boolean,
    percentValue: Int,
    description: String,
    onResize: (Int) -> Unit,
): PaneGeometry {
    val handle = Dimensions.splitterHandleHitArea.dp
    val minWidth = Dimensions.toolWindowDefaultWidth.dp
    val minHeight = Dimensions.toolWindowMinWidth.dp
    val wide = maxWidth >= minWidth * 2 + handle
    val tall = maxHeight >= minHeight * 2 + handle
    val below = tall && (preferBelow || !wide)
    val single = !wide && !tall
    val span = ((if (below) maxHeight else maxWidth) - handle).coerceAtLeast(handle)
    val minimum = ((if (below) minHeight else minWidth) / span).coerceAtMost(0.5f)
    val part = (percentValue / 100f).coerceIn(minimum, 1f - minimum)
    var carry by remember(span, below) { mutableFloatStateOf(0f) }
    val resize: (Dp) -> Unit = { delta ->
        val desired = ((part - delta / span) * 100 + carry).coerceIn(minimum * 100, (1 - minimum) * 100)
        val percent = desired.roundToInt()
        carry = desired - percent
        onResize(percent)
    }
    val divider =
        Modifier.workspaceResize(
            sidebar = !below,
            onDelta = resize,
            onReset = { onResize(50) },
            description = description,
        )
    return PaneGeometry(below, single, part, resize, divider)
}

private class PaneGroup(
    val split: WorkspaceSplit,
    val visibility: SplitVisibility,
    val drag: TabDrag<SplitTool>,
    val configure: () -> Unit,
    val change: (WorkspaceSplit) -> Unit,
) {
    val root = checkNotNull(split.panes)

    fun exchange(
        from: SplitTool,
        to: SplitTool,
    ) {
        visibility.reveal(to)
        change(split.withPanes(root.exchange(from, to)))
    }

    fun add(
        tool: SplitTool,
        other: SplitTool,
        below: Boolean,
    ) {
        visibility.reveal(other)
        val pair = ToolPair(ToolLeaf(tool), ToolLeaf(other), below)
        change(split.withPanes(root.replace(tool, pair)))
    }

    fun close(tool: SplitTool) {
        change(split.withPanes(root.replace(tool, null)))
    }
}

@Composable
private fun NestedPanes(
    pane: ToolPane,
    group: PaneGroup,
    update: (ToolPane) -> Unit,
    content: @Composable (SplitTool) -> Unit,
) {
    if (pane is ToolLeaf) {
        ToolSlot(pane.tool, group, content)
        return
    }
    if (pane !is ToolPair) return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val label = "Resize " + pane.tools.joinToString(" and ") { it.label }
        val geometry =
            paneGeometry(pane.below, pane.percent, label) {
                update(pane.copy(percent = it))
            }
        val first: @Composable () -> Unit = {
            NestedPanes(pane.first, group, { update(pane.copy(first = it)) }, content)
        }
        val second: @Composable () -> Unit = {
            NestedPanes(pane.second, group, { update(pane.copy(second = it)) }, content)
        }
        when {
            geometry.single -> {
                val selected = group.visibility.focus?.takeIf { it in pane.tools } ?: pane.tools.first()
                Column(Modifier.fillMaxSize()) {
                    IntelliJDropdown(
                        selected,
                        pane.tools,
                        group.visibility::reveal,
                        Modifier.fillMaxWidth(),
                        itemToString = { "Show ${it.label}" },
                        accessibleLabel = "Visible pane",
                    )
                    Box(Modifier.weight(1f)) { ToolSlot(selected, group, content) }
                }
            }

            geometry.below -> {
                Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f - geometry.part)) { first() }
                    HorizontalDragHandle(geometry.resize, geometry.divider)
                    Box(Modifier.weight(geometry.part)) { second() }
                }
            }

            else -> {
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f - geometry.part)) { first() }
                    VerticalDragHandle(geometry.resize, geometry.divider)
                    Box(Modifier.weight(geometry.part)) { second() }
                }
            }
        }
    }
}

@Composable
private fun ToolSlot(
    tool: SplitTool,
    group: PaneGroup,
    content: @Composable (SplitTool) -> Unit,
) {
    DisposableEffect(tool, group.visibility) {
        group.visibility.visible[tool] = true
        onDispose { group.visibility.visible.remove(tool) }
    }
    Column(Modifier.fillMaxSize().tabDrop(group.drag, tool)) {
        SplitHeader(tool, group)
        Box(Modifier.weight(1f).fillMaxWidth()) { content(tool) }
    }
}

@Composable
private fun SplitHeader(
    tool: SplitTool,
    group: PaneGroup,
) {
    val split = group.split
    Row(
        Modifier.fillMaxWidth().background(LocalIntelliJColors.current.surface).padding(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (split.group != null) {
            Box(Modifier.tabDrag(group.drag, tool, group::exchange)) { ListDragHandle("Move ${tool.label} pane") }
        }
        IntelliJDropdown(
            tool,
            SplitTool.entries,
            { group.exchange(tool, it) },
            Modifier.weight(1f),
            itemToString = { it.label },
            accessibleLabel = "Split tool",
        )
        if (group.root.tools.size < SplitTool.entries.size) AddPaneButton(tool, group)
        IconActionButton(
            if (split.below) Icons.Default.VerticalSplit else Icons.Default.HorizontalSplit,
            if (split.below) "Move split right" else "Move split below",
            { group.change(split.copy(below = !split.below)) },
        )
        IconActionButton(Icons.Default.Settings, "Workspace layouts", group.configure)
        val closeLabel = if (split.group == null) "Close split" else "Close ${tool.label} pane"
        IconActionButton(Icons.Default.Close, closeLabel, { group.close(tool) })
    }
}

@Composable
private fun AddPaneButton(
    tool: SplitTool,
    group: PaneGroup,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconActionButton(Icons.Default.Add, "Split ${tool.label} pane", { open = true })
        if (open) {
            val available = SplitTool.entries.filterNot { it in group.root.tools }
            val entries =
                listOf(false, true).flatMap { below ->
                    val where = if (below) "below" else "on right"
                    available.mapIndexed { index, other ->
                        IdeContextMenuItem(
                            "Open ${other.label} $where",
                            { group.add(tool, other, below) },
                            startsGroup = below && index == 0,
                        )
                    }
                }
            val y = with(LocalDensity.current) { Dimensions.compactActionSize.dp.roundToPx() }
            IdeContextMenu(IntOffset(0, y), entries, onDismiss = { open = false })
        }
    }
}

@Composable
internal fun WorkspaceLayoutDialog(
    state: WorkspaceRecovery,
    apply: (WorkspaceSplit) -> Unit,
    save: (String) -> Unit,
    restore: (SavedLayout) -> Unit,
    remove: (SavedLayout) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var below by remember { mutableStateOf(state.split.below) }
    var name by remember { mutableStateOf("") }
    DialogOverlay(true, dismiss) {
        DialogContainer(Modifier.width(Dimensions.popupListWidth.dp).heightIn(max = Dimensions.popupSearchHeight.dp)) {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text("Workspace Layouts", color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
                val prompt =
                    if (state.split.group == null) {
                        "Choose where to open a tool"
                    } else {
                        "Choosing one tool replaces the current group. Use + in a pane to add a tool."
                    }
                Text(prompt, color = colors.textSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    listOf("Right", "Below").forEachIndexed { index, text ->
                        IntelliJButton(
                            text,
                            onClick = { below = index == 1 },
                            style = if (below == (index == 1)) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    SplitTool.entries.forEach { tool ->
                        IntelliJButton(
                            tool.label,
                            onClick = { apply(WorkspaceSplit(tool, below, state.split.percent)) },
                        )
                    }
                    if (state.split.tool != null) IntelliJButton("Close split", onClick = { apply(WorkspaceSplit()) })
                }
                Text("Saved layouts", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
                state.layouts.forEach { layout ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                    ) {
                        Text(
                            layout.name,
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        IntelliJButton("Restore", onClick = { restore(layout) })
                        IconActionButton(Icons.Default.Close, "Remove ${layout.name}", { remove(layout) })
                    }
                }
                IntelliJTextField(name, { name = it.take(60) }, label = "Save current layout as")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    val exists = state.layouts.any { it.name.equals(name.trim(), true) }
                    IntelliJButton(
                        if (exists) "Replace layout" else "Save layout",
                        onClick = {
                            save(name.trim())
                            name = ""
                        },
                        enabled = name.isNotBlank(),
                    )
                    IntelliJButton("Done", onClick = dismiss)
                }
            }
        }
    }
}
