package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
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

private data class PaletteRow(
    val kind: String,
    val title: String,
    val hint: String = "",
    val id: String = "$kind:$title",
    val activate: () -> Unit,
)

@Composable
internal fun AgentPalette(
    state: AgentUiState,
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions?,
    layout: AgentTaskSidebarState,
    dispatch: (AgentIntent) -> Unit,
    search: suspend (String) -> List<MentionMatch>,
) {
    val close = { layout.palette = false }
    val focus = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var cursor by remember(query) { mutableStateOf<String?>(null) }
    var files by remember(query) { mutableStateOf<List<MentionMatch>?>(null) }
    val needle = query.trim()
    LaunchedEffect(query) {
        if (needle.isNotEmpty()) {
            delay(180)
            files = search(needle)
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
            files.orEmpty().distinctBy { it.path }.forEach { file ->
                val label = relativeCheckoutPath(state.workspacePath, file.path) ?: file.path
                add(
                    PaletteRow("File", label, "Open", "file:${file.path}") {
                        dispatch(AgentIntent.OpenFileLocation(file.path))
                    },
                )
                add(
                    PaletteRow("Context", label, "Attach to draft", "attach:${file.path}") {
                        dispatch(AgentIntent.AttachPaths(listOf(file.path), state.activeRecordId))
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
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }

    fun activate(row: PaletteRow) {
        close()
        row.activate()
    }
    DialogOverlay(true, close) {
        DialogContainer(Modifier.width(Dimensions.dialogNewProjectWidth.dp).height(Dimensions.popupSearchHeight.dp)) {
            LaunchedEffect(Unit) { focus.requestFocus() }
            val colors = LocalIntelliJColors.current
            Text(
                "Agent command palette",
                color = colors.textPrimary,
                fontSize = 15.sp,
                modifier = Modifier.padding(bottom = Spacing.md.dp),
            )
            TaskSearchField(
                query,
                { query = it },
                "Search agent workspace",
                focus,
                Modifier.onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown || rows.isEmpty()) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.DirectionDown -> cursor = rows[(index + 1) % rows.size].id
                        Key.DirectionUp -> cursor = rows[(index.coerceAtLeast(0) + rows.lastIndex) % rows.size].id
                        Key.Enter, Key.NumPadEnter -> rows.getOrNull(index)?.let(::activate)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
                "Search tasks, agents, files and actions",
            )
            LazyColumn(Modifier.weight(1f).padding(vertical = Spacing.sm.dp), state = list) {
                items(rows, key = { it.id }) { row ->
                    PopupListRow(
                        row.id == current,
                        { activate(row) },
                        Modifier.semantics { selected = row.id == current },
                    ) {
                        Text(
                            row.kind,
                            color = colors.textLink,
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
                        Text(row.hint, color = colors.textMuted, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
            InlineDivider()
            Row(
                Modifier.fillMaxWidth().padding(top = Spacing.sm.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val status =
                    when {
                        files == null && needle.isNotEmpty() -> "Searching files…"
                        rows.isEmpty() -> "No results"
                        index < 0 -> "Selection changed"
                        else -> "${rows.size} results"
                    }
                Text(status, color = colors.textSecondary, fontSize = 11.sp)
                Text("↑ ↓  Move    Enter  Choose    Esc  Close", color = colors.textSecondary, fontSize = 11.sp)
            }
        }
    }
}
