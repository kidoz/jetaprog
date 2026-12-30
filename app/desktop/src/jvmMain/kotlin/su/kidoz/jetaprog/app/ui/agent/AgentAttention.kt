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
    var approval: Block.Approval? = null
    val pending = mutableSetOf<String>()
    for (turn in turns) {
        if (turn !is Turn.Agent) continue
        for (index in turn.blocks.indices) {
            val block = turn.blocks[index]
            if (isStreaming && approval == null && block is Block.Approval && !block.resolved) approval = block
            if (block is Block.Diff && block.decision == DiffDecision.PROPOSED) {
                pending.add(block.absolutePath.ifBlank { block.fileName })
            }
        }
    }
    return AgentAttention(
        execution =
            when {
                isStreaming -> AgentExecution.RUNNING
                failure != null -> AgentExecution.FAILED
                interrupted -> AgentExecution.INTERRUPTED
                else -> AgentExecution.IDLE
            },
        approval = approval,
        pendingFiles = pending.size,
        failure = failure,
    )
}

/** A Stop request cancels any live decision before the adapter finishes its turn. */
internal fun AgentUiState.currentAttention(): AgentAttention {
    val attention = agentAttention(turns, isStreaming, error, interrupted)
    return if (stopState == AgentStopState.STOPPING) attention.copy(approval = null) else attention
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
internal fun agentNeed(state: AgentUiState): AgentNeed? = agentNeed(state.currentAttention(), state)

private fun agentNeed(
    attention: AgentAttention,
    state: AgentUiState,
): AgentNeed? {
    if (state.stopState == AgentStopState.STOPPING) return null
    val approval = attention.approval
    val question = state.questions.firstOrNull()
    val failure = attention.failure
    return when {
        approval != null -> {
            AgentNeed(
                AgentNeedKind.APPROVAL,
                approval.preview,
            )
        }

        question != null -> {
            AgentNeed(AgentNeedKind.QUESTION, question.message)
        }

        failure != null && !state.errorFromHistory -> {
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
    val record: String?,
    val lastTurn: String?,
    val finished: Boolean,
    /** The task the session is on: its title, or the first thing the user asked. */
    val title: String?,
)

/** Takes the [AgentAttentionSnapshot] of [state]. */
internal fun agentAttentionSnapshot(state: AgentUiState): AgentAttentionSnapshot {
    val attention = state.currentAttention()
    return AgentAttentionSnapshot(
        need = agentNeed(attention, state),
        streaming = state.isStreaming,
        pendingFiles = attention.pendingFiles,
        record = state.activeRecordId,
        lastTurn = state.turns.lastOrNull()?.id,
        finished = state.finishedTurn(),
        title =
            state.telemetry.title?.takeIf { it.isNotBlank() } ?: sessionTitle(state.turns)?.takeIf { it.isNotBlank() },
    )
}
