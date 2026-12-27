package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.inputFrame
import su.kidoz.jetaprog.app.ui.editor.DiskDiff
import su.kidoz.jetaprog.app.ui.editor.compareDiskText
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun ColumnScope.RemoteEditPanel(
    file: RemoteText,
    edit: RemoteEdit,
    stale: Boolean,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Text(file.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
    val latest = edit.latest
    if (latest != null) {
        val diff by produceState<DiskDiff?>(null, latest, edit.text) {
            value =
                withContext(Dispatchers.Default) {
                    compareDiskText(latest.text, edit.text) { ensureActive() }
                }
        }
        val result = diff
        if (result == null) {
            Text("Comparing changes…", color = colors.textSecondary)
            return
        }
        ReviewLines(result, if (stale) "Remote · reviewed" else "Remote · current", "Your edits")
        HorizontalDivider(color = colors.border)
        if (stale) {
            Text("Review the current file before saving.", color = colors.warning)
        } else if (latest.text != file.text) {
            Text(
                "The remote file changed. Use the latest version as the comparison base, then adjust your edits.",
                color = colors.warning,
            )
            IntelliJButton("Use latest as base", { dispatch(RemoteEditIntent.AcceptLatest) })
        } else {
            Text(
                "Save to the host only. Both versions will be backed up locally.",
                color = colors.textSecondary,
            )
            IntelliJButton("Save over SSH", { dispatch(RemoteEditIntent.Save) }, style = ButtonStyle.PRIMARY)
        }
        return
    }

    val field = rememberTextFieldState(edit.text, edit.selection ?: TextRange(edit.text.length))
    val focus = remember { FocusRequester() }
    LaunchedEffect(field) {
        if (edit.selection != null) focus.requestFocus()
        var previous = edit.text
        snapshotFlow { field.text.toString() }.collect { text ->
            if (text != previous) dispatch(RemoteEditIntent.Type(text))
            previous = text
        }
    }
    val problem = remember(edit.text) { edit.text.remoteTextProblem() }
    val changed = edit.text != file.text
    Text(
        if (changed) "Unsaved edits · The local working copy stays unchanged." else "Editing the full remote file.",
        color = if (changed) colors.warning else colors.textSecondary,
    )
    BasicTextField(
        state = field,
        enabled = !edit.discarding,
        textStyle =
            MaterialTheme.typography.bodyLarge
                .copy(fontFamily = JetaProgFonts.codeFont, color = colors.textPrimary),
        cursorBrush = SolidColor(colors.accent),
        modifier =
            Modifier
                .weight(1f, fill = false)
                .focusRequester(focus)
                .heightIn(min = Dimensions.gitCommitAreaMinHeight.dp, max = Dimensions.dialogFilePickerListHeight.dp)
                .semantics {
                    contentDescription = "Remote file contents"
                    if (problem != null) error(problem)
                }.inputFrame(!edit.discarding, invalid = problem != null)
                .padding(Spacing.sm.dp),
    )
    if (problem != null) Text(problem, color = colors.error)
    if (edit.discarding) {
        ConfirmAction("Discard your unsaved edits?", "Discard edits", { dispatch(ExplorerIntent.Back) }) {
            dispatch(RemoteEditIntent.Discard)
        }
    } else {
        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
            IntelliJButton(
                "Review save…",
                { dispatch(RemoteEditIntent.Review) },
                style = ButtonStyle.PRIMARY,
                enabled = changed && problem == null && field.text.contentEquals(edit.text),
            )
            IntelliJButton(
                "Keep draft locally",
                { dispatch(RemoteEditIntent.Keep) },
                enabled = changed && problem == null && field.text.contentEquals(edit.text),
            )
        }
    }
}

@Composable
internal fun ColumnScope.EditHistory(
    file: RemoteText,
    entries: List<RemoteEditBackup>,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    Text(file.path, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
    if (entries.isEmpty()) {
        Text("No local history for this file.", color = colors.textSecondary)
        return
    }
    Text("Open a version in the editor. Nothing is sent until you review and save.", color = colors.textSecondary)
    val format = remember { DateTimeFormatter.ofPattern("MMM d, HH:mm:ss").withZone(ZoneId.systemDefault()) }
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        items(entries) { entry ->
            Column(verticalArrangement = space) {
                val kind =
                    when {
                        entry.replacement -> "Replacement backup"
                        entry.saving -> "Save attempt"
                        else -> "Local draft"
                    }
                Text("$kind · ${format.format(Instant.ofEpochMilli(entry.created))}", color = colors.textPrimary)
                FlowRow(horizontalArrangement = space, verticalArrangement = space) {
                    IntelliJButton("Open original", { dispatch(RemoteEditIntent.Restore(entry, true)) })
                    IntelliJButton("Open draft", { dispatch(RemoteEditIntent.Restore(entry, false)) })
                }
                HorizontalDivider(color = colors.border)
            }
        }
    }
}
