package su.kidoz.jetaprog.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.JumpHistory
import su.kidoz.jetaprog.app.JumpItem
import su.kidoz.jetaprog.app.JumpKind
import su.kidoz.jetaprog.app.JumpTarget
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ProjectWindows
import su.kidoz.jetaprog.app.SplitTool
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.command.CommandCatalog
import su.kidoz.jetaprog.app.fileJump
import su.kidoz.jetaprog.app.jumpKey
import su.kidoz.jetaprog.app.jumpTerms
import su.kidoz.jetaprog.app.matchScore
import su.kidoz.jetaprog.app.navigation.searchableExtensions
import su.kidoz.jetaprog.app.rankJumps
import su.kidoz.jetaprog.app.ui.agent.SessionGroup
import su.kidoz.jetaprog.app.ui.agent.checkoutSummary
import su.kidoz.jetaprog.app.ui.agent.failedChecks
import su.kidoz.jetaprog.app.ui.agent.group
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.app.ui.panels.BottomTab
import su.kidoz.jetaprog.app.ui.restoredSidebar
import java.io.File

/** Workspace rows and their actions for the current Search Everywhere invocation. */
public class WorkspaceMatches internal constructor(
    internal val rows: List<JumpItem>,
    internal val history: JumpHistory,
    internal val loading: Boolean = false,
    internal val more: Boolean = false,
    internal val toggle: (JumpTarget) -> Unit,
    internal val select: (JumpTarget) -> Unit,
)

@Composable
internal fun workspaceMatches(
    window: ProjectWindows.ProjectWindow,
    session: ProjectSession,
    state: NavigationState,
    scope: CoroutineScope,
): WorkspaceMatches? {
    if (!state.isSearchPopupVisible || state.searchMode !in listOf(SearchMode.ALL, SearchMode.WORKSPACE)) return null
    val recovery by session.recovery.collectAsState()
    val history = recovery.jumps
    val welcome by window.app.welcomeViewModel.state
        .collectAsState()
    val items = mutableListOf<JumpItem>()
    val peers = window.workspaceWindows.sortedBy { it !== window }
    val workspace = state.searchMode == SearchMode.WORKSPACE
    val pages = mutableListOf<FilePage>()
    for (peer in peers) {
        key(peer) {
            val current by peer.app.session.collectAsState()
            current?.let { project ->
                key(project) {
                    items += sessionItems(project, history, workspace)
                    if ((workspace || project !== session) && state.searchQuery.isNotBlank()) {
                        val page = projectFiles(project, state.searchQuery, state.resultsLimit)
                        items += page.rows
                        pages += page
                    }
                }
            }
        }
    }
    for (project in welcome.recents.filter { it.available }) {
        items += JumpItem(JumpTarget(project.path, JumpKind.PROJECT), project.name, project.path, "Recent")
    }
    val ranked = remember(items, history, state.searchQuery) { rankJumps(items, state.searchQuery, history) }
    return WorkspaceMatches(
        rows = if (state.searchMode == SearchMode.ALL) ranked.take(6) else ranked,
        history = history,
        loading = pages.any { it.loading },
        more = workspace && pages.any { it.more },
        toggle = { target -> session.recovery.update { it.copy(jumps = it.jumps.toggle(target)) } },
        select = { target ->
            session.recovery.update { it.copy(jumps = it.jumps.visit(target)) }
            scope.launch {
                session.navigationViewModel.processIntent(NavigationIntent.HideSearchPopup)
                window.jumpTo(target)
            }
        },
    )
}

