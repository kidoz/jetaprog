package su.kidoz.jetaprog.app.ui.components

import androidx.compose.runtime.Composable
import su.kidoz.jetaprog.app.LocalWindowEntries
import su.kidoz.jetaprog.app.ProjectWindows.ProjectWindow

@Composable
internal fun WindowMenu(
    window: ProjectWindow,
    canCloseTab: Boolean,
    onCloseTab: () -> Unit,
    onCloseProject: () -> Unit,
) {
    val windows = LocalWindowEntries.current
    MenuBarItem(
        text = "Window",
        entries =
            buildList {
                add(MenuEntry("New Window") { window.openNewWindow() })
                add(null)
                add(MenuEntry("Close Editor Tab", enabled = canCloseTab, onClick = onCloseTab))
                add(MenuEntry("Close Project", onClick = onCloseProject))
                if (windows.isNotEmpty()) add(null)
                for (entry in windows) {
                    add(MenuEntry(entry.label, checked = entry.window === window) { entry.window.focus() })
                }
            },
    )
}
