package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.mcp.McpEdit
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsState
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val editClock = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

@Composable
internal fun McpEditHistoryPanel(
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
) {
    val history = state.mcpEdits ?: return
    val edits by history.collectAsState()
    if (edits.isEmpty()) {
        McpNote("No file edits by MCP tools in this project session.")
        return
    }

    var selected by remember(history) { mutableStateOf<String?>(null) }
    var clearing by remember(edits) { mutableStateOf(false) }
    val colors = LocalIntelliJColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.sm.dp)
            .background(colors.surfaceContainer, RoundedCornerShape(Dimensions.cornerRadius.dp))
            .padding(Spacing.md.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        val review = state.mcpMerge?.collectAsState()?.value
        if (review != null && edits.any { it === review.edit }) {
            val error = if (review.redo) state.mcpRedoError else state.mcpUndoError
            McpMergePanel(review, state.applyingMcpEdit, error?.second, onIntent)
            return@Column
        }
        McpNote("Recent changes · Stored in memory until you close the project")
        for (edit in edits) {
            key(edit.id) {
                val open = selected == edit.id
                val count = if (edit.paths.size > 1) " · ${edit.paths.size} files" else ""
                val status =
                    when {
                        edit.undone -> " · Undone"
                        edit.restored.isNotEmpty() -> " · ${edit.restored.size} of ${edit.parts.size} undone"
                        else -> ""
                    }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            edit.paths.first(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                        )
                        McpNote("${editClock.format(Instant.ofEpochMilli(edit.time))} · ${edit.tool}$count$status")
                    }
                    IntelliJButton(if (open) "Hide changes" else "Review", {
                        selected = if (open) null else edit.id
                        clearing = false
                    })
                }
                if (open) ReviewEdit(edit, state, onIntent)
            }
        }
        if (clearing) McpNote("Clearing history removes all undo and redo data. Files stay as they are.")
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            IntelliJButton(
                if (clearing) "Confirm clear" else "Clear edit history…",
                {
                    if (clearing) onIntent(SettingsIntent.ClearMcpEdits)
                    clearing = !clearing
                    selected = null
                },
                enabled = !state.applyingMcpEdit,
            )
            if (clearing) IntelliJButton("Keep history", { clearing = false })
        }
    }
}

