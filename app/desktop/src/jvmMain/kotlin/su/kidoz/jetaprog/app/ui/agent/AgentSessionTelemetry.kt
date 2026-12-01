package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Immutable

/** Agent-reported session information, independent of prompt lifecycle and permissions. */
@Immutable
public data class AgentSessionTelemetry(
    val title: String? = null,
    val updatedAt: String? = null,
    /** Flattened usage text kept for the context inspector. Prefer [contextUsed] for meters. */
    val usage: String? = null,
    val notices: List<String> = emptyList(),
    val compactions: List<AgentCompaction> = emptyList(),
    /** Tokens currently in context, when the agent reports usage. */
    val contextUsed: Long? = null,
    /** Total context window size in tokens, when the agent reports usage. */
    val contextSize: Long? = null,
    /** Cumulative session cost, when the agent reports one. */
    val cost: AgentCost? = null,
    /** Structured notices in arrival order, newest last. */
    val noticeItems: List<AgentNotice> = emptyList(),
)

/** Cumulative cost reported by the agent, in its own accounting unit. */
@Immutable
public data class AgentCost(
    val amount: Double,
    /** Currency code or another unit such as credits. */
    val currency: String,
)

/** One live notice from the agent. Severity is a presentation hint only. */
@Immutable
public data class AgentNotice(
    val severity: String,
    val title: String,
    val description: String? = null,
)

/** ID-addressed context maintenance, separate from tool execution. */
@Immutable
public data class AgentCompaction(
    val id: String,
    val status: String = "in_progress",
    val summary: String = "",
    val error: String? = null,
)
