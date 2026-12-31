package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.Flow
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.ResolvedKeymap
import su.kidoz.jetaprog.app.ui.components.MenuEntry
import su.kidoz.jetaprog.settings.model.KeymapPreset
import su.kidoz.jetaprog.vcs.GitLineHistory

// Standalone editor hosts without an IDE keymap retain the original editor controls.
private val standaloneBindings by lazy { ResolvedKeymap(KeymapPreset.CLASSIC, emptyMap(), DefaultKeymap.isMac) }

@Composable
internal fun editorBindings(): ResolvedKeymap =
    LocalKeymapManager.current
        ?.bindings
        ?.collectAsState()
        ?.value ?: standaloneBindings

/** The Code menu uses the active editor's handlers, including its current fold projection. */
internal class EditorLineCommands(
    val history: ((String) -> Flow<Result<GitLineHistory>>)? = null,
) {
    var inspect: (() -> Unit)? by mutableStateOf(null)
    var toggleBlame: (() -> Unit)? by mutableStateOf(null)
    var annotate by mutableStateOf(false)
    var runToCursor: (() -> Unit)? by mutableStateOf(null)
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
    runToCursor: (() -> Unit)? = null,
) {
    val menu = LocalEditorLineCommands.current ?: return
    val currentDelete by rememberUpdatedState(delete)
    val currentDuplicate by rememberUpdatedState(duplicate)
    val currentComment by rememberUpdatedState(comment)
    val currentRun by rememberUpdatedState(runToCursor)
    val currentToggle by rememberUpdatedState(toggleBreakpoint)
    val bindings = editorBindings()
    DisposableEffect(bindings, menu, comment != null, enabled, toggleBreakpoint != null, runToCursor != null) {
        if (enabled && runToCursor != null) menu.runToCursor = { currentRun?.invoke() }
        if (enabled && toggleBreakpoint != null) menu.toggleBreakpoint = { currentToggle?.invoke() }
        menu.entries =
            buildList {
                add(MenuEntry("Delete Line", bindings.label(EditorActions.DELETE), enabled) { currentDelete() })
                add(
                    MenuEntry(
                        "Duplicate Line",
                        bindings.label(EditorActions.DUPLICATE),
                        enabled,
                    ) { currentDuplicate() },
                )
                if (comment != null) {
                    add(
                        MenuEntry("Toggle Line Comment", bindings.label(EditorActions.COMMENT), enabled) {
                            currentComment?.invoke()
                        },
                    )
                }
            }
        onDispose {
            menu.entries = emptyList()
            menu.toggleBreakpoint = null
            menu.runToCursor = null
        }
    }
}
