package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.keymap.resolveBindings
import su.kidoz.jetaprog.app.keymap.toSpec
import su.kidoz.jetaprog.settings.model.KeymapProfile
import su.kidoz.jetaprog.settings.model.KeymapSettings

internal enum class MergeDecision(
    val label: String,
) {
    REPLACE("Replace"),
    KEEP("Keep both"),
    FILE_FIRST("File first"),
    SKIP("Skip"),
}

/** The preview and the confirmed edit use the same destination snapshot. */
internal data class KeymapCopyPlan(
    val updated: KeymapProfile,
    val after: ResolvedKeymap,
    val actions: List<String>,
    val reassigning: Boolean,
    val clearing: Int,
    val otherUnassigned: Int,
    val unresolved: Set<String>,
    val decisions: Map<String, MergeDecision>,
    val changeCount: Int,
) {
    val compatible: Boolean get() = unresolved.isEmpty()
    val changed: Boolean get() = changeCount > 0
}

/** Resolve all transfers together so swaps and shared sequence prefixes are independent of selection order. */
internal fun KeymapSettings.planShortcutCopy(
    before: ResolvedKeymap,
    incoming: Map<String, List<KeyboardShortcut>>,
    keep: Boolean,
    decisions: Map<String, MergeDecision> = emptyMap(),
): KeymapCopyPlan {
    val modes =
        incoming.mapValues { (action, keys) ->
            decisions[action] ?: when {
                !keep || before.keys(action).isEmpty() -> MergeDecision.REPLACE
                keys.isEmpty() -> MergeDecision.SKIP
                else -> MergeDecision.KEEP
            }
        }
    val claimed = mutableSetOf<KeyboardShortcut>()
    val conflicts =
        buildMap {
            for ((action, keys) in incoming) {
                if (modes.getValue(action) == MergeDecision.SKIP) continue
                for (key in keys) {
                    for ((bound, owner) in before.conflicts(key, null)) {
                        claimed.add(bound)
                        if (owner != action) put(bound, owner)
                    }
                }
            }
        }
    val requested =
        incoming.mapValues { (action, keys) ->
            val current = before.keys(action)
            when (modes.getValue(action)) {
                MergeDecision.SKIP -> current
                MergeDecision.KEEP -> (current + keys).distinct()
                MergeDecision.FILE_FIRST -> keys + current.filterNot { it in claimed }
                MergeDecision.REPLACE -> keys
            }
        }
    val changes = requested.filter { (action, keys) -> keys != before.keys(action) }
    // Even skipped rows retain their current bindings. A conflicting request must be resolved explicitly.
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
        unresolved = after.unresolvedActions(requested),
        decisions = modes,
        changeCount = changes.size,
    )
}

private fun ResolvedKeymap.unresolvedActions(requested: Map<String, List<KeyboardShortcut>>): Set<String> =
    buildSet {
        for ((action, expected) in requested) {
            val actual = keys(action)
            if (actual == expected) continue
            add(action)
            for (missing in expected - actual.toSet()) {
                addAll(conflicts(missing, null).values)
            }
        }
    }
