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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.agent.PullState
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost

internal enum class ActivityTarget { CHAT, REVIEW, CHECKS, GITHUB }

internal data class SessionActivity(
    val summary: AgentCheckoutSummary,
    val finished: Boolean = summary.finished,
    val reviewed: Int = 0,
    val github: PullState? = null,
) {
    val ciFailed: Boolean get() = github?.failed ?: summary.ciFailed
}

/** Pick one destination without dropping the other reasons a session needs attention. */
internal fun SessionActivity.primaryTarget(): ActivityTarget =
    when (summary.group()) {
        SessionGroup.DECISION, SessionGroup.FAILED -> {
            ActivityTarget.CHAT
        }

        SessionGroup.CHECK -> {
            ActivityTarget.CHECKS
        }

        else -> {
            when {
                ciFailed -> ActivityTarget.GITHUB
                summary.pendingFiles > 0 -> ActivityTarget.REVIEW
                else -> ActivityTarget.CHAT
            }
        }
    }

internal enum class ActivityFilter(
    val label: String,
) {
    ALL("All"),
    UNSEEN("Unseen"),
    WAITING("Needs you"),
    FAILED("Failed"),
    REVIEW("Review"),
    RUNNING("Running"),
    FINISHED("Finished"),
    ;

    fun matches(item: SessionActivity): Boolean =
        with(item.summary) {
            when (this@ActivityFilter) {
                ALL -> {
                    true
                }

                UNSEEN -> {
                    unseen
                }

                WAITING -> {
                    waitingForInput || status == AgentSessionStatus.WAITING_APPROVAL
                }

                FAILED -> {
                    item.ciFailed || failedCheck ||
                        (status == AgentSessionStatus.FAILED && !historicalFailure)
                }

                REVIEW -> {
                    pendingFiles > 0
                }

                RUNNING -> {
                    isRunning
                }

                FINISHED -> {
                    item.finished
                }
            }
        }
}

/** Cache command evidence independently of typing, selection and other composer changes. */
@Composable
internal fun AgentCheckoutSummary.withActivity(
    state: AgentUiState,
    pull: PullState?,
): AgentCheckoutSummary {
    val failed =
        remember(state.turns, state.workspaceRevision, state.isStreaming, state.hasUnsavedEdits) {
            state.failedChecks().isNotEmpty()
        }
    val ci = pull?.failed == true
    return copy(
        failedCheck = failed,
        pullLabel = pull?.badge,
        ciFailed = ci,
        finished = state.finishedTurn() && !failed && !ci,
    )
}

internal fun SessionActivity.statusText(): String =
    when {
        primaryTarget() == ActivityTarget.CHECKS -> "Check failed"
        primaryTarget() == ActivityTarget.GITHUB -> "CI failed"
        ActivityFilter.WAITING.matches(this) -> summary.statusLabel
        summary.historicalFailure && summary.status == AgentSessionStatus.FAILED -> "Past failure"
        finished && summary.pendingFiles == 0 && !ActivityFilter.FAILED.matches(this) -> "Finished"
        else -> summary.statusLabel
    }

@Composable
internal fun SessionActivity.statusColor(): Color {
    val colors = LocalIntelliJColors.current
    return when {
        ActivityFilter.WAITING.matches(this) -> colors.warning
        ActivityFilter.FAILED.matches(this) -> colors.error
        finished -> colors.success
        summary.isRunning -> colors.accent
        else -> colors.textSecondary
    }
}

/** Resolve the checkout again at click time. A closed worktree must never fall back to Main. */
internal fun AgentSessionHost.openActivity(
    path: String,
    target: ActivityTarget,
    onPullRequest: (String) -> Unit,
): Boolean {
    val owner = sessionAt(path) ?: return false
    if (target == ActivityTarget.GITHUB) {
        onPullRequest(path)
        return true
    }
    reveal(path, openReview = target == ActivityTarget.REVIEW)
    if (target == ActivityTarget.CHAT) owner.dispatch(AgentIntent.HideReview)
    if (target == ActivityTarget.CHECKS) owner.dispatch(AgentIntent.RevealChecks(true))
    return true
}

internal fun AgentUiState.finishedTurn(): Boolean =
    !isStreaming && !interrupted && error.isNullOrBlank() && questions.isEmpty() && turns.lastOrNull() is Turn.Agent