@Composable
private fun ReviewEdit(
    edit: McpEdit,
    state: SettingsState,
    onIntent: (SettingsIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val preview =
        remember(edit, colors) {
            buildAnnotatedString {
                if (edit.tool == "write_file") appendLine(edit.paths.single())
                for (line in edit.diff.trimEnd('\n').lineSequence()) {
                    val color =
                        when {
                            line.startsWith("+ ") -> colors.diffAddedText
                            line.startsWith("- ") -> colors.diffRemovedText
                            else -> colors.textPrimary
                        }
                    withStyle(SpanStyle(color = color)) { appendLine(line) }
                }
            }
        }
    Text(
        preview,
        fontFamily = JetaProgFonts.codeFont,
        fontSize = 12.sp,
        color = colors.textPrimary,
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(max = Dimensions.dialogFilePickerListHeight.dp)
                .background(colors.background)
                .verticalScroll(rememberScrollState())
                .horizontalScroll(rememberScrollState())
                .padding(Spacing.sm.dp),
    )
    if (!edit.undoable && !edit.redoable) {
        McpNote("This edit was too large to keep for undo.")
        return
    }
    val multiple = edit.parts.size > 1
    val partial = edit.undoable && edit.redoable
    var preferRedo by remember(edit.id) { mutableStateOf(false) }
    val redo = edit.undone || (partial && preferRedo)
    val action = if (redo) "Redo" else "Undo"
    var confirming by remember(edit, redo) { mutableStateOf(false) }
    val remaining = remember(edit, redo) { edit.available(redo) }
    var selected by remember(edit, redo) {
        mutableStateOf(if (partial) emptySet() else remaining)
    }
    if (partial) {
        IntelliJButton(
            if (redo) "Switch to undo" else "Switch to redo",
            { preferRedo = !redo },
            enabled = !state.applyingMcpEdit,
        )
    }
    if (multiple) {
        EditSelection(edit, redo, remaining, selected, !state.applyingMcpEdit) {
            confirming = false
            selected = it
        }
    }
    val error = if (redo) state.mcpRedoError else state.mcpUndoError
    error?.takeIf { it.first == edit.id }?.let { McpNote(it.second) }
    if (confirming) {
        McpNote(
            when {
                edit.created && redo -> "Recreate this file with the contents shown above?"
                edit.created -> "Delete the file created by this edit? Close its editor first."
                multiple -> selectionPrompt(edit, selected, redo)
                redo -> "Reapply this edit to the file now?"
                else -> "Restore this file to its previous contents now?"
            },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        IntelliJButton(
            if (confirming) "Confirm ${action.lowercase()}" else "$action…",
            {
                if (confirming) {
                    preferRedo = redo
                    val selection = selected.takeIf { multiple }
                    if (redo) {
                        onIntent(SettingsIntent.RedoMcpEdit(edit.id, selection))
                    } else {
                        onIntent(SettingsIntent.UndoMcpEdit(edit.id, selection))
                    }
                }
                confirming = !confirming
            },
            enabled = !state.applyingMcpEdit && selected.isNotEmpty(),
        )
        if (confirming) IntelliJButton(if (redo) "Cancel redo" else "Keep changes", { confirming = false })
    }
}

private fun selectionPrompt(
    edit: McpEdit,
    selected: Set<Int>,
    redo: Boolean,
): String {
    val action = if (redo) "Redo" else "Undo"
    val count = selected.map { edit.parts[it].file }.distinct().size
    val changes = if (selected.size == 1) "1 selected change" else "${selected.size} selected changes"
    val files = if (count == 1) "1 file" else "$count files"
    val warning =
        if (edit.tool == "rename_symbol" && selected.size < edit.available(redo).size) {
            " A partial rename can leave unresolved references."
        } else {
            ""
        }
    return "$action $changes in $files now?$warning"
}

@Composable
private fun EditSelection(
    edit: McpEdit,
    redo: Boolean,
    remaining: Set<Int>,
    selected: Set<Int>,
    enabled: Boolean,
    select: (Set<Int>) -> Unit,
) {
    val action = if (redo) "redo" else "undo"
    val unavailable = if (redo) "Applied" else "Undone"
    val groups = remember(edit) { edit.parts.indices.groupBy { edit.parts[it].file } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        McpNote("Selected for $action · ${selected.size} of ${remaining.size}")
        IntelliJButton(
            if (selected == remaining) "Deselect all" else "Select all",
            { select(if (selected == remaining) emptySet() else remaining) },
            enabled = enabled,
        )
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = Dimensions.dialogFilePickerListHeight.dp)) {
        for ((file, indices) in groups) {
            val available = indices.filter { it in remaining }
            val count = available.count { it in selected }
            val suffix =
                when {
                    available.isEmpty() -> " · $unavailable"
                    indices.size > 1 -> " · $count of ${available.size} selected"
                    else -> ""
                }
            item {
                IntelliJCheckbox(
                    checked = count > 0 && count == available.size,
                    onCheckedChange = { select(if (it) selected + available else selected - available.toSet()) },
                    enabled = enabled && available.isNotEmpty(),
                    label = edit.paths[file] + suffix,
                )
            }
            if (indices.size > 1) {
                items(indices.size) { position ->
                    val index = indices[position]
                    val label = edit.parts[index].range.label
                    IntelliJCheckbox(
                        checked = index in selected,
                        onCheckedChange = { select(if (it) selected + index else selected - index) },
                        enabled = enabled && index in remaining,
                        label = if (index in remaining) label else "$label · $unavailable",
                        modifier = Modifier.padding(start = Spacing.lg.dp),
                    )
                }
            }
        }
    }
}
