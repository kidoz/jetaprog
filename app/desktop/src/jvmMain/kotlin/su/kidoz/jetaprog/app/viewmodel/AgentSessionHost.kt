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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.agent.AgentCheckoutState
import su.kidoz.jetaprog.app.agent.AgentWorktree
import su.kidoz.jetaprog.app.agent.WorktreeLeftovers
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.common.Disposable
import java.nio.file.Path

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
 * A worktree session whose closing waits for the user, because its worktree holds changes the
 * main checkout does not have.
 *
 * @property tree The worktree in question.
 * @property files Changed or new files the main checkout does not have.
 */
public data class WorktreeCloseQuestion(
    public val tree: AgentWorktree,
    public val files: Int,
)

/**
 * A worktree whose session closed while its folder stayed, waiting to be opened again.
 *
 * @property tree The worktree.
 * @property filesNotInMain Changed or new files the main checkout does not have; null when Git could not tell.
 */
public data class AgentKeptWorktree(
    public val tree: AgentWorktree,
    public val filesNotInMain: Int? = null,
)

/** How the folder of a worktree ended once its session closed. */
public sealed interface WorktreeClose {
    /**
     * The folder left the disk.
     *
     * @property branchKept The branch that stayed, because it holds commits the main checkout lacks.
     */
    public data class Removed(
        public val branchKept: String? = null,
    ) : WorktreeClose

    /**
     * The folder stayed.
     *
     * @property why It stayed although it was to be removed; null when staying was the intent.
     */
    public data class Kept(
        public val why: String? = null,
    ) : WorktreeClose
}

/**
 * The main agent session and any number of open worktree sessions.
 *
 * All open sessions stay alive so turns in hidden checkouts can keep running. The surface shows [active].
 *
 * @param main The session for the project the user opened.
 * @param loadCheckouts Loads and validates saved checkouts without creating new ones.
 * @param saveCheckouts Persists tab changes for this project.
 * @param stopWorkflows Stops project commands before closing the checkout.
 * @param onWorktreeClosed Optional cleanup hook invoked when a worktree session is closed or shut down.
 * @param leftoversOf Counts what a worktree holds that the main checkout lacks; null when that cannot be told.
 * @param removeWorktree Removes the folder of a worktree, and reports whether its branch left with it.
 * @param listWorktrees Lists the worktrees JetaProg created that Git can still use.
 * @param openWorktree Builds the session that edits [AgentWorktree.path].
 */
