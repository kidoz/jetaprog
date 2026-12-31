package su.kidoz.jetaprog.app.keymap

import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.settings.model.KeymapPreset

/** File clipboard commands handled by the focused Project tree. */
internal object ProjectTreeActions {
    const val COPY = "projectTree.copy"
    const val PASTE = "projectTree.paste"
    val all = setOf(COPY, PASTE)
}

/** Commands handled by the focused source editor. */
internal object EditorActions {
    const val RUN_SQL = "database.runStatement"
    const val UNDO = "editor.undo"
    const val REDO = "editor.redo"
    const val FIND = "editor.find"
    const val REPLACE = "editor.replace"
    const val DUPLICATE = "editor.duplicateLine"
    const val DELETE = "editor.deleteLine"
    const val COMMENT = "editor.toggleLineComment"
    const val FORMAT = "editor.format"
    const val INSPECT_LINES = "editor.inspectGitLines"
    const val BLAME = "editor.toggleGitBlame"
    const val QUICK_FIX = "editor.quickFix"
    const val COMPLETION = "editor.completion"
    const val SMART_COMPLETION = "editor.smartCompletion"
    const val MOVE_UP = "editor.moveLineUp"
    const val MOVE_DOWN = "editor.moveLineDown"
}

// A modifier alone is never assignable. This value represents the window's two-tap gesture.
internal val doubleShift = KeyboardShortcut(Key.ShiftLeft)

internal fun primaryShortcut(
    key: Key,
    shift: Boolean = false,
    alt: Boolean = false,
    mac: Boolean = DefaultKeymap.isMac,
): KeyboardShortcut = KeyboardShortcut(key, ctrl = !mac, shift = shift, alt = alt, meta = mac)

internal fun KeymapPreset.bindings(mac: Boolean): Map<String, KeyboardShortcut> =
    buildMap {
        DefaultKeymap.platformShortcuts.forEach { (action, chord) ->
            // The session switcher uses physical Control, including on macOS.
            put(action, if (mac && chord.ctrl && chord.key != Key.Tab) chord.copy(ctrl = false, meta = true) else chord)
        }
        DefaultKeymap.toolWindowDigits.forEach { (action, key) ->
            put(action, KeyboardShortcut(key, alt = !mac, meta = mac))
        }
        put(ProjectTreeActions.COPY, primaryShortcut(Key.C, mac = mac))
        put(ProjectTreeActions.PASTE, primaryShortcut(Key.V, mac = mac))
        put(EditorActions.UNDO, primaryShortcut(Key.Z, mac = mac))
        put(EditorActions.REDO, primaryShortcut(Key.Z, shift = true, mac = mac))
        put(EditorActions.FIND, primaryShortcut(Key.F, mac = mac))
        put(EditorActions.REPLACE, primaryShortcut(Key.R, mac = mac))
        put(EditorActions.DUPLICATE, primaryShortcut(Key.D, mac = mac))
        put(EditorActions.DELETE, primaryShortcut(Key.Y, mac = mac))
        put(EditorActions.COMMENT, primaryShortcut(Key.Slash, mac = mac))
        put(EditorActions.INSPECT_LINES, primaryShortcut(Key.I, shift = true, alt = true, mac = mac))
        put(EditorActions.BLAME, primaryShortcut(Key.B, shift = true, alt = true, mac = mac))
        put(EditorActions.FORMAT, primaryShortcut(Key.L, alt = true, mac = mac))
        put(EditorActions.QUICK_FIX, KeyboardShortcut(Key.Enter, alt = true))
        put(EditorActions.COMPLETION, KeyboardShortcut(Key.Spacebar, ctrl = true))
        put(EditorActions.SMART_COMPLETION, KeyboardShortcut(Key.Spacebar, ctrl = true, shift = true))
        put(EditorActions.MOVE_UP, KeyboardShortcut(Key.DirectionUp, shift = true, alt = true))
        put(EditorActions.MOVE_DOWN, KeyboardShortcut(Key.DirectionDown, shift = true, alt = true))
        when (this@bindings) {
            KeymapPreset.INTELLIJ -> ideaBindings(mac)
            KeymapPreset.VS_CODE -> vsCodeBindings(mac)
            KeymapPreset.CLASSIC -> Unit
        }
    }

