package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.notification.Notification
import su.kidoz.jetaprog.app.notification.NotificationAction
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.notification.NotificationSeverity
import su.kidoz.jetaprog.app.ui.agent.AgentAttentionSnapshot
import su.kidoz.jetaprog.app.ui.agent.AgentCheckoutSummary
import su.kidoz.jetaprog.app.ui.agent.AgentNeed
import su.kidoz.jetaprog.app.ui.agent.AgentNeedKind
import su.kidoz.jetaprog.app.ui.agent.AgentUiState
import su.kidoz.jetaprog.app.ui.agent.agentAttentionSnapshot
import su.kidoz.jetaprog.app.ui.agent.agentSessionTabLabel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Room for the signals queued ahead of the shell's collectors. */
private const val SIGNAL_BUFFER = 8

/**
 * The sessions with something the user has not seen yet.
 *
 * @property paths The checkouts of those sessions, in tab order: Main first, then each worktree.
 * @property needsDecision Whether one of them waits for the user: an approval, a question or a failure.
 */
public data class AgentUnseen(
    public val paths: List<String> = emptyList(),
    public val needsDecision: Boolean = false,
) {
    /** How many sessions are unseen. */
    public val count: Int
        get() = paths.size
}

/** One open agent session as the attention tracker reads it: where it lives, how to name it, and its state. */
internal data class AgentAttentionSession(
    val path: String,
    val label: String,
    val state: StateFlow<AgentUiState>,
)

/**
 * Tells the user what happens in the agent sessions they are not looking at.
 *
 * A session that comes to wait for the user, or whose turn ends with files to review, counts as
 * unseen until the Agent window shows it; the shell reports what that window shows through
 * [watch]. The shell badges [unseen]. While the Agent window is hidden, each unseen session also
 * raises a toast whose action shows the session through [show] and asks for the window in
 * [reveals]; with the window open on another session, its tab and the banner already tell it.
 * Each piece of news also reaches [news] whatever the user looks at: the shell asks the system
 * for attention while they are in another program.
 *
 * Every input reaches one handler in arrival order, so the tracker takes no locks. The state a
 * session starts with is never news: reopening a project raises nothing.
 *
 * @param sessions The open sessions in tab order, with what names them and their live state.
 * @param notifications Where the toasts go.
 * @param show Shows the session of a checkout, opening its Review panel when asked.
 * @param scope The lifetime of the tracking: its subscriptions end with it.
 */
