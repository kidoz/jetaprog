package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldLess
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.build.DotNetIntent
import su.kidoz.jetaprog.app.ui.components.FileIcon
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowHeader
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalAppearance
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import java.io.File

/** Keep disclosure state when switching between the solution and the files tool window. */
internal class SolutionView {
    var expansion by mutableStateOf(emptyMap<String, Boolean>())
    var collapsed by mutableStateOf(false)
    var filter by mutableStateOf<String?>(null)

    var project: String? = null
    var packageId: String? = null

    fun select(row: SolutionRow) {
        project = row.project
        packageId = row.node.name.takeIf { row.node.kind == SolutionKind.PACKAGE }
    }

    fun toggle(row: SolutionRow) {
        expansion = expansion + (row.id to !row.expanded)
    }

    fun collapse() {
        expansion = emptyMap()
        collapsed = true
        filter = null
    }
}

@Composable
internal fun SolutionExplorer(
    root: String,
    workspace: DotNetWorkspace,
    view: SolutionView,
    activePath: String?,
    dispatch: (DotNetIntent) -> Unit,
    open: (String) -> Unit,
    modifier: Modifier = Modifier,
    managePackages: ((String?, String?) -> Unit)? = null,
    toolWarning: String? = null,
    onToolWarningAction: (() -> Unit)? = null,
) {
    val colors = LocalIntelliJColors.current
    val entry = workspace.entry
    Column(modifier.background(colors.treeBackground)) {
        ToolWindowHeader("Solution Explorer") {
            if (managePackages != null) {
                ToolWindowButton(
                    Icons.Default.Inventory2,
                    {
                        managePackages(
                            view.project ?: workspace.compilation(activePath.orEmpty())?.path,
                            view.packageId,
                        )
                    },
                    "Manage NuGet packages",
                    enabled = entry != null && !workspace.loading,
                )
            }
            ToolWindowButton(
                Icons.Default.Search,
                { view.filter = if (view.filter == null) "" else null },
                "Filter solution",
            )
            ToolWindowButton(Icons.Default.UnfoldLess, view::collapse, "Collapse all")
            ToolWindowButton(
                Icons.Default.Refresh,
                { dispatch(DotNetIntent.Sync) },
                "Sync .NET",
                enabled = entry != null && !workspace.loading,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJDropdown<String?>(
                selectedItem = entry,
                items = workspace.entries,
                onItemSelected = { if (it != null && it != entry) dispatch(DotNetIntent.Open(it)) },
                enabled = !workspace.loading,
                itemToString = {
                    it?.let { path -> File(path).relativeToOrSelf(File(root)).path }
                        ?: "Select solution or project"
                },
                accessibleLabel = "Solution or project",
                modifier = Modifier.weight(1f),
            )
            if (entry != null) {
                ToolWindowButton(Icons.Default.Description, { open(entry) }, "Open ${File(entry).name}")
            }
        }
        SolutionStatus(workspace)
        if (toolWarning != null) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                Text(
                    toolWarning,
                    color = colors.warning,
                    style = MaterialTheme.typography.bodySmall,
                )
                if (onToolWarningAction != null) {
                    su.kidoz.jetaprog.app.ui.components.IntelliJButton(
                        text = "Configure .NET tools",
                        onClick = onToolWarningAction,
                    )
                }
            }
        }
        if (entry == null) return@Column
        key(entry) {
            val roots by produceState<List<SolutionNode>?>(
                null,
                workspace.targets,
                workspace.solutionFolders,
                workspace.startup,
            ) {
                value = withContext(Dispatchers.Default) { solutionTree(workspace) }
            }
            roots?.let { SolutionList(it, view, workspace, activePath, dispatch, open) }
        }
    }
}

