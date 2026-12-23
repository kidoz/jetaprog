package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Immutable
import su.kidoz.jetaprog.app.agent.CLAUDE_AGENT_ID
import su.kidoz.jetaprog.app.agent.CODEX_AGENT_ID
import su.kidoz.jetaprog.app.agent.GROK_AGENT_ID
import su.kidoz.jetaprog.app.agent.KIMI_AGENT_ID
import su.kidoz.jetaprog.app.agent.ZCODE_AGENT_ID

private val supportedAgents = setOf(CLAUDE_AGENT_ID, CODEX_AGENT_ID, KIMI_AGENT_ID, GROK_AGENT_ID, ZCODE_AGENT_ID)

/** Only offer history for providers integrated with this surface. Negotiate the actual operations on connect. */
internal fun AgentOption.historyAvailable(): Boolean = id in supportedAgents

/** A session in the selected agent's checkout-scoped listing. IDs are opaque and never local file names. */
@Immutable
public data class ExternalSession(
    val id: String,
    val title: String,
    val updatedAtMillis: Long?,
    val saved: Boolean,
)

/** Transient state of the provider tab in History. */
@Immutable
public data class ExternalHistory(
    /** Owner of every row and cursor on this tab. */
    val agent: AgentOption,
    val rows: List<ExternalSession> = emptyList(),
    /** The optional terminal listing failed, but ACP sessions are still available. */
    val cliUnavailable: Boolean = false,
    val canLoad: Boolean = false,
    val canDelete: Boolean = false,
    val activeId: String? = null,
    val selectedId: String? = null,
    val more: Boolean = false,
    val progress: String? = null,
    val error: String? = null,
)
