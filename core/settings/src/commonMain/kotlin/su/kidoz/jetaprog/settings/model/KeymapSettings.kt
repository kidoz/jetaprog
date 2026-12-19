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
public enum class KeymapPreset {
    /** IntelliJ IDEA defaults for the current OS. */
    INTELLIJ,

    /** Visual Studio Code bindings for equivalent actions. */
    VS_CODE,

    /** The original JetaProg shortcuts. */
    CLASSIC,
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
) {
    /** Selected named preset, if it still exists. */
    public val selectedProfile: KeymapProfile? get() = activeProfile?.let(profiles::get)

    /** Snapshot of the displayed layout, including all alternatives and two-step shortcuts. */
    public fun snapshot(): KeymapProfile =
        selectedProfile ?: KeymapProfile(preset ?: KeymapPreset.INTELLIJ, overrides())

    private fun overrides(): Map<String, List<ShortcutSpec>> =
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
            customShortcuts = parent.customShortcuts + customShortcuts,
            preset = preset ?: parent.preset,
            additionalShortcuts =
                (parent.additionalShortcuts - customShortcuts.keys) +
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
        if (key.isEmpty() || profiles.keys.any { it.equals(key, ignoreCase = true) }) return this
        return copy(profiles = profiles + (key to profile), activeProfile = key)
    }

    /** Delete a local preset, falling back to the previous built-in selection if necessary. */
    public fun removeProfile(name: String): KeymapSettings =
        copy(profiles = profiles - name, activeProfile = activeProfile?.takeUnless { it == name })

    /** Replace a scope's complete binding list. An empty list restores inheritance. */
    public fun withShortcuts(
        action: String,
        shortcuts: List<ShortcutSpec>,
    ): KeymapSettings {
        val name = activeProfile
        val profile = selectedProfile
        if (name != null && profile != null) {
            val keys =
                if (shortcuts.isEmpty()) profile.shortcuts - action else profile.shortcuts + (action to shortcuts)
            return copy(profiles = profiles + (name to profile.copy(shortcuts = keys)))
        }
        return copy(
            customShortcuts =
                if (shortcuts.isEmpty()) customShortcuts - action else customShortcuts + (action to shortcuts.first()),
            additionalShortcuts =
                if (shortcuts.size > 1) {
                    additionalShortcuts + (action to shortcuts.drop(1))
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
