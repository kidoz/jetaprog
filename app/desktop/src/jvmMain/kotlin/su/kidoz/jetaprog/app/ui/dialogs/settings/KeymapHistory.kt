package su.kidoz.jetaprog.app.ui.dialogs.settings

import su.kidoz.jetaprog.settings.model.KeymapSettings

private const val HISTORY_LIMIT = 100

/** Raw keymaps in the current Settings session and scope, ordered oldest to newest on each stack. */
@ConsistentCopyVisibility
public data class KeymapHistory internal constructor(
    internal val undo: List<KeymapSettings> = emptyList(),
    internal val redo: List<KeymapSettings> = emptyList(),
) {
    /** Whether a pending edit can be reversed. */
    public val canUndo: Boolean get() = undo.isNotEmpty()

    /** Whether a reversed edit can be reapplied. */
    public val canRedo: Boolean get() = redo.isNotEmpty()
}

internal fun SettingsState.editKeymap(next: KeymapSettings): SettingsState {
    val current = effectiveSettings.keymap
    if (current == next) return this
    return withKeymap(next, KeymapHistory(undo = (keymapHistory.undo + current).takeLast(HISTORY_LIMIT)))
}

/** Apply the reviewed destination only if it still matches the preview, without switching presets. */
internal fun SettingsState.copyKeymapShortcuts(edit: SettingsIntent.CopyKeymapShortcuts): SettingsState {
    val current = effectiveSettings.keymap
    if (current.profiles[edit.destination] != edit.original) return this
    val updated =
        if (edit.original == null) {
            current.addProfile(edit.destination, edit.updated).copy(activeProfile = current.activeProfile)
        } else {
            current.copy(profiles = current.profiles + (edit.destination to edit.updated))
        }
    return editKeymap(updated)
}

internal fun SettingsState.undoKeymap(): SettingsState {
    val previous = keymapHistory.undo.lastOrNull() ?: return this
    return withKeymap(
        previous,
        KeymapHistory(
            keymapHistory.undo.dropLast(1),
            keymapHistory.redo + effectiveSettings.keymap,
        ),
    )
}

internal fun SettingsState.redoKeymap(): SettingsState {
    val next = keymapHistory.redo.lastOrNull() ?: return this
    return withKeymap(
        next,
        KeymapHistory(keymapHistory.undo + effectiveSettings.keymap, keymapHistory.redo.dropLast(1)),
    )
}

private fun SettingsState.withKeymap(
    next: KeymapSettings,
    history: KeymapHistory,
): SettingsState {
    val pending = effectiveSettings.copy(keymap = next).takeUnless { it == savedSettings }
    return copy(pendingChanges = pending, hasUnsavedChanges = pending != null, keymapHistory = history)
}
