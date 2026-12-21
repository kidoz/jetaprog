package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.vcs.GitPushPreview

/** Force is an explicit choice for this preview only. */
@Composable
internal fun PushDialog(
    preview: GitPushPreview,
    repository: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Boolean) -> Unit,
) {
    var force by remember(preview) { mutableStateOf(false) }
    val palette = LocalIntelliJColors.current
    val current = preview.outgoing == 0 && preview.remoteOnly == 0
    val count = if (preview.outgoing == 1) "1 outgoing commit" else "${preview.outgoing} outgoing commits"
    IntelliJDialog(onDismiss, maxWidth = Dimensions.dialogNewProjectWidth.dp) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text("Push commits", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text(
                repository,
                color = palette.textMuted,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${preview.branch} → ${preview.destination}",
                color = palette.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                fontSize = 13.sp,
            )
            Text(
                when {
                    current -> "Up to date with the last fetched branch."
                    preview.commits.size < preview.outgoing -> "$count · showing the latest ${preview.commits.size}"
                    else -> count
                },
                color = palette.textSecondary,
                fontSize = 12.sp,
            )
            if (preview.commits.isNotEmpty()) {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = Dimensions.dialogFilePickerListHeight.dp)
                        .background(palette.background),
                ) {
                    items(preview.commits, key = { it.hash }) { commit ->
                        Row(
                            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                commit.shortHash,
                                color = palette.accent,
                                fontFamily = JetaProgFonts.codeFont,
                                fontSize = 12.sp,
                            )
                            Text(commit.message, Modifier.weight(1f), color = palette.textPrimary, fontSize = 13.sp)
                            Text(
                                commit.author,
                                Modifier.weight(0.35f),
                                color = palette.textMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (!current) {
                IntelliJCheckbox(
                    checked = force,
                    onCheckedChange = { force = it },
                    label = "Force push",
                    enabled = !busy && preview.remoteTip != null,
                )
                val tip = preview.remoteTip?.take(8)
                val note =
                    when {
                        tip == null -> "New branch only. Fetch first if the remote branch already exists."
                        force -> "Rewrites history only if the remote branch is still at $tip."
                        else -> "Based on the last fetched branch at $tip."
                    }
                Text(note, color = if (force) palette.warning else palette.textMuted, fontSize = 12.sp)
                if (preview.remoteOnly > 0) {
                    val lost =
                        if (preview.remoteOnly ==
                            1
                        ) {
                            "1 remote commit"
                        } else {
                            "${preview.remoteOnly} remote commits"
                        }
                    Text(
                        "Force pushing removes $lost from this branch. Update first to keep them.",
                        color = palette.warning,
                        fontSize = 12.sp,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
            ) {
                IntelliJButton("Cancel", onDismiss)
                IntelliJButton(
                    text = if (force) "Force Push" else "Push",
                    onClick = { onConfirm(force) },
                    style = if (force) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
                    enabled = !busy && !current && (force || preview.remoteOnly == 0),
                )
            }
        }
    }
}
