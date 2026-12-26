package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.app.ui.agent.AgentAttentionSnapshot
import su.kidoz.jetaprog.app.ui.agent.AgentIntent
import su.kidoz.jetaprog.app.ui.agent.AgentNeedKind
import su.kidoz.jetaprog.app.ui.agent.agentAttentionSnapshot
import su.kidoz.jetaprog.app.ui.agent.failedChecks

/** A short-lived alert holds the exact checkout instance. Its content stays inside the IDE. */
internal class AgentDesktopEvent(
    val session: AgentAttentionSession,
    private val snapshot: AgentAttentionSnapshot,
) {
    private val failed =
        snapshot.need == null &&
            session.state.value
                .failedChecks()
                .isNotEmpty()
    val message: String =
        when (snapshot.need?.kind) {
            AgentNeedKind.APPROVAL -> {
                "Approval requested"
            }

            AgentNeedKind.QUESTION -> {
                "An agent has a question"
            }

            AgentNeedKind.FAILURE -> {
                "An agent stopped with an error"
            }

            null -> {
                when {
                    failed -> "A command failed"
                    snapshot.pendingFiles > 0 -> "Changes ready for review"
                    else -> "Agent turn finished"
                }
            }
        }

    fun current(): Boolean {
        val state = session.state.value
        if (snapshot.need == null && state.failedChecks().isNotEmpty() != failed) return false
        val now = agentAttentionSnapshot(state)
        return now.record == snapshot.record && now.lastTurn == snapshot.lastTurn &&
            now.need == snapshot.need && now.finished == snapshot.finished &&
            (snapshot.pendingFiles == 0 || now.pendingFiles > 0 || snapshot.need != null)
    }

    fun open(host: AgentSessionHost): Boolean {
        val owner =
            if (host.main.state === session.state) {
                host.main
            } else {
                host.worktrees.value
                    .firstOrNull { it.session.state === session.state }
                    ?.session ?: return false
            }
        if (!current()) return false
        val review = snapshot.need == null && snapshot.pendingFiles > 0 && !failed
        host.reveal(session.path, openReview = review)
        if (failed) owner.dispatch(AgentIntent.RevealChecks(true))
        if (!failed && !review) owner.dispatch(AgentIntent.HideReview)
        return true
    }
}
