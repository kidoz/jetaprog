package su.kidoz.jetaprog.app.remote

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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun RemoteQueuePanel(
    target: SshEndpoint,
    queue: QueueState,
    dispatch: (QueueIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val selecting = queue.phase == QueuePhase.SELECT
    val reviewing = queue.phase == QueuePhase.REVIEW
    val finished = queue.phase == QueuePhase.FINISHED
    val entries = if (reviewing) queue.chosen else queue.entries
    val back: () -> Unit = {
        if (!queue.active) {
            if (finished) dismiss() else dispatch(QueueIntent.Back)
        }
    }
    DialogOverlay(true, back) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(verticalArrangement = space) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Sync queue",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.textPrimary,
                    )
                    if (queue.active) {
                        val stopping = queue.phase == QueuePhase.STOPPING
                        IntelliJButton(
                            if (stopping) "Stopping…" else "Cancel queue",
                            { dispatch(QueueIntent.Cancel) },
                            enabled = !stopping,
                        )
                    } else {
                        val focus = remember { FocusRequester() }
                        LaunchedEffect(reviewing) { if (reviewing) focus.requestFocus() }
                        val label =
                            when {
                                selecting -> "Back to files"
                                reviewing -> "Edit selection"
                                else -> "Close"
                            }
                        IntelliJButton(label, back, Modifier.focusRequester(focus))
                    }
                }
                Text(target.label, color = colors.textSecondary)
                HorizontalDivider(color = colors.border)
                if (selecting) {
                    Text(
                        "Choose saved files to transfer. Resolve conflicts in the file list.",
                        color = colors.textSecondary,
                    )
                    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                        GroupButton(queue, SyncDirection.PUSH, "uploads", dispatch)
                        GroupButton(queue, SyncDirection.PULL, "downloads", dispatch)
                    }
                } else if (reviewing) {
                    Text(
                        "Check the directions below. Each transfer can replace the destination file.",
                        color = colors.warning,
                    )
                } else {
                    QueueProgress(queue)
                }
                LazyColumn(Modifier.weight(1f, fill = false)) {
                    items(entries, key = { it.change.path }) { item ->
                        TransferRow(item, queue, dispatch)
                    }
                }
                HorizontalDivider(color = colors.border)
                queue.problem?.let { Text(it, color = colors.error) }
                if (selecting || reviewing) {
                    val uploads = queue.chosen.count { it.upload }
                    val downloads = queue.selected.size - uploads
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                        Text(
                            "Upload · $uploads    Download · $downloads",
                            Modifier.weight(1f),
                            color = colors.textPrimary,
                        )
                        IntelliJButton(
                            if (reviewing) "Start sync" else "Review selection",
                            { dispatch(if (reviewing) QueueIntent.Start else QueueIntent.Review) },
                            style = ButtonStyle.PRIMARY,
                            enabled = queue.selected.isNotEmpty(),
                        )
                    }
                } else if (finished) {
                    if (entries.any { it.status == TransferStatus.INTERRUPTED }) {
                        Text(
                            "Retry checks whether the interrupted file arrived. You can also use Pending sync.",
                            color = colors.warning,
                        )
                    }
                    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                        if (entries.any { it.status == TransferStatus.CANCELLED }) {
                            IntelliJButton("Resume remaining", { dispatch(QueueIntent.Resume) })
                        }
                        IntelliJButton("Refresh files", { dispatch(QueueIntent.Back) }, style = ButtonStyle.PRIMARY)
                    }
                } else {
                    Text("Cancelling keeps files already transferred.", color = colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun GroupButton(
    queue: QueueState,
    direction: SyncDirection,
    label: String,
    dispatch: (QueueIntent) -> Unit,
) {
    val group = queue.entries.filter { it.change.direction == direction }
    if (group.isEmpty()) return
    val all = group.all { it.change.path in queue.selected }
    IntelliJButton(if (all) "Clear $label" else "Select $label", { dispatch(QueueIntent.Group(direction, !all)) })
}

@Composable
private fun QueueProgress(queue: QueueState) {
    val colors = LocalIntelliJColors.current
    val done = queue.entries.count { it.status == TransferStatus.DONE }
    val failed = queue.entries.count { it.status == TransferStatus.FAILED }
    val active = queue.entries.firstOrNull { it.status == TransferStatus.ACTIVE }
    val total = queue.entries.size
    val remaining = total - done - failed
    val label =
        buildList {
            add("$done of $total complete")
            if (failed > 0) add("$failed failed")
            if (!queue.active && remaining > 0) add("$remaining unfinished")
        }
    Text(label.joinToString(" · "), color = if (done == total) colors.success else colors.textPrimary)
    LinearProgressIndicator(
        progress = { done.toFloat() / total },
        modifier = Modifier.fillMaxWidth(),
        color =
            when {
                done == total -> colors.success
                failed > 0 -> colors.warning
                else -> colors.accent
            },
        trackColor = colors.divider,
    )
    if (active != null) {
        val verb = if (active.upload) "Uploading" else "Downloading"
        Text("$verb ${active.change.path}", color = colors.textSecondary)
    }
}

@Composable
private fun TransferRow(
    item: QueueEntry,
    queue: QueueState,
    dispatch: (QueueIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val path = item.change.path
    val direction = if (item.upload) "Upload" else "Download"
    val active = item.status == TransferStatus.ACTIVE
    val background = if (active) colors.selectionBackground else colors.editorBackground
    Column(Modifier.fillMaxWidth().background(background).padding(Spacing.sm.dp)) {
        val space = Arrangement.spacedBy(Spacing.sm.dp)
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            if (queue.phase == QueuePhase.SELECT) {
                IntelliJCheckbox(
                    path in queue.selected,
                    { dispatch(QueueIntent.Pick(path, it)) },
                    accessibleLabel = "Queue $direction $path",
                )
            }
            val directionColor =
                when {
                    active -> colors.textPrimary
                    item.upload -> colors.accent
                    else -> colors.textSecondary
                }
            Text(direction, color = directionColor)
            Text(path, Modifier.weight(1f), fontFamily = JetaProgFonts.codeFont, color = colors.textPrimary)
            if (queue.active || queue.phase == QueuePhase.FINISHED) {
                val color =
                    when {
                        active -> colors.textPrimary
                        item.retryable -> colors.warning
                        item.status == TransferStatus.DONE -> colors.success
                        else -> colors.textSecondary
                    }
                Text(item.status.label, color = color)
                if (item.retryable && !queue.active) {
                    IntelliJButton(
                        "Retry",
                        { dispatch(QueueIntent.Retry(path)) },
                        Modifier.semantics { contentDescription = "Retry $path" },
                    )
                }
            }
        }
        item.error?.let { Text(it, color = colors.error) }
    }
}
