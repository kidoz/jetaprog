package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.ParallelAgents
import su.kidoz.jetaprog.app.viewmodel.ParallelBatch
import su.kidoz.jetaprog.app.viewmodel.ParallelLimits
import su.kidoz.jetaprog.app.viewmodel.ParallelSlot
import su.kidoz.jetaprog.app.viewmodel.RunPhase
import su.kidoz.jetaprog.app.viewmodel.matches
import su.kidoz.jetaprog.app.viewmodel.matchesQuery
import su.kidoz.jetaprog.app.windowLabels
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal data class LimitInputs(
    val minutes: String = "",
    val amount: String = "",
    val unit: String = "USD",
) {
    val value get() =
        ParallelLimits(
            if (minutes.isBlank()) null else minutes.trim().toIntOrNull() ?: 0,
            if (amount.isBlank()) null else amount.trim().toDoubleOrNull() ?: 0.0,
            if (amount.isBlank()) "USD" else unit.trim(),
        )
}

@Composable
internal fun LimitFields(
    inputs: LimitInputs,
    change: (LimitInputs) -> Unit,
) {
    var expanded by remember { mutableStateOf(inputs.value.enabled) }
    val limits = inputs.value
    val summary = if (limits.valid && limits.enabled) limits.description else "Optional"
    IntelliJButton(if (expanded) "Hide limits" else "Per-agent limits  ·  $summary", { expanded = !expanded })
    if (expanded) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJTextField(inputs.minutes, { change(inputs.copy(minutes = it)) }, Modifier.weight(1f), "Minutes")
            IntelliJTextField(inputs.amount, { change(inputs.copy(amount = it)) }, Modifier.weight(1f), "Cost")
            IntelliJTextField(inputs.unit, { change(inputs.copy(unit = it)) }, Modifier.weight(1f), "Unit")
        }
        SmallNote(
            "Blank means unlimited. Each attempt stops at the first limit. Cost needs a matching provider " +
                "report and can overshoot or go unreported.",
        )
    }
    if (!limits.valid) {
        Text(
            "Use 1–1440 whole minutes or a positive cost with a unit.",
            color = LocalIntelliJColors.current.error,
        )
    }
}

@Composable
private fun SmallNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = LocalIntelliJColors.current.textSecondary)
}

@Composable
internal fun RunLimitsSummary(batch: ParallelBatch) {
    if (batch.limits.enabled) SmallNote("Stop each attempt at ${batch.limits.description}")
}

@Composable
private fun AttemptSummary(
    slot: ParallelSlot,
    preferred: Boolean = false,
) {
    val mark = if (preferred) "  ·  Preferred" else ""
    val name = slot.option.agent.name
    SmallNote("$name  ·  ${slot.tree.branch}  ·  Try ${slot.attempt}  ·  ${slot.phase.label}$mark")
    SmallNote(slot.option.approach + "    /    " + slot.resourceSummary(slot.usageRow(RunEvidence())))
    slot.problem?.let { SmallNote(it) }
}

@Composable
internal fun EarlierAttempts(batch: ParallelBatch) {
    if (batch.previous.isEmpty()) return
    var show by remember { mutableStateOf(false) }
    IntelliJButton("Previous attempts (${batch.previous.size})", { show = !show })
    if (show) batch.previous.forEach { AttemptSummary(it) }
}

internal enum class RunPage { HISTORY, PROJECTS }

internal typealias ParallelNavigation = @Composable (RunPage, () -> Unit) -> Unit

@Composable
internal fun RunBrowser(
    window: ProjectWindow,
    manager: ParallelAgents,
    close: () -> Unit,
    page: RunPage,
    back: () -> Unit,
    openCurrent: () -> Unit = back,
) {
    if (page == RunPage.HISTORY) {
        val history by manager.history.collectAsState()
        val current by manager.batch.collectAsState()
        RunHistory(history, current?.busy == true, { if (manager.reopen(it)) back() }, manager::forget, back)
        return
    }
    val owners = window.workspaceWindows.toList()
    val sessions =
        owners.map {
            key(it) {
                it.app.session
                    .collectAsState()
                    .value
            }
        }
    val labels = windowLabels(sessions.map { it?.projectPath })
    val rows = mutableListOf<ProjectRun>()
    for ((i, session) in sessions.withIndex()) {
        if (session == null) continue
        val target = owners[i]
        rows +=
            key(session) {
                projectRun(session, labels[i]) {
                    if (target in window.workspaceWindows && target.app.session.value === session) {
                        if (target === window) {
                            openCurrent()
                        } else {
                            close()
                            target.focus()
                            target.parallelRequests.trySend(session)
                        }
                    }
                }
            }
    }
    ProjectRunList(rows, back)
}

@Composable
private fun projectRun(
    session: ProjectSession,
    label: String,
    open: () -> Unit,
): ProjectRun {
    val group by session.parallelAgents.batch.collectAsState()
    val history by session.parallelAgents.history.collectAsState()
    val trees by session.agentSessionHost.worktrees.collectAsState()
    val evidence =
        group?.slots.orEmpty().map { slot ->
            val owner = trees.singleOrNull { it.tree.path == slot.tree.path }?.session
            key(owner, slot.tree.path) {
                val state = owner?.state?.collectAsState()?.value
                if (owner == null || state == null || !slot.matches(owner)) {
                    RunEvidence()
                } else {
                    val summary = checkoutSummary(AgentCheckout.WORKTREE, state, false, slot.tree.branch)
                    RunEvidence(activity = SessionActivity(summary.withActivity(state, null)), usage = state.lastUsage)
                }
            }
        }
    return ProjectRun(label, session.projectPath, group, history.size, evidence, open)
}

