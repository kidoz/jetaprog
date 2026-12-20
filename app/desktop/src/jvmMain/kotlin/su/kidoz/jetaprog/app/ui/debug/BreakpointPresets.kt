package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupChromeMenu
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private data class ConfirmPresetEdit(
    val name: String,
    val previous: BreakpointFilter,
    val delete: Boolean,
)

/** Only preset edits reach the project. Choosing a preset changes the local search. */
@Composable
internal fun BreakpointPresets(
    presets: Map<String, BreakpointFilter>,
    filter: BreakpointFilter,
    files: Map<String, String>,
    dispatch: (DebugIntent) -> Unit,
    select: (BreakpointFilter) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    val colors = LocalIntelliJColors.current
    val current = filter in presets.values
    Box(Modifier.onSizeChanged { height = it.height }) {
        ToolWindowButton(
            if (current) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
            { open = true },
            "Breakpoint filter presets",
            tint = if (current) colors.textLink else colors.iconDefault,
            showTooltip = !open,
        )
        PopupChromeMenu(open, { open = false }, alignment = Alignment.TopEnd, offsetY = height) {
            var creating by remember { mutableStateOf(false) }
            var confirmation by remember { mutableStateOf<ConfirmPresetEdit?>(null) }
            val edit = confirmation
            if (creating || edit != null) {
                PresetEditor(presets, filter, files, edit, {
                    creating = false
                    confirmation = null
                }) {
                    dispatch(it)
                    open = false
                }
                return@PopupChromeMenu
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Filter presets",
                    Modifier.weight(1f),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                ToolWindowButton(Icons.Default.Add, { creating = true }, "Save current filter", enabled = filter.active)
            }
            if (presets.isEmpty()) {
                Text(
                    if (filter.active) {
                        "Save this search to reuse it in this project."
                    } else {
                        "Search or filter breakpoints to save a preset."
                    },
                    Modifier.padding(Spacing.sm.dp),
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            for ((name, preset) in presets.entries.sortedBy { it.key.lowercase() }) {
                PopupListRow(
                    selected = preset == filter,
                    onClick = {
                        open = false
                        select(preset)
                    },
                    height = (Dimensions.inputHeight + Spacing.sm).dp,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            name,
                            color = colors.textPrimary,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        PresetSummary(preset, files)
                    }
                    if (filter.active && filter != preset) {
                        ToolWindowButton(
                            Icons.Default.Save,
                            { confirmation = ConfirmPresetEdit(name, preset, delete = false) },
                            "Replace preset $name",
                        )
                    }
                    ToolWindowButton(
                        Icons.Default.DeleteOutline,
                        { confirmation = ConfirmPresetEdit(name, preset, delete = true) },
                        "Delete preset $name",
                    )
                }
            }
        }
    }
}

@Composable
private fun PresetSummary(
    filter: BreakpointFilter,
    files: Map<String, String>,
) {
    Text(
        filter.summary(files, includeText = true),
        color = LocalIntelliJColors.current.textSecondary,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun PresetEditor(
    presets: Map<String, BreakpointFilter>,
    filter: BreakpointFilter,
    files: Map<String, String>,
    edit: ConfirmPresetEdit?,
    cancel: () -> Unit,
    commit: (DebugIntent) -> Unit,
) {
    val delete = edit?.delete == true
    var draft by remember { mutableStateOf("") }
    val name = edit?.name ?: draft.trim()
    val duplicate = edit == null && presets.keys.any { it.equals(name, ignoreCase = true) }
    val allowed = name.isNotEmpty() && !duplicate && presets[name] == edit?.previous
    val action =
        when {
            delete -> "Delete"
            edit != null -> "Replace"
            else -> "Save"
        }

    fun submit() {
        if (!allowed) return
        if (edit != null && edit.delete) {
            commit(DebugIntent.RemoveBreakpointFilter(name, edit.previous))
        } else {
            commit(DebugIntent.SaveBreakpointFilter(name, filter, edit?.previous))
        }
    }
    Column(Modifier.padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        if (edit == null) {
            val focus = remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            IntelliJTextField(
                draft,
                { draft = it },
                label = "Preset name",
                error = if (duplicate) "A preset with this name already exists" else null,
                inputModifier =
                    Modifier.focusRequester(focus).onPreviewKeyEvent {
                        if (it.type != KeyEventType.KeyDown || (it.key != Key.Enter && it.key != Key.NumPadEnter)) {
                            return@onPreviewKeyEvent false
                        }
                        submit()
                        true
                    },
            )
        } else {
            Text(
                "$action “$name”?",
                color = LocalIntelliJColors.current.textPrimary,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }
        PresetSummary(if (edit != null && edit.delete) edit.previous else filter, files)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
            IntelliJButton("Cancel", cancel)
            IntelliJButton(
                action,
                ::submit,
                enabled = allowed,
                style = if (delete) ButtonStyle.DANGER else ButtonStyle.PRIMARY,
            )
        }
    }
}
