package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.input.key.Key
import su.kidoz.jetaprog.app.ui.components.MenuEntry

/** The Code menu uses the active editor's handlers, including its current fold projection. */
internal class EditorLineCommands {
    var toggleBreakpoint: (() -> Unit)? by mutableStateOf(null)
    var entries: List<MenuEntry> by mutableStateOf(emptyList())
}

internal val LocalEditorLineCommands = staticCompositionLocalOf<EditorLineCommands?> { null }

@Composable
internal fun BindEditorLineCommands(
    delete: () -> Unit,
    duplicate: () -> Unit,
    comment: (() -> Unit)? = null,
    enabled: Boolean = true,
    toggleBreakpoint: (() -> Unit)? = null,
) {
    val menu = LocalEditorLineCommands.current ?: return
    val currentDelete by rememberUpdatedState(delete)
    val currentDuplicate by rememberUpdatedState(duplicate)
    val currentComment by rememberUpdatedState(comment)
    val currentToggle by rememberUpdatedState(toggleBreakpoint)
    DisposableEffect(menu, comment != null, enabled, toggleBreakpoint != null) {
        if (enabled && toggleBreakpoint != null) menu.toggleBreakpoint = { currentToggle?.invoke() }
        menu.entries =
            buildList {
                add(MenuEntry("Delete Line", shortcutLabel(Key.Y), enabled) { currentDelete() })
                add(MenuEntry("Duplicate Line", shortcutLabel(Key.D), enabled) { currentDuplicate() })
                if (comment != null) {
                    add(
                        MenuEntry("Toggle Line Comment", shortcutLabel(Key.Slash), enabled) {
                            currentComment?.invoke()
                        },
                    )
                }
            }
        onDispose {
            menu.entries = emptyList()
            menu.toggleBreakpoint = null
        }
    }
}
