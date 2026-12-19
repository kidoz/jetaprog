package su.kidoz.jetaprog.app.keymap

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.settings.model.KeymapSettings
import su.kidoz.jetaprog.settings.model.ShortcutSpec

// Dialogs share their host window's bindings without dispatching actions to the workspace.
internal val LocalKeymapManager = staticCompositionLocalOf<KeymapManager?> { null }

/**
 * Keyboard shortcut definition.
 */
public data class KeyboardShortcut(
    /**
     * The key.
     */
    val key: Key,
    /**
     * Whether Ctrl (or Cmd on macOS) is required.
     */
    val ctrl: Boolean = false,
    /**
     * Whether Shift is required.
     */
    val shift: Boolean = false,
    /**
     * Whether Alt (or Option on macOS) is required.
     */
    val alt: Boolean = false,
    /**
     * Whether Meta (Cmd on macOS, Win on Windows) is required.
     */
    val meta: Boolean = false,
) {
    /**
     * Check if a key event matches this shortcut.
     *
     * When [ctrl] is required (and [meta] is not), either Ctrl or Cmd (macOS)
     * is accepted as the primary modifier, matching the editor's Ctrl/Cmd handling.
     */
    public fun matches(event: KeyEvent): Boolean {
        if (event.key != key) return false
        if (event.isShiftPressed != shift || event.isAltPressed != alt) return false
        return if (ctrl && !meta) {
            event.isCtrlPressed || event.isMetaPressed
        } else {
            event.isCtrlPressed == ctrl && event.isMetaPressed == meta
        }
    }

    /**
     * Get display string for the shortcut.
     */
    public fun toDisplayString(isMac: Boolean = false): String =
        buildString {
            if (isMac) {
                if (ctrl && meta) append("⌃")
                if (alt) append("⌥")
                if (shift) append("⇧")
                if (meta || ctrl) append("⌘")
            } else {
                if (ctrl) append("Ctrl+")
                if (alt) append("Alt+")
                if (shift) append("Shift+")
                if (meta) append("Win+")
            }
            append(key.toDisplayString())
        }
}

/**
 * Convert a Key to a display string.
 */
private fun Key.toDisplayString(): String =
    when (this) {
        Key.A -> "A"
        Key.B -> "B"
        Key.C -> "C"
        Key.D -> "D"
        Key.E -> "E"
        Key.F -> "F"
        Key.G -> "G"
        Key.H -> "H"
        Key.I -> "I"
        Key.J -> "J"
        Key.K -> "K"
        Key.L -> "L"
        Key.M -> "M"
        Key.N -> "N"
        Key.O -> "O"
        Key.P -> "P"
        Key.Q -> "Q"
        Key.R -> "R"
        Key.S -> "S"
        Key.T -> "T"
        Key.U -> "U"
        Key.V -> "V"
        Key.W -> "W"
        Key.X -> "X"
        Key.Y -> "Y"
        Key.Z -> "Z"
        Key.Zero -> "0"
        Key.One -> "1"
        Key.Two -> "2"
        Key.Three -> "3"
        Key.Four -> "4"
        Key.Five -> "5"
        Key.Six -> "6"
        Key.Seven -> "7"
        Key.Eight -> "8"
        Key.Nine -> "9"
        Key.F1 -> "F1"
        Key.F2 -> "F2"
        Key.F3 -> "F3"
        Key.F4 -> "F4"
        Key.F5 -> "F5"
        Key.F6 -> "F6"
        Key.F7 -> "F7"
        Key.F8 -> "F8"
        Key.F9 -> "F9"
        Key.F10 -> "F10"
        Key.F11 -> "F11"
        Key.F12 -> "F12"
        Key.Comma -> ","
        Key.Slash -> "/"
        Key.Escape -> "Esc"
        Key.Enter -> "Enter"
        Key.Tab -> "Tab"
        Key.Backspace -> "Backspace"
        Key.Delete -> "Delete"
        Key.Insert -> "Insert"
        Key.MoveHome -> "Home"
        Key.MoveEnd -> "End"
        Key.PageUp -> "Page Up"
        Key.PageDown -> "Page Down"
        Key.DirectionUp -> "↑"
        Key.DirectionDown -> "↓"
        Key.DirectionLeft -> "←"
        Key.DirectionRight -> "→"
        Key.Spacebar -> "Space"
        else -> this.toString().substringAfter("Key: ")
    }

