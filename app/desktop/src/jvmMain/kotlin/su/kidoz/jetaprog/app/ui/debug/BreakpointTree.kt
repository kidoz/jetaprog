package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.contextMenuOpenDetector
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.ListDragHandle
import su.kidoz.jetaprog.app.ui.components.ListDragKey
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.distinctTabNames
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal enum class BreakpointListView(
    val label: String,
    val compactLabel: String,
) {
    GROUPED("Grouped", "Groups"),
    DEPENDENCIES("Dependencies", "Tree"),
}

@Composable
internal fun BreakpointViewPicker(
    view: BreakpointListView,
    select: (BreakpointListView) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var expanded by remember { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    BoxWithConstraints(Modifier.onSizeChanged { height = it.height }) {
        var compact by remember(view, maxWidth) { mutableStateOf(false) }
        Row(
            Modifier
                .height(Dimensions.treeNodeHeight.dp)
                .focusOutline()
                .semantics {
                    contentDescription = "Breakpoint view"
                    stateDescription = view.label
                }.onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown || it.key != Key.DirectionDown) return@onPreviewKeyEvent false
                    expanded = true
                    true
                }.clickable(role = Role.DropdownList) { expanded = true }
                .padding(horizontal = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (compact) view.compactLabel else view.label,
                Modifier.weight(1f, fill = false),
                onTextLayout = { if (it.hasVisualOverflow) compact = true },
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Default.KeyboardArrowDown, null, Modifier.size(Dimensions.iconMd.dp), colors.iconDefault)
        }
        if (expanded) {
            CommandPopup(
                offset = IntOffset(0, height),
                entries = BreakpointListView.entries.map { IdeContextMenuItem(it.label, { select(it) }) },
                onDismiss = { expanded = false },
                initialIndex = view.ordinal,
                checkedIndex = view.ordinal,
            )
        }
    }
}

internal sealed interface DependencyRow {
    val key: String

    data class Heading(
        val title: String,
    ) : DependencyRow {
        override val key: String get() = title
    }

    data class Node(
        val bp: BreakpointView,
        val label: String,
        val depth: Int,
        val expanded: Boolean?,
        val contextOnly: Boolean = false,
    ) : DependencyRow {
        override val key: String get() = bp.id
    }
}

/** Preserve project order among siblings. A missing parent detaches only the top of its subtree. */
internal fun breakpointTree(
    markers: List<BreakpointView>,
    collapsed: Set<String>,
    matches: List<BreakpointView> = markers,
): List<DependencyRow> {
    val keys = markers.mapNotNull { it.triggerKey }.groupingBy { it }.eachCount()
    val hits = if (matches.size == markers.size) null else matches.mapTo(mutableSetOf()) { it.id }
    val shown =
        if (hits == null) {
            markers
        } else {
            // Resolve parents against the full project. Never turn ambiguous or missing keys into valid links.
            val parents = markers.associateBy { it.triggerKey }
            val included = mutableSetOf<String>()
            for (match in matches) {
                var current = match
                while (included.add(current.id)) {
                    val key = current.dependsOn ?: break
                    if (keys[key] != 1) break
                    current = parents.getValue(key)
                }
            }
            markers.filter { it.id in included }
        }
    val children = shown.groupBy { it.dependsOn }
    val labels = markers.map { it.id }.let { it.zip(distinctTabNames(it)).toMap() }
    val rows = mutableListOf<DependencyRow>()
    val visited = mutableSetOf<String>()

    data class Pending(
        val bp: BreakpointView,
        val depth: Int,
        val visible: Boolean,
    )

    fun appendBranch(root: BreakpointView) {
        val stack = ArrayDeque<Pending>()
        stack.addLast(Pending(root, 0, true))
        while (stack.isNotEmpty()) {
            val (bp, depth, visible) = stack.removeLast()
            if (!visited.add(bp.id)) continue
            val key = bp.triggerKey?.takeIf { keys[it] == 1 }
            val branch = if (key == null) emptyList() else children[key].orEmpty()
            val expanded = if (branch.isEmpty()) null else key !in collapsed
            if (visible) rows.add(DependencyRow.Node(bp, labels.getValue(bp.id), depth, expanded))
            // Visit hidden descendants too, so they cannot reappear as disconnected markers.
            for (child in branch.asReversed()) {
                stack.addLast(Pending(child, depth + 1, visible && expanded == true))
            }
        }
    }

    children[null].orEmpty().forEach(::appendBranch)
    val missing = shown.filter { it.dependsOn != null && keys[it.dependsOn] != 1 }
    if (missing.isNotEmpty()) {
        rows.add(DependencyRow.Heading("Missing triggers"))
        missing.forEach(::appendBranch)
    }
    // A manually edited preferences file can contain a cycle with no root.
    val invalid = shown.filterNot { it.id in visited }
    if (invalid.isNotEmpty()) {
        rows.add(DependencyRow.Heading("Invalid dependencies"))
        invalid.forEach { rows.add(DependencyRow.Node(it, labels.getValue(it.id), 0, null)) }
    }
    if (hits == null) return rows
    return rows.map {
        if (it is DependencyRow.Node && it.key !in hits) it.copy(contextOnly = true) else it
    }
}