internal data class ProjectRun(
    val label: String,
    val path: String,
    val group: ParallelBatch?,
    val archived: Int,
    val evidence: List<RunEvidence>,
    val open: () -> Unit,
) {
    val waiting = evidence.count { it.activity?.let(ActivityFilter.WAITING::matches) == true }
    val active = group?.slots.orEmpty().count { it.phase.busy }
    val failed = group?.slots.orEmpty().count { it.phase == RunPhase.FAILED }

    fun statusText(): String =
        buildList {
            if (waiting > 0) add("$waiting waiting for you")
            if (active > waiting) add("${active - waiting} in progress")
            if (failed > 0) add("$failed failed")
            for (phase in listOf(RunPhase.DONE, RunPhase.STOPPED, RunPhase.CLOSED)) {
                val count = group?.slots.orEmpty().count { it.phase == phase }
                if (count > 0) add("$count ${phase.label.lowercase()}")
            }
        }.joinToString("  ·  ")
}

@Composable
internal fun ProjectRunList(
    rows: List<ProjectRun>,
    back: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    var query by remember { mutableStateOf("") }
    ParallelWindow(back, title = "Projects") {
        SmallNote(
            "Parallel agents  /  ${rows.size} open projects  ·  ${rows.sumOf { it.active }} active  ·  " +
                "${rows.sumOf { it.waiting }} waiting for you",
        )
        IntelliJTextField(query, { query = it }, Modifier.fillMaxWidth(), "Find project", "Project, task or branch")
        val matches = rows.filter { it.path.contains(query, true) || it.group?.matchesQuery(query) == true }
        if (matches.isEmpty()) SmallNote("No matching projects")
        val priority =
            compareByDescending<ProjectRun> { it.waiting }
                .thenByDescending { it.active }
                .thenByDescending { it.failed }
                .thenByDescending { it.group != null }
        for (row in matches.sortedWith(priority)) {
            HorizontalDivider(color = colors.border)
            val group = row.group
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    row.label,
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                IntelliJButton(
                    if (group == null) "Set up" else "Open monitor",
                    row.open,
                    style = if (row.waiting > 0) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
            }
            Text(group?.prompt ?: "No current run", color = colors.textPrimary, maxLines = 2)
            if (group != null) {
                Text(
                    row.statusText(),
                    color =
                        when {
                            row.waiting > 0 -> colors.warning
                            row.failed > 0 -> colors.error
                            else -> colors.textSecondary
                        },
                )
                val usage = group.slots.mapIndexed { i, slot -> slot.usageRow(row.evidence[i]) }
                val costs = usage.costTotals().entries.map { displayAmount(it.key, it.value) }
                SmallNote(
                    (listOf(group.ref.removePrefix("refs/heads/"), group.commit.take(10)) + costs)
                        .joinToString("  ·  "),
                )
            }
            SmallNote("${row.archived} archived  ·  ${row.path}")
        }
    }
}

@Composable
internal fun RunHistory(
    groups: List<ParallelBatch>,
    busy: Boolean,
    open: (ParallelBatch) -> Unit,
    forget: (ParallelBatch) -> Unit,
    back: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val colors = LocalIntelliJColors.current
    ParallelWindow(back, title = "Run history") {
        IntelliJTextField(
            query,
            { query = it },
            Modifier.fillMaxWidth(),
            "Search runs",
            "Task, agent, branch or status",
        )
        SmallNote("New run archives the current group here. Opening a group sends no prompts.")
        if (busy) Text("Wait for the current group to finish before switching.", color = colors.warning)
        val results = groups.filter { it.matchesQuery(query) }
        if (results.isEmpty()) SmallNote(if (groups.isEmpty()) "No archived runs yet" else "No matching runs")
        for (group in results) {
            key(group) {
                HorizontalDivider(color = colors.border)
                Text(group.prompt, color = colors.textPrimary, maxLines = 3)
                val date =
                    if (group.startedAt > 0) {
                        val local = Instant.ofEpochMilli(group.startedAt).atZone(ZoneId.systemDefault())
                        local.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) + "  ·  "
                    } else {
                        ""
                    }
                SmallNote(date + group.ref.removePrefix("refs/heads/") + "  ·  " + group.commit.take(10))
                RunLimitsSummary(group)
                group.slots.forEach { AttemptSummary(it, it.tree.path == group.preferred) }
                EarlierAttempts(group)
                var confirm by remember { mutableStateOf(false) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJButton("Open run", { open(group) }, enabled = !busy)
                    if (confirm) {
                        IntelliJButton("Forget run", { forget(group) })
                        IntelliJButton("Cancel", { confirm = false })
                    } else {
                        IntelliJButton("Forget…", { confirm = true })
                    }
                }
                if (confirm) SmallNote("Remove only this history entry. Worktrees and conversations stay in place.")
            }
        }
    }
}
