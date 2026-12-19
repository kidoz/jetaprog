package su.kidoz.jetaprog.settings.model

import kotlinx.serialization.Serializable

/**
 * A persisted keyboard shortcut.
 *
 * Stored as a raw platform key code plus modifier flags so the settings
 * module stays independent of any UI toolkit; the application converts
 * to/from its own key representation.
 */
@Serializable
public data class ShortcutSpec(
    /** The platform key code. */
    val keyCode: Long,
    /** Whether the physical Control key is required. */
    val ctrl: Boolean = false,
    /** Whether Shift is required. */
    val shift: Boolean = false,
    /** Whether Alt (or Option on macOS) is required. */
    val alt: Boolean = false,
    /** Whether Meta (Cmd on macOS, Win on Windows) is required. */
    val meta: Boolean = false,
    /** Optional second key press. Only a single continuation is supported. */
    val second: ShortcutSpec? = null,
)

/** Built-in desktop keymaps. The platform selects the appropriate modifier keys. */
@Serializable
public enum class KeymapPreset(
    /** Display name reserved for this built-in layout in the preset selector. */
    public val label: String,
) {
    /** IntelliJ IDEA defaults for the current OS. */
    INTELLIJ("IntelliJ IDEA"),

    /** Visual Studio Code bindings for equivalent actions. */
    VS_CODE("VS Code"),

    /** The original JetaProg shortcuts. */
    CLASSIC("JetaProg Classic"),
}

/** A named keymap starts from a platform-aware built-in layout and owns its override lists. */
@Serializable
public data class KeymapProfile(
    /** Built-in layout for all actions without overrides. */
    val base: KeymapPreset,
    /** Primary shortcut first. An empty list disables all inherited bindings for that action. */
    val shortcuts: Map<String, List<ShortcutSpec>> = emptyMap(),
)

/**
 * User-customized keymap settings: per-action shortcut overrides on top of
 * the built-in default keymap.
 */