/**
 * Navigation action identifiers.
 */
public object NavigationActions {
    // Symbol Search
    public const val GOTO_CLASS: String = "navigation.gotoClass"
    public const val GOTO_FILE: String = "navigation.gotoFile"
    public const val GOTO_SYMBOL: String = "navigation.gotoSymbol"
    public const val SEARCH_EVERYWHERE: String = "navigation.searchEverywhere"

    // Definition Navigation
    public const val GOTO_DECLARATION: String = "navigation.gotoDeclaration"
    public const val GOTO_TYPE_DECLARATION: String = "navigation.gotoTypeDeclaration"
    public const val GOTO_IMPLEMENTATION: String = "navigation.gotoImplementation"
    public const val GOTO_SUPER: String = "navigation.gotoSuper"
    public const val QUICK_DEFINITION: String = "navigation.quickDefinition"

    // Usage Navigation
    public const val FIND_USAGES: String = "navigation.findUsages"
    public const val SHOW_USAGES: String = "navigation.showUsages"
    public const val HIGHLIGHT_USAGES: String = "navigation.highlightUsages"
    public const val NEXT_HIGHLIGHTED: String = "navigation.nextHighlighted"
    public const val PREV_HIGHLIGHTED: String = "navigation.prevHighlighted"

    // Structure Navigation
    public const val FILE_STRUCTURE: String = "navigation.fileStructure"
    public const val SELECT_IN: String = "navigation.selectIn"
    public const val NAVIGATION_BAR: String = "navigation.navigationBar"

    // History Navigation
    public const val RECENT_FILES: String = "navigation.recentFiles"
    public const val RECENT_LOCATIONS: String = "navigation.recentLocations"
    public const val BACK: String = "navigation.back"
    public const val FORWARD: String = "navigation.forward"
    public const val LAST_EDIT_LOCATION: String = "navigation.lastEditLocation"

    // Hierarchy
    public const val CALL_HIERARCHY: String = "navigation.callHierarchy"
    public const val TYPE_HIERARCHY: String = "navigation.typeHierarchy"

    // Refactoring
    public const val RENAME: String = "refactoring.rename"

    // Editor Actions
    public const val NEXT_ERROR: String = "navigation.nextError"
    public const val PREV_ERROR: String = "navigation.prevError"
    public const val NEXT_METHOD: String = "navigation.nextMethod"
    public const val PREV_METHOD: String = "navigation.prevMethod"
}

/**
 * Command action identifiers.
 */
public object CommandActions {
    /** Opens the command palette listing every command the active plugins registered. */
    public const val COMMAND_PALETTE: String = "command.palette"
}

/**
 * File-menu action identifiers. The shell runs these on behalf of their
 * shortcuts exactly as the menu items do.
 */
public object FileActions {
    /** Saves the active document. */
    public const val SAVE: String = "file.save"

    /** Opens the save-as picker for the active document. */
    public const val SAVE_AS: String = "file.saveAs"

    /** Opens the picker for a single file to open in the editor. */
    public const val OPEN_FILE: String = "file.openFile"

    /** Opens the picker for another project. */
    public const val OPEN_PROJECT: String = "file.openProject"

    /** Opens the Settings dialog. */
    public const val SETTINGS: String = "file.settings"
}

/**
 * Run-menu action identifiers.
 */
public object RunActions {
    /** Runs the selected run configuration. */
    public const val RUN: String = "run.run"

    /** Debugs the selected run configuration. */
    public const val DEBUG: String = "run.debug"

    /** Toggles a line breakpoint at the active source editor's caret. */
    public const val TOGGLE_BREAKPOINT: String = "run.toggleLineBreakpoint"

    /** Stops the running configuration. */
    public const val STOP: String = "run.stop"
}

/**
 * Version-control action identifiers.
 */
public object VcsActions {
    /** Opens the Commit / Git tool window. */
    public const val COMMIT: String = "vcs.commit"

    /** Pushes the current branch to its upstream. */
    public const val PUSH: String = "vcs.push"

    /** Updates (pulls) the current branch from its upstream. */
    public const val UPDATE: String = "vcs.update"
}

/**
 * Agent-session action identifiers. The first two switch the agent surface to the
 * next or the previous open session while the Agent tool window is showing; the last
 * one shows that window on the first session with unseen work, from anywhere.
 */
