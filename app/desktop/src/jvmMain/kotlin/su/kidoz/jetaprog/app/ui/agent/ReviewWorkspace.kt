package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** The active checkout supplies cached status. Only an explicit click opens GitHub or another task. */
@Composable
internal fun ReviewToolbar(
    files: List<ReviewFile>,
    inspect: Boolean,
    onInspect: (Boolean) -> Unit,
    switcher: AgentWorkspaceSwitcherState?,
    actions: AgentWorkspaceSwitcherActions?,
    path: String,
) {
    val active = switcher?.active?.takeIf { it.path == path }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        if (files.isNotEmpty()) {
            IntelliJButton(
                "Checklist",
                { onInspect(false) },
                style = if (!inspect) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
            )
            IntelliJButton(
                "Diff",
                { onInspect(true) },
                style = if (inspect) ButtonStyle.PRIMARY else ButtonStyle.SECONDARY,
            )
        }
        if (active != null && switcher.isGitRepository) {
            actions?.onPullRequest?.let { open ->
                IntelliJButton(active.pullLabel?.let { "GitHub $it" } ?: "GitHub", { open(path) })
            }
            if (switcher.backgrounds.isNotEmpty()) {
                actions?.onCompareTasks?.let { compare ->
                    IntelliJButton("Compare tasks", { compare(path) })
                }
            }
        }
    }
}

/** A file picker that never moves focus to a destructive control after a decision. */
@Composable
internal fun reviewFilePicker(
    state: AgentUiState,
    files: List<ReviewFile>,
    dispatch: (AgentIntent) -> Unit,
): ReviewFile {
    val pending = files.filter { it.statusLabel == null }
    val selected = files.find { it.key == state.reviewTarget } ?: pending.firstOrNull() ?: files.first()
    val index = files.indexOf(selected)
    val picker = remember { FocusRequester() }
    var previous by remember { mutableStateOf(selected) }

    fun select(file: ReviewFile) {
        dispatch(AgentIntent.SelectReviewFile(state.activeRecordId, file.key))
    }
    LaunchedEffect(selected) {
        if (previous.key == selected.key && previous.statusLabel == null && selected.statusLabel != null &&
            pending.isNotEmpty()
        ) {
            picker.requestFocus()
            select(pending[nextReviewIndex(files, pending, selected.key)])
        }
        previous = selected
    }

    fun step(delta: Int) = select(files[(index + delta + files.size) % files.size])
    ReviewProgress(files.size - pending.size, files.size)
    Row(
        Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown || event.isShiftPressed || event.isAltPressed ||
                event.isCtrlPressed || event.isMetaPressed || files.size < 2
            ) {
                return@onPreviewKeyEvent false
            }
            when (event.key) {
                Key.DirectionLeft -> step(-1)
                Key.DirectionRight -> step(1)
                Key.MoveHome -> select(files.first())
                Key.MoveEnd -> select(files.last())
                else -> return@onPreviewKeyEvent false
            }
            true
        },
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IntelliJDropdown(
            selected,
            files,
            ::select,
            Modifier.weight(1f).focusRequester(picker),
            itemToString = {
                val relative = it.key.removePrefix(state.workspacePath.trimEnd('/') + "/")
                "${it.statusLabel ?: "Pending"} · $relative"
            },
            accessibleLabel = "Review file",
            selectionOverflow = TextOverflow.MiddleEllipsis,
        )
        IconActionButton(Icons.Default.ChevronLeft, "Previous review file", { step(-1) }, enabled = files.size > 1)
        Text(
            "${index + 1} / ${files.size}",
            color = LocalIntelliJColors.current.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
        IconActionButton(Icons.Default.ChevronRight, "Next review file", { step(1) }, enabled = files.size > 1)
    }
    return selected
}

private const val MAX_PREVIEW_LINES = 500
private const val MAX_PREVIEW_LENGTH = 100_000

/** Keep an oversized revision out of the eager line annotation layout. */
internal fun String.fitsInlineReview(): Boolean =
    length <= MAX_PREVIEW_LENGTH && lineSequence().take(MAX_PREVIEW_LINES + 1).count() <= MAX_PREVIEW_LINES

@Composable
internal fun RecordedFilePreview(
    state: AgentUiState,
    path: String,
    diff: Block.Diff?,
    pairs: List<RevisionPair>,
    dispatch: (AgentIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val current = state.reviewVersion(path, diff)
    val choices = pairs.filter { it.after == current }
    var selected by remember(path) { mutableStateOf<String?>(null) }
    val pair = choices.find { it.label == selected } ?: choices.lastOrNull()
    val content = current?.text
    val full = selected == "Preview" || pair == null
    if (content == null) {
        Text("No recorded text for this file. Open the file to inspect the checkout.", color = colors.textSecondary)
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (choices.isNotEmpty()) {
                IntelliJDropdown(
                    if (full) "Preview" else pair.label,
                    choices.map { it.label } + "Preview",
                    { selected = it },
                    modifier = Modifier.widthIn(max = Dimensions.dialogSettingsNavWidth.dp),
                    accessibleLabel = "Revision baseline",
                )
            }
            Text(
                when {
                    current.reported -> "Agent report · may be partial"
                    !full && pair.before.reported -> "Includes agent-reported text"
                    else -> "Recorded text"
                },
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        key(path, pair, current, full) {
            val result by produceState<Pair<Boolean, String?>>(false to null) {
                value = true to
                    withContext(Dispatchers.Default) {
                        val text = if (full) content else pair.preparePatch()
                        text?.takeIf { it.fitsInlineReview() }
                    }
            }
            val preview = result.second
            val notice =
                when {
                    !result.first -> "Preparing diff…"
                    preview == null -> "Too large for inline review. Open the file or compare revisions."
                    full && preview.isEmpty() -> "Empty file"
                    !full && preview.isEmpty() && pair.before.text != content -> "Only line endings changed."
                    preview.isEmpty() -> "No changes between these revisions."
                    else -> null
                }
            if (notice != null || preview == null) {
                Text(notice.orEmpty(), color = colors.textSecondary)
            } else {
                WorkspacePreview(
                    path,
                    preview,
                    state.workspacePath,
                    state.reviewComments,
                    dispatch,
                    scope = ReviewScope.AGENT,
                    fullText = full,
                )
            }
        }
    }
}
