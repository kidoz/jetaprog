package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.CiStatus
import su.kidoz.jetaprog.app.agent.GitHubPull
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun IntegrationPullButton(
    plan: IntegrationPlan,
    actions: DashboardActions,
) {
    IntelliJButton(
        plan.pull?.let { "GitHub PR #${it.number}" } ?: "GitHub PR…",
        { actions.dispatch(IntegrationPullIntent.Open(plan.id)) },
    )
}

@Composable
internal fun ColumnScope.IntegrationPullPanel(
    state: DashboardState,
    actions: DashboardActions,
) {
    val view = checkNotNull(state.pull)
    val watch = state.watches[view.plan.id]
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val back =
        when {
            view.reviewing -> "Edit draft"
            state.guide != null -> "Back to plan"
            state.integrations -> "Back to history"
            else -> "Back to dashboard"
        }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
        Text(
            if (view.reviewing) "Review draft" else "GitHub pull request",
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        IntelliJButton(back, { actions.dispatch(IntegrationPullIntent.Back) }, enabled = !view.busy)
        IntelliJButton("Close", actions.dismiss, enabled = !view.writing)
    }
    if (view.busy) {
        Text(
            if (view.writing) "Creating the draft on GitHub…" else "Checking the integration and GitHub…",
            color = colors.textSecondary,
        )
        return
    }
    val report = view.report
    val pull = report?.pull
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        item {
            view.error?.let { Text(it, color = colors.error) }
            val branch = view.plan.target
            Text("Verified · ${branch.name} · ${branch.head.take(12)}", color = colors.success)
            Text(branch.endpoint.label, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
            if (report != null) {
                Text(
                    report.checkout.repository,
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(view.plan.publicationBranch, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
            }
        }
        if (pull != null) {
            item {
                Column(verticalArrangement = space) {
                    PullHeading(pull, report.current, actions, watch?.refreshing == true)
                    if (pull.open && view.plan.pull != null && (report.current || watch?.active == true)) {
                        WatchControls(watch, actions)
                    }
                }
            }
            if (watch?.unavailable == true) return@LazyColumn
            item { HorizontalDivider(color = colors.border) }
            item {
                Text("Reviews", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
                Text(
                    pull.reviewDecision?.takeIf { it.isNotBlank() }?.display() ?: "No review decision",
                    color = colors.textSecondary,
                )
            }
            items(pull.latestReviews) { review ->
                val label = review.author?.login?.let { "@$it" } ?: "GitHub reviewer"
                Text("$label · ${review.state.display()}", color = colors.textPrimary)
            }
            item { HorizontalDivider(color = colors.border) }
            item {
                Text(pull.ci.label, color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
            }
            items(pull.checks) { check ->
                val color =
                    when (check.ci) {
                        CiStatus.PASSED -> colors.success
                        CiStatus.FAILED -> colors.error
                        CiStatus.RUNNING -> colors.warning
                        else -> colors.textSecondary
                    }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
                    Text(check.label, Modifier.weight(1f), color = colors.textPrimary)
                    Text(check.result.display(), color = color)
                }
            }
        } else if (report == null) {
            item { IntelliJButton("Refresh", { actions.dispatch(IntegrationPullIntent.Refresh) }) }
        } else {
            item { Column(verticalArrangement = space) { DraftForm(view, actions) } }
        }
    }
}

@Composable
internal fun WatchBadge(
    watch: PullWatch,
    id: String,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val tint =
        when {
            watch.unavailable || !watch.report.current -> colors.warningMuted
            watch.pull.ci == CiStatus.FAILED -> colors.errorMuted
            watch.pull.reviewDecision == "CHANGES_REQUESTED" -> colors.warningMuted
            watch.pull.ci == CiStatus.PASSED -> colors.successMuted
            else -> colors.buttonBackground
        }
    Text(
        "Watching ${watch.report.checkout.repository} ${watch.badge}",
        Modifier
            .clip(RoundedCornerShape(Dimensions.cornerRadius.dp))
            .background(tint)
            .clickable(role = Role.Button, onClickLabel = "Open pull request") {
                actions.dispatch(IntegrationPullIntent.Open(id))
            }.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        color = colors.textPrimary,
    )
}

private val watchTime = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

@Composable
private fun WatchControls(
    watch: PullWatch?,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val enabled = watch?.active == true
    val label =
        when {
            watch == null -> "Check every minute while this project is open."
            watch.refreshing -> "Checking GitHub…"
            watch.unavailable -> "Status unavailable · Retrying in one minute"
            watch.checked == null -> "Watching every minute while this project is open."
            else -> "Watching every minute · Checked ${watchTime.format(Instant.ofEpochMilli(watch.checked))}"
        }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp), verticalArrangement = Arrangement.Center) {
        IntelliJButton(if (enabled) "Stop watching" else "Watch PR", {
            actions.dispatch(IntegrationPullIntent.Watch(!enabled))
        })
        Text(
            label,
            Modifier.align(Alignment.CenterVertically),
            color = if (watch?.unavailable == true) colors.warning else colors.textSecondary,
        )
    }
}

private fun String.display() = lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
private fun PullHeading(
    pull: GitHubPull,
    current: Boolean,
    actions: DashboardActions,
    refreshing: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val handler = LocalUriHandler.current
    var failed by remember(pull.url) { mutableStateOf(false) }
    val status = if (pull.open && pull.isDraft) "Draft" else pull.state.display()
    Text("#${pull.number} · ${pull.title}", color = colors.textPrimary, style = MaterialTheme.typography.titleMedium)
    Text("$status · Into ${pull.baseRefName} · ${pull.headRefOid.take(12)}", color = colors.textSecondary)
    if (!current) {
        Text("The PR head changed. These reviews and CI results belong to a different commit.", color = colors.warning)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJButton("Refresh", { actions.dispatch(IntegrationPullIntent.Refresh) }, enabled = !refreshing)
        IntelliJButton("Open on GitHub", {
            failed = runCatching { handler.openUri(pull.url) }.isFailure
        })
    }
    if (failed) SelectionContainer { Text(pull.url, color = colors.textPrimary) }
}

@Composable
private fun DraftForm(
    view: IntegrationPull,
    actions: DashboardActions,
) {
    val colors = LocalIntelliJColors.current
    val draft = view.draft
    val dispatch = actions.dispatch
    val note =
        if (view.published) {
            "GitHub already has this commit on the publication branch. No push is needed."
        } else {
            "The SSH host will push the verified commit to a new branch. Git hooks may run."
        }
    Text(note, color = colors.warning)
    if (view.reviewing) {
        Text("Draft into ${draft.base}", color = colors.textPrimary, style = MaterialTheme.typography.titleSmall)
        Text(view.plan.target.head, color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
        Text(draft.title.trim(), color = colors.textPrimary)
        Text(draft.body.ifEmpty { "No description" }, color = colors.textSecondary)
        Text(
            "GitHub will receive the title and description. No check output is attached.",
            color = colors.textSecondary,
        )
        IntelliJButton(
            if (view.published) "Create draft" else "Push branch and create draft",
            { dispatch(IntegrationPullIntent.Confirm(view)) },
            style = ButtonStyle.PRIMARY,
        )
    } else {
        IntelliJTextField(
            draft.base,
            { dispatch(IntegrationPullIntent.Edit(draft.copy(base = it))) },
            label = "Base branch",
        )
        IntelliJTextField(
            draft.title,
            { dispatch(IntegrationPullIntent.Edit(draft.copy(title = it))) },
            label = "Pull request title",
        )
        IntelliJTextField(
            draft.body,
            { dispatch(IntegrationPullIntent.Edit(draft.copy(body = it))) },
            label = "Description",
            singleLine = false,
        )
        if (!view.canReview) Text("Enter a title and a valid, different base branch.", color = colors.warning)
        IntelliJButton(
            "Review draft…",
            { dispatch(IntegrationPullIntent.Review) },
            style = ButtonStyle.PRIMARY,
            enabled = view.canReview,
        )
    }
}
