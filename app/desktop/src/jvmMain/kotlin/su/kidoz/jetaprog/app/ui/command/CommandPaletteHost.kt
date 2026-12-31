package su.kidoz.jetaprog.app.ui.command

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import su.kidoz.jetaprog.app.command.CommandCatalog
import su.kidoz.jetaprog.app.command.CommandPaletteEffect
import su.kidoz.jetaprog.app.command.CommandPaletteIntent
import su.kidoz.jetaprog.app.command.CommandPaletteViewModel
import su.kidoz.jetaprog.app.command.PaletteCommand
import su.kidoz.jetaprog.app.keymap.ACTION_DISPLAY_NAMES
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.FileActions
import su.kidoz.jetaprog.app.keymap.IdeActions
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.NavigationActions
import su.kidoz.jetaprog.app.keymap.RunActions
import su.kidoz.jetaprog.app.notification.NotificationCenter
import su.kidoz.jetaprog.app.ui.toolWindowItemFor

/**
 * Hosts the command palette and reports what a command produced.
 *
 * Build commands can emit hundreds of lines, so only a short tail is shown as a
 * notification; the full output goes to the log from
 * [su.kidoz.jetaprog.app.command.CommandPaletteViewModel].
 */
@Composable
public fun CommandPaletteHost(
    viewModel: CommandPaletteViewModel,
    notificationCenter: NotificationCenter,
    shortcuts: Map<String, KeyboardShortcut>,
    performIdeAction: (String) -> Unit,
    canToggleBreakpoint: Boolean = false,
    canRunToCursor: Boolean = false,
    canInspectLines: Boolean = false,
) {
    val state by viewModel.state.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is CommandPaletteEffect.CommandSucceeded -> {
                    if (looksLikeFailure(effect.output)) {
                        notificationCenter.error(
                            title = effect.command.displayName,
                            message = summarize(effect.output),
                        )
                    } else {
                        notificationCenter.success(
                            title = effect.command.displayName,
                            message = summarize(effect.output),
                        )
                    }
                }

                is CommandPaletteEffect.CommandFailed -> {
                    notificationCenter.error(
                        title = effect.command.displayName,
                        message = effect.message,
                    )
                }
            }
        }
    }

    // A command can finish after the popup closes. Keep its effects collector above this guard.
    if (!state.isVisible) return

    // Keep plugin commands separate, even when a plugin uses a built-in action ID.
    val actions =
        remember(canToggleBreakpoint, canRunToCursor, canInspectLines) {
            val editorCommands =
                buildSet {
                    add(NavigationActions.GOTO_SUPER)
                    add(NavigationActions.CALL_HIERARCHY)
                    add(NavigationActions.TYPE_HIERARCHY)
                    if (canInspectLines) {
                        add(EditorActions.INSPECT_LINES)
                        add(EditorActions.BLAME)
                    }
                    if (canToggleBreakpoint) add(RunActions.TOGGLE_BREAKPOINT)
                    if (canRunToCursor) add(RunActions.RUN_TO_CURSOR)
                }
            (IdeActions.ALL + editorCommands)
                .filter {
                    toolWindowItemFor(it) != null || it in editorCommands || it in
                        setOf(
                            NavigationActions.SELECT_IN,
                            NavigationActions.NAVIGATION_BAR,
                            FileActions.SETTINGS,
                            FileActions.OPEN_PROJECT,
                            FileActions.REMOTE_DASHBOARD,
                            FileActions.OPEN_FILE,
                            FileActions.SAVE,
                            FileActions.SAVE_AS,
                            RunActions.RUN,
                            RunActions.REMOTE,
                            RunActions.DEBUG,
                            RunActions.STOP,
                        )
                }.map { PaletteCommand(it, ACTION_DISPLAY_NAMES.getValue(it), "IDE", ideAction = true) }
        }
    val commands =
        remember(state.results, state.query, actions) {
            CommandCatalog.filter(actions + state.results, state.query)
        }
    CommandPalette(
        state = state.copy(results = commands),
        shortcut = { command ->
            if (command.ideAction) shortcuts[command.id]?.toDisplayString(DefaultKeymap.isMac) else null
        },
        onIntent = { intent ->
            if (intent is CommandPaletteIntent.Execute && intent.command.ideAction) {
                viewModel.dispatch(CommandPaletteIntent.Hide)
                performIdeAction(intent.command.id)
            } else {
                viewModel.dispatch(intent)
            }
        },
    )
}

/**
 * A command that completes normally can still report a failed build, so the output is
 * inspected for the markers the build integrations emit.
 */
internal fun looksLikeFailure(output: String): Boolean =
    output.lineSequence().any { line ->
        line.startsWith("[error]") ||
            line.startsWith("Command FAILED") ||
            line.startsWith("Build FAILED") ||
            line.startsWith("Command failed:")
    }

/**
 * Reduces command output to the last few meaningful lines.
 */
internal fun summarize(output: String): String? {
    val lines =
        output
            .lineSequence()
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .toList()
    if (lines.isEmpty()) return null

    val errors = lines.filter { it.startsWith("[error]") }
    val interesting = errors.ifEmpty { lines }

    return interesting.takeLast(SUMMARY_LINES).joinToString("\n")
}

private const val SUMMARY_LINES = 5
