package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** One row per checkout. A waiting question takes precedence over failures and review links. */
internal fun List<AgentCheckoutSummary>.inboxItems(): List<SessionActivity> =
    map { SessionActivity(it) }
        .filter { it.priority() != InboxPriority.QUIET }
        .sortedBy { it.priority() }

private enum class InboxPriority { REQUEST, FAILURE, REVIEW, RESULT, QUIET }

private fun SessionActivity.priority(): InboxPriority =
    when {
        ActivityFilter.WAITING.matches(this) -> InboxPriority.REQUEST
        ActivityFilter.FAILED.matches(this) -> InboxPriority.FAILURE
        summary.pendingFiles > 0 -> InboxPriority.REVIEW
        summary.unseen && finished && !summary.historicalFailure -> InboxPriority.RESULT
        else -> InboxPriority.QUIET
    }

internal fun SessionActivity.inboxAction(): String =
    when (primaryTarget()) {
        ActivityTarget.REVIEW -> {
            if (summary.pendingFiles == 1) "Review 1 file" else "Review ${summary.pendingFiles} files"
        }

        ActivityTarget.CHECKS -> {
            "View checks"
        }

        ActivityTarget.GITHUB -> {
            "View CI"
        }

        ActivityTarget.CHAT -> {
            when {
                summary.waitingForInput -> "Answer"
                ActivityFilter.WAITING.matches(this) -> "View request"
                ActivityFilter.FAILED.matches(this) -> "View failure"
                else -> "View result"
            }
        }
    }

internal fun SessionActivity.matchesInbox(query: String): Boolean =
    query.trim().split(' ').all { word ->
        summary.matches(word) ||
            listOfNotNull(summary.activitySummary, summary.pullLabel, statusText(), inboxAction())
                .any { it.contains(word, ignoreCase = true) }
    }

@Composable
internal fun WorkspaceTab(
    label: String,
    active: Boolean,
    description: String,
    modifier: Modifier = Modifier,
    select: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Text(
        label,
        fontSize = 12.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
        color = if (active) colors.textPrimary else colors.textSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier =
            modifier
                .heightIn(min = Dimensions.popupRowHeightCompact.dp)
                .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                .semantics {
                    contentDescription = description
                    selected = active
                }.clickable(role = Role.Tab, onClick = select)
                .drawBehind {
                    if (active) {
                        val stroke = Dimensions.activeRule.dp.toPx()
                        val y = size.height - stroke / 2
                        drawLine(colors.accent, Offset(0f, y), Offset(size.width, y), stroke)
                    }
                }.padding(horizontal = Spacing.xs.dp, vertical = Spacing.sm.dp),
    )
}

/** Background events never take focus. The existing worktree banner still owns Bring and its file preview. */
@Composable
internal fun WorkspaceNotification(
    switcher: AgentWorkspaceSwitcherState,
    actions: AgentWorkspaceSwitcherActions,
    sidebar: AgentTaskSidebarState?,
    pinned: Boolean,
) {
    val updates = switcher.backgrounds.inboxItems()
    if (sidebar == null || updates.isEmpty() || backgroundCheckoutBanner(switcher)?.canBring == true) {
        AgentBackgroundCheckoutBanner(switcher, actions)
        return
    }
    var dismissed by remember { mutableStateOf(emptySet<AgentCheckoutSummary>()) }
    LaunchedEffect(updates) {
        dismissed = dismissed.intersect(updates.map { it.summary }.toSet())
    }
    if (pinned && sidebar.inbox && sidebar.inboxSearch.isBlank()) return
    val first = updates.firstOrNull { it.summary !in dismissed } ?: return
    val row = first.summary
    val request = ActivityFilter.WAITING.matches(first)
    val action = first.inboxAction()
    val colors = LocalIntelliJColors.current
    val title = row.taskName ?: row.title ?: agentSessionTabLabel(row)
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(first.statusColor())
        Text(
            "$title · ${first.statusText()}",
            Modifier.weight(1f),
            color = colors.textPrimary,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (updates.size > 1) {
            TaskLink("+${updates.size - 1} more", sidebar::requestInbox)
        }
        TaskLink(action) { sidebar.open(row.path, first.primaryTarget()) }
        if (!request) IconActionButton(Icons.Default.Close, "Dismiss update", { dismissed = dismissed + row })
    }
}
