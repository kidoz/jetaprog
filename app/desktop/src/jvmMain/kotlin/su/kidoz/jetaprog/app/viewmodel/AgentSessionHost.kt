package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.AgentCheckoutState
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.common.Disposable

/**
 * One open linked Git worktree session hosted alongside the main checkout.
 *
 * @property tree Git worktree metadata (path and branch).
 * @property session Live [AgentSessionViewModel] editing [tree].
 */
public data class AgentWorktreeSession(
    val tree: AgentWorktree,
    val session: AgentSessionViewModel,
)

/**
 * The main agent session and any number of open worktree sessions.
 *
 * All open sessions stay alive so turns in hidden checkouts can keep running. The surface shows [active].
 *
 * @param main The session for the project the user opened.
 * @param loadCheckouts Loads and validates saved checkouts without creating new ones.
 * @param saveCheckouts Persists tab changes for this project.
 * @param onWorktreeClosed Optional cleanup hook invoked when a worktree session is closed or shut down.
 * @param openWorktree Builds the session that edits [AgentWorktree.path].
 */
public class AgentSessionHost(
    public val main: AgentSessionViewModel,
    private val loadCheckouts: suspend () -> Result<AgentCheckoutState?> = { Result.success(null) },
    private val saveCheckouts: suspend (AgentCheckoutState) -> Unit = {},
    private val onWorktreeClosed: (String) -> Unit = {},
    private val openWorktree: (AgentWorktree) -> AgentSessionViewModel,
) : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val saveMutex = Mutex()
    private var restoreJob: Deferred<Unit>? = null
    private var revision = 0L
    private var changed = false
    private var closed = false
    private val worktreeEntries = mutableListOf<AgentWorktreeSession>()
    private val worktreesFlow = MutableStateFlow<List<AgentWorktreeSession>>(emptyList())
    private val worktreeFlow = MutableStateFlow<AgentSessionViewModel?>(null)
    private val linkedWorktreeFlow = MutableStateFlow<AgentWorktree?>(null)
    private val activeFlow = MutableStateFlow(main)
    private val restoringFlow = MutableStateFlow(true)

    /** Prevents the agent surface from connecting the wrong checkout during restoration. */
    public val restoring: StateFlow<Boolean> = restoringFlow.asStateFlow()

    /** All open linked worktree sessions, in creation/restoration order. */
    public val worktrees: StateFlow<List<AgentWorktreeSession>> = worktreesFlow.asStateFlow()

    /** The first linked session, after creation or restoration. */
    public val worktree: StateFlow<AgentSessionViewModel?> = worktreeFlow.asStateFlow()

    /** The first linked Git worktree metadata (path and branch), once attached or restored. */
    public val linkedWorktree: StateFlow<AgentWorktree?> = linkedWorktreeFlow.asStateFlow()

    /** The session the agent surface should show. */
    public val active: StateFlow<AgentSessionViewModel> = activeFlow.asStateFlow()

    /** Reopens validated tabs once, without replaying prompts or creating a new worktree. */
    public suspend fun restore() {
        if (closed) return
        val job =
            restoreJob ?: scope
                .async {
                    try {
                        val startedAt = revision
                        main.awaitInitialization()
                        val result = loadCheckouts()
                        if (closed || startedAt != revision) return@async
                        val saved =
                            result.getOrElse {
                                main.reportCheckoutRestoreFailure(
                                    it.message ?: "Saved worktree could not be restored. Main checkout is open.",
                                )
                                return@async
                            } ?: return@async
                        val restoredTrees = saved.allWorktrees()
                        if (restoredTrees.isEmpty()) return@async
                        val opened = mutableListOf<AgentWorktreeSession>()
                        for (restoredTree in restoredTrees) {
                            val session = openWorktree(restoredTree)
                            opened += AgentWorktreeSession(restoredTree, session)
                        }
                        for (entry in opened) {
                            entry.session.awaitInitialization()
                        }
                        if (closed || startedAt != revision) {
                            opened.forEach {
                                it.session.dispose()
                                onWorktreeClosed(it.tree.path)
                            }
                            return@async
                        }
                        worktreeEntries.clear()
                        worktreeEntries.addAll(opened)
                        publishWorktrees()
                        val activePath = saved.resolvedActiveWorktreePath()
                        if (activePath != null) {
                            worktreeEntries.firstOrNull { it.tree.path == activePath }?.let { show(it.session) }
                        }
                    } finally {
                        restoringFlow.value = false
                    }
                }.also { restoreJob = it }
        job.await()
    }

    /**
     * Opens [tree] as the visible session.
     *
     * If a session for [tree.path] is already open, switches to it; otherwise creates and attaches a new session.
     */
    public fun attach(tree: AgentWorktree) {
        if (closed) return
        revision++
        val existing = worktreeEntries.firstOrNull { it.tree.path == tree.path }
        val entry =
            existing ?: AgentWorktreeSession(tree, openWorktree(tree)).also {
                worktreeEntries += it
                publishWorktrees()
            }
        show(entry.session)
        persistTabs()
    }

    /** Shows the main checkout without stopping any worktree sessions. */
    public fun showMain() {
        if (closed) return
        revision++
        show(main)
        persistTabs()
    }

    /** Shows the first open worktree session, when one is open. */
    public fun showWorktree() {
        worktreeEntries.firstOrNull()?.let { showWorktree(it.tree.path) }
    }

    /** Shows the open worktree session at [path], when present. */
    public fun showWorktree(path: String) {
        if (closed) return
        worktreeEntries.firstOrNull { it.tree.path == path }?.let {
            revision++
            show(it.session)
            persistTabs()
        }
    }

    /**
     * Shows the next or the previous open session in tab order, Main first and then each
     * worktree, wrapping around at both ends. Nothing changes while only [main] is open.
     *
     * @param forward True for the next session, false for the previous one.
     */
    public fun cycleActive(forward: Boolean) {
        if (closed) return
        val sessions = listOf(main) + worktreeEntries.map { it.session }
        if (sessions.size < 2) return
        val current = sessions.indexOfFirst { it === activeFlow.value }.coerceAtLeast(0)
        val target = sessions[Math.floorMod(current + if (forward) 1 else -1, sessions.size)]
        if (target === main) showMain() else showWorktree(worktreeEntries.first { it.session === target }.tree.path)
    }

    /**
     * Shows the session that edits [path], and opens its Review panel when [openReview] is set.
     * A path that no open session edits changes nothing.
     *
     * @param path The checkout of the session to show: the project path for Main, or a worktree's path.
     * @param openReview True to also show the changes of that session that wait for review.
     */
    public fun reveal(
        path: String,
        openReview: Boolean = false,
    ) {
        if (closed) return
        val session = sessionAt(path) ?: return
        if (session === main) showMain() else showWorktree(path)
        if (openReview) session.dispatch(AgentIntent.ShowReview)
    }

    /** Shuts down and removes the worktree session at [path], returning to [main] if it was active. */
    public suspend fun closeWorktree(path: String) {
        if (closed) return
        val index = worktreeEntries.indexOfFirst { it.tree.path == path }
        if (index < 0) return
        revision++
        val entry = worktreeEntries.removeAt(index)
        publishWorktrees()
        if (activeFlow.value === entry.session) {
            show(main)
        }
        persistTabs()
        try {
            entry.session.shutdown()
        } finally {
            onWorktreeClosed(entry.tree.path)
        }
    }

    /** Saves all open checkouts' active conversations before project shutdown completes. */
    public suspend fun shutdown() {
        if (closed) return
        closed = true
        val snapshot = checkoutState()
        val entries = worktreeEntries.toList()
        worktreeEntries.clear()
        scope.cancel()
        try {
            if (changed) withContext(NonCancellable) { saveMutex.withLock { saveCheckouts(snapshot) } }
        } finally {
            try {
                for (entry in entries) {
                    try {
                        entry.session.shutdown()
                    } finally {
                        onWorktreeClosed(entry.tree.path)
                    }
                }
            } finally {
                main.shutdown()
            }
        }
    }

    override fun dispose() {
        closed = true
        val entries = worktreeEntries.toList()
        worktreeEntries.clear()
        scope.cancel()
        for (entry in entries) {
            try {
                entry.session.dispose()
            } finally {
                onWorktreeClosed(entry.tree.path)
            }
        }
        main.dispose()
    }

    /** The open session that edits [path]: Main for the project path, otherwise the worktree at that path. */
    private fun sessionAt(path: String): AgentSessionViewModel? =
        if (path == main.state.value.workspacePath) {
            main
        } else {
            worktreeEntries.firstOrNull { it.tree.path == path }?.session
        }

    private fun publishWorktrees() {
        val snapshot = worktreeEntries.toList()
        worktreesFlow.value = snapshot
        val first = snapshot.firstOrNull()
        worktreeFlow.value = first?.session
        linkedWorktreeFlow.value = first?.tree
    }

    private fun checkoutState(): AgentCheckoutState {
        val trees = worktreeEntries.map { it.tree }
        val activeEntry = worktreeEntries.firstOrNull { it.session === activeFlow.value }
        return AgentCheckoutState(
            worktree = trees.firstOrNull(),
            worktreeActive = activeEntry != null && activeEntry.tree.path == trees.firstOrNull()?.path,
            worktrees = trees,
            activeWorktreePath = activeEntry?.tree?.path,
        )
    }

    private fun persistTabs() {
        changed = true
        scope.launch { saveMutex.withLock { saveCheckouts(checkoutState()) } }
    }

    private fun show(target: AgentSessionViewModel) {
        val current = activeFlow.value
        if (current !== target && current.state.value.docked != target.state.value.docked) {
            val intent =
                if (current.state.value.docked) {
                    AgentIntent.DockToToolWindow
                } else {
                    AgentIntent.ExpandToPerspective
                }
            target.dispatch(intent)
        }
        activeFlow.value = target
    }
}
