package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentSessionStatus

/** Execution and user attention are separate: a running turn can be waiting for permission. */
internal data class AgentAttention(
    val execution: AgentExecution,
    val approval: Block.Approval?,
    val pendingFiles: Int,
    val failure: String?,
) {
    val status: AgentSessionStatus
        get() =
            when {
                approval != null -> AgentSessionStatus.WAITING_APPROVAL
                failure != null -> AgentSessionStatus.FAILED
                execution == AgentExecution.RUNNING -> AgentSessionStatus.RUNNING
                execution == AgentExecution.INTERRUPTED -> AgentSessionStatus.INTERRUPTED
                pendingFiles > 0 -> AgentSessionStatus.REVIEW_READY
                else -> AgentSessionStatus.IDLE
            }
}

/** Lifecycle of the current turn, independent of its pending file decisions. */
internal enum class AgentExecution { IDLE, RUNNING, INTERRUPTED, FAILED }

/** Reads explicit protocol/UI state; prose is never interpreted as a question or completion signal. */
internal fun agentAttention(
    turns: List<Turn>,
    isStreaming: Boolean,
    error: String?,
    interrupted: Boolean = false,
): AgentAttention {
    val failure = error?.takeIf { it.isNotBlank() }
    val blocks = turns.filterIsInstance<Turn.Agent>().flatMap { it.blocks }
    return AgentAttention(
        execution =
            when {
                isStreaming -> AgentExecution.RUNNING
                failure != null -> AgentExecution.FAILED
                interrupted -> AgentExecution.INTERRUPTED
                else -> AgentExecution.IDLE
            },
        approval =
            if (isStreaming) {
                blocks.filterIsInstance<Block.Approval>().firstOrNull {
                    !it.resolved
                }
            } else {
                null
            },
        pendingFiles =
            blocks
                .filterIsInstance<Block.Diff>()
                .filter { it.decision == DiffDecision.PROPOSED }
                .distinctBy { it.absolutePath.ifBlank { it.fileName } }
                .size,
        failure = failure,
    )
}

/** What a session waits for from the user. Only a decision clears it. */
internal enum class AgentNeedKind { APPROVAL, QUESTION, FAILURE }

/** The one thing a session waits for, with the text that tells the user what it is. */
internal data class AgentNeed(
    val kind: AgentNeedKind,
    val text: String,
)

/**
 * Reads what [state] waits for from the user, in the order the surface settles it: a live
 * permission request, then an open question, then a failure. A conversation restored from
 * history asks for nothing, since it holds no live request and no open question.
 */
internal fun agentNeed(state: AgentUiState): AgentNeed? =
    agentNeed(agentAttention(state.turns, state.isStreaming, state.error, state.interrupted), state)

private fun agentNeed(
    attention: AgentAttention,
    state: AgentUiState,
): AgentNeed? {
    val approval = attention.approval
    val question = state.questions.firstOrNull()
    val failure = attention.failure
    return when {
        approval != null -> {
            AgentNeed(
                AgentNeedKind.APPROVAL,
                approval.command?.takeIf { it.isNotBlank() } ?: approval.title,
            )
        }

        question != null -> {
            AgentNeed(AgentNeedKind.QUESTION, question.message)
        }

        failure != null -> {
            AgentNeed(AgentNeedKind.FAILURE, failure)
        }

        else -> {
            null
        }
    }
}

/** What the attention tracker keeps of one session state, to tell a change from what came before. */
internal data class AgentAttentionSnapshot(
    val need: AgentNeed?,
    val streaming: Boolean,
    val pendingFiles: Int,
    /** The task the session is on: its title, or the first thing the user asked. */
    val title: String?,
)

/** Takes the [AgentAttentionSnapshot] of [state]. */
internal fun agentAttentionSnapshot(state: AgentUiState): AgentAttentionSnapshot {
    val attention = agentAttention(state.turns, state.isStreaming, state.error, state.interrupted)
    return AgentAttentionSnapshot(
        need = agentNeed(attention, state),
        streaming = state.isStreaming,
        pendingFiles = attention.pendingFiles,
        title =
            state.telemetry.title?.takeIf { it.isNotBlank() } ?: sessionTitle(state.turns)?.takeIf { it.isNotBlank() },
    )
}
