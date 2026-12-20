package su.kidoz.jetaprog.app.ui.dialogs.settings.panels

import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap

internal enum class MergePreference(
    val mergeLabel: String,
    val copyLabel: String,
) {
    MANUAL("Manual", "Manual"),
    EXISTING("Prefer existing", "Prefer destination"),
    IMPORTED("Prefer imported", "Prefer source"),
}

/** Derive a preview from the original selection, keeping explicit skips and unchecked alternatives. */
internal fun MergeChoices.autoResolve(
    before: ResolvedKeymap,
    source: Map<String, List<KeyboardShortcut>>,
    preference: MergePreference,
): MergeChoices {
    if (preference == MergePreference.MANUAL) return this
    val existing = preference == MergePreference.EXISTING
    val skipped = decisions.filterValues { it == MergeDecision.SKIP }.keys.toMutableSet()
    val owners =
        included(source).mapValues { (action, keys) ->
            keys.associateWith { key ->
                // An identical binding on the same action can be kept without displacing anything.
                before.conflicts(key, null).filterNot { (bound, owner) -> bound == key && owner == action }.values
            }
        }

    fun blocked(conflicts: Collection<String>) = conflicts.any { existing || it in skipped }

    // Skipping an entire row protects its existing keys, which can in turn block another row.
    do {
        val previous = skipped.size
        for ((action, bindings) in owners) {
            val skip = if (bindings.isEmpty()) existing else bindings.values.all(::blocked)
            if (skip) skipped.add(action)
        }
    } while (skipped.size != previous)

    // Keep at least one alternative checked on skipped rows so they can be re-enabled manually.
    val excluded = omitted.toMutableSet()
    for ((action, bindings) in owners) {
        if (action !in skipped) excluded.addAll(bindings.filterValues(::blocked).keys)
    }
    val modes =
        source.mapValues { (action, keys) ->
            when {
                action in skipped -> MergeDecision.SKIP
                keys.isEmpty() || before.keys(action).isEmpty() -> MergeDecision.REPLACE
                existing -> MergeDecision.KEEP
                else -> MergeDecision.FILE_FIRST
            }
        }
    return MergeChoices(modes, excluded)
}
