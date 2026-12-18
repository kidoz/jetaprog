package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import su.kidoz.jetaprog.app.keymap.ToolWindowActions
import su.kidoz.jetaprog.app.ui.components.ActivityBarItem
import su.kidoz.jetaprog.project.state.PanelLayout

/** The activity-bar button a tool-window action drives, or null for any other action. */
internal fun toolWindowItemFor(action: String): ActivityBarItem? =
    when (action) {
        ToolWindowActions.PROJECT -> ActivityBarItem.PROJECT
        ToolWindowActions.FIND_IN_FILES -> ActivityBarItem.SEARCH
        ToolWindowActions.DEBUG -> ActivityBarItem.DEBUG
        ToolWindowActions.VCS -> ActivityBarItem.VCS
        ToolWindowActions.DATABASE -> ActivityBarItem.DATABASE
        ToolWindowActions.AGENT -> ActivityBarItem.AGENT
        ToolWindowActions.TERMINAL -> ActivityBarItem.TERMINAL
        else -> null
    }

/**
 * The activity-bar selection after [target] is activated the way the View menu
 * and the stripe buttons do it: selecting the item that is already active
 * hides its tool window again.
 */
internal fun toggledActivityItem(
    current: ActivityBarItem?,
    target: ActivityBarItem,
): ActivityBarItem? = if (current == target) null else target

/** The layout change that hands the main area back to the editor. */
internal sealed interface EditorReveal {
    /** Selects [item] in the activity bar, which leaves the main area to the editor. */
    data class SelectActivityItem(
        val item: ActivityBarItem,
    ) : EditorReveal

    /** Keeps the Agent selected but docks it into the left tool window. */
    data object DockAgent : EditorReveal
}

/**
 * What must change for the editor to become visible after a file was opened or
 * navigated to, or null when the editor already has the main area.
 *
 * The Git perspective gives way to the Project tool window. The Agent
 * perspective is docked instead, so the conversation stays visible beside the
 * editor.
 */
internal fun editorRevealFor(
    selectedItem: ActivityBarItem?,
    agentDocked: Boolean,
): EditorReveal? =
    when {
        selectedItem == ActivityBarItem.VCS -> EditorReveal.SelectActivityItem(ActivityBarItem.PROJECT)
        selectedItem == ActivityBarItem.AGENT && !agentDocked -> EditorReveal.DockAgent
        else -> null
    }

/** A fresh workspace opens Project. An explicitly closed sidebar stays closed. */
internal fun PanelLayout.restoredSidebar(): ActivityBarItem? {
    val item = ActivityBarItem.entries.firstOrNull { it.name == sidebarItem }
    return when (item) {
        null, ActivityBarItem.SETTINGS, ActivityBarItem.BUILD, ActivityBarItem.TERMINAL -> {
            ActivityBarItem.PROJECT.takeIf { projectPanelVisible }
        }

        else -> {
            item
        }
    }
}

internal fun PanelLayout.withSidebar(item: ActivityBarItem?): PanelLayout =
    copy(sidebarItem = item?.name, projectPanelVisible = item == ActivityBarItem.PROJECT)

/** The activity bar keeps the same height when an output tab opens or closes. */
@Composable
internal fun ColumnScope.WorkspaceBody(
    panelOnly: Boolean,
    rail: @Composable RowScope.() -> Unit,
    main: @Composable RowScope.() -> Unit,
    output: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.weight(1f)) {
        if (!panelOnly) rail()
        Column(Modifier.weight(1f).fillMaxSize()) {
            if (!panelOnly) Row(Modifier.weight(1f), content = main)
            output()
        }
    }
}
