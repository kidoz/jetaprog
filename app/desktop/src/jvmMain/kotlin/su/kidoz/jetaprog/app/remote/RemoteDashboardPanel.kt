package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.JumpTarget
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class DashboardActions(
    val dispatch: (DashboardIntent) -> Unit,
    val dismiss: () -> Unit,
    val workspaces: (SshEndpoint?) -> Unit,
    val environment: ((SavedWorkspace) -> Unit)? = null,
    val pending: (SshEndpoint) -> Unit = {},
    val browse: ((SshEndpoint) -> Unit)? = null,
    val terminal: (SavedWorkspace, AgentTerminal) -> Unit = { _, _ -> },
    val agent: (SavedWorkspace, ChatIntent) -> Unit,
)

@Composable
internal fun RemoteDashboard(
    window: ProjectWindow,
    onOpen: (String) -> Unit,
    onDismiss: () -> Unit,
    onPending: (SshEndpoint) -> Unit,
    onBrowse: (SshEndpoint) -> Unit,
    onWorkspaces: (SshEndpoint?) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val model =
        remember(window) {
            DashboardModel(window.app.remoteCopies, scope, window::launchBatch, window.taskJournal, { paths ->
                window.workspaceWindows.any { owner ->
                    val project = owner.app.session.value ?: return@any false
                    val chat =
                        project.currentRemoteChat.value
                            ?.state
                            ?.value
                    project.projectPath in paths && (
                        chat?.task?.active == true ||
                            (chat != null && chat.status !in setOf(ChatStatus.READY, ChatStatus.OFFLINE)) ||
                            project.currentTerminal
                                ?.state
                                ?.value
                                ?.agentTerminals()
                                ?.isNotEmpty() == true
                    )
                }
            }, window.mergeVerifier(), IntegrationPulls(window.app.processExecutor), window.integrationMonitor, onOpen)
        }
    val current =
        window.app.session.value
            ?.projectPath
    LaunchedEffect(model) { model.load(current) }
    val state by model.state.collectAsState()
    val archive by window.taskJournal.state.collectAsState()
    var environment by remember { mutableStateOf<SavedWorkspace?>(null) }
    val agents = mutableMapOf<String, RemoteChatState?>()
    val terminals = mutableMapOf<String, List<AgentTerminal>>()
    for (owner in window.workspaceWindows) {
        key(owner) {
            val session =
                owner.app.session
                    .collectAsState()
                    .value
            if (session != null) {
                val chat by session.currentRemoteChat.collectAsState()
                agents[session.projectPath] = chat?.state?.collectAsState()?.value
                val terminal by session.activeTerminal.collectAsState()
                terminals[session.projectPath] =
                    remember(terminal) {
                        terminal?.state?.map { it.agentTerminals() }?.distinctUntilChanged()
                    }?.collectAsState(emptyList())?.value.orEmpty()
                val board = state.coordination
                if ((board?.list != null || state.history != null) && chat == null) {
                    val copy = state.workspaces.singleOrNull { it.path == session.projectPath }
                    val listed =
                        board?.list?.entries?.any { board.source.checkout(it.path) == copy?.checkout() } == true
                    val recorded = state.history != null && archive.records.any { it.target == copy?.target }
                    if (copy != null && (listed || recorded)) {
                        // Load the local resume reference only. Connecting still requires an explicit action.
                        LaunchedEffect(session, copy.target) { session.remoteChat(copy.target) }
                    }
                }
            }
        }
    }
    val selected = environment
    if (selected != null && selected.path in agents) {
        val owner =
            window.workspaceWindows.find {
                it.app.session.value
                    ?.projectPath == selected.path
            }
        val project = owner?.app?.session?.value
        if (owner != null && project != null && project.projectPath == selected.path) {
            key(project) {
                RemoteEnvironment(owner, project, selected.target, { environment = null }, onDismiss, onWorkspaces)
            }
            return
        }
    }
    val actions =
        DashboardActions(
            model::dispatch,
            onDismiss,
            onWorkspaces,
            { environment = it },
            onPending,
            onBrowse,
            terminal = { item, tab ->
                val owner =
                    window.workspaceWindows.find {
                        it.app.session.value
                            ?.projectPath == item.path
                    }
                val live =
                    owner
                        ?.app
                        ?.session
                        ?.value
                        ?.currentTerminal
                        ?.state
                        ?.value
                        ?.agentTerminals()
                if (owner != null && live?.contains(tab) == true) {
                    onDismiss()
                    owner.focus()
                    owner.jumps.trySend(JumpTarget(item.path, JumpKind.TERMINAL, tab.navigationId))
                }
            },
        ) { item, intent ->
            val owner =
                window.workspaceWindows.find {
                    it.app.session.value
                        ?.projectPath == item.path
                }
            val session = owner?.app?.session?.value
            if (owner != null && session != null && session.projectPath == item.path) {
                val chat = session.remoteChat(item.target)
                if (intent is ChatIntent.Show || intent == ChatIntent.Resume) {
                    chat.dispatch(ChatIntent.Show(true))
                    onDismiss()
                    owner.focus()
                    owner.jumps.trySend(JumpTarget(item.path, JumpKind.SIDEBAR, ActivityBarItem.AGENT.name))
                }
                if (intent !is ChatIntent.Show) chat.dispatch(intent)
            }
        }
    RemoteDashboardPanel(state.copy(archive = archive), current, agents, actions, terminals)
}