@Serializable
public data class KeymapSettings(
    /**
     * Custom shortcuts keyed by action id (e.g. `navigation.gotoFile`).
     */
    val customShortcuts: Map<String, ShortcutSpec> = emptyMap(),
    /** Null inherits from the lower settings scope, falling back to IntelliJ IDEA. */
    val preset: KeymapPreset? = null,
    /** Ordered alternatives to each custom primary shortcut, stored separately for legacy settings. */
    val additionalShortcuts: Map<String, List<ShortcutSpec>> = emptyMap(),
    /** Named presets saved at this scope, separate from the shared built-in overrides. */
    val profiles: Map<String, KeymapProfile> = emptyMap(),
    /** Active local profile. Null uses [preset] or inherits the lower scope. */
    val activeProfile: String? = null,
    /** Local overrides that clear every binding, including any inherited alternatives. */
    val disabledActions: Set<String> = emptySet(),
) {
    /** Selected named preset, if it still exists. */
    public val selectedProfile: KeymapProfile? get() = activeProfile?.let(profiles::get)

    /** Actions with local overrides in the selected preset or the shared built-in layouts. */
    public val localOverrideActions: Set<String>
        get() = selectedProfile?.shortcuts?.keys ?: (customShortcuts.keys + additionalShortcuts.keys + disabledActions)

    /** Snapshot of the displayed layout, including all alternatives and two-step shortcuts. */
    public fun snapshot(): KeymapProfile =
        selectedProfile ?: KeymapProfile(preset ?: KeymapPreset.INTELLIJ, overrides())

    private fun overrides(): Map<String, List<ShortcutSpec>> =
        disabledActions.associateWith { emptyList<ShortcutSpec>() } +
            customShortcuts.mapValues { (action, first) -> listOf(first) + additionalShortcuts[action].orEmpty() }

    /** Resolve this scope on top of [parent], preserving unrelated bindings. */
    public fun resolve(parent: KeymapSettings): KeymapSettings {
        val inherited = parent.activeProfile?.takeIf { preset == null && selectedProfile == null }
        val catalog = parent.profiles + profiles
        val profile = parent.selectedProfile
        // Workspace edits on an inherited preset stay local. Never write into the parent's catalog.
        val resolvedProfiles =
            if (inherited != null && profile != null) {
                catalog + (inherited to profile.copy(shortcuts = profile.shortcuts + overrides()))
            } else {
                catalog
            }
        return KeymapSettings(
            customShortcuts = (parent.customShortcuts - disabledActions) + customShortcuts,
            disabledActions = (parent.disabledActions + disabledActions) - customShortcuts.keys,
            preset = preset ?: parent.preset,
            additionalShortcuts =
                (parent.additionalShortcuts - customShortcuts.keys - disabledActions) +
                    additionalShortcuts.filterKeys { it in customShortcuts },
            profiles = resolvedProfiles,
            activeProfile = if (selectedProfile != null) activeProfile else inherited,
        )
    }

    /** Save and select an independent preset without replacing an existing name. */
    public fun addProfile(
        name: String,
        profile: KeymapProfile,
    ): KeymapSettings {
        val key = name.trim()
        if (!availableProfileName(key)) return this
        return copy(profiles = profiles + (key to profile), activeProfile = key)
    }

    /** Change only the selected local preset's built-in layout, retaining all explicit bindings. */
    public fun changeProfileBase(
        name: String,
        base: KeymapPreset,
    ): KeymapSettings {
        val profile = selectedProfile ?: return this
        if (activeProfile != name || profile.base == base) return this
        return copy(profiles = profiles + (name to profile.copy(base = base)))
    }

    /** Rename a local preset in place, preserving its shortcuts, position and selection. */
    public fun renameProfile(
        name: String,
        newName: String,
    ): KeymapSettings {
        val key = newName.trim()
        if (name !in profiles || name == key || !availableProfileName(key, except = name)) return this
        return copy(
            profiles = profiles.mapKeys { (existing, _) -> if (existing == name) key else existing },
            activeProfile = if (activeProfile == name) key else activeProfile,
        )
    }

    private fun availableProfileName(
        key: String,
        except: String? = null,
    ): Boolean =
        key.isNotEmpty() &&
            key.none { it.isISOControl() } &&
            KeymapPreset.entries.none { it.label.equals(key, ignoreCase = true) } &&
            profiles.keys.none { it != except && it.equals(key, ignoreCase = true) }

    /** Delete a local preset, falling back to the previous built-in selection if necessary. */
    public fun removeProfile(name: String): KeymapSettings =
        copy(profiles = profiles - name, activeProfile = activeProfile?.takeUnless { it == name })

    /**
     * Replace [action]'s bindings, restoring inheritance when [shortcuts] is empty.
     * [displaced] holds the remaining bindings of each confirmed previous owner.
     * An empty remainder explicitly disables that owner at this scope.
     */
    public fun withShortcuts(
        action: String,
        shortcuts: List<ShortcutSpec>,
        displaced: Map<String, List<ShortcutSpec>> = emptyMap(),
    ): KeymapSettings {
        val updated =
            displaced.entries.fold(this) { settings, (owner, remaining) ->
                settings.replaceBindings(owner, remaining)
            }
        return updated.replaceBindings(action, shortcuts.ifEmpty { null })
    }

    /** Restore the current layout's inherited bindings, keeping the selection and other presets intact. */
    public fun resetAllShortcuts(): KeymapSettings {
        val name = activeProfile
        val profile = selectedProfile
        if (name != null && profile != null) {
            return copy(profiles = profiles + (name to profile.copy(shortcuts = emptyMap())))
        }
        return copy(customShortcuts = emptyMap(), additionalShortcuts = emptyMap(), disabledActions = emptySet())
    }

    /** Leave [action] unassigned at this scope, even when the preset or parent provides shortcuts. */
    public fun unassign(action: String): KeymapSettings = replaceBindings(action, emptyList())

    private fun replaceBindings(
        action: String,
        shortcuts: List<ShortcutSpec>?,
    ): KeymapSettings {
        val name = activeProfile
        val profile = selectedProfile
        if (name != null && profile != null) {
            val keys =
                if (shortcuts == null) profile.shortcuts - action else profile.shortcuts + (action to shortcuts)
            return copy(profiles = profiles + (name to profile.copy(shortcuts = keys)))
        }
        val first = shortcuts?.firstOrNull()
        val others = shortcuts.orEmpty().drop(1)
        return copy(
            disabledActions = if (shortcuts?.isEmpty() == true) disabledActions + action else disabledActions - action,
            customShortcuts = if (first == null) customShortcuts - action else customShortcuts + (action to first),
            additionalShortcuts =
                if (others.isNotEmpty()) {
                    additionalShortcuts + (action to others)
                } else {
                    additionalShortcuts - action
                },
        )
    }

    public companion object {
        /**
         * Default settings with no custom shortcuts.
         */
        public val DEFAULT: KeymapSettings = KeymapSettings()
    }
}