public object AgentActions {
    /** Shows the next open agent session: Main, then each linked worktree in order. */
    public const val NEXT_SESSION: String = "agent.nextSession"

    /** Shows the previous open agent session, wrapping around to the last worktree. */
    public const val PREVIOUS_SESSION: String = "agent.previousSession"

    /** Shows the first agent session with work the user has not seen yet. */
    public const val NEXT_UNSEEN: String = "agent.nextUnseen"
}

/**
 * Tool-window action identifiers. Each one activates its tool window the way
 * the View menu item does.
 */
public object ToolWindowActions {
    /** The Project tool window. */
    public const val PROJECT: String = "toolWindow.project"

    /** The Find in Files tool window. */
    public const val FIND_IN_FILES: String = "toolWindow.findInFiles"

    /** The Debug tool window. */
    public const val DEBUG: String = "toolWindow.debug"

    /** The Git tool window. */
    public const val VCS: String = "toolWindow.vcs"

    /** The Database tool window. */
    public const val DATABASE: String = "toolWindow.database"

    /** The Agent tool window. */
    public const val AGENT: String = "toolWindow.agent"

    /** The Terminal tab of the bottom tool window. */
    public const val TERMINAL: String = "toolWindow.terminal"
}

/**
 * Human-readable names for customizable actions, keyed by action id. Actions
 * missing here fall back to their raw id in the Keymap settings panel.
 */
public val ACTION_DISPLAY_NAMES: Map<String, String> =
    mapOf(
        NavigationActions.GOTO_CLASS to "Go to Class",
        NavigationActions.GOTO_FILE to "Go to File",
        NavigationActions.GOTO_SYMBOL to "Go to Symbol",
        NavigationActions.SEARCH_EVERYWHERE to "Search Everywhere",
        NavigationActions.GOTO_DECLARATION to "Go to Declaration",
        NavigationActions.GOTO_TYPE_DECLARATION to "Go to Type Declaration",
        NavigationActions.GOTO_IMPLEMENTATION to "Go to Implementation(s)",
        NavigationActions.GOTO_SUPER to "Go to Super Method",
        NavigationActions.QUICK_DEFINITION to "Quick Definition",
        NavigationActions.FIND_USAGES to "Find Usages",
        NavigationActions.SHOW_USAGES to "Show Usages",
        NavigationActions.HIGHLIGHT_USAGES to "Highlight Usages in File",
        NavigationActions.NEXT_HIGHLIGHTED to "Next Highlighted Usage",
        NavigationActions.PREV_HIGHLIGHTED to "Previous Highlighted Usage",
        NavigationActions.FILE_STRUCTURE to "File Structure",
        NavigationActions.SELECT_IN to "Select In…",
        NavigationActions.NAVIGATION_BAR to "Jump to Navigation Bar",
        NavigationActions.RECENT_FILES to "Recent Files",
        NavigationActions.RECENT_LOCATIONS to "Recent Locations",
        NavigationActions.BACK to "Back",
        NavigationActions.FORWARD to "Forward",
        NavigationActions.LAST_EDIT_LOCATION to "Last Edit Location",
        NavigationActions.CALL_HIERARCHY to "Call Hierarchy",
        NavigationActions.TYPE_HIERARCHY to "Type Hierarchy",
        NavigationActions.RENAME to "Rename",
        NavigationActions.NEXT_ERROR to "Next Highlighted Error",
        NavigationActions.PREV_ERROR to "Previous Highlighted Error",
        NavigationActions.NEXT_METHOD to "Next Method",
        NavigationActions.PREV_METHOD to "Previous Method",
        CommandActions.COMMAND_PALETTE to "Command Palette",
        FileActions.SAVE to "Save",
        FileActions.SAVE_AS to "Save As…",
        FileActions.OPEN_FILE to "Open File…",
        FileActions.OPEN_PROJECT to "Open Project…",
        FileActions.SETTINGS to "Settings…",
        RunActions.RUN to "Run",
        RunActions.DEBUG to "Start debugging",
        RunActions.STOP to "Stop",
        RunActions.TOGGLE_BREAKPOINT to "Toggle Line Breakpoint",
        VcsActions.COMMIT to "Commit…",
        VcsActions.PUSH to "Push",
        VcsActions.UPDATE to "Update Project",
        ToolWindowActions.PROJECT to "Project Tool Window",
        ToolWindowActions.FIND_IN_FILES to "Find in Files Tool Window",
        ToolWindowActions.DEBUG to "Debug tools",
        ToolWindowActions.VCS to "Git Tool Window",
        ToolWindowActions.DATABASE to "Database Tool Window",
        ToolWindowActions.AGENT to "Agent Tool Window",
        ToolWindowActions.TERMINAL to "Terminal Tool Window",
        AgentActions.NEXT_SESSION to "Next Agent Session",
        AgentActions.PREVIOUS_SESSION to "Previous Agent Session",
        AgentActions.NEXT_UNSEEN to "Next Unseen Agent Session",
    )