private val dateFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss").withZone(ZoneId.systemDefault())

private fun Long.timestamp(): String = dateFormat.format(Instant.ofEpochMilli(this))

private fun SyncSummary.description(): String {
    val differences =
        buildList {
            if (incoming > 0) add("$incoming incoming")
            if (outgoing > 0) add("$outgoing outgoing")
            if (conflicts > 0) add("$conflicts conflicting")
            if (missing > 0) add("$missing missing")
            if (isEmpty()) add("No differences")
            if (skipped > 0) add("$skipped skipped")
        }
    return "Last review · ${checkedAt.timestamp()} · ${differences.joinToString(" · ")}"
}

@Composable
internal fun RemoteDashboardPanel(
    state: DashboardState,
    current: String?,
    agents: Map<String, RemoteChatState?>,
    actions: DashboardActions,
    terminals: Map<String, List<AgentTerminal>> = emptyMap(),
) {
    val sessions = DashboardSessions(agents, terminals)
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val visible = state.visible
    val counts = state.workspaces.groupBy { it.checkout() }.mapValues { sessions.agentCount(it.value) }
    DialogOverlay(true, { if (state.guide?.writing != true && state.pull?.writing != true) actions.dismiss() }) {
        DialogContainer(
            Modifier.width(Dimensions.dialogSettingsWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            state.archive.error?.let { Text(it, color = colors.warning) }
            if (state.pull != null) {
                IntegrationPullPanel(state, actions)
                return@DialogContainer
            }
            if (state.guide != null) {
                GuidedMergePanel(state.guide, actions, state.integrations)
                return@DialogContainer
            }
            if (state.integrations) {
                IntegrationHistoryPanel(state, actions)
                return@DialogContainer
            }
            if (state.comparison != null) {
                TaskComparisonPanel(state, state.comparison, actions)
                return@DialogContainer
            }
            if (state.history != null && state.coordination == null) {
                TaskHistoryPanel(state, sessions, actions)
                return@DialogContainer
            }
            if (state.coordination != null) {
                CoordinationPanel(state.coordination, state, sessions, actions)
                return@DialogContainer
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                Text(
                    "Remote Dashboard",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                IntelliJButton("Task history", { actions.dispatch(JournalIntent.History(TaskFilters())) })
                IntelliJButton("Workspaces…", { actions.workspaces(null) })
                IntelliJButton("Close", actions.dismiss)
            }
            if (state.workspaces.isNotEmpty()) {
                DashboardSummary(state, sessions, counts)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                    IntelliJTextField(
                        state.query,
                        { actions.dispatch(DashboardIntent.Search(it)) },
                        Modifier.weight(1f),
                        placeholder = "Filter by host or folder",
                        inputModifier = Modifier.semantics { contentDescription = "Filter by host or folder" },
                    )
                    IntelliJButton(
                        if (state.query.isBlank()) "Check all" else "Check filtered",
                        { actions.dispatch(DashboardIntent.CheckAll) },
                        enabled = !state.checking && visible.isNotEmpty(),
                    )
                }
                Text(
                    "SSH checks verify folder access. Compare files to refresh the last review.",
                    Modifier.padding(vertical = Spacing.sm.dp),
                    color = colors.textSecondary,
                )
            }
            state.error?.let { Text(it, color = colors.error) }
            when {
                state.loading -> {
                    Text("Loading saved workspaces…", color = colors.textSecondary)
                }

                state.workspaces.isEmpty() -> {
                    Text("Download a working copy to add a workspace here.", color = colors.textSecondary)
                }

                visible.isEmpty() -> {
                    Text("No matching workspaces", color = colors.textSecondary)
                }

                else -> {
                    LazyColumn(Modifier.weight(1f, fill = false)) {
                        items(visible, key = { it.path }) { item ->
                            HorizontalDivider(color = colors.border)
                            DashboardRow(
                                item,
                                state.checks[item.target],
                                state.selected == item.target || visible.size == 1,
                                current,
                                agents,
                                actions,
                                counts.getValue(item.checkout()),
                                terminals[item.path].orEmpty().size,
                                state.watches.filterValues { it.active && it.report.checkout.path == item.path },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardSummary(
    state: DashboardState,
    sessions: DashboardSessions,
    counts: Map<SshEndpoint, Int>,
) {
    val agents = sessions.chats
    val open = state.workspaces.filter { it.path in agents }
    val active = sessions.agentCount(open)
    val attention =
        state.workspaces.count {
            !it.available || it.pending > 0 || state.checks[it.target]?.failure != null ||
                agents[it.path]?.approval != null || counts.getValue(it.checkout()) > 1 ||
                (it.summary?.conflicts ?: 0) > 0 || (it.summary?.missing ?: 0) > 0
        }
    val colors = LocalIntelliJColors.current
    FlowRow(Modifier.padding(vertical = Spacing.sm.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
        Text("${state.workspaces.size} saved", color = colors.textPrimary)
        Text("${open.size} open", color = colors.textPrimary)
        Text(
            if (active == 1) "1 active agent" else "$active active agents",
            color = if (active > 0) colors.success else colors.textSecondary,
        )
        if (attention > 0) {
            Text(if (attention == 1) "1 needs attention" else "$attention need attention", color = colors.warning)
        }
    }
}

@Composable
private fun DashboardRow(
    item: SavedWorkspace,
    check: ConnectionCheck?,
    selected: Boolean,
    current: String?,
    agents: Map<String, RemoteChatState?>,
    actions: DashboardActions,
    agentCount: Int,
    cliCount: Int,
    watches: Map<String, PullWatch>,
) {
    val colors = LocalIntelliJColors.current
    val open = item.path in agents
    val agent = agents[item.path]
    val position =
        when {
            !item.available -> "Local copy missing"
            current == item.path -> "Current"
            open -> "Open"
            else -> "Closed"
        }
    val background = if (selected) colors.selectionBackground else colors.toolWindowBackground
    Column(
        Modifier.fillMaxWidth().background(background).padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Column(Modifier.fillMaxWidth().clickable { actions.dispatch(DashboardIntent.Select(item.target)) }) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text(
                    item.target.label,
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(position, color = if (item.available) colors.textSecondary else colors.warning)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                HealthLabel(check)
                val label =
                    when {
                        agent?.approval != null -> "Approval needed"
                        agent == null -> "Inactive"
                        else -> agent.status.label
                    }
                Text("SSH chat · $label", color = if (agent?.approval != null) colors.warning else colors.textPrimary)
            }
            agent?.task?.let { Text("Task · ${it.phase.label} · ${it.branch}", color = colors.textPrimary) }
            if (cliCount > 0) {
                Text("Running CLI agents · $cliCount", color = colors.success)
            }
            val review = item.summary
            val warning = review != null && (review.conflicts > 0 || review.missing > 0)
            Text(
                review?.description() ?: "No file review recorded",
                color = if (warning) colors.warning else colors.textSecondary,
            )
        }
        watches.forEach { (id, watch) -> WatchBadge(watch, id, actions) }
        SharedCheckoutWarning(agentCount)
        if (selected && agentCount == 1 && agent?.canResumeOffline == true) {
            Text("Resuming would share this checkout with another agent.", color = colors.warning)
        }
        if (item.pending > 0) {
            IntelliJButton("Pending sync · ${item.pending}", { actions.pending(item.target) })
        }
        if (selected) {
            check?.failure?.let { Text(it, color = colors.error) }
            DashboardControls(item, check, open, agent, actions)
        }
    }
}

@Composable
private fun HealthLabel(check: ConnectionCheck?) {
    val colors = LocalIntelliJColors.current
    when {
        check == null -> Text("SSH · Not checked", color = colors.textSecondary)
        check.finished == null -> Text("SSH · Checking…", color = colors.textPrimary)
        check.failure != null -> Text("SSH failed · ${check.finished.timestamp()}", color = colors.error)
        else -> Text("SSH OK · ${check.elapsedMs} ms · ${check.finished.timestamp()}", color = colors.success)
    }
}

@Composable
private fun DashboardControls(
    item: SavedWorkspace,
    check: ConnectionCheck?,
    open: Boolean,
    agent: RemoteChatState?,
    actions: DashboardActions,
) {
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJButton(
            if (check?.failure == null) "Check SSH" else "Retry SSH",
            { actions.dispatch(DashboardIntent.Check(item.target)) },
            enabled = check == null || check.finished != null,
        )
        IntelliJButton("Compare files", { actions.workspaces(item.target) }, style = ButtonStyle.PRIMARY)
        actions.browse?.let { browse -> IntelliJButton("Browse files…", { browse(item.target) }) }
        IntelliJButton("Worktree agents…", { actions.dispatch(CoordinationIntent.Open(item.target)) })
        if (open) {
            actions.environment?.let { show -> IntelliJButton("Environment…", { show(item) }) }
            IntelliJButton(
                if (agent?.approval != null) "Review request" else "View agent",
                { actions.agent(item, ChatIntent.Show(true)) },
            )
            if (agent?.task?.phase == TaskPhase.QUEUED) {
                IntelliJButton("Cancel task", { actions.agent(item, ChatIntent.Stop) })
            } else if (agent?.canResumeOffline == true) {
                IntelliJButton("Resume agent", { actions.agent(item, ChatIntent.Resume) })
            }
            if (agent?.status == ChatStatus.BUSY) IntelliJButton("Stop agent", { actions.agent(item, ChatIntent.Stop) })
            if (agent?.status in listOf(ChatStatus.READY, ChatStatus.CONNECTING, ChatStatus.RECONNECTING)) {
                IntelliJButton("Disconnect", { actions.agent(item, ChatIntent.Disconnect) })
            }
        } else {
            IntelliJButton(
                "Open local copy",
                { actions.dispatch(DashboardIntent.Open(item.target)) },
                enabled = item.available,
            )
        }
    }
}
