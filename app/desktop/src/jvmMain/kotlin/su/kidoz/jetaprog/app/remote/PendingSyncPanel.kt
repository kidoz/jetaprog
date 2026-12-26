package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun PendingSyncPanel(
    state: RemoteState,
    dispatch: (RemoteIntent) -> Unit,
) {
    val items = checkNotNull(state.pending)
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var selected by remember(items) { mutableStateOf<PendingSync?>(null) }
    var discard by remember(items) { mutableStateOf(false) }
    val back: () -> Unit = {
        if (state.busy == null) {
            if (selected == null) {
                dispatch(RemoteIntent.Back)
            } else {
                selected = null
            }
        }
    }
    DialogOverlay(true, back) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(verticalArrangement = space) {
                val entry = selected
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Pending sync",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IntelliJButton(if (entry == null) "Back to files" else "Cancel", back, enabled = state.busy == null)
                }
                Text(state.target.label, color = colors.textSecondary)
                HorizontalDivider(color = colors.border)
                state.error?.let { Text(it, color = colors.error) }
                state.notice?.let { Text(it, color = colors.success) }
                when {
                    state.busy != null -> {
                        Text(state.busy, color = colors.textSecondary)
                    }

                    entry != null -> {
                        if (entry.downloading) {
                            LazyColumn(Modifier.weight(1f, fill = false)) {
                                items(entry.incoming) {
                                    Text(it.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                                }
                            }
                        } else {
                            Text(entry.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                        }
                        val result = entry.draft?.result
                        if (result != null) {
                            SelectionContainer(Modifier.weight(1f, fill = false)) {
                                Text(
                                    result.ifEmpty { "Empty result" },
                                    Modifier.verticalScroll(rememberScrollState()),
                                    fontFamily = JetaProgFonts.codeFont,
                                    color = colors.textPrimary,
                                )
                            }
                        }
                        when {
                            discard -> {
                                ConfirmAction(
                                    if (entry.draft == null) {
                                        "Forget this transfer? Files will stay unchanged."
                                    } else {
                                        "Delete the saved choices and edits? Both files will stay unchanged."
                                    },
                                    "Discard item",
                                    back,
                                ) {
                                    selected = null
                                    dispatch(RemoteIntent.Discard(entry))
                                }
                            }

                            entry.draft == null -> {
                                ConfirmAction(
                                    if (entry.downloading) {
                                        "Verify both versions and download the remaining files?"
                                    } else {
                                        "Check both versions and upload if the remote file is unchanged?"
                                    },
                                    "Verify and retry",
                                    back,
                                ) {
                                    selected = null
                                    dispatch(RemoteIntent.Retry(entry))
                                }
                            }

                            else -> {
                                IntelliJButton(
                                    "Resume draft",
                                    {
                                        selected = null
                                        dispatch(RemoteIntent.Resume(entry))
                                    },
                                )
                            }
                        }
                    }

                    else -> {
                        if (items.isEmpty()) Text("No pending items.", color = colors.textSecondary)
                        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
                            items(items, key = { it.revision }) { operation ->
                                val draft = operation.draft
                                Text(operation.label, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
                                val kind =
                                    when {
                                        operation.downloading -> {
                                            "Download interrupted"
                                        }

                                        draft == null -> {
                                            "Upload unconfirmed"
                                        }

                                        draft.result == null -> {
                                            val count = draft.choices.count { it == null }
                                            "Merge draft · $count unresolved"
                                        }

                                        else -> {
                                            "Merge draft · Edited result"
                                        }
                                    }
                                Text(kind, color = if (draft == null) colors.warning else colors.textSecondary)
                                FlowRow(
                                    Modifier.padding(top = Spacing.xs.dp),
                                    horizontalArrangement = space,
                                    verticalArrangement = space,
                                ) {
                                    if (draft == null) {
                                        IntelliJButton(
                                            "Retry…",
                                            {
                                                discard = false
                                                selected = operation
                                            },
                                            style = ButtonStyle.PRIMARY,
                                        )
                                    } else {
                                        IntelliJButton(
                                            "Resume draft",
                                            { dispatch(RemoteIntent.Resume(operation)) },
                                            style = ButtonStyle.PRIMARY,
                                        )
                                        if (draft.result != null) {
                                            IntelliJButton("Preview…", {
                                                discard = false
                                                selected = operation
                                            })
                                        }
                                    }
                                    IntelliJButton("Discard…", {
                                        discard = true
                                        selected = operation
                                    })
                                }
                                HorizontalDivider(Modifier.padding(top = Spacing.sm.dp), color = colors.border)
                            }
                        }
                        IntelliJButton("Backups…", { dispatch(RemoteIntent.Backups) })
                    }
                }
            }
        }
    }
}
