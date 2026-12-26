package su.kidoz.jetaprog.app.agent

import kotlinx.serialization.Serializable

/**
 * Latest ACP usage notification for a conversation. Context gauges and cumulative cost are
 * snapshots. Neither represents a delta to add to the previous notification.
 *
 * @property observedAtEpochMillis Local time the IDE received the report.
 * @property agent Display name at the time of the report.
 * @property model Selected model at that time, if known. Cost can span several models.
 * @property used Tokens currently in context, when reported.
 * @property size Capacity of the context window, when known.
 * @property amount Provider's cumulative cost estimate, when available.
 * @property unit Provider's currency or accounting unit for [amount].
 */
@Serializable
public data class AgentUsageReport(
    val observedAtEpochMillis: Long,
    val agent: String,
    val model: String? = null,
    val used: Long? = null,
    val size: Long? = null,
    val amount: Double? = null,
    val unit: String? = null,
)
