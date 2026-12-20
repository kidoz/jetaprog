package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings

/** The preview and the confirmed edit use the same destination snapshot. */
internal data class KeymapCopyPlan(
    val updated: KeymapProfile,
    val after: ResolvedKeymap,
    val actions: List<String>,
    val reassigning: Boolean,
    val clearing: Int,
    val otherUnassigned: Int,
    val compatible: Boolean,
    val changed: Boolean,
)

/** Resolve all transfers together so swaps and shared sequence prefixes are independent of selection order. */
internal fun KeymapSettings.planShortcutCopy(
    before: ResolvedKeymap,
    incoming: Map<String, List<KeyboardShortcut>>,
    keep: Boolean,
): KeymapCopyPlan {
    val requested =
        incoming.mapValues { (action, keys) ->
            if (keep) (before.keys(action) + keys).distinct() else keys
        }
    val changes = requested.filter { (action, keys) -> keys != before.keys(action) }
    val conflicts =
        buildMap {
            for ((action, keys) in incoming) {
                for (key in keys) putAll(before.conflicts(key, null).filterValues { it != action })
            }
        }
    // A selected owner gets its own requested bindings. Only trim unselected owners.
    val displaced = before.displacedOverrides(conflicts) - requested.keys
    val overrides = changes.mapValues { (_, keys) -> keys.map { it.toSpec() } }
    val profile = snapshot()
    val updated = profile.copy(shortcuts = profile.shortcuts + displaced + overrides)
    val after = updated.resolveBindings(before.mac)
    val affected = ACTION_DISPLAY_NAMES.keys.filter { it !in requested && before.keys(it) != after.keys(it) }
    return KeymapCopyPlan(
        updated = updated,
        after = after,
        actions = requested.keys.toList() + affected,
        reassigning = conflicts.isNotEmpty(),
        clearing = changes.values.count { it.isEmpty() },
        otherUnassigned = affected.count { after.keys(it).isEmpty() },
        compatible = requested.all { (action, keys) -> after.keys(action) == keys },
        changed = changes.isNotEmpty(),
    )
}