// JetBrains' Windows/Linux and macOS reference cards share one PDF:
// https://resources.jetbrains.com/storage/products/intellij-idea/docs/IntelliJIDEA_ReferenceCard.pdf
private fun MutableMap<String, KeyboardShortcut>.ideaBindings(mac: Boolean) {
    put(NavigationActions.SEARCH_EVERYWHERE, doubleShift)
    put(ToolWindowActions.FIND_IN_FILES, primaryShortcut(Key.F, shift = true, mac = mac))
    put(ToolWindowActions.DEBUG, KeyboardShortcut(Key.Five, alt = !mac, meta = mac))
    if (!mac) {
        put(FileActions.SETTINGS, KeyboardShortcut(Key.S, ctrl = true, alt = true))
        return
    }
    put(NavigationActions.CALL_HIERARCHY, KeyboardShortcut(Key.H, ctrl = true, alt = true))
    put(NavigationActions.TYPE_HIERARCHY, KeyboardShortcut(Key.H, ctrl = true))
    put(NavigationActions.GOTO_CLASS, KeyboardShortcut(Key.O, meta = true))
    put(NavigationActions.GOTO_FILE, KeyboardShortcut(Key.O, shift = true, meta = true))
    put(NavigationActions.GOTO_SYMBOL, KeyboardShortcut(Key.O, alt = true, meta = true))
    // Keep the native pickers reachable without taking the class and file search keys.
    put(FileActions.OPEN_FILE, KeyboardShortcut(Key.O, ctrl = true, shift = true))
    put(FileActions.OPEN_PROJECT, KeyboardShortcut(Key.O, ctrl = true, alt = true, shift = true))
    put(NavigationActions.QUICK_DEFINITION, KeyboardShortcut(Key.Y, meta = true))
    put(NavigationActions.GOTO_TYPE_DECLARATION, KeyboardShortcut(Key.B, ctrl = true, shift = true))
    put(NavigationActions.NEXT_METHOD, KeyboardShortcut(Key.DirectionDown, ctrl = true))
    put(NavigationActions.PREV_METHOD, KeyboardShortcut(Key.DirectionUp, ctrl = true))
    put(NavigationActions.NEXT_HIGHLIGHTED, KeyboardShortcut(Key.G, meta = true))
    put(NavigationActions.PREV_HIGHLIGHTED, KeyboardShortcut(Key.G, meta = true, shift = true))
    put(AgentActions.NEXT_UNSEEN, KeyboardShortcut(Key.G, ctrl = true, shift = true))
    put(EditorActions.DELETE, KeyboardShortcut(Key.Backspace, meta = true))
    put(RunActions.RUN, KeyboardShortcut(Key.R, ctrl = true))
    put(RunActions.DEBUG, KeyboardShortcut(Key.D, ctrl = true))
}

