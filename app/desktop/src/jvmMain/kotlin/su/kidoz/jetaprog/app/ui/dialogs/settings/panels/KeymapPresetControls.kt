package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeymapFile
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.dialogs.settings.SettingsIntent
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings
import java.awt.FileDialog
import java.awt.Frame
import java.nio.file.Path

private val builtIns = KeymapPreset.entries.associateBy { it.label }

internal val KeymapSettings.label: String
    get() = activeProfile ?: (preset ?: KeymapPreset.INTELLIJ).label

private enum class Mode(
    val operation: String,
    val submit: String,
) {
    NEW("New", "Create"),
    COPY("Duplicate", "Create"),
    IMPORT("Import", "Import"),
    RENAME("Rename", "Rename"),
}

private data class Draft(
    val mode: Mode,
    val name: String,
    val profile: KeymapProfile,
    val notices: List<String> = emptyList(),
    val sourceName: String = name,
)

internal fun Set<String>.availableName(original: String): String =
    generateSequence(1) { it + 1 }
        .map { if (it == 1) original else "$original $it" }
        .first { candidate -> none { it.equals(candidate, ignoreCase = true) } }

/** All mutations use the dialog's pending settings. Only an explicit export writes a file immediately. */
@Composable
internal fun KeymapPresetControls(
    settings: KeymapSettings,
    resolved: KeymapSettings,
    parent: KeymapSettings,
    onIntent: (SettingsIntent) -> Unit,
    onPreviewReset: () -> Unit,
    onCompare: () -> Unit,
    canUndo: Boolean = false,
    canRedo: Boolean = false,
    onAvailabilityChange: (Boolean) -> Unit = {},
    conflictCount: Int = 0,
    onReviewConflicts: () -> Unit = {},
    chooseFile: (String?) -> Path? = ::chooseKeymapFile,
    content: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val colors = LocalIntelliJColors.current
    val current = resolved.snapshot()
    val names = builtIns.keys + settings.profiles.keys
    val reserved = names + parent.profiles.keys
    val local = settings.activeProfile?.takeIf { it in settings.profiles }
    var draft by remember(settings, parent) { mutableStateOf<Draft?>(null) }
    var merging by remember(settings, parent) { mutableStateOf(false) }
    var merged by remember { mutableStateOf<SettingsIntent.CopyKeymapShortcuts?>(null) }
    var deleting by remember(settings) { mutableStateOf(false) }
    val transfer = remember(settings, resolved) { KeymapTransfer(scope, KeymapFile(resolved.label, current)) }
    val busy = transfer.busy
    val available = !busy && draft == null && !deleting && transfer.replace == null
    SideEffect { onAvailabilityChange(available) }

    val editing = draft
    if (merging && editing != null) {
        KeymapMerge(
            sourceName = editing.sourceName,
            profile = editing.profile,
            notices = editing.notices,
            settings = settings,
            resolved = resolved,
            onBack = { merging = false },
            onConfirm = {
                merging = false
                draft = null
                merged = it
                onIntent(it)
            },
        )
        return
    }
    PresetToolbar(
        selection = {
            IntelliJDropdown(
                selectedItem = resolved.label,
                items = names.toList(),
                onItemSelected = { name ->
                    val base = builtIns[name]
                    if (base != null) {
                        onIntent(SettingsIntent.SetKeymapPreset(base))
                    } else {
                        onIntent(SettingsIntent.SelectKeymapProfile(name))
                    }
                },
                enabled = !busy,
                itemToString = { it },
                accessibleLabel = "Keymap preset",
                modifier = Modifier.weight(1f),
            )
            if (local != null) {
                IntelliJButton("Rename…", { draft = Draft(Mode.RENAME, local, current) }, enabled = available)
            }
            if (settings.preset != null || local != null) {
                IntelliJButton("Inherit", { onIntent(SettingsIntent.SetKeymapPreset(null)) }, enabled = !busy)
            }
        },
        history = {
            ToolWindowButton(
                Icons.AutoMirrored.Filled.Undo,
                { onIntent(SettingsIntent.UndoKeymap) },
                "Undo keymap change",
                enabled = available && canUndo,
                tooltipText = "Undo keymap change (${undoKeymapShortcut.toDisplayString(DefaultKeymap.isMac)})",
            )
            ToolWindowButton(
                Icons.AutoMirrored.Filled.Redo,
                { onIntent(SettingsIntent.RedoKeymap) },
                "Redo keymap change",
                enabled = available && canRedo,
                tooltipText = "Redo keymap change (${redoKeymapShortcut.toDisplayString(DefaultKeymap.isMac)})",
            )
            IntelliJButton("Compare…", onCompare, enabled = available)
            IntelliJButton(
                "Reset All Shortcuts…",
                onPreviewReset,
                enabled = available && settings.localOverrideActions.isNotEmpty(),
            )
        },
    )
    if (local != null) {
        ProfileBaseSelector(
            profile = current,
            enabled = available,
            onChange = { base -> onIntent(SettingsIntent.SetKeymapProfileBase(local, base)) },
            conflictCount = conflictCount,
            onReviewConflicts = onReviewConflicts,
        )
    } else {
        val info =
            if (resolved.activeProfile != null) {
                "Inherited from ${parent.label}. Changes apply only at this scope."
            } else {
                "Inherited preset · ${parent.label}. Overrides are shared across built-in layouts."
            }
        Text(info, color = colors.textMuted, fontSize = 11.sp)
    }
    when {
        editing != null -> {
            ProfileForm(
                editing,
                if (editing.mode == Mode.RENAME) {
                    builtIns.keys + (settings.profiles.keys - editing.name) + parent.profiles.keys
                } else {
                    reserved
                },
                onCancel = { draft = null },
                onMerge = { name ->
                    draft = editing.copy(name = name)
                    merging = true
                },
                onSave = { name, profile ->
                    draft = null
                    if (editing.mode == Mode.RENAME) {
                        onIntent(SettingsIntent.RenameKeymapProfile(editing.name, name))
                    } else {
                        onIntent(SettingsIntent.AddKeymapProfile(name, profile))
                    }
                },
            )
        }

        deleting && local != null -> {
            ConfirmAction("Delete “$local”?", "Delete", { deleting = false }) {
                deleting = false
                onIntent(SettingsIntent.RemoveKeymapProfile(local))
            }
        }

        transfer.replace != null -> {
            transfer.ConfirmReplacement()
        }

        else -> {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            ) {
                IntelliJButton("New", { draft = Draft(Mode.NEW, "", KeymapProfile(current.base)) }, enabled = !busy)
                IntelliJButton("Duplicate", {
                    draft = Draft(Mode.COPY, reserved.availableName("${resolved.label} copy"), current)
                }, enabled = !busy)
                IntelliJButton("Import…", {
                    transfer.importFile(chooseFile) { file, notices ->
                        val name = file.name.trim()
                        draft = Draft(Mode.IMPORT, reserved.availableName(name), file.profile, notices, name)
                    }
                }, enabled = !busy)
                IntelliJButton("Export JSON…", { transfer.export("json", chooseFile) }, enabled = !busy)
                IntelliJButton("Export XML…", { transfer.export("xml", chooseFile) }, enabled = !busy)
                if (local != null) IntelliJButton("Delete…", { deleting = true }, enabled = !busy)
            }
            transfer.Feedback()
            merged?.takeIf { settings.profiles[it.destination] == it.updated }?.let {
                Text("Merged shortcuts into ${it.destination}.", color = colors.textSecondary, fontSize = 12.sp)
            }
        }
    }
    content()
}