/**
 * Default keymap with IntelliJ-style shortcuts.
 */
public object DefaultKeymap {
    /**
     * The default shortcuts that are the same on every platform.
     */
    private val platformShortcuts: Map<String, KeyboardShortcut> =
        mapOf(
            // Symbol Search
            NavigationActions.GOTO_CLASS to KeyboardShortcut(Key.N, ctrl = true),
            NavigationActions.GOTO_FILE to KeyboardShortcut(Key.N, ctrl = true, shift = true),
            NavigationActions.GOTO_SYMBOL to KeyboardShortcut(Key.N, ctrl = true, shift = true, alt = true),
            NavigationActions.SEARCH_EVERYWHERE to KeyboardShortcut(Key.E, ctrl = true, shift = true, alt = true),
            // Definition Navigation
            NavigationActions.GOTO_DECLARATION to KeyboardShortcut(Key.B, ctrl = true),
            NavigationActions.GOTO_TYPE_DECLARATION to KeyboardShortcut(Key.B, ctrl = true, shift = true),
            NavigationActions.GOTO_IMPLEMENTATION to KeyboardShortcut(Key.B, ctrl = true, alt = true),
            NavigationActions.GOTO_SUPER to KeyboardShortcut(Key.U, ctrl = true),
            NavigationActions.QUICK_DEFINITION to KeyboardShortcut(Key.I, ctrl = true, shift = true),
            // Usage Navigation
            NavigationActions.FIND_USAGES to KeyboardShortcut(Key.F7, alt = true),
            NavigationActions.SHOW_USAGES to KeyboardShortcut(Key.F7, ctrl = true, alt = true),
            NavigationActions.HIGHLIGHT_USAGES to KeyboardShortcut(Key.F7, ctrl = true, shift = true),
            NavigationActions.NEXT_HIGHLIGHTED to KeyboardShortcut(Key.F3),
            NavigationActions.PREV_HIGHLIGHTED to KeyboardShortcut(Key.F3, shift = true),
            // Structure Navigation
            NavigationActions.FILE_STRUCTURE to KeyboardShortcut(Key.F12, ctrl = true),
            NavigationActions.SELECT_IN to KeyboardShortcut(Key.F1, alt = true),
            NavigationActions.NAVIGATION_BAR to KeyboardShortcut(Key.MoveHome, alt = true),
            // History Navigation
            NavigationActions.RECENT_FILES to KeyboardShortcut(Key.E, ctrl = true),
            NavigationActions.RECENT_LOCATIONS to KeyboardShortcut(Key.E, ctrl = true, shift = true),
            NavigationActions.BACK to KeyboardShortcut(Key.DirectionLeft, ctrl = true, alt = true),
            NavigationActions.FORWARD to KeyboardShortcut(Key.DirectionRight, ctrl = true, alt = true),
            NavigationActions.LAST_EDIT_LOCATION to KeyboardShortcut(Key.Backspace, ctrl = true, shift = true),
            // Refactoring
            NavigationActions.RENAME to KeyboardShortcut(Key.F6, shift = true),
            // Hierarchy
            NavigationActions.CALL_HIERARCHY to KeyboardShortcut(Key.H, ctrl = true, alt = true),
            NavigationActions.TYPE_HIERARCHY to KeyboardShortcut(Key.H, ctrl = true),
            // Editor Navigation
            NavigationActions.NEXT_ERROR to KeyboardShortcut(Key.F2),
            NavigationActions.PREV_ERROR to KeyboardShortcut(Key.F2, shift = true),
            NavigationActions.NEXT_METHOD to KeyboardShortcut(Key.DirectionDown, alt = true),
            NavigationActions.PREV_METHOD to KeyboardShortcut(Key.DirectionUp, alt = true),
            // Commands - matches IntelliJ's Find Action chord
            CommandActions.COMMAND_PALETTE to KeyboardShortcut(Key.A, ctrl = true, shift = true),
            // File menu, as its items advertise them
            FileActions.SAVE to KeyboardShortcut(Key.S, ctrl = true),
            FileActions.SAVE_AS to KeyboardShortcut(Key.S, ctrl = true, shift = true),
            FileActions.OPEN_FILE to KeyboardShortcut(Key.O, ctrl = true),
            FileActions.OPEN_PROJECT to KeyboardShortcut(Key.O, ctrl = true, shift = true),
            FileActions.SETTINGS to KeyboardShortcut(Key.Comma, ctrl = true),
            // Run menu, as its items advertise them
            RunActions.RUN to KeyboardShortcut(Key.F10, shift = true),
            RunActions.DEBUG to KeyboardShortcut(Key.F9, shift = true),
            RunActions.STOP to KeyboardShortcut(Key.F2, ctrl = true),
            RunActions.TOGGLE_BREAKPOINT to KeyboardShortcut(Key.F8, ctrl = true),
            // Git / VCS actions (matching IntelliJ IDEA)
            VcsActions.COMMIT to KeyboardShortcut(Key.K, ctrl = true),
            VcsActions.PUSH to KeyboardShortcut(Key.K, ctrl = true, shift = true),
            VcsActions.UPDATE to KeyboardShortcut(Key.T, ctrl = true),
            // Terminal: IntelliJ's own chord, since Ctrl/Cmd+F12 is File Structure
            ToolWindowActions.TERMINAL to KeyboardShortcut(Key.F12, alt = true),
            // Agent sessions: the chords IDEs use to cycle tabs
            AgentActions.NEXT_SESSION to KeyboardShortcut(Key.Tab, ctrl = true),
            AgentActions.PREVIOUS_SESSION to KeyboardShortcut(Key.Tab, ctrl = true, shift = true),
            AgentActions.NEXT_UNSEEN to KeyboardShortcut(Key.G, ctrl = true, shift = true),
        )

