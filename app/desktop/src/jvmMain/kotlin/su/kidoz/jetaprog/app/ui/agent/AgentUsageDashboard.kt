package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun AgentUsageDashboard(
    host: AgentSessionHost,
    branch: String?,
    onDismiss: () -> Unit,
    onShow: () -> Unit,
) {
    val trees by host.worktrees.collectAsState()
    val active by host.active.collectAsState()
    val owners = listOf(host.main) + trees.map { it.session }
    val open =
        owners.map { owner ->
            key(owner) {
                val state by owner.state.collectAsState()
                val tree = trees.firstOrNull { it.session === owner }?.tree
                state.openUsage(tree?.branch ?: branch, tree?.taskName, owner === active)
            }
        }
    var includeSaved by remember(host) { mutableStateOf(false) }
    val saved =
        if (includeSaved) {
            key(owners, open.map { it.id }) {
                val history by produceState<List<UsageRow>?>(null) {
                    val rows = mutableListOf<UsageRow>()
                    for (owner in owners) rows += owner.usageHistory()
                    value = rows
                }
                history
            }
        } else {
            emptyList()
        }
    val rows = remember(open, saved) { usageRows(open, saved.orEmpty()) }
    DialogOverlay(true, onDismiss) {
        UsagePanel(rows, includeSaved, saved == null, { includeSaved = it }, onDismiss) { row ->
            val owner = owners.firstOrNull { it.state.value.workspacePath == row.path }
            if (owner === host.main || host.worktrees.value.any { it.session === owner }) {
                host.reveal(row.path)
                onShow()
            }
        }
    }
}

private enum class UsageFilter(
    val label: String,
) {
    ALL("All"),
    HIGH("Context ≥ 80%"),
    COST("Cost reported"),
    ;

    fun accepts(row: UsageRow): Boolean =
        when (this) {
            ALL -> true
            HIGH -> row.highContext
            COST -> row.cost != null
        }
}

@Composable
internal fun UsagePanel(
    rows: List<UsageRow>,
    includeSaved: Boolean,
    loading: Boolean,
    onIncludeSaved: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onOpen: (UsageRow) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(UsageFilter.ALL) }
    val matching = remember(rows, query) { rows.filter { it.matches(query) } }
    val visible = remember(matching, filter) { matching.filter(filter::accepts) }
    val list = rememberLazyListState()
    LaunchedEffect(query, filter, includeSaved) { list.scrollToItem(0) }
    DialogContainer(Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Agent Usage and Cost",
                Modifier.weight(1f),
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
            IconActionButton(Icons.Default.Close, "Close usage dashboard", onDismiss)
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(vertical = Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJTextField(
                query,
                { query = it },
                Modifier.width(Dimensions.popupCompletionWidth.dp),
                placeholder = "Search tasks, branches, agents or models",
            )
            IntelliJCheckbox(includeSaved, onIncludeSaved, label = "Include saved chats")
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            for (option in UsageFilter.entries) {
                IntelliJButton(
                    "${option.label} (${matching.count(option::accepts)})",
                    { filter = option },
                    style = if (filter == option) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
            }
        }
        LazyColumn(
            Modifier.weight(1f, fill = false).fillMaxWidth().padding(top = Spacing.sm.dp),
            state = list,
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (loading) item { Text("Loading saved chats…", color = colors.textSecondary) }
            if (visible.isNotEmpty()) {
                item { UsageSummary(visible) }
                items(visible, key = { it.path to it.id }) { row ->
                    UsageSessionRow(row) { onOpen(row) }
                }
            } else if (!loading) {
                item { Text("No matching sessions", color = colors.textSecondary) }
            }
        }
    }
}

@Composable
private fun UsageSummary(rows: List<UsageRow>) {
    val colors = LocalIntelliJColors.current
    val totals = remember(rows) { rows.costTotals() }
    val count = rows.count { it.cost != null }
    var expanded by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Text(
            text =
                if (totals.isEmpty()) {
                    "No cost data reported"
                } else {
                    totals.entries.joinToString("   ·   ") {
                        displayAmount(it.key, it.value)
                    }
                },
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            "Reported costs for $count of ${rows.size} sessions. Token counts show the latest context usage.",
            color = colors.textSecondary,
            style = MaterialTheme.typography.bodySmall,
        )
        if (count > 0) {
            DisclosureRow("Cost by agent", expanded, { expanded = !expanded })
            if (expanded) {
                for ((agent, sessions) in rows.groupBy { it.agent }.toSortedMap()) {
                    val amounts = sessions.costTotals()
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp)) {
                        Text(
                            agent,
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            amounts.entries
                                .joinToString(
                                    " · ",
                                ) { displayAmount(it.key, it.value) }
                                .ifEmpty { "Not reported" },
                            color = colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

private val reportedTime = DateTimeFormatter.ofPattern("MMM d, yyyy HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun UsageSessionRow(
    row: UsageRow,
    onOpen: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val report = row.report
    val cost = row.cost
    Column(
        Modifier.fillMaxWidth().background(colors.background).padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text(
                row.title,
                Modifier.weight(1f),
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.active) StatusChip("Current", tone = StatusTone.ACCENT)
            if (!row.open) StatusChip("Saved")
            Text(
                cost?.let { displayAmount(it.first, it.second) } ?: "Cost not reported",
                color = if (cost == null) colors.textSecondary else colors.textPrimary,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Text(
            listOfNotNull(row.agent, report?.model, row.location).joinToString(" · "),
            color = colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            style = MaterialTheme.typography.bodySmall,
        )
        val fraction = row.fraction
        val tone = if (row.highContext) colors.warning else colors.accent
        val usage =
            when {
                fraction != null && report != null -> "${report.used?.tokens()} / ${report.size?.tokens()} tokens"
                report?.used != null && report.used >= 0 -> "${report.used.tokens()} tokens · Capacity unknown"
                else -> "Context not reported"
            }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                Row {
                    Text(
                        usage,
                        Modifier.weight(1f),
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (fraction != null) {
                        Text(
                            "${(fraction * 100).toLong()}%",
                            color = tone,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction.toFloat().coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                        color = tone,
                        trackColor = colors.divider,
                    )
                }
                if (report != null) {
                    Text(
                        "Reported ${reportedTime.format(Instant.ofEpochMilli(report.observedAtEpochMillis))}",
                        color = colors.textMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (row.open) IntelliJButton("Open", onOpen)
        }
    }
}