@Composable
private fun ProfileBaseSelector(
    profile: KeymapProfile,
    enabled: Boolean,
    onChange: (KeymapPreset) -> Unit,
    conflictCount: Int,
    onReviewConflicts: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text("Base layout", color = colors.textPrimary, fontSize = 12.sp)
        IntelliJDropdown(
            selectedItem = profile.base,
            items = KeymapPreset.entries,
            onItemSelected = onChange,
            itemToString = { it.label },
            accessibleLabel = "Base layout",
            enabled = enabled,
            modifier = Modifier.weight(1f),
        )
        if (conflictCount > 0) {
            val label = if (conflictCount == 1) "Review 1 conflict" else "Review $conflictCount conflicts"
            IntelliJButton(label, onReviewConflicts, enabled = enabled)
        } else {
            val count = profile.shortcuts.size
            val label = if (count == 1) "1 override" else "$count overrides"
            Text(label, color = colors.textMuted, fontSize = 11.sp)
        }
    }
}

/** Keep the selector usable beside the settings tree when the panel is narrow. */
@Composable
private fun PresetToolbar(
    selection: @Composable RowScope.() -> Unit,
    history: @Composable RowScope.() -> Unit,
) {
    val gap = Arrangement.spacedBy(Spacing.sm.dp)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val compact = maxWidth < Dimensions.settingsTreeBreakpoint.dp
        Column(verticalArrangement = gap) {
            Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                selection()
                if (!compact) history()
            }
            if (compact) {
                Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically, content = history)
            }
        }
    }
}