    /** The left tool windows and the digit of their stripe key, in stripe order. */
    private val toolWindowDigits: Map<String, Key> =
        mapOf(
            ToolWindowActions.PROJECT to Key.One,
            ToolWindowActions.FIND_IN_FILES to Key.Two,
            ToolWindowActions.DEBUG to Key.Four,
            ToolWindowActions.VCS to Key.Six,
            ToolWindowActions.DATABASE to Key.Seven,
            ToolWindowActions.AGENT to Key.Eight,
        )

    /** The platform these defaults were built for; see [shortcutsFor]. */
    public val isMac: Boolean = isMacOperatingSystem()

    /**
     * All default shortcuts, for the running platform.
     */
    public val shortcuts: Map<String, KeyboardShortcut> = shortcutsFor(isMac)

    /**
     * Second chords for actions that take more than one, for the running platform.
     * They are not shown in the Keymap settings panel and stay active when a
     * custom shortcut replaces the primary one.
     */
    public val alternateShortcuts: Map<String, KeyboardShortcut> = alternateShortcutsFor(isMac)

    /**
     * The default shortcuts of one platform.
     *
     * Option+digit types characters on macOS (™, £, • in every text field), so the
     * tool windows there take the Ctrl/Cmd+digit chord instead and Alt+digit stays
     * unbound. Windows and Linux keep the Alt+digit chords the View menu has always
     * printed, with Ctrl+digit as a second chord ([alternateShortcutsFor]).
     *
     * @param mac True for the macOS defaults, false for the Windows and Linux ones.
     */
    public fun shortcutsFor(mac: Boolean): Map<String, KeyboardShortcut> =
        platformShortcuts +
            toolWindowDigits.mapValues { (_, key) ->
                if (mac) {
                    KeyboardShortcut(key, ctrl = true)
                } else {
                    KeyboardShortcut(key, alt = true)
                }
            }

    /**
     * The second chords of one platform: Ctrl+digit for the Windows and Linux tool
     * windows, none on macOS where that chord is the primary one.
     *
     * @param mac True for the macOS defaults, false for the Windows and Linux ones.
     */
    public fun alternateShortcutsFor(mac: Boolean): Map<String, KeyboardShortcut> =
        if (mac) {
            emptyMap()
        } else {
            toolWindowDigits.mapValues { (_, key) -> KeyboardShortcut(key, ctrl = true) }
        }