// A project can close while another window is searching. Keep failures isolated to that source.
private suspend fun fileResults(read: suspend () -> List<JumpItem>): List<JumpItem> =
    try {
        withContext(Dispatchers.IO) { read() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }

private data class FilePage(
    val rows: List<JumpItem> = emptyList(),
    val loading: Boolean = true,
    val more: Boolean = false,
)

@Composable
private fun projectFiles(
    project: ProjectSession,
    query: String,
    limit: Int,
): FilePage =
    key(project, query) {
        val page by produceState(FilePage(), limit) {
            value = value.copy(loading = true)
            if (value.rows.isEmpty()) delay(120)
            val hits = fileResults { matchingFiles(project, query, limit) }
            value = FilePage(hits.take(limit), loading = false, more = hits.size > limit)
        }
        page
    }

/** Reuse the watched file inventory and the same extension policy as Go to File. */
private suspend fun matchingFiles(
    project: ProjectSession,
    query: String,
    limit: Int,
): List<JumpItem> {
    val root = project.projectPath
    val extensions = searchableExtensions()
    val terms = query.jumpTerms()
    val context = currentCoroutineContext()
    // Keep at most one page per score, even when a short query matches the entire repository.
    val matches = sortedMapOf<Int, MutableList<JumpItem>>()
    for (entry in project.searchIndex.files()) {
        context.ensureActive()
        if (entry.isHidden || entry.name.substringAfterLast('.', "").lowercase() !in extensions) continue
        val name = entry.name.lowercase()
        if (terms.none { CommandCatalog.isSubsequence(name, it) }) continue
        val item = fileJump(root, entry.path)
        val score = item.matchScore(terms) ?: continue
        val bucket = matches.getOrPut(score) { mutableListOf() }
        if (bucket.size <= limit) bucket += item
    }
    return matches.values
        .asSequence()
        .flatten()
        .take(limit + 1)
        .toList()
}

@Composable
private fun sessionItems(
    session: ProjectSession,
    history: JumpHistory,
    workspace: Boolean,
): List<JumpItem> {
    val root = session.projectPath
    val items = mutableListOf<JumpItem>()
    val editor by session.editorViewModel.state.collectAsState()
    val recovery by session.recovery.collectAsState()
    val panels by session.panelLayout.collectAsState()
    val terminal =
        session.currentTerminal
            ?.state
            ?.collectAsState()
            ?.value
    val files by produceState(emptyList<JumpItem>(), session, history) {
        value =
            fileResults {
                val stored =
                    (history.favorites + history.recent).filter {
                        it.project == root &&
                            it.kind == JumpKind.FILE
                    }
                val recent = session.navigationService.getRecentFiles().map { it.filePath }
                (stored.map { it.key } + recent).distinct().filter { File(it).isFile }.map {
                    fileJump(root, it, status = if (it in recent) "Recent" else "")
                }
            }
    }
    items += JumpItem(JumpTarget(root, JumpKind.PROJECT), File(root).name, root, "Open")
    for (tab in editor.tabs) {
        items += fileJump(root, tab.jumpKey(), tab.name, if (tab.isDirty) "Modified" else "Open")
    }
    items += agentItems(session, workspace)
    if (terminal != null) {
        for (tab in terminal.tabs) {
            val status =
                when {
                    tab.restored && tab.persistentId != null -> "Reconnect"
                    tab.restored -> "Restored"
                    tab.isRunning -> tab.runningProgram ?: "Running"
                    else -> "Exited"
                }
            items +=
                JumpItem(
                    JumpTarget(root, JumpKind.TERMINAL, tab.navigationId),
                    tab.displayName,
                    tab.reportedDirectory ?: tab.workingDirectory,
                    status,
                    active = tab.isRunning,
                )
        }
    } else {
        recovery.terminals.tabs.forEachIndexed { index, tab ->
            items +=
                JumpItem(
                    JumpTarget(root, JumpKind.TERMINAL, tab.navigationId),
                    tab.label ?: "Terminal ${index + 1}",
                    tab.directory,
                    if (tab.persistentId == null) "Restored" else "Reconnect",
                )
        }
    }
    val tools =
        recovery.split.panes
            ?.tools
            .orEmpty()
    for (tool in tools) {
        if (tool == SplitTool.AGENT) continue
        if (tool == SplitTool.TERMINAL && (terminal?.tabs ?: recovery.terminals.tabs).isNotEmpty()) continue
        items += JumpItem(JumpTarget(root, JumpKind.PANE, tool.name), tool.label, status = "Split")
    }
    panels.restoredSidebar()?.takeUnless { it == ActivityBarItem.AGENT }?.let {
        items += JumpItem(JumpTarget(root, JumpKind.SIDEBAR, it.name), it.label, status = "Open")
    }
    items += taskItems(session)
    val bottom = BottomTab.entries.firstOrNull { it.name == panels.activeBottomPanel }
    bottom?.takeUnless { it == BottomTab.TERMINAL && !terminal?.tabs.isNullOrEmpty() }?.let {
        items +=
            JumpItem(
                JumpTarget(root, JumpKind.PANEL, it.name),
                it.name.lowercase().replaceFirstChar(Char::uppercase),
                status = "Open",
            )
    }
    items += files
    return items
}

@Composable
private fun taskItems(session: ProjectSession): List<JumpItem> {
    val build by session.gradle.state.collectAsState()
    val config by session.configurationViewModel.state.collectAsState()
    val debugger by session.debugger.current.collectAsState()
    val debug = debugger?.state?.collectAsState()?.value
    val root = session.projectPath
    return buildList {
        if (build.isRunning) {
            add(
                JumpItem(
                    JumpTarget(root, JumpKind.PANEL, BottomTab.BUILD.name),
                    build.runningTask ?: "Build",
                    "Gradle",
                    "Running",
                    active = true,
                ),
            )
        }
        if (debug?.hasSession == true) {
            add(
                JumpItem(
                    JumpTarget(root, JumpKind.PANEL, BottomTab.DEBUGGER.name),
                    "Debugger",
                    status =
                        debug.status.name
                            .lowercase()
                            .replaceFirstChar(Char::uppercase),
                    active = true,
                ),
            )
        }
        val running = config.runningConfigurationId?.takeIf { config.isRunning }
        for (id in (config.runningServers + listOfNotNull(running)).distinct()) {
            val name =
                config.configurations.find { it.id == id }?.name
                    ?: config.editorTarget?.takeIf { it.id == id }?.name ?: id.value
            add(JumpItem(JumpTarget(root, JumpKind.RUN, id.value), name, "Run console", "Running", active = true))
        }
    }
}

@Composable
private fun agentItems(
    session: ProjectSession,
    workspace: Boolean,
): List<JumpItem> {
    val host = session.agentSessionHost
    val trees by host.worktrees.collectAsState()
    val kept by host.keptWorktrees.collectAsState()
    val git by session.gitViewModel.state.collectAsState()
    val restoring by host.restoring.collectAsState()
    val listKept = workspace && !restoring && git.repositoryChecked && git.isRepository
    LaunchedEffect(host, listKept) {
        if (listKept) host.refreshKept()
    }
    val items = mutableListOf<JumpItem>()
    val root = session.projectPath
    for (owner in listOf(host.main) + trees.map { it.session }) {
        key(owner) {
            val state by owner.state.collectAsState()
            val tree = trees.firstOrNull { it.session === owner }?.tree
            val summary =
                remember(state, tree, git.branch) {
                    checkoutSummary(
                        if (tree == null) AgentCheckout.MAIN else AgentCheckout.WORKTREE,
                        state,
                        owner === host.active.value,
                        tree?.branch ?: git.branch,
                        tree?.taskName,
                    ).copy(failedCheck = state.failedChecks().isNotEmpty())
                }
            val group = summary.group()
            val title = summary.title ?: tree?.taskName ?: if (tree == null) "Main agent" else tree.branch
            items +=
                JumpItem(
                    JumpTarget(root, if (tree == null) JumpKind.AGENT else JumpKind.WORKTREE, summary.path),
                    title,
                    listOfNotNull(
                        tree?.taskName,
                        summary.branch,
                    ).distinct().filterNot { it == title }.joinToString(" · "),
                    if (group == SessionGroup.OTHER) summary.statusLabel else group.label,
                    summary.isRunning,
                    group in listOf(SessionGroup.DECISION, SessionGroup.FAILED, SessionGroup.CHECK),
                )
        }
    }
    for (entry in kept) {
        val tree = entry.tree
        items +=
            JumpItem(
                JumpTarget(root, JumpKind.WORKTREE, tree.path),
                tree.taskName ?: tree.branch,
                tree.branch,
                "Kept",
            )
    }
    return items
}