@Composable
private fun SolutionStatus(workspace: DotNetWorkspace) {
    val colors = LocalIntelliJColors.current
    val text =
        when {
            workspace.loading -> "Syncing…"
            workspace.problem != null -> "Sync failed · ${workspace.problem}"
            workspace.entries.isEmpty() -> "No .NET solutions or projects found"
            workspace.entry == null -> "Choose an entry to browse its projects."
            !workspace.evaluated -> "Estimated · Sync .NET to load all sources"
            workspace.targets.isEmpty() -> "No supported projects in this solution"
            else -> return
        }
    Text(
        text,
        modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
        color = if (workspace.problem == null) colors.textSecondary else colors.error,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun SolutionList(
    nodes: List<SolutionNode>,
    view: SolutionView,
    workspace: DotNetWorkspace,
    activePath: String?,
    dispatch: (DotNetIntent) -> Unit,
    open: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val query = view.filter
    val tree = if (query.isNullOrBlank()) view else remember(query) { SolutionView() }
    val rows =
        remember(nodes, query, tree.expansion, tree.collapsed) {
            nodes.solutionRows(query.orEmpty(), tree.expansion, tree.collapsed)
        }
    val list = rememberLazyListState()
    var selected by remember(activePath) { mutableStateOf<String?>(null) }
    var focus by remember { mutableStateOf<String?>(null) }
    val current =
        remember(rows, selected, activePath) {
            rows.firstOrNull { it.id == selected }
                ?: rows.firstOrNull { activePath != null && it.node.path == activePath }
        }
    LaunchedEffect(focus, rows) {
        val id = focus ?: return@LaunchedEffect
        val index = rows.indexOfFirst { it.id == id }
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.key == id }) list.scrollToItem(index)
    }
    if (query != null) {
        ProjectTreeFilter(
            focus = remember { FocusRequester() },
            query = query,
            onChange = {
                view.filter = it
                list.requestScrollToItem(0)
            },
            onClose = { view.filter = null },
            onNavigate = {
                val text = query.trim()
                focus =
                    rows
                        .firstOrNull {
                            it.node.name.contains(text, true) ||
                                it.node.detail
                                    .orEmpty()
                                    .contains(text, true)
                        }?.id
            },
            placeholder = "Filter solution",
        )
    }
    if (rows.isEmpty() && !query.isNullOrBlank()) {
        Text("No matches", Modifier.padding(Spacing.md.dp), color = colors.textSecondary)
    }
    Column(Modifier.fillMaxSize()) {
        val navigation =
            Modifier.weight(1f).onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    it.opensTreeFilter() -> view.filter = ""
                    it.key == Key.Escape && query != null -> view.filter = null
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
        LazyColumn(navigation, state = list) {
            itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                val node = row.node
                val target = node.target?.takeIf { it.runnable }
                val choose = {
                    view.select(row)
                    selected = row.id
                    if (node.path != null) {
                        open(node.path)
                    } else if (node.children.isNotEmpty()) {
                        tree.toggle(row)
                    }
                }
                SolutionLine(
                    row = row,
                    chosen = row == current,
                    startup = target != null && workspace.startup == target,
                    setStartup =
                        target?.takeUnless { workspace.loading }?.let { app ->
                            { dispatch(DotNetIntent.Startup(app)) }
                        },
                    requestFocus = focus == row.id,
                    onFocus = {
                        view.select(row)
                        selected = row.id
                        focus = null
                    },
                    activate = choose,
                    toggle = { tree.toggle(row) },
                    navigate = { key -> focus = rows.destination(index, key)?.id },
                )
            }
        }
        current?.node?.description?.let { detail ->
            Text(
                detail,
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().background(colors.toolWindowHeader).padding(Spacing.sm.dp),
            )
        }
    }
}

private fun List<SolutionRow>.destination(
    index: Int,
    key: Key,
): SolutionRow? =
    when (key) {
        Key.MoveHome -> firstOrNull()
        Key.MoveEnd -> lastOrNull()
        Key.DirectionUp -> getOrNull(index - 1)
        Key.DirectionDown -> getOrNull(index + 1)
        Key.DirectionLeft -> subList(0, index).lastOrNull { it.depth < this[index].depth }
        Key.DirectionRight -> getOrNull(index + 1)?.takeIf { it.depth > this[index].depth }
        else -> null
    }

