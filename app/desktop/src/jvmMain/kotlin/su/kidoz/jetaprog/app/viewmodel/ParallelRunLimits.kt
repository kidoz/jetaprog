package su.kidoz.jetaprog.app.viewmodel

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import java.math.BigDecimal

/** Optional stop thresholds per attempt. Reported costs are cumulative snapshots in the provider's own unit. */
@Serializable
internal data class ParallelLimits(
    val minutes: Int? = null,
    val amount: Double? = null,
    val unit: String = "USD",
) {
    val enabled: Boolean get() = minutes != null || amount != null
    val valid: Boolean get() =
        (minutes == null || minutes in 1..1440) &&
            (amount == null || (amount.isFinite() && amount > 0 && unit.isNotBlank() && unit.length <= 32))

    fun reached(report: AgentUsageReport?): Boolean {
        val cost = report?.amount ?: return false
        return amount != null && cost.isFinite() && cost >= amount && unit.equals(report.unit, ignoreCase = true)
    }

    val description: String get() =
        listOfNotNull(
            minutes?.let { "$it min" },
            amount?.let { "${BigDecimal.valueOf(it).stripTrailingZeros().toPlainString()} $unit" },
        ).joinToString(" or ")
}

/** The owning turn cancels this watcher at completion, even when the monitor window is closed. */
internal fun CoroutineScope.watchLimits(
    limits: ParallelLimits,
    owner: AgentSessionViewModel,
    stop: (String) -> Unit,
): Job? {
    if (!limits.enabled) return null
    return launch(Dispatchers.Main) {
        coroutineScope {
            limits.minutes?.let { minutes ->
                launch {
                    delay(minutes * 60_000L)
                    stop("Time limit reached · $minutes min")
                }
            }
            if (limits.amount != null) {
                owner.state.first { limits.reached(it.lastUsage) }
                stop("Spending limit reached · ${limits.amount} ${limits.unit}")
            }
        }
    }
}