public class AgentAttentionTracker internal constructor(
    sessions: StateFlow<List<AgentAttentionSession>>,
    private val notifications: NotificationCenter,
    private val show: (path: String, openReview: Boolean) -> Unit,
    private val scope: CoroutineScope,
) {
    private val desktopRequests = MutableSharedFlow<AgentDesktopEvent>(extraBufferCapacity = SIGNAL_BUFFER)
    internal val desktopEvents = desktopRequests.asSharedFlow()
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val unseenFlow = MutableStateFlow(AgentUnseen())
    private val revealRequests = MutableSharedFlow<String>(extraBufferCapacity = SIGNAL_BUFFER)
    private val newsRequests = MutableSharedFlow<String>(extraBufferCapacity = SIGNAL_BUFFER)
    private val liveToasts = ConcurrentHashMap<String, Long>()

    /** The sessions with something the user has not seen yet, in tab order. */
    public val unseen: StateFlow<AgentUnseen> = unseenFlow.asStateFlow()

    /** The checkout of each session to show in the Agent window, in the order the toasts asked for it. */
    public val reveals: SharedFlow<String> = revealRequests.asSharedFlow()

    /**
     * The checkout of each session that came to wait for the user or finished with files to
     * review, in the order it happened. Unlike [reveals], this does not depend on what the user
     * is looking at: the system points them at the application while they are in another program.
     */
    public val news: SharedFlow<String> = newsRequests.asSharedFlow()

    // Only the handler touches these.
    private val tracked = linkedMapOf<String, Tracked>()
    private var order: List<String> = emptyList()
    private var windowShown = false
    private var watchedPath: String? = null

    @Volatile
    private var closed = false

    private val sessionsJob: Job =
        scope.launch {
            sessions.collect { events.trySend(Event.SessionsChanged(it)) }
        }
    private val handlerJob: Job =
        scope.launch {
            for (event in events) handle(event)
        }

    /**
     * Reports what the Agent window shows, so the tracker knows which session the user is
     * looking at. A session the window shows counts as seen from then on.
     *
     * @param shown Whether the Agent window is on screen, docked or as the full view.
     * @param path The checkout of the session the window shows; ignored while [shown] is false.
     */
    public fun watch(
        shown: Boolean,
        path: String?,
    ) {
        events.trySend(Event.WindowWatched(shown, path))
    }

    /**
     * Shows the first unseen session in tab order, the way the action of a toast does.
     *
     * @return Whether there was a session to show.
     */
    public fun revealFirstUnseen(): Boolean {
        if (closed) return false
        val path = unseenFlow.value.paths.firstOrNull() ?: return false
        reveal(path, openReview = false)
        return true
    }

    /** Ends the tracking and dismisses every toast it raised, so that none outlives its project. */
    public fun close() {
        if (closed) return
        closed = true
        liveToasts.values.toList().forEach(notifications::dismiss)
        liveToasts.clear()
        unseenFlow.value = AgentUnseen()
        events.close()
        sessionsJob.cancel()
        handlerJob.cancel()
    }

    private suspend fun handle(event: Event) {
        when (event) {
            is Event.SessionsChanged -> {
                sessionsChanged(event.sessions)
            }

            is Event.StateChanged -> {
                if (tracked[event.session.path]?.session?.state === event.session.state) {
                    stateChanged(event.session.path, event.snapshot)
                }
            }

            is Event.WindowWatched -> {
                windowWatched(event.shown, event.path)
            }

            is Event.ToastDismissed -> {
                tracked[event.path]?.let { if (it.toast == event.toast) it.toast = null }
            }
        }
    }

    private fun sessionsChanged(sessions: List<AgentAttentionSession>) {
        order = sessions.map { it.path }
        val open = order.toSet()
        tracked.keys.filter { it !in open }.forEach { path -> tracked.remove(path)?.let { forget(path, it) } }
        sessions.forEach { session ->
            if (tracked[session.path]?.session?.state !== session.state) {
                tracked.remove(session.path)?.let { forget(session.path, it) }
                val entry = Tracked(session)
                tracked[session.path] = entry
                entry.following = scope.launch { follow(session) }
            }
        }
        publish()
    }

    /** Reports each change of [session] for as long as the tracker lives. */
    private suspend fun follow(session: AgentAttentionSession) {
        session.state
            .map(::agentAttentionSnapshot)
            .distinctUntilChanged()
            .collect { events.trySend(Event.StateChanged(session, it)) }
    }

    /** Compares [snapshot] with what the session showed before, and tells the user what is new. */
    private fun stateChanged(
        path: String,
        snapshot: AgentAttentionSnapshot,
    ) {
        val entry = tracked[path] ?: return
        val before = entry.snapshot
        entry.snapshot = snapshot
        // The state a session starts with is not news.
        if (before == null) return
        val newDecision = snapshot.need != null && snapshot.need != before.need
        val finished = before.streaming && snapshot.finished && snapshot.record == before.record
        if (newDecision || finished) {
            val alert = AgentDesktopEvent(entry.session, snapshot)
            desktopRequests.tryEmit(alert)
        }
        val need = snapshot.need
        when {
            need != null && need != before.need -> {
                announce(path)
                raise(path, entry, Reason.DECISION, decisionToast(path, entry, need))
            }

            // The request settled, by itself or from elsewhere: nothing is left to see.
            need != before.need -> {
                clearUnseen(path, entry)
            }

            need == null && before.streaming && !snapshot.streaming && snapshot.pendingFiles > 0 -> {
                announce(path)
                raise(path, entry, Reason.REVIEW, reviewToast(path, entry, snapshot.pendingFiles))
            }

            entry.whyUnseen == Reason.REVIEW && snapshot.pendingFiles == 0 -> {
                clearUnseen(path, entry)
            }
        }
        publish()
    }

    private fun windowWatched(
        shown: Boolean,
        path: String?,
    ) {
        windowShown = shown
        val watched = path?.takeIf { shown }
        watchedPath = watched
        // The user now sees whatever the session held, so it counts as seen.
        watched?.let { shownPath -> tracked[shownPath]?.let { entry -> clearUnseen(shownPath, entry) } }
        publish()
    }

    /** Tells the system that the session has news, whatever the user is looking at. */
    private fun announce(path: String) {
        newsRequests.tryEmit(path)
    }

    /**
     * Marks the session unseen for [reason] and raises its toast. A session the user is looking
     * at raises nothing, and neither does one while the Agent window is open on another session:
     * its tab and the banner already tell the story.
     */
    private fun raise(
        path: String,
        entry: Tracked,
        reason: Reason,
        notification: Notification,
    ) {
        if (watchedPath == path) return
        entry.whyUnseen = reason
        dismissToast(path, entry)
        if (!windowShown) pushToast(path, entry, notification)
    }

    /** Nothing is left to see in the session: it leaves [unseen], and its toast goes. */
    private fun clearUnseen(
        path: String,
        entry: Tracked,
    ) {
        entry.whyUnseen = null
        dismissToast(path, entry)
    }

    /** The session closed: it stops being followed and leaves nothing behind. */
    private fun forget(
        path: String,
        entry: Tracked,
    ) {
        entry.following?.cancel()
        clearUnseen(path, entry)
    }

    private fun pushToast(
        path: String,
        entry: Tracked,
        notification: Notification,
    ) {
        val toast = AtomicLong()
        val id =
            notifications.push(
                notification.copy(onDismiss = { events.trySend(Event.ToastDismissed(path, toast.get())) }),
            )
        toast.set(id)
        entry.toast = id
        liveToasts[path] = id
    }

    private fun dismissToast(
        path: String,
        entry: Tracked,
    ) {
        val toast = entry.toast ?: return
        entry.toast = null
        liveToasts.remove(path)
        notifications.dismiss(toast)
    }

    private fun publish() {
        unseenFlow.value =
            AgentUnseen(
                paths = order.filter { tracked[it]?.whyUnseen != null },
                needsDecision = order.any { tracked[it]?.whyUnseen == Reason.DECISION },
            )
    }

    private fun reveal(
        path: String,
        openReview: Boolean,
    ) {
        if (closed) return
        show(path, openReview)
        revealRequests.tryEmit(path)
    }

    /** The toast of a session that came to wait for the user. */
    private fun decisionToast(
        path: String,
        entry: Tracked,
        need: AgentNeed,
    ): Notification {
        val label = entry.session.label
        val detail = need.text.takeIf { it.isNotBlank() }
        val open: () -> Unit = { reveal(path, openReview = false) }
        return when (need.kind) {
            AgentNeedKind.APPROVAL -> {
                request("$label is waiting for your approval", detail, "Open", open)
            }

            AgentNeedKind.QUESTION -> {
                request("$label has a question for you", detail, "Answer", open)
            }

            // An error stays until the user opens or dismisses it, as the IDE's other errors do.
            AgentNeedKind.FAILURE -> {
                Notification(
                    severity = NotificationSeverity.ERROR,
                    title = "$label stopped with an error",
                    message = detail,
                    actions = listOf(NotificationAction("Open", open)),
                    autoDismissMs = null,
                )
            }
        }
    }

    /** The toast of a session whose turn ended with files to review. */
    private fun reviewToast(
        path: String,
        entry: Tracked,
        files: Int,
    ): Notification =
        Notification(
            severity = NotificationSeverity.SUCCESS,
            title = "${entry.session.label} finished with $files ${if (files == 1) "file" else "files"} to review",
            message = entry.snapshot?.title,
            actions = listOf(NotificationAction("Review") { reveal(path, openReview = true) }),
        )

    /** A toast that goes away on its own; the badge keeps reminding. */
    private fun request(
        title: String,
        message: String?,
        action: String,
        onClick: () -> Unit,
    ): Notification =
        Notification(
            severity = NotificationSeverity.WARNING,
            title = title,
            message = message,
            actions = listOf(NotificationAction(action, onClick)),
        )

    private sealed interface Event {
        data class SessionsChanged(
            val sessions: List<AgentAttentionSession>,
        ) : Event

        data class StateChanged(
            val session: AgentAttentionSession,
            val snapshot: AgentAttentionSnapshot,
        ) : Event

        data class WindowWatched(
            val shown: Boolean,
            val path: String?,
        ) : Event

        data class ToastDismissed(
            val path: String,
            val toast: Long,
        ) : Event
    }

    /** What the handler remembers of one open session. */
    private class Tracked(
        val session: AgentAttentionSession,
    ) {
        var snapshot: AgentAttentionSnapshot? = null
        var whyUnseen: Reason? = null
        var toast: Long? = null
        var following: Job? = null
    }

    /** Why a session counts as unseen. */
    private enum class Reason { DECISION, REVIEW }
}

/**
 * The open sessions of the host in tab order, as the attention tracker reads them: their
 * checkout, the name of their tab and their live state.
 *
 * @param scope The lifetime of the listing.
 */
internal fun AgentSessionHost.attentionSessions(scope: CoroutineScope): StateFlow<List<AgentAttentionSession>> {
    val mainSession = attentionSession(main, AgentCheckout.MAIN, branch = null)
    return worktrees
        .map { trees ->
            listOf(mainSession) +
                trees.map { attentionSession(it.session, AgentCheckout.WORKTREE, it.tree.branch, it.tree.taskName) }
        }.stateIn(scope, SharingStarted.Eagerly, listOf(mainSession))
}

private fun attentionSession(
    session: AgentSessionViewModel,
    checkout: AgentCheckout,
    branch: String?,
    taskName: String? = null,
): AgentAttentionSession {
    val path = session.state.value.workspacePath
    return AgentAttentionSession(
        path = path,
        label =
            agentSessionTabLabel(
                AgentCheckoutSummary(
                    checkout = checkout,
                    label = if (checkout == AgentCheckout.MAIN) "Main" else "Worktree",
                    taskName = taskName,
                    branch = branch,
                    path = path,
                ),
            ),
        state = session.state,
    )
}
