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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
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
    showChecksNotRun: Boolean = false,
    presence: Presence? = null,
    stopState: AgentStopState = AgentStopState.NONE,
    waitingForInput: Boolean = false,
    connectionFailed: Boolean = false,
    showPreview: Boolean = true,
    detailMaxHeight: Dp = Dimensions.popupCompletionMaxHeight.dp,
    requestExpanded: Boolean? = null,
    onRequestExpandedChange: ((Boolean) -> Unit)? = null,
) {
    if (attention.execution == AgentExecution.IDLE && !connectionFailed && !waitingForInput &&
        attention.approval == null && stopState != AgentStopState.STOPPING
    ) {
        if (reviewVisible || attention.pendingFiles > 0) {
            ReviewNavigation(attention.pendingFiles, reviewVisible, dispatch, modifier, showChecksNotRun)
        }
        return
    }
    val approval = attention.approval
    var expanded by remember(approval?.id) { mutableStateOf(false) }
    val showingRequest = requestExpanded ?: expanded
    val trigger = remember { FocusRequester() }
    val choices = remember { FocusRequester() }

    fun setExpanded(show: Boolean) {
        expanded = show
        onRequestExpandedChange?.invoke(show)
    }
    if (showingRequest && approval != null) {
        // Opening a request must never focus an action that grants permission.
        LaunchedEffect(approval.id) { trigger.requestFocus() }
    }
    val colors = LocalIntelliJColors.current
    val statusText =
        when {
            stopState == AgentStopState.STOPPING -> {
                "Stopping"
            }

            waitingForInput && approval == null -> {
                "Waiting for input"
            }

            connectionFailed -> {
                "Connection failed"
            }

            else -> {
                sessionStatusLabel(attention.status)
            }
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
            .onPreviewKeyEvent { event ->
                if (!showingRequest || approval == null || event.key != Key.Escape) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    trigger.requestFocus()
                    setExpanded(false)
                }
                true
            }.background(if (needsUser) colors.warning.copy(alpha = 0.06f) else colors.toolCardBackground),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        val inset = if (approval != null && !showPreview) Spacing.xxs.dp else Spacing.sm.dp
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = inset),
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
                !waitingForInput && stopState != AgentStopState.STOPPING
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
                        modifier =
                            Modifier.focusRequester(trigger).focusProperties {
                                if (showingRequest && approval.choices.isNotEmpty()) next = choices
                            },
                        onClick = { setExpanded(!showingRequest) },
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
        if (approval != null && !showingRequest && showPreview) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = approval.preview,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onRequestExpandedChange != null) KeyHint("F6")
            }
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
            ReviewNavigation(attention.pendingFiles, reviewVisible, dispatch)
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
                    ApprovalCard(approval, dispatch, Modifier.focusRequester(choices))
                }
            }
        }
    }
}

@Composable
private fun ReviewNavigation(
    pending: Int,
    reviewVisible: Boolean,
    dispatch: (AgentIntent) -> Unit,
    modifier: Modifier = Modifier,
    showChecksNotRun: Boolean = false,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        AttentionButton(
            if (reviewVisible) "Back to conversation" else "Review changes ($pending)",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            onClick = { dispatch(if (reviewVisible) AgentIntent.HideReview else AgentIntent.ShowReview) },
        )
        if (showChecksNotRun && !reviewVisible) {
            Text("Checks not run", color = LocalIntelliJColors.current.textSecondary, fontSize = 12.sp)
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
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    IntelliJButton(
        text,
        onClick,
        modifier =
            modifier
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