@Composable
private fun SolutionLine(
    row: SolutionRow,
    chosen: Boolean,
    startup: Boolean,
    setStartup: (() -> Unit)?,
    requestFocus: Boolean,
    onFocus: () -> Unit,
    activate: () -> Unit,
    toggle: () -> Unit,
    navigate: (Key) -> Unit,
) {
    val node = row.node
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focus = remember { FocusRequester() }
    if (requestFocus) LaunchedEffect(Unit) { focus.requestFocus() }
    val background =
        when {
            chosen -> colors.treeSelectionBackground
            hovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }
    val height = if (LocalAppearance.current.compactMode) Dimensions.compactActionSize else Dimensions.treeNodeHeight
    val branch = node.children.isNotEmpty()
    Row(
        Modifier
            .fillMaxWidth()
            .height(height.dp)
            .background(background)
            .hoverable(interaction)
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused) onFocus() }
            .focusOutline()
            .semantics {
                selected = chosen
                if (branch) stateDescription = if (row.expanded) "Expanded" else "Collapsed"
            }.onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.key) {
                    Key.DirectionRight -> if (branch && !row.expanded) toggle() else navigate(it.key)
                    Key.DirectionLeft -> if (row.expanded) toggle() else navigate(it.key)
                    Key.DirectionUp, Key.DirectionDown, Key.MoveHome, Key.MoveEnd -> navigate(it.key)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.clickable(onClick = activate),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(
                    Dimensions.selectionAccentWidth.dp,
                ).height(height.dp)
                .background(if (chosen) colors.accent else Color.Transparent),
        )
        Box(Modifier.width((row.depth.coerceAtMost(MAX_INDENT) * Spacing.md + Spacing.xs).dp))
        Box(Modifier.size(Dimensions.iconLg.dp), contentAlignment = Alignment.Center) {
            if (branch) {
                val action = if (row.expanded) "Collapse" else "Expand"
                Icon(
                    if (row.expanded) Icons.Default.ExpandMore else Icons.Default.ChevronRight,
                    "$action ${node.name}",
                    tint = colors.textSecondary,
                    modifier = Modifier.clickable(onClick = toggle),
                )
            }
        }
        SolutionIcon(row)
        Text(
            node.name,
            Modifier.weight(1f).padding(horizontal = Spacing.xs.dp),
            color = colors.treeForeground,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (startup) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        node.detail?.let {
            Text(
                it,
                Modifier.padding(end = Spacing.xs.dp),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (setStartup != null) {
            val label =
                listOfNotNull(
                    node.target?.path?.let { File(it).name },
                    node.target?.framework,
                ).joinToString(" ")
            ToolWindowButton(
                if (startup) Icons.Filled.Flag else Icons.Outlined.Flag,
                setStartup,
                if (startup) "Startup · $label" else "Set $label as startup",
                tint = if (startup) colors.success else colors.iconDefault,
            )
        }
    }
}

@Composable
private fun SolutionIcon(row: SolutionRow) {
    val colors = LocalIntelliJColors.current
    val icon =
        when (row.node.kind) {
            SolutionKind.PROJECT, SolutionKind.SOURCE -> {
                return FileIcon(row.node.name)
            }

            SolutionKind.FOLDER, SolutionKind.GROUP -> {
                if (row.expanded) Icons.Default.FolderOpen else Icons.Default.Folder
            }

            SolutionKind.REFERENCE -> {
                Icons.Default.Link
            }

            SolutionKind.DEPENDENCIES -> {
                Icons.Default.AccountTree
            }

            SolutionKind.UNAVAILABLE -> {
                Icons.Default.Warning
            }

            else -> {
                Icons.Default.Layers
            }
        }
    Icon(icon, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.iconDefault)
}

private const val MAX_INDENT = 6
