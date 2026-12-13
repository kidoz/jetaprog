package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** A single status line: what the agent is doing, what needs the user, and the one next action. */
@Composable
internal fun AgentAttentionSection(
    attention: AgentAttention,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
    reviewVisible: Boolean = false,
    presence: Presence? = null,
    stopState: AgentStopState = AgentStopState.NONE,
    waitingForInput: Boolean = false,
    connectionFailed: Boolean = false,
    detailMaxHeight: Dp = Dimensions.popupCompletionMaxHeight.dp,
    requestExpanded: Boolean? = null,
    onRequestExpandedChange: ((Boolean) -> Unit)? = null,
) {
    if (attention.status == AgentSessionStatus.IDLE && !connectionFailed && !reviewVisible) return
    val approval = attention.approval
    var expanded by remember(approval?.id) { mutableStateOf(false) }
    val showingRequest = requestExpanded ?: expanded
    val colors = LocalIntelliJColors.current
    val statusText =
        when {
            stopState == AgentStopState.STOPPING -> "Stopping"
            waitingForInput && approval == null -> "Waiting for input"
            connectionFailed -> "Connection failed"
            else -> sessionStatusLabel(attention.status)
        }
    val statusTone =
        when {
            connectionFailed -> StatusTone.ERROR
            stopState == AgentStopState.STOPPING -> StatusTone.WARNING
            approval != null || waitingForInput -> StatusTone.WARNING
            attention.execution == AgentExecution.INTERRUPTED -> StatusTone.NEUTRAL
            attention.execution == AgentExecution.FAILED -> StatusTone.ERROR
            attention.status == AgentSessionStatus.REVIEW_READY -> StatusTone.ACCENT
            attention.execution == AgentExecution.RUNNING -> StatusTone.ACCENT
            else -> StatusTone.NEUTRAL
        }
    // The strip is tinted only when the user must act; a running task stays on the plain surface.
    val needsUser = approval != null || waitingForInput || connectionFailed || attention.failure != null
    Column(
        modifier
            .fillMaxWidth()
            .background(if (needsUser) colors.warning.copy(alpha = 0.06f) else colors.toolCardBackground),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.heightIn(min = Dimensions.popupRowHeightCompact.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusDot(statusTone.color())
                Text(
                    statusText,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (attention.execution == AgentExecution.RUNNING && approval == null && presence != null &&
                !waitingForInput
            ) {
                TaskActivity(presence, Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                if (approval != null) {
                    AttentionButton(
                        if (showingRequest) "Hide request" else "Review request",
                        expanded = showingRequest,
                        onClick = {
                            expanded = !showingRequest
                            onRequestExpandedChange?.invoke(expanded)
                        },
                    )
                }
                if (attention.execution == AgentExecution.RUNNING && stopState != AgentStopState.STOPPING) {
                    AttentionButton("Stop", onClick = { dispatch(AgentIntent.Stop) })
                }
                if (connectionFailed) {
                    AttentionButton("Retry", onClick = { dispatch(AgentIntent.EnsureConnected) })
                }
            }
        }
        if (approval != null && !showingRequest) {
            Text(
                text = approval.preview,
                color = colors.textSecondary,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            )
        }
        if (attention.execution == AgentExecution.INTERRUPTED) {
            Text(
                when (stopState) {
                    AgentStopState.DISCONNECTED -> {
                        "Agent did not confirm stopping. Disconnected; queued messages are paused."
                    }

                    AgentStopState.CONFIRMED -> {
                        "Turn ended after Stop. Send a message to continue."
                    }

                    else -> {
                        "The turn stopped. Send a message to continue."
                    }
                },
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = Spacing.md.dp),
            )
        }
        if (connectionFailed) {
            Text(
                "Check the agent command and sign-in, then retry.",
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = Spacing.md.dp),
            )
        }
        attention.failure?.let {
            Text(
                it,
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodySmall,
                modifier =
                    Modifier
                        .heightIn(max = detailMaxHeight)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = Spacing.md.dp),
            )
        }
        val reviewAction =
            reviewVisible || (attention.pendingFiles > 0 && attention.execution != AgentExecution.RUNNING)
        if (reviewAction) {
            Row(modifier = Modifier.padding(horizontal = Spacing.sm.dp)) {
                AttentionButton(
                    if (reviewVisible) "Back to conversation" else "Review changes (${attention.pendingFiles})",
                    onClick = { dispatch(if (reviewVisible) AgentIntent.HideReview else AgentIntent.ShowReview) },
                )
            }
        }
        if (showingRequest && approval != null) {
            key(approval.id) {
                Column(
                    Modifier
                        .heightIn(
                            max = detailMaxHeight,
                        ).verticalScroll(rememberScrollState())
                        .padding(horizontal = Spacing.sm.dp),
                ) {
                    ApprovalCard(approval) { dispatch(AgentIntent.SelectApproval(approval.id, it)) }
                }
            }
        }
    }
}

/** Quiet activity detail; the explicit lifecycle determines whether this is shown. */
@Composable
private fun TaskActivity(
    presence: Presence,
    modifier: Modifier = Modifier,
) {
    var elapsed by remember(presence.startedAtEpochMillis) { mutableStateOf(0L) }
    LaunchedEffect(presence.startedAtEpochMillis) {
        while (true) {
            elapsed = ((System.currentTimeMillis() - presence.startedAtEpochMillis) / TASK_CLOCK_MS).coerceAtLeast(0)
            delay(TASK_CLOCK_MS)
        }
    }
    val target = presence.fileName?.let { " · $it" }.orEmpty()
    val seconds = (elapsed % SECONDS_PER_MINUTE).toString().padStart(2, '0')
    val duration = "${elapsed / SECONDS_PER_MINUTE}:$seconds"
    Text(
        "${presence.action}$target · $duration",
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

private const val TASK_CLOCK_MS: Long = 1_000
private const val SECONDS_PER_MINUTE: Long = 60

/** Reuses the standard button with a visible keyboard focus ring. */
@Composable
private fun AttentionButton(
    text: String,
    expanded: Boolean? = null,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    IntelliJButton(
        text,
        onClick,
        modifier =
            Modifier
                .onFocusChanged { focused = it.hasFocus }
                .semantics {
                    role = Role.Button
                    expanded?.let {
                        stateDescription = if (it) "Expanded" else "Collapsed"
                    }
                }.border(
                    Spacing.xxs.dp,
                    if (focused) LocalIntelliJColors.current.accent else Color.Transparent,
                    RoundedCornerShape(Dimensions.cornerRadius.dp),
                ),
    )
}
