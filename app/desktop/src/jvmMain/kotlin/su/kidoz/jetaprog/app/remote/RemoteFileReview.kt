package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.editor.ComparisonRow
import su.kidoz.jetaprog.app.ui.editor.DiskComparisonTitle
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText
import su.kidoz.jetaprog.app.ui.editor.comparisonGutterWidth
import su.kidoz.jetaprog.app.ui.panels.DiffNavigation
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun RemoteFileReview(
    state: RemoteState,
    dispatch: (RemoteIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val review = checkNotNull(state.review)
    var merging by remember(review) { mutableStateOf(state.resumeDraft) }
    if (merging) {
        RemoteMergePanel(state, dispatch) { merging = false }
        return
    }
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val diff by produceState<DiskDiff?>(null, review) {
        value =
            withContext(Dispatchers.Default) {
                compareDiskText(review.localText.orEmpty(), review.remoteText.orEmpty()) { ensureActive() }
            }
    }
    var choice by remember(review) { mutableStateOf<SyncSource?>(null) }
    val back: () -> Unit = {
        when {
            state.busy != null -> dismiss()
            choice != null -> choice = null
            else -> dispatch(RemoteIntent.Back)
        }
    }
    DialogOverlay(true, back) {
        DialogContainer(
            Modifier.width(Dimensions.dialogSettingsWidth.dp).heightIn(max = Dimensions.dialogSettingsHeight.dp),
        ) {
            Column(verticalArrangement = space) {
                DiskComparisonTitle(review.change.path) {
                    IntelliJButton(if (choice == null && state.busy == null) "Back to files" else "Cancel", back)
                }
                Text(state.target.label, color = colors.textSecondary)
                HorizontalDivider(color = colors.border)
                val result = diff
                if (result == null) {
                    Text("Comparing saved versions…", color = colors.textSecondary)
                } else {
                    ReviewLines(
                        result,
                        if (review.localText == null) "Local · missing" else "Local · saved",
                        if (review.remoteText == null) "Remote · missing or excluded" else "Remote · snapshot",
                    )
                    HorizontalDivider(color = colors.border)
                    val selected = choice
                    when {
                        state.busy != null -> {
                            Text(state.busy, color = colors.textSecondary)
                        }

                        selected != null -> {
                            val cancel = remember { FocusRequester() }
                            LaunchedEffect(Unit) { cancel.requestFocus() }
                            val destination = if (selected == SyncSource.LOCAL) "remote" else "local"
                            val replace = review.localText != null && review.remoteText != null
                            val action = if (replace) "Replace" else "Restore"
                            val warning = if (replace) " Both originals will be backed up locally." else ""
                            Text("$action the $destination file ${review.change.path}?$warning", color = colors.warning)
                            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                                IntelliJButton(
                                    "$action $destination file",
                                    { dispatch(RemoteIntent.Resolve(review, selected)) },
                                    style = ButtonStyle.DANGER,
                                )
                                IntelliJButton("Keep reviewing", { choice = null }, Modifier.focusRequester(cancel))
                            }
                        }

                        review.change.needsResolution -> {
                            Text("Choose the version to keep on both sides.", color = colors.textSecondary)
                            FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                                if (review.localText != null && review.remoteText != null) {
                                    IntelliJButton("Merge…", { merging = true }, style = ButtonStyle.PRIMARY)
                                }
                                if (review.localText != null) {
                                    IntelliJButton("Use local…", { choice = SyncSource.LOCAL })
                                }
                                if (review.remoteText != null) {
                                    IntelliJButton("Use remote…", { choice = SyncSource.REMOTE })
                                }
                            }
                        }

                        review.change.direction == SyncDirection.PULL -> {
                            IntelliJCheckbox(
                                review.change.path !in state.excluded,
                                { dispatch(RemoteIntent.Select(review.change.path, it)) },
                                label = "Include in download",
                            )
                        }

                        else -> {
                            Text("Return to the file list to upload this saved version.", color = colors.textSecondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.ReviewLines(
    diff: DiskDiff,
    left: String,
    right: String,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    var whitespace by remember(diff) { mutableStateOf(diff.hasEndingChanges) }
    val blocks = if (whitespace) diff.whitespaceBlocks else diff.blocks
    val list = rememberLazyListState(initialFirstVisibleItemIndex = blocks.firstOrNull() ?: 0)
    val navigation = remember(blocks) { DiffNavigation(list, blocks) }
    val scope = rememberCoroutineScope()
    val current = navigation.current
    val summary =
        when {
            blocks.isEmpty() && diff.hasEndingChanges -> "Only line endings differ"
            blocks.isEmpty() -> "No text differences"
            current >= 0 -> "Change ${current + 1} of ${blocks.size}"
            else -> "${blocks.size} changes"
        }
    FlowRow(horizontalArrangement = space, itemVerticalAlignment = Alignment.CenterVertically) {
        Text(summary, color = colors.textSecondary)
        if (blocks.size > 1) {
            IntelliJButton("Previous", { scope.launch { navigation.move(-1) } })
            IntelliJButton("Next", { scope.launch { navigation.move(1) } })
        }
        IntelliJCheckbox(whitespace, { whitespace = it }, label = "Show whitespace")
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = space) {
        Text(
            left,
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            right,
            Modifier.weight(1f),
            color = colors.textPrimary,
            style = MaterialTheme.typography.titleSmall,
        )
    }
    val gutter = comparisonGutterWidth(diff.editor.size)
    val start = blocks.getOrNull(current) ?: -1
    val end = blocks.getOrNull(current + 1) ?: diff.editor.size
    LazyColumn(
        Modifier.weight(1f, fill = false).heightIn(max = Dimensions.dialogFilePickerListHeight.dp),
        state = list,
    ) {
        items(diff.editor.size) { index ->
            ComparisonRow(diff, index, index in start until end, gutter, whitespace, null, null)
        }
    }
}
