package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun PaletteButton(
    shortcut: String?,
    open: () -> Unit,
) {
    ToolWindowTooltip(listOfNotNull("Agent command palette", shortcut).joinToString("  ")) {
        IconActionButton(Icons.Default.Search, "Agent command palette", open)
    }
}

internal data class PaletteFiles(
    val matches: List<MentionMatch> = emptyList(),
    val incomplete: Boolean = false,
)

internal typealias PaletteFileSearch = suspend (String, (List<MentionMatch>) -> Unit) -> PaletteFiles

private data class PaletteRow(
    val kind: String,
    val title: String,
    val hint: String = "",
    val id: String = "$kind:$title",
    val activate: () -> Unit,
) {
    val description: String get() = listOf(kind, title, hint).filter { it.isNotBlank() }.joinToString(", ")
}

@Composable
internal fun AgentPalette(
    state: AgentUiState,
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions?,
    layout: AgentTaskSidebarState,
    dispatch: (AgentIntent) -> Unit,
    search: PaletteFileSearch,
    focusDraft: () -> Unit,
) {
    val close = { layout.palette = false }
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var cursor by remember(query) { mutableStateOf<String?>(null) }
    val needle = query.trim()
    var files by remember(needle) { mutableStateOf(PaletteFiles()) }
    var searching by remember(needle) { mutableStateOf(needle.isNotEmpty()) }
    LaunchedEffect(needle) {
        if (needle.isNotEmpty()) {
            delay(85)
            files = search(needle) { files = PaletteFiles(it) }
            searching = false
        }
    }
    val rows =
        buildList {
            val commands =
                listOfNotNull(
                    PaletteRow("Action", "Execution timeline") { layout.showTimeline = true },
                    PaletteRow("Action", "Agent inbox") { layout.requestInbox() },
                    PaletteRow("Action", "Inspect context") { dispatch(AgentIntent.ShowContext) },
                    PaletteRow("Action", "Review changes") { dispatch(AgentIntent.ShowReview) },
                    PaletteRow("Action", "Conversation history") { dispatch(AgentIntent.ShowHistory) },
                    actions?.onParallelAgents?.let { PaletteRow("Action", "Parallel agents", activate = it) },
                    actions?.onProjects?.let { PaletteRow("Action", "Switch project", activate = it) },
                    actions?.onUsage?.let { PaletteRow("Action", "Usage and cost", activate = it) },
                )
            addAll(commands.filter { it.title.contains(needle, true) })
            switcher.sessions.filter { it.matches(needle) }.forEach { task ->
                val route = SessionActivity(task).primaryTarget()
                val label = task.taskName ?: task.title ?: task.label
                add(
                    PaletteRow("Task", label, task.branch ?: task.path, "task:${task.path}:$route") {
                        layout.open(task.path, route)
                    },
                )
            }
            state.availableAgents.filter { it.name.contains(needle, true) }.forEach { agent ->
                val hint = if (agent.id == state.agent?.id) "Current" else "Switch agent"
                add(
                    PaletteRow("Agent", agent.name, hint, "agent:${agent.id}") {
                        dispatch(AgentIntent.SelectAgent(agent.id))
                    },
                )
            }
            files.matches.distinctBy { it.path }.forEach { file ->
                val label = relativeCheckoutPath(state.workspacePath, file.path) ?: file.path
                add(
                    PaletteRow("File", label, "Open", "file:${file.path}") {
                        dispatch(AgentIntent.OpenFileLocation(file.path))
                    },
                )
                add(
                    PaletteRow("Context", label, "Attach to draft", "attach:${file.path}") {
                        dispatch(AgentIntent.AttachPaths(listOf(file.path), state.activeRecordId))
                        focusDraft()
                    },
                )
            }
        }
    // Keep the first highlighted target stable if a live task disappears or changes its route.
    LaunchedEffect(query, rows.firstOrNull()?.id) {
        if (cursor == null) cursor = rows.firstOrNull()?.id
    }
    val current = cursor ?: rows.firstOrNull()?.id
    val index = rows.indexOfFirst { it.id == current }
    val list = rememberLazyListState()
    LaunchedEffect(index, query) {
        if (index < 0) return@LaunchedEffect
        val info = list.layoutInfo
        val visible = info.visibleItemsInfo
        val item = visible.firstOrNull { it.index == index }
        if (item == null || item.offset < info.viewportStartOffset ||
            item.offset + item.size > info.viewportEndOffset
        ) {
            val page = info.viewportSize.height / (visible.firstOrNull()?.size ?: 1).coerceAtLeast(1)
            val top = if (index <= list.firstVisibleItemIndex) index else (index - page + 1).coerceAtLeast(0)
            list.scrollToItem(top)
        }
    }

    fun activate(row: PaletteRow) {
        close()
        row.activate()
    }
    val status =
        when {
            files.incomplete -> "File search incomplete"
            searching -> "Searching files…"
            rows.isEmpty() -> "No results"
            index < 0 -> "Selection changed"
            rows.size == 1 -> "1 result"
            else -> "${rows.size} results"
        }
    val selection = rows.getOrNull(index)?.let { "${index + 1} of ${rows.size}, ${it.description}" }
    DialogOverlay(true, {
        close()
        focusDraft()
    }) {
        DialogContainer(Modifier.width(Dimensions.dialogNewProjectWidth.dp).height(Dimensions.popupSearchHeight.dp)) {
            LaunchedEffect(Unit) { focus.requestFocus() }
            val colors = LocalIntelliJColors.current
            PaletteHeader(state.workspacePath, switcher)
            TaskSearchField(
                query,
                { query = it },
                "Search agent workspace",
                focus,
                Modifier
                    .semantics { stateDescription = selection ?: status }
                    .onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || rows.isEmpty()) return@onPreviewKeyEvent false
                        val page = (list.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
                        when (it.key) {
                            Key.DirectionDown -> cursor = rows[(index + 1) % rows.size].id
                            Key.DirectionUp -> cursor = rows[(index.coerceAtLeast(0) + rows.lastIndex) % rows.size].id
                            Key.PageDown -> cursor = rows[(index + page).coerceAtMost(rows.lastIndex)].id
                            Key.PageUp -> cursor = rows[(index - page).coerceAtLeast(0)].id
                            Key.Enter, Key.NumPadEnter -> rows.getOrNull(index)?.let(::activate)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
                "Search tasks, agents, files and actions",
                clearLabel = "Clear workspace search",
            )
            LazyColumn(Modifier.weight(1f).padding(vertical = Spacing.sm.dp), state = list) {
                items(rows, key = { it.id }) { row ->
                    PopupListRow(
                        row.id == current,
                        { activate(row) },
                        Modifier.semantics {
                            role = Role.Button
                            contentDescription = row.description
                        },
                    ) {
                        Text(
                            row.kind,
                            color = if (row.id == current) colors.textPrimary else colors.textLink,
                            fontSize = 11.sp,
                            modifier = Modifier.width(Dimensions.iconLg.dp * 4),
                        )
                        Text(
                            row.title,
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            row.hint,
                            Modifier.fillMaxWidth(0.3f),
                            color = if (row.id == current) colors.textPrimary else colors.textSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.End,
                        )
                    }
                }
            }
            InlineDivider()
            PaletteFooter(status, selection)
        }
    }
}

@Composable
private fun PaletteHeader(
    workspace: String,
    switcher: AgentWorkspaceSwitcherState,
) {
    val colors = LocalIntelliJColors.current
    val current = switcher.sessions.firstOrNull { it.path == workspace && workspace.isNotBlank() }
    Row(
        Modifier.fillMaxWidth().padding(bottom = Spacing.sm.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Agent command palette",
            Modifier.semantics { heading() },
            color = colors.textPrimary,
            fontSize = 15.sp,
        )
        if (current != null) {
            val kind = if (current.checkout == AgentCheckout.MAIN) "Main checkout" else "Worktree"
            val label = listOfNotNull(kind, current.branch.takeIf { switcher.isGitRepository }).joinToString(" · ")
            Text(
                label,
                Modifier.weight(1f),
                color = colors.textLink,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
            )
        }
    }
    AgentWorkspaceContext(workspace, "File search checkout")
}

@Composable
private fun PaletteFooter(
    status: String,
    selection: String?,
) {
    val colors = LocalIntelliJColors.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = Spacing.sm.dp)) {
        val fullHint = "↑ ↓  Move    PgUp / PgDn  Jump    Enter  Choose    Esc  Close"
        val width = maxWidth
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text(
                status,
                Modifier.weight(1f).semantics {
                    liveRegion = LiveRegionMode.Polite
                    stateDescription = selection.orEmpty()
                },
                color = colors.textSecondary,
                fontSize = 11.sp,
            )
            Text(
                when {
                    width >= Dimensions.dialogMinWidth.dp -> fullHint
                    width >= Dimensions.projectPanelWidth.dp -> "↑ ↓  Move    Enter  Choose    Esc  Close"
                    else -> "Enter  Choose"
                },
                color = colors.textSecondary,
                fontSize = 11.sp,
            )
        }
    }
}
