package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ProjectSession
import su.kidoz.jetaprog.app.ui.agent.AgentMarkdown
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun AgentLocation(
    session: ProjectSession,
    target: SshEndpoint?,
    modifier: Modifier,
    local: @Composable (Modifier) -> Unit,
) {
    if (target == null) {
        local(modifier)
        return
    }
    val model = remember(session, target) { session.remoteChat(target) }
    val state by model.state.collectAsState()
    Column(modifier) {
        Row(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            IntelliJButton(
                "Local agent",
                { model.dispatch(ChatIntent.Show(false)) },
                style = if (!state.remote) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
            )
            IntelliJButton(
                if (state.approval != null) "SSH · Review" else "SSH agent",
                { model.dispatch(ChatIntent.Show(true)) },
                style = if (state.remote) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
            )
        }
        HorizontalDivider(color = LocalIntelliJColors.current.border)
        if (state.remote) {
            RemoteChatPanel(target, state, model::dispatch)
        } else {
            local(Modifier.fillMaxSize())
        }
    }
}

@Composable
internal fun RemoteChatPanel(
    target: SshEndpoint,
    state: RemoteChatState,
    dispatch: (ChatIntent) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val detailHeight = minOf(Dimensions.agentIntroMinHeight.dp, maxHeight / 4)
        RemoteChatContent(target, state, detailHeight, dispatch)
    }
}

@Composable
private fun RemoteChatContent(
    target: SshEndpoint,
    state: RemoteChatState,
    detailHeight: Dp,
    dispatch: (ChatIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val approval = state.approval?.takeIf { state.status == ChatStatus.BUSY }
    val offline = state.status == ChatStatus.OFFLINE
    val ready = state.status == ChatStatus.READY
    val active = ready || state.status == ChatStatus.BUSY || state.status == ChatStatus.STOPPING
    Column(
        Modifier.fillMaxSize().background(colors.toolWindowBackground).padding(Spacing.md.dp),
        verticalArrangement = space,
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                target.host,
                Modifier.padding(end = Spacing.sm.dp),
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                if (approval != null) "Waiting for approval" else state.status.label,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color =
                    when {
                        approval != null -> colors.warning
                        ready -> colors.success
                        active -> colors.accent
                        else -> colors.textSecondary
                    },
            )
        }
        Text(target.folder, color = colors.textSecondary)
        val queued = state.task?.phase == TaskPhase.QUEUED
        if (queued) {
            Text("Worktree task queued", color = colors.accent)
            IntelliJButton("Cancel task", { dispatch(ChatIntent.Stop) })
        } else if (offline) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = space,
            ) {
                IntelliJTextField(
                    state.adapter,
                    { dispatch(ChatIntent.Adapter(it)) },
                    label = "Remote ACP executable",
                    placeholder = "/usr/local/bin/agent-acp",
                )
                Text(
                    "Use a signed-in ACP adapter on the host. It can change remote files. Local edits stay here.",
                    color = colors.textSecondary,
                )
                FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                    IntelliJButton(
                        if (state.canResume) "Reconnect" else "Connect",
                        { dispatch(ChatIntent.Connect) },
                        enabled = state.adapter.isNotBlank(),
                        style = ButtonStyle.PRIMARY,
                    )
                    if (state.canResume) IntelliJButton("New chat", { dispatch(ChatIntent.New) })
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                Text(state.adapter, Modifier.weight(1f), color = colors.textSecondary)
                IntelliJButton(
                    "Disconnect",
                    { dispatch(ChatIntent.Disconnect) },
                    enabled = state.status != ChatStatus.LOADING && state.status != ChatStatus.CLOSING,
                )
            }
        }
        state.notice?.let { Text(it, color = colors.warning) }
        HorizontalDivider(color = colors.border)
        val list = rememberLazyListState()
        LaunchedEffect(
            state.lines.size,
            state.lines
                .lastOrNull()
                ?.text
                ?.length,
        ) {
            val end = state.lines.lastIndex
            if (end >= 0 && !list.isScrollInProgress &&
                (
                    list.layoutInfo.visibleItemsInfo
                        .lastOrNull()
                        ?.index ?: end
                ) >= end - 1
            ) {
                list.scrollToItem(end)
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f), state = list, verticalArrangement = space) {
            items(state.lines) { line ->
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                    Text(line.author, color = if (line.author == "Agent") colors.accent else colors.textSecondary)
                    if (line.author == "Agent") {
                        AgentMarkdown(line.text)
                    } else {
                        SelectionContainer { Text(line.text, color = colors.textPrimary) }
                    }
                }
            }
        }
        if (approval != null) {
            HorizontalDivider(color = colors.border)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                Text("Review on ${target.host}", Modifier.weight(1f), color = colors.warning)
                IntelliJButton("Stop", { dispatch(ChatIntent.Stop) })
            }
            Column(
                Modifier.heightIn(max = detailHeight).verticalScroll(rememberScrollState()),
            ) {
                Text(approval.title, color = colors.textPrimary)
                if (approval.input.isNotBlank()) {
                    SelectionContainer {
                        Text(approval.input, color = colors.textSecondary)
                    }
                }
            }
            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                IntelliJButton("Deny", { dispatch(ChatIntent.Decide(approval, false)) })
                if (approval.allow != null) {
                    IntelliJButton("Allow once", { dispatch(ChatIntent.Decide(approval, true)) })
                }
            }
        } else if (active && !queued) {
            IntelliJTextField(
                state.draft,
                { dispatch(ChatIntent.Draft(it)) },
                modifier = Modifier.heightIn(max = Dimensions.agentIntroMinHeight.dp),
                label = "Message remote agent",
                placeholder = "Ask about the remote workspace",
                singleLine = false,
            )
            if (ready) {
                IntelliJButton(
                    "Send",
                    { dispatch(ChatIntent.Send) },
                    style = ButtonStyle.PRIMARY,
                    enabled = state.draft.isNotBlank(),
                )
            } else {
                IntelliJButton("Stop", { dispatch(ChatIntent.Stop) }, enabled = state.status == ChatStatus.BUSY)
            }
        }
    }
}
