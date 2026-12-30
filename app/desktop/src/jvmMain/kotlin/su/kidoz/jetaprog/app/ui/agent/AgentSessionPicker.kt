package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentCheckout
import su.kidoz.jetaprog.app.agent.AgentSessionStatus
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.AgentSessionHost

internal enum class SessionGroup(
    val label: String,
) {
    DECISION("Needs you"),
    FAILED("Failed"),
    CHECK("Check failed"),
    REVIEW("Review"),
    RUNNING("Running"),
    OTHER("Other"),
}

internal fun AgentCheckoutSummary.group(): SessionGroup =
    when {
        waitingForInput || status == AgentSessionStatus.WAITING_APPROVAL -> SessionGroup.DECISION
        status == AgentSessionStatus.FAILED && !historicalFailure -> SessionGroup.FAILED
        failedCheck -> SessionGroup.CHECK
        pendingFiles > 0 -> SessionGroup.REVIEW
        isRunning -> SessionGroup.RUNNING
        else -> SessionGroup.OTHER
    }

internal fun AgentCheckoutSummary.matches(query: String): Boolean =
    listOfNotNull(title, branch, path, taskName, label).any { it.contains(query.trim(), ignoreCase = true) }

private fun AgentCheckoutSummary.reviewSummary(): String {
    val files =
        when {
            pendingFiles == 1 -> "1 file"
            pendingFiles > 1 -> "$pendingFiles files"
            else -> null
        }
    return listOfNotNull("Check failed".takeIf { failedCheck }, files).joinToString(" · ")
}

@Composable
internal fun AgentSessionPicker(
    host: AgentSessionHost,
    branch: String?,
    onDismiss: () -> Unit,
    onShow: () -> Unit,
) {
    val trees by host.worktrees.collectAsState()
    val restoring by host.restoring.collectAsState()
    if (restoring) {
        DialogOverlay(true, onDismiss) {
            DialogContainer { Text("Restoring sessions…", color = LocalIntelliJColors.current.textPrimary) }
        }
        return
    }
    val owners =
        remember(host) { (listOf(host.main) + trees.map { it.session }).associateBy { it.state.value.workspacePath } }
    val sessions =
        owners.values.mapNotNull { owner ->
            val tree = trees.find { it.session === owner }?.tree
            if (tree == null && owner !== host.main) return@mapNotNull null
            key(owner) {
                val state by owner.state.collectAsState()
                remember(state, tree, branch) {
                    checkoutSummary(
                        if (tree == null) AgentCheckout.MAIN else AgentCheckout.WORKTREE,
                        state,
                        active = owner === host.active.value,
                        branch = tree?.branch ?: branch,
                        taskName = tree?.taskName,
                    ).copy(failedCheck = state.failedChecks().isNotEmpty())
                }
            }
        }
    SessionPickerDialog(sessions, onDismiss) { target ->
        val owner = owners[target.path]
        if (owner === host.main || host.worktrees.value.any { it.session === owner }) {
            host.reveal(target.path, openReview = target.group() == SessionGroup.REVIEW)
            if (target.group() == SessionGroup.CHECK) owner?.dispatch(AgentIntent.RevealChecks(true))
            onShow()
        }
    }
}

@Composable
internal fun SessionPickerDialog(
    sessions: List<AgentCheckoutSummary>,
    onDismiss: () -> Unit,
    onOpen: (AgentCheckoutSummary) -> Unit,
) {
    val order = remember { sessions.sortedBy { it.group() } }
    val live = sessions.associateBy { it.path }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf<SessionGroup?>(null) }
    val rows =
        remember(query, filter) {
            order.map { live[it.path] ?: it }.filter { it.matches(query) && (filter == null || it.group() == filter) }
        }
    var selected by remember(rows) { mutableStateOf(0) }
    val current = rows.getOrNull(selected)?.let { live[it.path] }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val colors = LocalIntelliJColors.current
    DialogOverlay(true, onDismiss) {
        DialogContainer(
            Modifier.width(Dimensions.popupSearchWidth.dp).heightIn(max = Dimensions.popupSearchHeight.dp),
        ) {
            IntelliJTextField(
                query,
                { query = it },
                label = "Find Agent Session",
                placeholder = "Task, branch or path",
                inputModifier =
                    Modifier.focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown || rows.isEmpty()) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionDown -> selected = (selected + 1) % rows.size
                            Key.DirectionUp -> selected = (selected + rows.lastIndex) % rows.size
                            Key.Enter, Key.NumPadEnter -> current?.let(onOpen)
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
            )
            FlowRow(
                modifier = Modifier.padding(vertical = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                val groups = order.map { it.group() }.distinct().filter { it != SessionGroup.OTHER }
                (listOf(null) + groups).forEach { group ->
                    IntelliJButton(
                        text = group?.label ?: "All",
                        style = if (group == filter) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
                        onClick = {
                            filter = group
                            focus.requestFocus()
                        },
                    )
                }
            }
            if (rows.isEmpty()) Text("No matching sessions", color = colors.textSecondary)
            LazyColumn(Modifier.weight(1f, fill = false), state = list) {
                itemsIndexed(rows, key = { _, row -> row.path }) { index, original ->
                    val row = live[original.path]
                    if (row == null) {
                        Text("Closed · " + agentSessionTabLabel(original), color = colors.textSecondary)
                    } else {
                        PopupListRow(
                            selected = index == selected,
                            onClick = { onOpen(row) },
                            height = Dimensions.popupRowHeight.dp * 2,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    row.taskName ?: row.title ?: agentSessionTabLabel(row),
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val details =
                                    listOfNotNull(
                                        row.branch,
                                        row.title?.takeIf { row.taskName != null },
                                        row.activitySummary,
                                    ).joinToString(" · ")
                                Text(
                                    details,
                                    color = if (index == selected) colors.textPrimary else colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column {
                                Text(
                                    if (row.historicalFailure &&
                                        row.status == AgentSessionStatus.FAILED
                                    ) {
                                        "Past failure"
                                    } else {
                                        row.statusLabel
                                    },
                                    color = colors.textPrimary,
                                )
                                if (row.failedCheck || row.pendingFiles > 0) {
                                    Text(
                                        row.reviewSummary(),
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            current?.let { AgentWorkspaceContext(it.path) }
            LaunchedEffect(Unit) { focus.requestFocus() }
            LaunchedEffect(rows, selected) {
                if (rows.isNotEmpty() &&
                    list.layoutInfo.visibleItemsInfo.none {
                        it.index == selected && it.offset >= 0 &&
                            it.offset + it.size <= list.layoutInfo.viewportEndOffset
                    }
                ) {
                    list.scrollToItem(selected)
                }
            }
        }
    }
}
