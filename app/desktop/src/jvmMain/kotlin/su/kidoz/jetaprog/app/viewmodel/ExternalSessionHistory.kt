package su.kidoz.jetaprog.app.viewmodel

import su.kidoz.jetaprog.acp.protocol.ContentBlock
import su.kidoz.jetaprog.acp.protocol.ListSessionsResponse
import su.kidoz.jetaprog.acp.protocol.SessionUpdate
import su.kidoz.jetaprog.app.agent.AgentHistoryMessage
import su.kidoz.jetaprog.app.agent.AgentHistoryRole
import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.CLAUDE_AGENT_ID
import su.kidoz.jetaprog.app.agent.KIMI_AGENT_ID
import su.kidoz.jetaprog.app.ui.agent.ExternalHistory
import su.kidoz.jetaprog.app.ui.agent.ExternalSession
import java.io.File
import java.time.Instant

internal fun AgentSessionRecord.belongsToAgent(owner: String): Boolean =
    (agentId?.takeIf { it.isNotBlank() } ?: CLAUDE_AGENT_ID) == owner

/** Tokens belong to one agent connection and never enter saved navigation. */
internal class ExternalSessionPages(
    private val projectPath: String,
) {
    private val seen = mutableSetOf<String>()
    var cursor: String? = null
        private set

    private fun parseActivity(value: String): Long? = runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()

    fun append(
        history: ExternalHistory,
        page: ListSessionsResponse,
        local: List<AgentSessionRecord>,
    ): ExternalHistory {
        val root = File(projectPath).canonicalFile
        val saved = local.filter { it.belongsToAgent(history.agent.id) }.mapNotNull { it.agentSessionId }.toSet()
        val rows =
            page.sessions.mapNotNull { info ->
                val cwd = File(info.cwd)
                if (info.sessionId.isBlank() || !cwd.isAbsolute ||
                    runCatching { cwd.canonicalFile }.getOrNull() != root
                ) {
                    return@mapNotNull null
                }
                ExternalSession(
                    id = info.sessionId,
                    title =
                        info.title
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() }
                            ?.take(200) ?: "Untitled conversation",
                    updatedAtMillis = info.updatedAt?.let(::parseActivity),
                    saved = info.sessionId in saved,
                )
            }
        cursor = page.nextCursor?.takeIf { seen.add(it) }
        val unique = (history.rows + rows).distinctBy { it.id }
        return history.copy(
            rows = if (history.agent.id == KIMI_AGENT_ID) unique.sortedByDescending { it.updatedAtMillis } else unique,
            more = cursor != null,
            error =
                if (cursor == null &&
                    page.nextCursor != null
                ) {
                    "${history.agent.name} repeated a page. Refresh to try again."
                } else {
                    null
                },
        )
    }
}

/** Collect only display data during session/load. Never run the live tool or permission handlers on replay. */
internal class ExternalSessionReplay(
    val sessionId: String,
) {
    private val messages = mutableListOf<AgentHistoryMessage>()
    private val text = StringBuilder()
    private var role: AgentHistoryRole? = null
    private var messageId: String? = null
    val surface = mutableListOf<SessionUpdate>()

    fun accept(update: SessionUpdate) {
        when (update) {
            is SessionUpdate.UserMessageChunk -> {
                append(AgentHistoryRole.USER, update.content, update.messageId)
            }

            is SessionUpdate.AgentMessageChunk -> {
                append(AgentHistoryRole.AGENT, update.content, update.messageId)
            }

            is SessionUpdate.ToolCallStart -> {
                flush()
                messages += AgentHistoryMessage(AgentHistoryRole.AGENT, "Tool · ${update.title}")
            }

            else -> {
                return
            }
        }
    }

    private fun append(
        next: AgentHistoryRole,
        content: ContentBlock,
        id: String?,
    ) {
        if (role != next || (id != null && id != messageId)) flush()
        role = next
        messageId = id
        text.append(
            when (content) {
                is ContentBlock.Text -> content.text
                is ContentBlock.Image -> "[Image]"
                is ContentBlock.Audio -> "[Audio]"
                is ContentBlock.ResourceLink -> "[${content.name}]"
                is ContentBlock.Resource -> "[Resource]"
            },
        )
    }

    private fun flush() {
        val owner = role ?: return
        if (text.isNotBlank()) messages += AgentHistoryMessage(owner, text.toString())
        text.clear()
        role = null
        messageId = null
    }

    /** Preserve local drafts and checkpoint IDs only for a matching transcript prefix. */
    fun record(
        agentId: String,
        row: ExternalSession,
        cwd: String,
        local: List<AgentSessionRecord>,
    ): AgentSessionRecord? {
        flush()
        if (messages.none { it.role == AgentHistoryRole.USER }) return null
        val linked =
            local.firstOrNull { candidate ->
                candidate.belongsToAgent(agentId) && candidate.agentSessionId == sessionId &&
                    candidate.messages.withIndex().all { (i, old) -> old.copy(id = null) == messages.getOrNull(i) }
            }
        val record = linked ?: AgentSessionRecord(projectPath = cwd, agentSessionId = sessionId)
        return record.copy(
            title = row.title,
            agentId = agentId,
            messages = record.messages + messages.drop(record.messages.size),
            savedAtEpochMillis = System.currentTimeMillis(),
        )
    }
}
