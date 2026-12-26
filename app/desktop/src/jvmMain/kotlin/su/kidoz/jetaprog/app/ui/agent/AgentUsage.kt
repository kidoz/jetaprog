package su.kidoz.jetaprog.app.ui.agent

import su.kidoz.jetaprog.app.agent.AgentSessionRecord
import su.kidoz.jetaprog.app.agent.AgentUsageReport
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/** Capture the model now. Selecting another model later cannot relabel a previous measurement. */
internal fun AgentUiState.recordUsage(now: Long): AgentUiState {
    val used = telemetry.contextUsed?.takeIf { it >= 0 }
    val cost = telemetry.cost?.takeIf { it.amount.isFinite() && it.amount >= 0 && it.currency.isNotBlank() }
    if (used == null && cost == null) return this
    val option = modelOption()
    val report =
        AgentUsageReport(
            now,
            agent?.name ?: agentName ?: "Agent",
            option?.takeIf { it.currentValue.isNotBlank() }?.displayValue(),
            used,
            telemetry.contextSize?.takeIf { it > 0 },
            cost?.amount,
            cost?.currency?.trim(),
        )
    return copy(lastUsage = report)
}

internal data class UsageRow(
    val path: String,
    val id: String?,
    val title: String,
    val agent: String,
    val report: AgentUsageReport?,
    val location: String,
    val open: Boolean,
    val active: Boolean = false,
) {
    val fraction: Double? get() {
        val used = report?.used?.takeIf { it >= 0 } ?: return null
        val capacity = report.size?.takeIf { it > 0 } ?: return null
        return used.toDouble() / capacity
    }
    val highContext: Boolean get() = (fraction ?: 0.0) >= 0.8
    val cost: Pair<String, BigDecimal>? get() {
        val amount = report?.amount?.takeIf { it.isFinite() && it >= 0 } ?: return null
        val unit = report.unit?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return (if (unit.equals("USD", true)) "USD" else unit) to BigDecimal.valueOf(amount)
    }

    fun matches(query: String): Boolean {
        val fields = listOfNotNull(title, location, path, agent, report?.model, report?.unit)
        return query.split(' ').all { word -> fields.any { it.contains(word, ignoreCase = true) } }
    }
}

internal fun AgentSessionRecord.savedUsage(path: String): UsageRow =
    UsageRow(path, id, title, usage?.agent ?: agentId ?: "Agent", usage, path, open = false)

internal fun AgentUiState.openUsage(
    branch: String?,
    task: String?,
    active: Boolean,
): UsageRow =
    UsageRow(
        workspacePath,
        activeRecordId,
        task ?: telemetry.title?.takeIf { it.isNotBlank() } ?: sessionTitle(turns, 80) ?: "New chat",
        lastUsage?.agent ?: agent?.name ?: agentName ?: "Agent",
        lastUsage,
        branch ?: workspacePath,
        open = true,
        active = active,
    )

/** A live conversation also has an autosaved record. Prefer its current measurement exactly once. */
internal fun usageRows(
    open: List<UsageRow>,
    saved: List<UsageRow>,
): List<UsageRow> =
    (open + saved.sortedByDescending { it.report?.observedAtEpochMillis })
        .distinctBy { it.path to it.id }

internal fun List<UsageRow>.costTotals(): Map<String, BigDecimal> {
    val totals = sortedMapOf<String, BigDecimal>()
    for (row in this) {
        val (unit, amount) = row.cost ?: continue
        totals[unit] = (totals[unit] ?: BigDecimal.ZERO) + amount
    }
    return totals
}

internal fun displayAmount(
    unit: String,
    amount: BigDecimal,
): String {
    val small = amount.signum() > 0 && amount < BigDecimal("0.001")
    val value = amount.setScale(3, RoundingMode.HALF_UP).toPlainString()
    val label = if (small) "<0.001" else value
    return "$label $unit"
}

internal fun Long.tokens(): String = String.format(Locale.US, "%,d", this)