    /**
     * Get the shortcut for an action.
     */
    public fun getShortcut(action: String): KeyboardShortcut? = shortcuts[action]

    /**
     * Find the action that matches a key event, primary shortcuts before alternates.
     */
    public fun findAction(event: KeyEvent): String? = shortcuts.actionFor(event) ?: alternateShortcuts.actionFor(event)
}

/** The action whose shortcut in this map matches [event]. */
private fun Map<String, KeyboardShortcut>.actionFor(event: KeyEvent): String? =
    entries.find { it.value.matches(event) }?.key

/** True on macOS, where Option plus a key types a character instead of acting as a shortcut modifier. */
private fun isMacOperatingSystem(): Boolean = "Mac" in System.getProperty("os.name", "")

/**
 * Resolves the shortcuts the main screen performs on behalf of a key press: the
 * File and Run menus, the tool windows and the agent-session switching. They change
 * layout state only the shell owns, so [su.kidoz.jetaprog.app.ProjectSession] forwards
 * the resolved action id to it (see [su.kidoz.jetaprog.app.ProjectSession.ideActionRequests]).
 *
 * One instance belongs to one stream of key events, and every event of that
 * stream, key-ups included, must pass through [onKeyEvent] for held keys to be
 * tracked correctly.
 */
public class IdeActions(
    private val keymapManager: KeymapManager,
) {
    /** The key of the last key-down, kept until it is released or another key is pressed. */
    private var heldKey: Key? = null

    /**
     * The shell action to run for [event], or null when there is none: the event
     * is not a key down, its chord is unbound or belongs to an action another
     * component handles (navigation, the command palette), or it is the auto-repeat
     * of a chord already run for this press.
     *
     * A chord acts once per press. Holding a key makes the platform repeat its
     * key-down events and send a single key-up at the end, so a key-down that
     * repeats the key still held is such an auto-repeat.
     */
    public fun onKeyEvent(event: KeyEvent): String? {
        if (event.type != KeyEventType.KeyDown) {
            if (event.type == KeyEventType.KeyUp && heldKey == event.key) heldKey = null
            return null
        }
        val firstPress = heldKey != event.key
        heldKey = event.key
        return shortcutFor(event)?.takeIf { firstPress }
    }

    /**
     * Whether [event] is a key-down of a shell shortcut chord, whether it is the
     * first press of that chord or its auto-repeat. A held chord is consumed
     * either way, so its repeats neither run the action again nor reach the
     * focused component on their own.
     */
    public fun isShortcut(event: KeyEvent): Boolean = shortcutFor(event) != null

    private fun shortcutFor(event: KeyEvent): String? {
        if (event.type != KeyEventType.KeyDown) return null
        return keymapManager.findAction(event)?.takeIf { it in ALL }
    }

    /** Every shell action id. */
    public companion object {
        public val ALL: Set<String> =
            setOf(
                FileActions.SAVE,
                FileActions.SAVE_AS,
                FileActions.OPEN_FILE,
                FileActions.OPEN_PROJECT,
                FileActions.SETTINGS,
                RunActions.RUN,
                RunActions.DEBUG,
                RunActions.STOP,
                VcsActions.COMMIT,
                VcsActions.PUSH,
                VcsActions.UPDATE,
                ToolWindowActions.PROJECT,
                ToolWindowActions.FIND_IN_FILES,
                ToolWindowActions.DEBUG,
                ToolWindowActions.VCS,
                ToolWindowActions.DATABASE,
                ToolWindowActions.AGENT,
                ToolWindowActions.TERMINAL,
                AgentActions.NEXT_SESSION,
                AgentActions.PREVIOUS_SESSION,
                AgentActions.NEXT_UNSEEN,
            )
    }
}

/**
 * Keymap manager that supports custom keymaps.
 *
 * Custom shortcuts are the single source of truth for overrides; the host
 * application seeds them from the persisted settings (see [applyFromSettings])
 * and the settings dialog writes changes back through [setShortcut] and
 * [removeCustomShortcut].
 *
 * @param mac The platform whose default shortcuts apply. Leave it at the running
 * platform outside tests, which use it to exercise the other one.
 */