public class AgentSessionHost(
    public val main: AgentSessionViewModel,
    private val loadCheckouts: suspend () -> Result<AgentCheckoutState?> = { Result.success(null) },
    private val saveCheckouts: suspend (AgentCheckoutState) -> Unit = {},
    private val onWorktreeClosed: (String) -> Unit = {},
    private val leftoversOf: suspend (AgentWorktree) -> WorktreeLeftovers? = { null },
    private val removeWorktree: suspend (AgentWorktree) -> Result<Boolean> = { Result.success(true) },
    private val listWorktrees: suspend () -> List<AgentWorktree> = { emptyList() },
    private val stopWorkflows: suspend (String) -> Unit = {},
    private val openWorktree: (AgentWorktree) -> AgentSessionViewModel,
) : Disposable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val saveMutex = Mutex()
    private var restoreJob: Deferred<Unit>? = null
    private var revision = 0L
    private val keptNames = mutableMapOf<String, String>()
    private var keptRequest = 0L
    private var changed = false
    private var closed = false
    private val worktreeEntries = mutableListOf<AgentWorktreeSession>()
    private val worktreesFlow = MutableStateFlow<List<AgentWorktreeSession>>(emptyList())
    private val worktreeFlow = MutableStateFlow<AgentSessionViewModel?>(null)
    private val linkedWorktreeFlow = MutableStateFlow<AgentWorktree?>(null)
    private val activeFlow = MutableStateFlow(main)
    private val restoringFlow = MutableStateFlow(true)
    private val closeQuestionFlow = MutableStateFlow<WorktreeCloseQuestion?>(null)
    private val keptFlow = MutableStateFlow<List<AgentKeptWorktree>>(emptyList())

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

    /** The worktree session whose closing waits for the user, if any. */
    public val closeQuestion: StateFlow<WorktreeCloseQuestion?> = closeQuestionFlow.asStateFlow()

    /** The worktrees that can be opened again, since no session has them, with what each holds that Main lacks. */
    public val keptWorktrees: StateFlow<List<AgentKeptWorktree>> = keptFlow.asStateFlow()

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
                        keptNames.putAll(saved.keptTaskNames)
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
     * Reuses an existing tab when possible. [activate] selects the tab after setup.
     * [initialDraft] seeds only an empty new session, without starting an agent.
     */
    public fun attach(
        tree: AgentWorktree,
        activate: Boolean = true,
        initialDraft: String? = null,
    ) {
        if (closed) return
        revision++
        val existing = worktreeEntries.firstOrNull { it.tree.path == tree.path }
        val entry =
            existing ?: AgentWorktreeSession(tree, openWorktree(tree)).also {
                initialDraft?.let(it.session::seedTaskDraft)
                worktreeEntries += it
                publishWorktrees()
            }
        keptNames.remove(samePath(tree.path))
        if (activate) show(entry.session)
        persistTabs()
        scope.launch { refreshKept() }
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
        val entry = worktreeEntries.firstOrNull { it.tree.path == path } ?: return
        endSession(entry)
        refreshKept()
    }

    /** The visible Agent window owns this collector. Restoration itself only reopens saved tabs. */
    internal suspend fun observeKept(git: StateFlow<GitState>) {
        combine(restoring, git) { loading, state ->
            !loading && state.repositoryChecked && state.isRepository
        }.distinctUntilChanged().collectLatest { available ->
            if (available) {
                refreshKept()
            } else {
                keptRequest++
                keptFlow.value = emptyList()
            }
        }
    }

    /**
     * Lists the worktrees that can be opened again: those JetaProg created that no session has
     * open, each with what it holds that the main checkout lacks.
     */
    public suspend fun refreshKept() {
        if (closed) return
        // An attach or close can request another listing while Git counts files.
        val request = ++keptRequest
        val listed = listWorktrees()
        val open = worktreeEntries.map { samePath(it.tree.path) }.toSet()
        val kept =
            listed
                .filter { samePath(it.path) !in open }
                .map {
                    val tree = it.copy(taskName = keptNames[samePath(it.path)] ?: it.taskName)
                    AgentKeptWorktree(tree, leftoversOf(tree)?.files)
                }
        if (!closed && request == keptRequest) keptFlow.value = kept
    }

    /** Detaches the session of [entry] and ends it, leaving its folder as it is. */
    private suspend fun endSession(entry: AgentWorktreeSession) {
        revision++
        entry.tree.taskName?.let { keptNames[samePath(entry.tree.path)] = it }
        worktreeEntries.remove(entry)
        publishWorktrees()
        if (activeFlow.value === entry.session) {
            show(main)
        }
        persistTabs()
        try {
            stopWorkflows(entry.tree.path)
            entry.session.shutdown()
        } finally {
            onWorktreeClosed(entry.tree.path)
        }
    }

    /**
     * Closes the worktree session at [path] the safe way. A worktree that holds nothing the
     * main checkout lacks is removed with its folder at once. One that holds changes waits
     * for the user in [closeQuestion] and stays open until [answerClose] or [dismissClose].
     * When Git cannot tell, the session closes and the folder stays.
     *
     * @return How the folder ended, or null while the user still has to answer.
     */
    public suspend fun requestClose(path: String): WorktreeClose? {
        if (closed) return null
        val entry = worktreeEntries.firstOrNull { it.tree.path == path } ?: return null
        val leftovers = leftoversOf(entry.tree)
        if (leftovers == null) {
            closeWorktree(path)
            return WorktreeClose.Kept()
        }
        if (leftovers.files > 0) {
            closeQuestionFlow.value = WorktreeCloseQuestion(entry.tree, leftovers.files)
            return null
        }
        return closeAndRemove(entry)
    }

    /**
     * Settles [closeQuestion]: the folder is removed when [remove] is true, and kept otherwise.
     *
     * @return How the folder ended, or null when no question was waiting.
     */
    public suspend fun answerClose(remove: Boolean): WorktreeClose? {
        val question = closeQuestionFlow.value ?: return null
        closeQuestionFlow.value = null
        if (closed) return null
        val entry = worktreeEntries.firstOrNull { it.tree.path == question.tree.path } ?: return null
        if (!remove) {
            closeWorktree(question.tree.path)
            return WorktreeClose.Kept()
        }
        return closeAndRemove(entry)
    }

    /** Withdraws [closeQuestion]: the worktree and its session stay as they were. */
    public fun dismissClose() {
        closeQuestionFlow.value = null
    }

    /** Ends the session of [entry], then takes its folder; a branch with commits Main lacks stays. */
    private suspend fun closeAndRemove(entry: AgentWorktreeSession): WorktreeClose {
        endSession(entry)
        val removal = removeWorktree(entry.tree)
        refreshKept()
        val branchRemoved =
            removal.getOrElse { error ->
                return WorktreeClose.Kept(error.message ?: "The folder could not be removed.")
            }
        if (keptNames.remove(samePath(entry.tree.path)) != null) persistTabs()
        return WorktreeClose.Removed(branchKept = entry.tree.branch.takeIf { !branchRemoved })
    }

    /** Saves all open checkouts' active conversations before project shutdown completes. */
    public suspend fun shutdown() {
        if (closed) return
        closed = true
        closeQuestionFlow.value = null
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
        closeQuestionFlow.value = null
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
    internal fun sessionAt(path: String): AgentSessionViewModel? =
        if (path == main.state.value.workspacePath) {
            main
        } else {
            worktrees.value.firstOrNull { it.tree.path == path }?.session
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
            keptTaskNames = keptNames.toMap(),
        )
    }

    private fun persistTabs() {
        changed = true
        scope.launch { saveMutex.withLock { saveCheckouts(checkoutState()) } }
    }

    private fun show(target: AgentSessionViewModel) {
        val current = activeFlow.value
        if (current !== target && current.state.value.historyVisible) current.dispatch(AgentIntent.HideHistory)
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

/** [path] as one absolute, normalized string, so that the same folder is recognised under either spelling. */
private fun samePath(path: String): String =
    Path
        .of(path)
        .toAbsolutePath()
        .normalize()
        .toString()
