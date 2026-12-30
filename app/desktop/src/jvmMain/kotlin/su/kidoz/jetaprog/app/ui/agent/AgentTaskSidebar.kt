package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CompareArrows
import androidx.compose.material.icons.automirrored.filled.FormatListBulleted
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ForkRight
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentKeptWorktree

/** Project-local navigation preferences survive changing the active conversation or docking the panel. */
@Stable
public class AgentTaskSidebarState internal constructor(
    internal val open: (String, ActivityTarget) -> Unit,
) {
    internal var palette by mutableStateOf(false)
    internal var showTimeline by mutableStateOf(false)
    internal var page by mutableStateOf(InspectorPage.SESSION)
    internal var taskWidth by mutableStateOf(Dimensions.projectPanelWidth.toFloat())
    internal var inspectorWidth by mutableStateOf(Dimensions.toolWindowDefaultWidth.toFloat())
    internal var pinned: Boolean? by mutableStateOf(null)
    internal var query: String by mutableStateOf("")
    internal var filter: ActivityFilter by mutableStateOf(ActivityFilter.ALL)

    internal var inbox by mutableStateOf(false)
    internal var inboxSearch by mutableStateOf("")
    internal var focusInbox by mutableStateOf(false)

    internal fun requestInbox() {
        inbox = true
        inboxSearch = ""
        focusInbox = true
    }

    internal var inspectingUnseen: String? by mutableStateOf(null)

    internal fun reset() {
        inspectingUnseen = null
        inboxSearch = ""
        inbox = false
        query = ""
        filter = ActivityFilter.ALL
    }
}

@Composable
internal fun ShowTasksButton(onClick: () -> Unit) {
    ToolWindowTooltip("Show tasks") {
        IconActionButton(Icons.AutoMirrored.Filled.FormatListBulleted, "Show tasks", onClick)
    }
}

/** The inner surface measures its actual remaining width, including any inspector it opens. */
@Composable
internal fun AgentTaskLayout(
    modifier: Modifier,
    perspective: Boolean,
    state: AgentTaskSidebarState?,
    switcher: AgentWorkspaceSwitcherState?,
    actions: AgentWorkspaceSwitcherActions?,
    onDismissSearch: () -> Unit,
    overlays: @Composable () -> Unit = {},
    content: @Composable BoxWithConstraintsScope.(Boolean, (() -> Unit)?) -> Unit,
) {
    if (state == null || switcher == null || actions == null) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            content(false, null)
            overlays()
        }
        return
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val sidebarWidth = (Dimensions.projectPanelWidth + Dimensions.splitterHandleHitArea).dp
        val wide =
            perspective && maxWidth - sidebarWidth >= Dimensions.agentInspectorBreakpoint.dp &&
                maxHeight >= Dimensions.agentApprovalMinHeight.dp
        var dialog by remember(wide, state) { mutableStateOf(false) }
        LaunchedEffect(state.focusInbox, wide) {
            if (state.focusInbox) {
                if (wide) state.pinned = true else dialog = true
            }
        }
        val hasTrees = switcher.allWorktrees.isNotEmpty() || switcher.kept.isNotEmpty()
        val pinned = wide && (state.pinned ?: hasTrees)
        val show: (() -> Unit)? =
            if (!pinned) {
                { if (wide) state.pinned = true else dialog = true }
            } else {
                null
            }
        Row(Modifier.fillMaxSize()) {
            if (pinned) {
                AgentTaskSidebar(
                    state,
                    switcher,
                    actions,
                    Modifier.width(state.paneWidth(this@BoxWithConstraints.maxWidth, false)),
                    false,
                ) {
                    state.inspectingUnseen = null
                    state.pinned = false
                }
                AgentPaneHandle(state, this@BoxWithConstraints.maxWidth, inspector = false)
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) { content(pinned, show) }
        }
        if (dialog) {
            val dismiss = {
                dialog = false
                onDismissSearch()
            }
            DialogOverlay(true, dismiss) {
                DialogContainer(
                    Modifier
                        .width(Dimensions.popupCompletionWidth.dp)
                        .heightIn(max = Dimensions.popupSearchHeight.dp),
                    contentPadding = Spacing.xxs.dp,
                ) {
                    AgentTaskSidebar(state, switcher, actions, Modifier.fillMaxWidth(), true, dismiss)
                }
            }
        }
        overlays()
    }
}

/** A closed session and its retained folder are different keyboard targets. */
private data class TaskKey(
    val path: String,
    val kept: Boolean = false,
)

