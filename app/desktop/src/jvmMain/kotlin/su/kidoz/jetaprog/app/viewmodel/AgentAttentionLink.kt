package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.platform.attention.SystemAttention

/** The answer when the user asks for an unseen session and every session is seen. */
internal const val NOTHING_UNSEEN: String = "No agent session has unseen work"

/**
 * Connects the attention tracker of a project to the shell, which then only forwards what
 * its window shows: the tracker's requests show the Agent window, its news reaches the system
 * while the user is in another program, and the count of unseen sessions becomes the system's
 * badge.
 *
 * Called on one thread, the one that composes the shell.
 *
 * @param tracker The tracker of the project.
 * @param system What the system shows outside the window.
 * @param notifications Where the answer goes when no session has unseen work.
 * @param showAgentWindow Shows the Agent window.
 * @param scope The lifetime of the connection.
 * @param signal Decides when the system is asked for attention.
 */
internal class AgentAttentionLink(
    private val tracker: AgentAttentionTracker,
    private val system: SystemAttention,
    private val notifications: NotificationCenter,
    showAgentWindow: () -> Unit,
    scope: CoroutineScope,
    signal: AttentionSignal = AttentionSignal(system),
) {
    /** The sessions with something the user has not seen yet, in tab order. */
    val unseen: StateFlow<AgentUnseen> = tracker.unseen

    private val following: Job =
        scope.launch {
            launch { tracker.reveals.collect { showAgentWindow() } }
            launch { tracker.news.collect { signal.news() } }
            launch { unseen.map { it.count }.distinctUntilChanged().collect { system.setBadgeCount(it) } }
        }

    /** Reports what the Agent window shows: whether it is on screen, and the session it shows. */
    fun window(
        shown: Boolean,
        path: String?,
    ) {
        tracker.watch(shown, path)
    }

    /** Shows the first session with unseen work, and the window with it, or says that there is none. */
    fun revealFirstUnseen() {
        if (!tracker.revealFirstUnseen()) notifications.info(NOTHING_UNSEEN)
    }

    /** Ends the connection and clears what it showed outside the window. */
    fun close() {
        following.cancel()
        system.setBadgeCount(0)
    }
}