internal fun LazyListScope.dependencyRows(
    rows: List<DependencyRow>,
    state: DebugUiState,
    drag: BreakpointDrag,
    dispatch: (DebugIntent) -> Unit,
    open: ((SourceLocation) -> Unit)?,
    toggle: (String) -> Unit,
) {
    items(rows, key = { if (it is DependencyRow.Node) ListDragKey(it.key) else it.key }) { row ->
        when (row) {
            is DependencyRow.Heading -> {
                val colors = LocalIntelliJColors.current
                Text(
                    row.title,
                    Modifier.fillMaxWidth().background(colors.toolWindowHeader).padding(Spacing.xs.dp),
                    color = colors.warning,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            is DependencyRow.Node -> {
                val mark = row.bp.mark(state.status != DebugStatus.TERMINATED, state.breakpointsMuted)
                DependencyNode(row, mark, state.breakpoints, drag, dispatch, open, toggle)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DependencyNode(
    node: DependencyRow.Node,
    mark: BreakpointMark,
    markers: List<BreakpointView>,
    drag: BreakpointDrag,
    dispatch: (DebugIntent) -> Unit,
    open: ((SourceLocation) -> Unit)?,
    toggle: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val bp = node.bp
    val expanded = node.expanded
    val focus = remember { FocusRequester() }
    val keyboardAnchor = with(LocalDensity.current) { IntOffset(0, Dimensions.treeNodeHeight.dp.roundToPx()) }
    var anchor by remember { mutableStateOf(IntOffset.Zero) }
    var menu by remember(bp.id, bp.temporaryId, bp.logMessage != null) { mutableStateOf<TreeMenu?>(null) }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val source = drag.source
    val dragging = source?.id == bp.id
    val target = !dragging && drag.target == bp.id
    val allowed = target && drag.canLink(bp.id)
    val status =
        when {
            allowed -> "Set trigger"
            target && bp.triggerKey != null && bp.triggerKey == source?.dependsOn -> "Current trigger"
            target -> "Not allowed"
            mark == BreakpointMark.VERIFIED && bp.activated -> "Active"
            else -> mark.label
        }
    val tint =
        when {
            allowed -> colors.textLink
            target -> colors.warning
            mark == BreakpointMark.VERIFIED -> colors.success
            mark == BreakpointMark.UNVERIFIED -> colors.warning
            else -> colors.textSecondary
        }
    val background =
        when {
            allowed -> colors.treeSelectionBackground
            dragging -> colors.treeSelectionInactive
            hovered || target -> colors.treeHoverBackground
            else -> Color.Transparent
        }
    // Cap visual indentation to keep deep chains readable in a narrow tool window.
    val depth = node.depth.coerceAtMost(5)
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dimensions.treeNodeHeight.dp)
            .background(background)
            .hoverable(interaction)
            .drawBehind {
                if (target) {
                    val width = Dimensions.activeRule.dp.toPx()
                    val accent = if (allowed) colors.treeSelectionAccent else colors.warning
                    drawLine(accent, Offset(width / 2, 0f), Offset(width / 2, size.height), width)
                }
                repeat(depth) { level ->
                    val x = Dimensions.compactActionSize.dp.toPx() * 1.5f + level * Spacing.lg.dp.toPx()
                    drawLine(
                        colors.treeIndentGuide,
                        Offset(x, 0f),
                        Offset(x, size.height),
                        Dimensions.dividerThickness.dp.toPx(),
                    )
                }
            }.padding(end = Spacing.sm.dp)
            .contextMenuOpenDetector(bp.id) { position ->
                focus.requestFocus()
                anchor = position.round()
                menu = TreeMenu.ACTIONS
            }.onPreviewKeyEvent {
                if (it.opensContextMenu()) {
                    anchor = keyboardAnchor
                    menu = TreeMenu.ACTIONS
                    return@onPreviewKeyEvent true
                }
                if (expanded == null || it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val key = if (expanded) Key.DirectionLeft else Key.DirectionRight
                if (it.key != key) return@onPreviewKeyEvent false
                toggle(checkNotNull(bp.triggerKey))
                true
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (bp.logMessage == null) {
            ListDragHandle("Drag ${node.label} to change trigger")
        } else {
            Spacer(Modifier.width(Dimensions.compactActionSize.dp))
        }
        Spacer(Modifier.width((Spacing.lg * depth).dp))
        if (expanded == null) {
            Spacer(Modifier.width(Dimensions.compactActionSize.dp))
        } else {
            ToolWindowButton(
                if (expanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                { toggle(checkNotNull(bp.triggerKey)) },
                if (expanded) "Collapse ${node.label}" else "Expand ${node.label}",
                // A focus tooltip above the first row intercepts clicks on the view picker.
                showTooltip = false,
            )
        }
        val hint = bp.id + " · " + bp.description(mark, markers)
        ToolWindowTooltip(hint, beside = true, enabled = menu == null && source == null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(Dimensions.treeNodeHeight.dp)
                    .focusRequester(focus)
                    .focusOutline()
                    .then(
                        if (open == null) {
                            Modifier.focusable()
                        } else {
                            Modifier.clickable(onClickLabel = "Open ${bp.id}") { open(bp.location) }
                        },
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                BreakpointMarker(mark, bp.condition != null, bp.logMessage != null, bp.temporary, bp.hitCount != null)
                Text(
                    node.label,
                    Modifier.weight(1f),
                    color =
                        when {
                            node.contextOnly -> colors.textSecondary
                            bp.enabled -> colors.treeForeground
                            else -> colors.textMuted
                        },
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
                Text(status, color = tint, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            }
        }
        menu?.let { page ->
            BreakpointTreeMenu(page, bp, markers, anchor, dispatch) { menu = it }
        }
    }
}