private fun AgentKeptWorktree.matchesTask(query: String): Boolean =
    listOfNotNull(tree.taskName, tree.branch, tree.path).any { it.contains(query.trim(), ignoreCase = true) }

@Composable
internal fun AgentTaskSidebar(
    state: AgentTaskSidebarState,
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    modifier: Modifier,
    temporary: Boolean,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val inbox = state.inbox
    val notifications = switcher.sessions.inboxItems()
    val query = if (inbox) state.inboxSearch else state.query
    val filter = state.filter
    val matches = switcher.sessions.filter { it.matches(query) }.map { SessionActivity(it) }
    // Marking the selected checkout seen should not move the row out from under the pointer.
    val retained = state.inspectingUnseen.takeIf { filter == ActivityFilter.UNSEEN && !temporary }
    val visible =
        if (inbox) {
            notifications.filter { it.matchesInbox(query) }
        } else {
            matches.filter { filter.matches(it) || (it.summary.active && it.summary.path == retained) }
        }
    val reopen = actions.onReopenWorktree
    val matchingFolders = if (reopen == null) emptyList() else switcher.kept.filter { it.matchesTask(query) }
    val kept = if (!inbox && filter == ActivityFilter.ALL) matchingFolders else emptyList()
    val targets = visible.map { TaskKey(it.summary.path) } + kept.map { TaskKey(it.tree.path, kept = true) }
    val list = rememberLazyListState()
    val search = remember { FocusRequester() }
    var searching by remember { mutableStateOf(false) }
    var cursor by remember(query, filter, inbox) { mutableStateOf(targets.firstOrNull()) }

    fun leave() {
        if (temporary) close()
    }

    fun inspect(row: AgentCheckoutSummary) {
        state.inspectingUnseen = row.path.takeIf { !temporary && filter == ActivityFilter.UNSEEN }
        leave()
    }

    fun open(row: AgentCheckoutSummary) {
        inspect(row)
        if (inbox) {
            state.open(row.path, SessionActivity(row).primaryTarget())
        } else if (row.group() == SessionGroup.DECISION) {
            state.open(row.path, ActivityTarget.CHAT)
        } else {
            selectSession(actions, row)
        }
    }

    fun activate(target: TaskKey?) {
        if (target == null || target !in targets) return
        if (target.kept) {
            leave()
            reopen?.invoke(target.path)
        } else {
            visible.firstOrNull { it.summary.path == target.path }?.let { open(it.summary) }
        }
    }

    LaunchedEffect(inbox, state.focusInbox) {
        if (temporary || state.focusInbox) search.requestFocus()
        state.focusInbox = false
    }
    val focused = if (searching) cursor else TaskKey(switcher.active.path)
    LaunchedEffect(targets, focused) {
        val index = targets.indexOf(focused)
        if (index >= 0 &&
            list.layoutInfo.visibleItemsInfo.none {
                it.index == index && it.offset >= 0 && it.offset + it.size <= list.layoutInfo.viewportEndOffset
            }
        ) {
            list.scrollToItem(index)
        }
    }
    Column(
        modifier
            .fillMaxHeight()
            .background(colors.surface)
            .semantics { contentDescription = "Agent tasks" },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Dimensions.mainToolbarHeightFilled.dp)
                .padding(horizontal = Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            BoxWithConstraints(Modifier.weight(1f)) {
                val title = "Inbox (${notifications.size})"
                val hint = listOfNotNull("Agent $title", actions.sessionShortcuts?.inbox).joinToString("  ")
                val compact = maxWidth < Dimensions.popupRowHeightCompact.dp * 5
                Row(verticalAlignment = Alignment.CenterVertically) {
                    WorkspaceTab("Tasks", !inbox, "Browse tasks") { state.inbox = false }
                    ToolWindowTooltip(hint) {
                        if (compact) {
                            IconActionButton(
                                Icons.Default.Inbox,
                                "Agent Inbox",
                                state::requestInbox,
                                selected = inbox,
                                tint = if (inbox || notifications.isNotEmpty()) colors.accent else colors.textSecondary,
                            )
                        } else {
                            WorkspaceTab(title, inbox, "Agent Inbox", select = state::requestInbox)
                        }
                    }
                }
            }
            if (switcher.backgrounds.isNotEmpty()) {
                actions.onCompareTasks?.let { compare ->
                    ToolWindowTooltip("Compare tasks") {
                        IconActionButton(Icons.AutoMirrored.Filled.CompareArrows, "Compare tasks", {
                            leave()
                            compare(switcher.active.path)
                        })
                    }
                }
            }
            actions.onActivity?.let { show ->
                ToolWindowTooltip("Agent Activity Center") {
                    IconActionButton(Icons.Default.Notifications, "Agent Activity Center", {
                        leave()
                        show()
                    })
                }
            }
            if (switcher.canStartWorktree) {
                ToolWindowTooltip("New worktree") {
                    IconActionButton(Icons.Default.ForkRight, "New worktree", {
                        leave()
                        actions.onCreateWorktree()
                    })
                }
            }
            ToolWindowTooltip("Hide tasks") {
                IconActionButton(Icons.Default.Close, "Hide tasks", close)
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.sm.dp)
                .padding(bottom = Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            TaskSearchField(
                query,
                { if (inbox) state.inboxSearch = it else state.query = it },
                if (inbox) "Search inbox" else "Search tasks",
                search,
                placeholder = if (inbox) "Task, request or status" else "Task, branch or path",
                inputModifier =
                    Modifier
                        .onFocusChanged { searching = it.isFocused }
                        .semantics {
                            stateDescription = cursor?.takeIf { it in targets }?.path ?: "No selection"
                        }.onPreviewKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            if (inbox && event.key == Key.Escape && !temporary) {
                                if (query.isNotEmpty()) state.inboxSearch = "" else state.inbox = false
                                return@onPreviewKeyEvent true
                            }
                            if (targets.isEmpty()) return@onPreviewKeyEvent false
                            val index = targets.indexOf(cursor)
                            when (event.key) {
                                Key.DirectionDown -> cursor = targets[(index + 1) % targets.size]
                                Key.DirectionUp -> cursor = targets[if (index <= 0) targets.lastIndex else index - 1]
                                Key.Enter, Key.NumPadEnter -> activate(cursor)
                                else -> return@onPreviewKeyEvent false
                            }
                            true
                        },
            )
            if (inbox) {
                Text(
                    "Requests, failures, reviews and new results",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                )
            } else {
                IntelliJDropdown(
                    selectedItem = filter,
                    items = ActivityFilter.entries,
                    onItemSelected = {
                        state.inspectingUnseen = null
                        state.filter = it
                    },
                    accessibleLabel = "Task activity filter",
                    itemToString = { group ->
                        val folders = if (group == ActivityFilter.ALL) matchingFolders.size else 0
                        "${group.label} (${matches.count(group::matches) + folders})"
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        InlineDivider()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list) {
            items(visible, key = { it.summary.path }) { item ->
                TaskRow(
                    item,
                    highlighted = searching && TaskKey(item.summary.path) == cursor,
                    inbox = inbox,
                    showSeen = !inbox && filter == ActivityFilter.UNSEEN && !item.summary.unseen,
                    onClick = { open(item.summary) },
                ) { target ->
                    if (target != ActivityTarget.GITHUB) inspect(item.summary) else leave()
                    state.open(item.summary.path, target)
                }
            }
            items(kept, key = { "kept:" + it.tree.path }) { item ->
                val tree = item.tree
                TaskEntry(
                    title = tree.taskName ?: tree.branch,
                    detail = tree.path,
                    status = listOf("Reopen", keptWorktreeDetail(item)).filter { it.isNotBlank() }.joinToString(" · "),
                    path = tree.path,
                    active = false,
                    highlighted = searching && cursor == TaskKey(tree.path, kept = true),
                    onClick = { activate(TaskKey(tree.path, kept = true)) },
                )
            }
            if (targets.isEmpty()) {
                item {
                    Column(Modifier.padding(Spacing.md.dp)) {
                        if (inbox) {
                            val empty = if (query.isBlank()) "You're all caught up" else "No matching updates"
                            Text(empty, color = colors.textSecondary, fontSize = 12.sp)
                            if (query.isNotBlank()) TaskLink("Clear inbox search") { state.inboxSearch = "" }
                            TaskLink("View all tasks") { state.reset() }
                        } else {
                            Text("No matching tasks", color = colors.textSecondary, fontSize = 12.sp)
                            TaskLink("Clear search and filters") { state.reset() }
                        }
                    }
                }
            }
        }
        if (!temporary && (actions.onProjects != null || actions.onUsage != null)) {
            InlineDivider()
            Row(
                Modifier.fillMaxWidth().padding(Spacing.sm.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                actions.onProjects?.let { TaskLink("Projects", it) }
                actions.onParallelAgents?.let { TaskLink("Parallel runs", it) }
                actions.onUsage?.let { TaskLink("All costs", it) }
            }
        }
    }
}

@Composable
internal fun TaskSearchField(
    query: String,
    update: (String) -> Unit,
    label: String,
    search: FocusRequester = remember { FocusRequester() },
    inputModifier: Modifier = Modifier,
    placeholder: String = "Task, branch or path",
    clearLabel: String = "Clear task search",
) {
    IntelliJTextField(
        query,
        update,
        placeholder = placeholder,
        modifier = Modifier.fillMaxWidth(),
        trailingContent = {
            if (query.isNotEmpty()) {
                IconActionButton(Icons.Default.Close, clearLabel, {
                    update("")
                    search.requestFocus()
                })
            }
        },
        inputModifier = Modifier.focusRequester(search).semantics { contentDescription = label }.then(inputModifier),
    )
}

@Composable
private fun TaskRow(
    item: SessionActivity,
    highlighted: Boolean,
    showSeen: Boolean,
    inbox: Boolean,
    onClick: () -> Unit,
    navigate: (ActivityTarget) -> Unit,
) {
    val row = item.summary
    val title = row.taskName ?: row.title ?: agentSessionTabLabel(row)
    val branch = row.branch?.takeUnless { it == title } ?: row.path
    val context =
        listOfNotNull(
            "Main".takeIf { row.checkout == AgentCheckout.MAIN && title != "Main" && !branch.equals("main", true) },
            branch,
            "${row.queuedCount} queued".takeIf { row.queuedCount > 0 },
        )
    TaskEntry(
        title = title,
        detail = context.joinToString(" · "),
        preview = row.activitySummary.takeIf { inbox },
        status = item.statusText(),
        path = row.path,
        active = row.active,
        highlighted = highlighted,
        onClick = onClick,
        unseen = row.unseen,
        showSeen = showSeen,
        statusColor = item.statusColor(),
    ) {
        if (inbox) {
            TaskLink(item.inboxAction()) { navigate(item.primaryTarget()) }
        }
        if (row.pendingFiles > 0 && (!inbox || item.primaryTarget() != ActivityTarget.REVIEW)) {
            TaskLink("${row.pendingFiles} pending") { navigate(ActivityTarget.REVIEW) }
        }
        if (row.failedCheck && (!inbox || item.primaryTarget() != ActivityTarget.CHECKS)) {
            TaskLink("Checks") { navigate(ActivityTarget.CHECKS) }
        }
        row.pullLabel?.takeUnless { inbox && item.primaryTarget() == ActivityTarget.GITHUB }?.let { label ->
            val link =
                if (item.primaryTarget() ==
                    ActivityTarget.GITHUB
                ) {
                    "GitHub ${label.substringBefore(" · ")}"
                } else {
                    label
                }
            TaskLink(link) { navigate(ActivityTarget.GITHUB) }
        }
    }
}

@Composable
private fun TaskEntry(
    title: String,
    detail: String,
    status: String,
    path: String,
    active: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
    unseen: Boolean = false,
    showSeen: Boolean = false,
    preview: String? = null,
    statusColor: Color = LocalIntelliJColors.current.textSecondary,
    links: @Composable () -> Unit = {},
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background =
        when {
            active -> colors.treeSelectionBackground
            hovered || highlighted -> colors.treeHoverBackground
            else -> colors.surface
        }
    Column(
        Modifier
            .fillMaxWidth()
            .background(background)
            .drawBehind {
                if (active) {
                    val stroke = Dimensions.activeRule.dp.toPx()
                    drawLine(colors.accent, Offset.Zero, Offset(0f, size.height), stroke * 2)
                }
            }.agentFocusRing(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
            .hoverable(interaction)
            .semantics {
                contentDescription = "Task $path"
                selected = active
                stateDescription = status
            }.clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.md.dp, vertical = Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                Modifier.weight(1f),
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (unseen) Text("Unseen", color = colors.accent, fontSize = 11.sp)
            if (showSeen) Text("Seen", color = colors.textSecondary, fontSize = 11.sp)
        }
        Text(detail, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (!preview.isNullOrBlank()) {
            Text(preview, color = colors.textPrimary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                modifier = Modifier.heightIn(min = Dimensions.popupRowHeightCompact.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(statusColor)
                Text(status, color = colors.textPrimary, fontSize = 11.sp)
            }
            links()
        }
    }
    InlineDivider()
}

@Composable
internal fun TaskLink(
    label: String,
    onClick: () -> Unit,
) {
    Text(
        label,
        color = LocalIntelliJColors.current.textLink,
        fontSize = 11.sp,
        modifier =
            Modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = Spacing.xs.dp),
    )
}