public class KeymapManager(
    mac: Boolean = DefaultKeymap.isMac,
) {
    private val defaultShortcuts: Map<String, KeyboardShortcut> = DefaultKeymap.shortcutsFor(mac)
    private val defaultAlternateShortcuts: Map<String, KeyboardShortcut> = DefaultKeymap.alternateShortcutsFor(mac)
    private val mutableCustomShortcuts = MutableStateFlow(emptyMap<String, KeyboardShortcut>())

    /** The current custom overrides, keyed by action id. */
    public val customShortcuts: StateFlow<Map<String, KeyboardShortcut>> = mutableCustomShortcuts.asStateFlow()

    /**
     * Get the effective shortcut for an action (custom override or default).
     */
    public fun getShortcut(action: String): KeyboardShortcut? =
        mutableCustomShortcuts.value[action] ?: defaultShortcuts[action]

    /**
     * Set a custom shortcut for an action.
     */
    public fun setShortcut(
        action: String,
        shortcut: KeyboardShortcut,
    ) {
        mutableCustomShortcuts.update { it + (action to shortcut) }
    }

    /**
     * Remove a custom shortcut (revert to default).
     */
    public fun removeCustomShortcut(action: String) {
        mutableCustomShortcuts.update { it - action }
    }

    /**
     * Replaces all custom overrides with the persisted [settings], dropping
     * entries whose key code is not recognized.
     */
    public fun applyFromSettings(settings: KeymapSettings) {
        mutableCustomShortcuts.value =
            settings.customShortcuts
                .mapNotNull { (action, spec) ->
                    spec.toKeyboardShortcut()?.let { action to it }
                }.toMap()
    }

    /**
     * The persisted form of the current overrides.
     */
    public fun toSettings(): KeymapSettings =
        KeymapSettings(customShortcuts = mutableCustomShortcuts.value.mapValues { it.value.toSpec() })

    /**
     * Find the action that matches a key event (custom overrides first).
     */
    public fun findAction(event: KeyEvent): String? =
        mutableCustomShortcuts.value.actionFor(event)
            ?: defaultShortcuts.actionFor(event)
            ?: defaultAlternateShortcuts.actionFor(event)

    /**
     * Get all actions with their effective shortcuts.
     */
    public fun getAllShortcuts(): Map<String, KeyboardShortcut> = defaultShortcuts + mutableCustomShortcuts.value

    /**
     * Whether [action] has a user-defined override.
     */
    public fun isCustomized(action: String): Boolean = mutableCustomShortcuts.value.containsKey(action)
}

/**
 * Converts a shortcut into its persisted settings form.
 */
public fun KeyboardShortcut.toSpec(): ShortcutSpec = ShortcutSpec(key.keyCode, ctrl, shift, alt, meta)

/**
 * Rebuilds a shortcut from its persisted form, or null when the key code is
 * not one of the assignable keys.
 */
public fun ShortcutSpec.toKeyboardShortcut(): KeyboardShortcut? =
    ASSIGNABLE_KEYS.firstOrNull { it.keyCode == keyCode }?.let { KeyboardShortcut(it, ctrl, shift, alt, meta) }

/**
 * Keys a user shortcut may be bound to — the full set accepted by the
 * shortcut recorder in the Keymap settings panel.
 */
public val ASSIGNABLE_KEYS: List<Key> =
    buildList {
        addAll(listOf(Key.A, Key.B, Key.C, Key.D, Key.E, Key.F, Key.G, Key.H, Key.I, Key.J, Key.K, Key.L, Key.M))
        addAll(listOf(Key.N, Key.O, Key.P, Key.Q, Key.R, Key.S, Key.T, Key.U, Key.V, Key.W, Key.X, Key.Y, Key.Z))
        addAll(
            listOf(Key.Zero, Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine),
        )
        addAll(
            listOf(Key.F1, Key.F2, Key.F3, Key.F4, Key.F5, Key.F6, Key.F7, Key.F8, Key.F9, Key.F10, Key.F11, Key.F12),
        )
        addAll(
            listOf(
                Key.Escape,
                Key.Enter,
                Key.Tab,
                Key.Backspace,
                Key.Delete,
                Key.Insert,
                Key.MoveHome,
                Key.MoveEnd,
                Key.PageUp,
                Key.PageDown,
                Key.Spacebar,
                Key.Comma,
                Key.DirectionUp,
                Key.DirectionDown,
                Key.DirectionLeft,
                Key.DirectionRight,
            ),
        )
    }
