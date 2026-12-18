package su.kidoz.jetaprog.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import java.awt.CheckboxMenuItem
import java.awt.Desktop
import java.awt.MenuItem
import java.awt.PopupMenu
import java.awt.Taskbar

/** One application-wide menu, including while another application has focus. */
@Composable
internal fun DockMenu(
    windows: ProjectWindows,
    entries: List<WindowEntry>,
) {
    val taskbar =
        remember {
            if (Taskbar.isTaskbarSupported()) {
                Taskbar.getTaskbar().takeIf { it.isSupported(Taskbar.Feature.MENU) }
            } else {
                null
            }
        } ?: return
    val menu = remember(windows, entries) { dockPopup(windows, entries, ::requestForeground) }
    DisposableEffect(taskbar, menu) {
        val previous = taskbar.menu
        taskbar.menu = menu
        onDispose {
            if (taskbar.menu === menu) taskbar.menu = previous
            menu.removeNotify()
        }
    }
    val current = windows.lastFocused
    SideEffect {
        entries.forEachIndexed { index, entry ->
            (menu.getItem(index) as CheckboxMenuItem).state = entry.window === current
        }
    }
}

// AWT rejects cross-application focus requests until macOS activates the application.
private fun requestForeground() {
    if (!Desktop.isDesktopSupported()) return
    val desktop = Desktop.getDesktop()
    if (desktop.isSupported(Desktop.Action.APP_REQUEST_FOREGROUND)) desktop.requestForeground(false)
}

internal fun dockPopup(
    windows: ProjectWindows,
    entries: List<WindowEntry>,
    activate: () -> Unit,
): PopupMenu =
    PopupMenu().apply {
        for ((window, label) in entries) {
            val item = CheckboxMenuItem(label, window === windows.lastFocused)
            item.addItemListener {
                // A window choice is a command, even when the current window is minimized.
                item.state = window === windows.lastFocused
                if (window in windows.open) {
                    activate()
                    window.focus()
                }
            }
            add(item)
        }
        addSeparator()
        val newWindow = MenuItem("New Window")
        newWindow.addActionListener {
            if (windows.open.isNotEmpty()) {
                activate()
                windows.newWindow()
            }
        }
        add(newWindow)
    }
