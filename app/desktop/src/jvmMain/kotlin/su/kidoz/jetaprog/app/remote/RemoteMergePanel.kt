package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun RemoteMergePanel(
    state: RemoteState,
    dispatch: (RemoteIntent) -> Unit,
    back: () -> Unit,
) {
    val review = checkNotNull(state.review)
    val model by produceState<MergeModel?>(null, review) {
        value =
            withContext(Dispatchers.Default) { MergeModel(mergePlan(review) { ensureActive() }, state.activeDraft) }
    }
    val editor = model
    val current = editor?.state?.collectAsState()?.value

    fun update(intent: MergeIntent) {
        if (editor == null) return
        editor.dispatch(intent)
        if (intent is MergeIntent.Confirm || intent is MergeIntent.Go) return
        val changed = editor.state.value
        val draft = MergeDraft(changed.choices, changed.index, changed.result, review.baseText != null)
        dispatch(RemoteIntent.Draft(review, draft))
    }
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var discard by remember(review) { mutableStateOf(false) }
    val previous: () -> Unit = previous@{
        if (state.busy != null) return@previous
        when {
            discard -> {
                discard = false
            }

            current?.confirming == true -> {
                editor.dispatch(MergeIntent.Confirm(false))
            }

            current?.result != null -> {
                if (editor.plan.result(current.choices) != current.result) {
                    discard = true
                } else {
                    update(MergeIntent.ReviewChanges)
                }
            }

            else -> {
                back()
            }
        }
    }
    DialogOverlay(true, previous) {
        DialogContainer(
            Modifier.width(Dimensions.dialogSettingsWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(verticalArrangement = space) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = space) {
                    Text(
                        "Merge · ${review.change.path}",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val label =
                        when {
                            discard || current?.confirming == true -> "Cancel"
                            current?.result != null -> "Back to changes"
                            else -> "Back to diff"
                        }
                    IntelliJButton(label, previous, enabled = state.busy == null)
                }
                Text(state.target.label, color = colors.textSecondary)
                state.draftStatus?.let { status ->
                    val saved = state.draftSaved
                    FlowRow(horizontalArrangement = space, itemVerticalAlignment = Alignment.CenterVertically) {
                        Text(status, color = if (saved) colors.textSecondary else colors.warning)
                        if (saved && state.busy == null && !discard && current?.confirming != true) {
                            IntelliJButton("Keep draft and close", { dispatch(RemoteIntent.Back) })
                        }
                    }
                }
                HorizontalDivider(color = colors.border)
                state.error?.let { Text(it, color = colors.error) }
                when {
                    editor == null || current == null -> {
                        Text("Preparing changes…", color = colors.textSecondary)
                    }

                    current.result == null -> {
                        key(current.index) { MergeChoices(editor.plan, current, ::update) }
                    }

                    else -> {
                        val text = current.result
                        val problem = remember(text) { text.mergeProblem() }
                        IntelliJTextField(
                            text,
                            { update(MergeIntent.Type(it)) },
                            modifier = Modifier.weight(1f, fill = false),
                            label = "Merge result",
                            singleLine = false,
                            error = problem,
                            enabled = !discard && !current.confirming && state.busy == null,
                            inputModifier =
                                Modifier.heightIn(
                                    min = Dimensions.gitCommitAreaMinHeight.dp,
                                    max = Dimensions.dialogFilePickerListHeight.dp,
                                ),
                        )

                        when {
                            state.busy != null -> {
                                Text(state.busy, color = colors.textSecondary)
                            }

                            discard -> {
                                ConfirmAction("Discard your edits to the result?", "Discard edits", previous) {
                                    discard = false
                                    update(MergeIntent.ReviewChanges)
                                }
                            }

                            current.confirming -> {
                                ConfirmAction(
                                    "Replace the saved local and remote versions? Both originals will be backed up locally.",
                                    "Save and upload",
                                    previous,
                                ) {
                                    editor.dispatch(MergeIntent.Confirm(false))
                                    dispatch(RemoteIntent.Merge(review, text))
                                }
                            }

                            else -> {
                                Text(
                                    "Check the full file before saving. An empty result clears both files.",
                                    color = colors.textSecondary,
                                )
                                IntelliJButton(
                                    "Save and upload…",
                                    { editor.dispatch(MergeIntent.Confirm(true)) },
                                    style = ButtonStyle.PRIMARY,
                                    enabled = problem == null,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MergeChoices(
    plan: MergePlan,
    state: MergeState,
    dispatch: (MergeIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val index = state.index
    val block = plan.blocks[index]
    val remaining = state.choices.count { it == null }
    val choice = state.choices[index]
    val status =
        when {
            block.base == null -> "No saved base. Choose a starting version and edit the full result."
            choice == null -> "Both versions changed. Select which text to keep."
            choice == block.automatic -> "Selected automatically · ${choice.label}"
            else -> "Selected · ${choice.label}"
        }
    FlowRow(horizontalArrangement = space, itemVerticalAlignment = Alignment.CenterVertically) {
        Text("Change ${index + 1} of ${plan.blocks.size} · Line ${block.line}", color = colors.textPrimary)
        if (plan.blocks.size > 1) {
            IntelliJButton("Previous", { dispatch(MergeIntent.Go(index - 1)) }, enabled = index > 0)
            IntelliJButton("Next", { dispatch(MergeIntent.Go(index + 1)) }, enabled = index < plan.blocks.lastIndex)
        }
    }
    Text(status, color = if (choice == null) colors.warning else colors.textSecondary)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
        for (side in MergeSide.entries) {
            val text = block.text(side) ?: continue
            Version(side, text, choice == side) { dispatch(MergeIntent.Pick(side)) }
        }
    }
    HorizontalDivider(color = colors.border)
    FlowRow(horizontalArrangement = space, itemVerticalAlignment = Alignment.CenterVertically) {
        IntelliJButton(
            "Edit result",
            { dispatch(MergeIntent.EditResult) },
            style = ButtonStyle.PRIMARY,
            enabled = remaining == 0,
        )
        if (remaining > 0) {
            Text("$remaining unresolved", color = colors.warning)
            if (remaining > 1 || choice != null) {
                IntelliJButton("Next unresolved", {
                    val next =
                        (1..state.choices.size).asSequence().map { (index + it) % state.choices.size }.first {
                            state.choices[it] == null
                        }
                    dispatch(MergeIntent.Go(next))
                })
            }
        } else {
            Text("All changes resolved", color = colors.success)
        }
    }
}

@Composable
private fun RowScope.Version(
    side: MergeSide,
    text: String,
    selected: Boolean,
    pick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(
        Modifier
            .weight(1f)
            .background(if (selected) colors.selectionBackground else colors.editorBackground)
            .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJButton(
            if (selected) "✓ ${side.label}" else side.label,
            pick,
            style = if (selected) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
        )
        SelectionContainer {
            Text(
                text.ifEmpty { "No lines" },
                Modifier
                    .heightIn(
                        min = Dimensions.bottomPanelMinHeight.dp,
                        max = Dimensions.toolWindowDefaultBottomHeight.dp,
                    ).verticalScroll(rememberScrollState()),
                fontFamily = JetaProgFonts.codeFont,
                color = if (text.isEmpty()) colors.textSecondary else colors.textPrimary,
            )
        }
    }
}

@Composable
internal fun ConfirmAction(
    message: String,
    label: String,
    cancel: () -> Unit,
    confirm: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Text(message, color = LocalIntelliJColors.current.warning)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJButton(label, confirm, style = ButtonStyle.DANGER)
        IntelliJButton("Keep reviewing", cancel, Modifier.focusRequester(focus))
    }
}

@Composable
internal fun RecoveryPanel(
    state: RemoteState,
    dispatch: (RemoteIntent) -> Unit,
) {
    val entries = checkNotNull(state.recovery)
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var pending by remember(entries) { mutableStateOf<RemoteIntent.Restore?>(null) }
    val back: () -> Unit = {
        if (state.busy == null) {
            if (pending == null) dispatch(RemoteIntent.Back) else pending = null
        }
    }
    DialogOverlay(true, back) {
        DialogContainer(
            Modifier.width(Dimensions.popupUsagesWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(verticalArrangement = space) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Recovery backups",
                        Modifier.weight(1f),
                        color = colors.textPrimary,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IntelliJButton(
                        if (pending == null) "Back to files" else "Cancel",
                        back,
                        enabled = state.busy == null,
                    )
                }
                Text(state.target.label, color = colors.textSecondary)
                val selected = pending
                when {
                    state.busy != null -> {
                        Text(state.busy, color = colors.textSecondary)
                    }

                    selected != null -> {
                        val entry = selected.entry.backup
                        val local = selected.source == SyncSource.LOCAL
                        val text = if (local) entry.local else checkNotNull(entry.remote)
                        Text(entry.path, color = colors.textPrimary)
                        SelectionContainer(Modifier.weight(1f, fill = false)) {
                            Text(
                                text.ifEmpty { "Empty file" },
                                Modifier.verticalScroll(rememberScrollState()),
                                fontFamily = JetaProgFonts.codeFont,
                                color = colors.textPrimary,
                            )
                        }
                        val side = if (local) "local" else "remote"
                        ConfirmAction(
                            "Restore the $side backup to the local copy? The remote file will stay unchanged.",
                            "Restore locally",
                            back,
                        ) { dispatch(selected) }
                    }

                    entries.isEmpty() -> {
                        Text("No backups yet.", color = colors.textSecondary)
                    }

                    else -> {
                        Text("Last five replacements · Stored locally", color = colors.textSecondary)
                        Column(
                            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = space,
                        ) {
                            for (entry in entries) {
                                val backup = entry.backup
                                val time =
                                    Instant
                                        .ofEpochMilli(backup.created)
                                        .atZone(ZoneId.systemDefault())
                                        .format(DateTimeFormatter.ofPattern("MMM d, HH:mm:ss"))
                                HorizontalDivider(color = colors.border)
                                Text("${backup.path} · $time", color = colors.textPrimary)
                                FlowRow(horizontalArrangement = space) {
                                    IntelliJButton(
                                        "Local version…",
                                        { pending = RemoteIntent.Restore(entry, SyncSource.LOCAL) },
                                    )
                                    if (backup.remote != null) {
                                        IntelliJButton(
                                            "Remote version…",
                                            { pending = RemoteIntent.Restore(entry, SyncSource.REMOTE) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