@Composable
internal fun AgentActivityCenter(
    host: AgentSessionHost,
    branch: String?,
    unseen: List<String>,
    onDismiss: () -> Unit,
    onShow: () -> Unit,
    onUsage: () -> Unit,
    onWorkflows: () -> Unit,
    github: Map<String, PullState>,
    onPullRequest: (String) -> Unit,
) {
    val trees by host.worktrees.collectAsState()
    val active by host.active.collectAsState()
    val main by host.main.state.collectAsState()
    val owners = listOf(host.main) + trees.map { it.session }
    val sessions =
        owners.map { owner ->
            key(owner) {
                val state by owner.state.collectAsState()
                val tree = trees.firstOrNull { it.session === owner }?.tree
                val summary =
                    checkoutSummary(
                        if (tree == null) AgentCheckout.MAIN else AgentCheckout.WORKTREE,
                        state,
                        owner === active,
                        tree?.branch ?: branch,
                        tree?.taskName,
                        state.workspacePath in unseen,
                    )
                val reviewed =
                    remember(state.turns, state.reviewRevisions) {
                        state.reviewRows().count { it.pendingBlockIds.isEmpty() }
                    }
                val pull = github[state.workspacePath]
                SessionActivity(summary.withActivity(state, pull), reviewed = reviewed, github = pull)
            }
        }
    ActivityDialog(
        sessions,
        main.desktopAlerts,
        { host.main.dispatch(AgentIntent.SetDesktopAlerts(it)) },
        onDismiss,
        onUsage,
        onWorkflows,
    ) { item, target ->
        val path = item.summary.path
        if (host.sessionAt(path) !in owners) return@ActivityDialog
        if (host.openActivity(path, target, onPullRequest) && target != ActivityTarget.GITHUB) onShow()
    }
}

@Composable
internal fun ActivityDialog(
    sessions: List<SessionActivity>,
    desktopAlerts: Boolean,
    onAlerts: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    onUsage: (() -> Unit)? = null,
    onWorkflows: (() -> Unit)? = null,
    onOpen: (SessionActivity, ActivityTarget) -> Unit,
) {
    var filter by remember { mutableStateOf(ActivityFilter.ALL) }
    var query by remember { mutableStateOf("") }
    val matches = sessions.filter { it.summary.matches(query) }
    val colors = LocalIntelliJColors.current
    DialogOverlay(true, onDismiss) {
        val size = Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp)
        DialogContainer(size) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Agent Activity Center",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (onWorkflows != null) {
                    IntelliJButton("Workflows", onClick = onWorkflows, modifier = Modifier.padding(end = Spacing.sm.dp))
                }
                if (onUsage != null) {
                    IntelliJButton("Usage", onClick = onUsage, modifier = Modifier.padding(end = Spacing.sm.dp))
                }
                IntelliJButton("Close", onClick = onDismiss)
            }
            TaskSearchField(query, { query = it }, "Search activity")
            FlowRow(
                Modifier.padding(vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                ActivityFilter.entries.forEach { option ->
                    val count = matches.count(option::matches)
                    IntelliJButton(
                        "${option.label} $count",
                        style = if (filter == option) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        onClick = { filter = option },
                    )
                }
            }
            val visible = matches.filter(filter::matches)
            if (visible.isEmpty()) Text("No sessions in this group", color = colors.textSecondary)
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                items(visible, key = { it.summary.path }) { item ->
                    ActivityRow(item) { onOpen(item, it) }
                }
            }
            IntelliJCheckbox(
                desktopAlerts,
                onAlerts,
                Modifier.padding(top = Spacing.md.dp),
                label = "Desktop alerts while JetaProg is in the background",
            )
        }
    }
}

@Composable
private fun ActivityRow(
    item: SessionActivity,
    onOpen: (ActivityTarget) -> Unit,
) {
    val row = item.summary
    val colors = LocalIntelliJColors.current
    val primary = item.primaryTarget()
    val status = item.statusText()
    val tint = item.statusColor()
    Column(
        Modifier.fillMaxWidth().background(colors.background).padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            val title = row.taskName ?: row.title ?: agentSessionTabLabel(row)
            Text(
                title,
                Modifier.weight(1f),
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(status, color = tint)
        }
        val context =
            listOfNotNull(
                "Unseen".takeIf { row.unseen },
                "Current".takeIf { row.active },
                row.branch ?: row.label,
                row.activitySummary,
                "${row.queuedCount} queued".takeIf { row.queuedCount > 0 },
            )
        if (row.pendingFiles + item.reviewed > 0) {
            ReviewProgress(item.reviewed, item.reviewed + row.pendingFiles)
        }
        Text(context.joinToString(" · "), color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(row.path, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        item.github?.let { state ->
            val events = state.events.distinct().take(2)
            val summary = state.error ?: events.joinToString("  ·  ")
            if (summary.isNotBlank()) Text(summary, color = if (state.failed) colors.error else colors.textSecondary)
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            val action =
                when {
                    row.waitingForInput -> "Answer"
                    row.status == AgentSessionStatus.WAITING_APPROVAL -> "View request"
                    else -> "Open"
                }
            val actions =
                buildMap {
                    put(ActivityTarget.CHAT, action)
                    if (row.pendingFiles > 0) put(ActivityTarget.REVIEW, "Review (${row.pendingFiles})")
                    if (row.failedCheck) put(ActivityTarget.CHECKS, "Failed checks")
                    val secondaryFailure = item.ciFailed && primary != ActivityTarget.GITHUB
                    put(ActivityTarget.GITHUB, if (secondaryFailure) "CI failed" else "GitHub")
                }
            for (target in actions.keys.sortedBy { it != primary }) {
                IntelliJButton(
                    actions.getValue(target),
                    onClick = { onOpen(target) },
                    style = if (target == primary) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                )
            }
        }
    }
}
