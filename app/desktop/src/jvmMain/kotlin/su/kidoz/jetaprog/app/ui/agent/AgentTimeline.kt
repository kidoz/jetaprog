package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

internal data class TimelineEntry(
    val turn: String,
    val block: String?,
    val category: String,
    val title: String,
    val detail: String = "",
    val failed: Boolean = false,
)

internal fun timelineEntries(turns: List<Turn>): List<TimelineEntry> =
    buildList {
        for (turn in turns) {
            when (turn) {
                is Turn.User -> {
                    add(TimelineEntry(turn.id, null, "You", turn.text.take(240)))
                }

                is Turn.Agent -> {
                    for (block in turn.blocks) {
                        val id = turn.id
                        when (block) {
                            is Block.Text -> {
                                if (!block.thought && block.text.isNotBlank()) {
                                    add(TimelineEntry(id, block.id, "Reply", block.text.take(240)))
                                }
                            }

                            is Block.Tool -> {
                                val failed = block.displayStatus == ToolStatus.FAILED
                                val label =
                                    when (block.displayStatus) {
                                        ToolStatus.RUNNING -> "Running"
                                        ToolStatus.OK -> "Completed"
                                        ToolStatus.FAILED -> "Failed"
                                        ToolStatus.INTERRUPTED -> "Interrupted"
                                    }
                                val detail =
                                    listOfNotNull(
                                        block.exitCode?.let { "Exit $it" },
                                        block.durationMillis?.let { "$it ms" },
                                    )
                                add(
                                    TimelineEntry(
                                        id,
                                        block.id,
                                        label,
                                        (block.command ?: block.name).take(240),
                                        detail.joinToString(" · "),
                                        failed,
                                    ),
                                )
                            }

                            is Block.Diff -> {
                                add(
                                    TimelineEntry(
                                        id,
                                        block.id,
                                        "Edit",
                                        block.path,
                                        "+${block.added} −${block.removed} · ${block.decision.name.lowercase()}",
                                    ),
                                )
                            }

                            is Block.Approval -> {
                                add(
                                    TimelineEntry(
                                        id,
                                        block.id,
                                        block.decisionLabel ?: if (block.resolved) "Decided" else "Request",
                                        block.title.take(240),
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

@Composable
internal fun AgentTimeline(
    state: AgentUiState,
    jump: (TimelineEntry) -> Unit,
    dispatch: (AgentIntent) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val entries = remember(state.turns) { timelineEntries(state.turns) }
    val rows =
        remember(entries, query) {
            if (query.isBlank()) {
                entries
            } else {
                entries.filter {
                    it.title.contains(query, true) || it.category.contains(query, true) ||
                        it.detail.contains(query, true)
                }
            }
        }
    val colors = LocalIntelliJColors.current
    Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        TaskSearchField(query, { query = it }, "Filter timeline", placeholder = "Filter steps or failures")
        if (rows.isEmpty()) {
            Text(
                if (entries.isEmpty()) "No recorded steps yet." else "No matching steps.",
                color = colors.textMuted,
            )
        }
        LazyColumn {
            itemsIndexed(
                rows,
                key = { _, row -> "${row.turn.length}:${row.turn}:${row.block}" },
                contentType = { _, _ -> "step" },
            ) { index, row ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .agentFocusRing(RoundedCornerShape(Dimensions.cornerRadius.dp))
                        .semantics { contentDescription = "Jump to ${row.category} · ${row.title}" }
                        .clickable(role = Role.Button) { jump(row) }
                        .padding(Spacing.sm.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        Text(
                            "${index + 1}  ${row.category}",
                            color = if (row.failed) colors.error else colors.textLink,
                            fontSize = 11.sp,
                        )
                        Text(row.detail, color = colors.textMuted, fontSize = 11.sp)
                    }
                    Text(
                        row.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                    )
                }
                InlineDivider()
            }
            if (state.error != null && query.isBlank()) {
                item {
                    Text(state.error, color = colors.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    TaskLink("Inspect checks") { dispatch(AgentIntent.RevealChecks(true)) }
                }
            }
        }
    }
}

@Composable
internal fun TimelineTarget(
    active: TimelineEntry?,
    content: @Composable () -> Unit,
) {
    if (active == null) {
        content()
        return
    }
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(active) {
        withFrameNanos { }
        requester.bringIntoView()
    }
    Box(Modifier.bringIntoViewRequester(requester).background(LocalIntelliJColors.current.selectionBackground)) {
        content()
    }
}

@Composable
internal fun BranchDialog(
    turn: Turn,
    cancel: () -> Unit,
    create: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val excerpt =
        when (turn) {
            is Turn.User -> {
                turn.text
            }

            is Turn.Agent -> {
                turn.blocks
                    .filterIsInstance<Block.Text>()
                    .last { !it.thought }
                    .text
            }
        }
    DialogOverlay(true, cancel) {
        DialogContainer(Modifier.width(Dimensions.dialogMinWidth.dp)) {
            Text("Branch through this message?", color = colors.textPrimary, fontSize = 16.sp)
            Text(
                excerpt.take(360),
                Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.md.dp)
                    .background(colors.selectionBackground)
                    .padding(Spacing.sm.dp),
                color = colors.textPrimary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Copies visible conversation text into a separate chat. Files, tool calls and attachments stay behind. Your original draft stays with its chat.",
                Modifier.padding(vertical = Spacing.md.dp),
                color = colors.textSecondary,
            )
            Text(
                "The next send can include up to 32,000 recent characters. You can turn this off before sending.",
                color = colors.textSecondary,
            )
            Row(
                Modifier.fillMaxWidth().padding(top = Spacing.md.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, androidx.compose.ui.Alignment.End),
            ) {
                IntelliJButton("Cancel", cancel)
                IntelliJButton("Create branch", create, style = ButtonStyle.PRIMARY)
            }
        }
    }
}
