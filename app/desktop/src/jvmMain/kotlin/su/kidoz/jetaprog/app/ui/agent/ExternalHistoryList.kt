package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ExternalHistoryList(
    history: ExternalHistory,
    rows: List<ExternalSession>,
    workspace: String,
    now: Long,
    deleting: ExternalSession?,
    confirm: (ExternalSession?) -> Unit,
    dispatch: (AgentIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val idle = history.progress == null
    val agent = history.agent
    val label = agent.name
    Column(
        modifier = Modifier.fillMaxWidth().padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = workspace,
                fontSize = 11.sp,
                color = colors.textSecondary,
                modifier = Modifier.weight(1f),
                maxLines = if (deleting == null) 1 else Int.MAX_VALUE,
                overflow = TextOverflow.Ellipsis,
            )
            IconActionButton(
                Icons.Default.Add,
                "New chat",
                {
                    dispatch(AgentIntent.HideHistory)
                    dispatch(AgentIntent.NewChat)
                },
                enabled = idle && deleting == null,
            )
            IconActionButton(
                Icons.Default.Refresh,
                "Refresh $label sessions",
                { dispatch(AgentIntent.BrowseExternal(agent.id)) },
                enabled = idle && deleting == null,
            )
        }
        if (deleting != null) {
            Text(
                "Delete “${deleting.title}” from $label? Other clients may lose access permanently. " +
                    "JetaProg keeps any local copy. Project files are unchanged.",
                color = colors.textPrimary,
                fontSize = 12.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Cancel", { confirm(null) })
                IntelliJButton(
                    "Delete from $label",
                    {
                        confirm(null)
                        dispatch(AgentIntent.DeleteExternal(agent.id, deleting.id))
                    },
                    style = ButtonStyle.DANGER,
                )
            }
            return@Column
        }
        if (history.cliUnavailable) {
            Text("Kimi CLI history unavailable. Showing ACP sessions only.", fontSize = 11.sp, color = colors.warning)
        }
        val notice =
            history.progress ?: history.error ?: when {
                history.rows.isEmpty() -> "No $label sessions found for this checkout."
                rows.isEmpty() -> "No matching titles in the loaded sessions."
                !history.canLoad -> "This $label adapter cannot replay conversations."
                else -> "Resuming saves a copy in JetaProg."
            }
        Text(notice, fontSize = 11.sp, color = if (history.error == null) colors.textSecondary else colors.error)
        for (row in rows) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        row.title,
                        fontSize = 12.sp,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val details =
                        listOfNotNull(
                            if (row.saved) "Saved locally" else label,
                            row.updatedAtMillis?.let { relativeSessionTime(it, now) },
                        )
                    Text(details.joinToString(" · "), fontSize = 10.sp, color = colors.textSecondary)
                }
                if (row.id == history.activeId) {
                    Text("Current", fontSize = 11.sp, color = colors.accent)
                } else if (history.canLoad) {
                    IntelliJButton("Resume", { dispatch(AgentIntent.ResumeExternal(agent.id, row.id)) }, enabled = idle)
                }
                if (history.canDelete && row.id != history.selectedId && row.id != history.activeId) {
                    IconActionButton(Icons.Default.Delete, "Delete from $label", { confirm(row) }, enabled = idle)
                }
            }
        }
        if (history.more) {
            IntelliJButton("Load more", { dispatch(AgentIntent.BrowseExternal(agent.id, more = true)) }, enabled = idle)
        }
    }
}