@Composable
private fun ProfileForm(
    draft: Draft,
    reserved: Set<String>,
    onCancel: () -> Unit,
    onMerge: (String) -> Unit,
    onSave: (String, KeymapProfile) -> Unit,
) {
    var name by remember(draft) { mutableStateOf(draft.name) }
    var profile by remember(draft) { mutableStateOf(draft.profile) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(draft) { focus.requestFocus() }
    val trimmed = name.trim()
    val problem =
        when {
            trimmed.any { it.isISOControl() } -> "Choose a name without control characters."
            reserved.any { it.equals(trimmed, ignoreCase = true) } -> "This preset name is already in use."
            else -> null
        }
    val changed = draft.mode != Mode.RENAME || trimmed != draft.name
    val valid = changed && trimmed.isNotEmpty() && problem == null
    if (draft.mode != Mode.NEW) {
        val count = profile.shortcuts.size
        val summary = if (count == 1) "1 customized action" else "$count customized actions"
        Text(
            "${draft.mode.operation} · ${profile.base.label} · $summary",
            color = LocalIntelliJColors.current.textSecondary,
            fontSize = 12.sp,
        )
        if (draft.notices.isNotEmpty()) {
            Text(draft.notices.joinToString(" "), color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        IntelliJTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = "Preset name",
            modifier = Modifier.weight(1f),
            inputModifier =
                Modifier.focusRequester(focus).onPreviewKeyEvent {
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (it.key) {
                        Key.Escape -> onCancel()
                        Key.Enter -> if (valid) onSave(trimmed, profile)
                        else -> return@onPreviewKeyEvent false
                    }
                    true
                },
        )
        if (draft.mode == Mode.NEW) {
            IntelliJDropdown(
                selectedItem = profile.base,
                items = KeymapPreset.entries,
                onItemSelected = { profile = profile.copy(base = it) },
                itemToString = { it.label },
                accessibleLabel = "Base keymap",
                modifier = Modifier.weight(1f),
            )
        }
        IntelliJButton(
            draft.mode.submit,
            { onSave(trimmed, profile) },
            style = ButtonStyle.PRIMARY,
            enabled = valid,
        )
        IntelliJButton("Cancel", onCancel)
    }
    problem?.let { Text(it, color = LocalIntelliJColors.current.error, fontSize = 12.sp) }
    if (draft.mode == Mode.IMPORT) {
        IntelliJButton("Merge into preset…", { onMerge(name) }, enabled = profile.shortcuts.isNotEmpty())
    }
}

@Composable
internal fun ConfirmAction(
    prompt: String,
    action: String,
    cancel: () -> Unit,
    confirm: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(prompt, Modifier.weight(1f), color = LocalIntelliJColors.current.textPrimary, fontSize = 12.sp)
        IntelliJButton(action, confirm, style = ButtonStyle.DANGER)
        IntelliJButton("Cancel", cancel)
    }
}

internal fun chooseKeymapFile(name: String?): Path? {
    val importing = name == null
    val title = if (importing) "Import Keymap" else "Export Keymap"
    val dialog = FileDialog(null as Frame?, title, if (importing) FileDialog.LOAD else FileDialog.SAVE)
    return try {
        val suffix = name?.let { "." + it.substringAfterLast('.') }
        if (name != null) dialog.file = name.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N} _-]"), "_") + suffix
        dialog.setFilenameFilter { _, file ->
            val allowed = if (suffix == null) listOf(".json", ".xml") else listOf(suffix)
            allowed.any { file.endsWith(it, ignoreCase = true) }
        }
        dialog.isVisible = true
        val path = dialog.files.firstOrNull()?.toPath() ?: return null
        if (suffix == null || path.fileName.toString().endsWith(suffix, ignoreCase = true)) {
            path
        } else {
            path.resolveSibling("${path.fileName}$suffix")
        }
    } finally {
        dialog.dispose()
    }
}
