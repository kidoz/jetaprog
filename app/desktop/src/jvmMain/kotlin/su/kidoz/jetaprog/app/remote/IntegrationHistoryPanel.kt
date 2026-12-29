package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val lastSaved = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss").withZone(ZoneId.systemDefault())

@Composable
internal fun ColumnScope.IntegrationHistoryPanel(
    state: DashboardState,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val summary = state.summary
    var query by remember { mutableStateOf("") }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            if (summary == null) "Integration history" else "Saved report",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        if (summary == null) {
            IntelliJButton("Back to tasks", { actions.dispatch(PlanIntent.History(false)) })
        } else {
            IntelliJButton("Back to history", { actions.dispatch(PlanIntent.Report(null)) })
        }
        IntelliJButton("Close", actions.dismiss)
    }
    if (summary != null) {
        VerificationReport(remember(summary) { summary.restore() })
        return
    }
    val plans = state.archive.integrations
    if (plans.isEmpty()) {
        Text("Choose Save plan locally in a merge preview to keep its progress here.", color = colors.textSecondary)
        return
    }
    Text(
        "Reports open offline. Reopen a plan to check Git over SSH before continuing.",
        Modifier.padding(vertical = Spacing.sm.dp),
        color = colors.textSecondary,
    )
    IntelliJTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth(),
        placeholder = "Filter by host, folder or branch",
        inputModifier = Modifier.semantics { contentDescription = "Filter integration history" },
    )
    state.error?.let { Text(it, color = colors.error) }
    val visible =
        plans.filter { plan ->
            val filter = query.trim()
            plan.target.endpoint.label
                .contains(filter, true) ||
                (plan.sources + plan.target).any { it.name.contains(filter, true) }
        }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        if (visible.isEmpty()) item { Text("No matching plans", color = colors.textSecondary) }
        items(visible, key = { it.id }) { plan -> PlanRow(plan, state.watches[plan.id], actions) }
    }
}

@Composable
private fun PlanRow(
    plan: IntegrationPlan,
    watch: PullWatch?,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var removing by remember(plan) { mutableStateOf(false) }
    HorizontalDivider(color = colors.border)
    Row(Modifier.fillMaxWidth().padding(top = Spacing.sm.dp), horizontalArrangement = space) {
        Text(
            "${plan.target.name} · ${plan.completed} of ${plan.sources.size} integrated",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        val tint =
            when {
                plan.finished -> colors.success
                plan.blocked || plan.paused || plan.uncertain -> colors.warning
                else -> colors.accent
            }
        Text(plan.status, color = tint)
    }
    Text(plan.target.endpoint.label, fontFamily = JetaProgFonts.codeFont, color = colors.textSecondary)
    Text(plan.sources.joinToString(" → ") { it.name }, color = colors.textPrimary)
    val time = lastSaved.format(Instant.ofEpochMilli(plan.updated))
    Text("Saved $time · ${plan.target.head.take(8)}", color = colors.textSecondary)
    if (watch?.active == true) WatchBadge(watch, plan.id, actions)
    if (removing) {
        Text("Remove this local plan and report? Git and task history stay unchanged.", color = colors.warning)
    }
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        if (removing) {
            IntelliJButton("Cancel", { removing = false })
            IntelliJButton("Remove plan", { actions.dispatch(PlanIntent.Remove(plan.id)) }, style = ButtonStyle.DANGER)
        } else if (!plan.active) {
            if (!plan.finished) {
                IntelliJButton(
                    "Reopen plan…",
                    { actions.dispatch(PlanIntent.Resume(plan.id)) },
                    style = ButtonStyle.PRIMARY,
                )
            }
            if (plan.verified) IntegrationPullButton(plan, actions)
            IntelliJButton("View report", { actions.dispatch(PlanIntent.Report(plan.id)) })
            IntelliJButton("Remove…", { removing = true })
        }
    }
}