// https://code.visualstudio.com/docs/reference/default-keybindings
private fun MutableMap<String, KeyboardShortcut>.vsCodeBindings(mac: Boolean) {
    put(CommandActions.COMMAND_PALETTE, primaryShortcut(Key.P, shift = true, mac = mac))
    put(NavigationActions.GOTO_FILE, primaryShortcut(Key.P, mac = mac))
    put(NavigationActions.GOTO_SYMBOL, primaryShortcut(Key.O, shift = true, mac = mac))
    put(FileActions.OPEN_PROJECT, primaryShortcut(Key.O, shift = true, alt = true, mac = mac))
    put(NavigationActions.GOTO_DECLARATION, KeyboardShortcut(Key.F12))
    put(NavigationActions.GOTO_IMPLEMENTATION, primaryShortcut(Key.F12, mac = mac))
    put(NavigationActions.FILE_STRUCTURE, primaryShortcut(Key.F12, shift = true, mac = mac))
    put(NavigationActions.FIND_USAGES, KeyboardShortcut(Key.F12, shift = true))
    put(NavigationActions.RENAME, KeyboardShortcut(Key.F2))
    put(NavigationActions.CALL_HIERARCHY, KeyboardShortcut(Key.H, shift = true, alt = true))
    put(NavigationActions.TYPE_HIERARCHY, primaryShortcut(Key.H, shift = true, mac = mac))
    put(NavigationActions.NEXT_ERROR, KeyboardShortcut(Key.F8))
    put(NavigationActions.PREV_ERROR, KeyboardShortcut(Key.F8, shift = true))
    put(NavigationActions.RECENT_LOCATIONS, primaryShortcut(Key.E, alt = true, mac = mac))
    put(ToolWindowActions.PROJECT, primaryShortcut(Key.E, shift = true, mac = mac))
    put(ToolWindowActions.FIND_IN_FILES, primaryShortcut(Key.F, shift = true, mac = mac))
    put(ToolWindowActions.DEBUG, primaryShortcut(Key.D, shift = true, mac = mac))
    put(ToolWindowActions.TERMINAL, KeyboardShortcut(Key.Grave, ctrl = true))
    put(RunActions.RUN, KeyboardShortcut(Key.F5, ctrl = true))
    put(RunActions.DEBUG, KeyboardShortcut(Key.F5))
    put(RunActions.STOP, KeyboardShortcut(Key.F5, shift = true))
    put(RunActions.TOGGLE_BREAKPOINT, KeyboardShortcut(Key.F9))
    put(EditorActions.QUICK_FIX, primaryShortcut(Key.Period, mac = mac))
    put(EditorActions.MOVE_UP, KeyboardShortcut(Key.DirectionUp, alt = true))
    put(EditorActions.MOVE_DOWN, KeyboardShortcut(Key.DirectionDown, alt = true))
    put(EditorActions.DUPLICATE, KeyboardShortcut(Key.DirectionDown, shift = true, alt = true))
    put(NavigationActions.NEXT_METHOD, KeyboardShortcut(Key.PageDown, alt = true))
    put(NavigationActions.PREV_METHOD, KeyboardShortcut(Key.PageUp, alt = true))
    put(EditorActions.FORMAT, KeyboardShortcut(Key.F, shift = true, alt = true))
    put(EditorActions.DELETE, primaryShortcut(Key.K, shift = true, mac = mac))
    put(VcsActions.PUSH, primaryShortcut(Key.K, shift = true, alt = true, mac = mac))
    put(
        EditorActions.REPLACE,
        if (mac) KeyboardShortcut(Key.F, meta = true, alt = true) else KeyboardShortcut(Key.H, ctrl = true),
    )
}

internal fun KeymapPreset.alternates(mac: Boolean): Map<String, KeyboardShortcut> =
    when {
        this == KeymapPreset.CLASSIC -> {
            buildMap {
                put(NavigationActions.SEARCH_EVERYWHERE, doubleShift)
                if (!mac) {
                    DefaultKeymap.toolWindowDigits.forEach { (action, key) ->
                        put(action, KeyboardShortcut(key, ctrl = true))
                    }
                }
            }
        }

        this == KeymapPreset.INTELLIJ && mac -> {
            mapOf(NavigationActions.QUICK_DEFINITION to KeyboardShortcut(Key.Spacebar, alt = true))
        }

        this == KeymapPreset.VS_CODE -> {
            mapOf(CommandActions.COMMAND_PALETTE to KeyboardShortcut(Key.F1))
        }

        else -> {
            emptyMap()
        }
    }
