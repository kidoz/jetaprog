package su.kidoz.jetaprog.app.ui.agent

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.agent.AgentLayoutPreferences
import su.kidoz.jetaprog.app.ui.components.VerticalDragHandle
import su.kidoz.jetaprog.app.ui.components.workspaceResize
import su.kidoz.jetaprog.app.ui.theme.Dimensions

internal fun AgentTaskSidebarState.preferences(): AgentLayoutPreferences =
    AgentLayoutPreferences(pinned, taskWidth, inspectorWidth, page.name, filter.name, inbox)

internal fun AgentTaskSidebarState.restoreLayout(saved: AgentLayoutPreferences?) {
    if (saved == null || focusInbox || showTimeline) return
    pinned = saved.pinned
    taskWidth = saved.tasks.coerceIn(Dimensions.projectPanelWidth.toFloat(), Dimensions.popupCompletionWidth.toFloat())
    inspectorWidth =
        saved.inspector.coerceIn(Dimensions.toolWindowDefaultWidth.toFloat(), Dimensions.popupCompletionWidth.toFloat())
    page = InspectorPage.entries.find { it.name == saved.page } ?: InspectorPage.SESSION
    filter = ActivityFilter.entries.find { it.name == saved.filter } ?: ActivityFilter.ALL
    inbox = saved.inbox
}

private fun minimumWidth(inspector: Boolean): Dp =
    if (inspector) Dimensions.toolWindowDefaultWidth.dp else Dimensions.projectPanelWidth.dp

private fun maximumWidth(
    available: Dp,
    inspector: Boolean,
): Dp {
    val reserved = if (inspector) Dimensions.dialogMinWidth else Dimensions.agentInspectorBreakpoint
    return (available - (reserved + Dimensions.splitterHandleHitArea).dp)
        .coerceIn(minimumWidth(inspector), Dimensions.popupCompletionWidth.dp)
}

internal fun AgentTaskSidebarState.paneWidth(
    available: Dp,
    inspector: Boolean,
): Dp {
    val requested = if (inspector) inspectorWidth else taskWidth
    return requested.dp.coerceIn(minimumWidth(inspector), maximumWidth(available, inspector))
}

@Composable
internal fun AgentPaneHandle(
    layout: AgentTaskSidebarState,
    available: Dp,
    inspector: Boolean,
): Dp {
    val resize: (Dp) -> Unit = { delta ->
        val next = layout.paneWidth(available, inspector) + if (inspector) -delta else delta
        val width = next.coerceIn(minimumWidth(inspector), maximumWidth(available, inspector)).value
        if (inspector) layout.inspectorWidth = width else layout.taskWidth = width
    }
    val reset = {
        if (inspector) {
            layout.inspectorWidth = Dimensions.toolWindowDefaultWidth.toFloat()
        } else {
            layout.taskWidth = Dimensions.projectPanelWidth.toFloat()
        }
    }
    val name = if (inspector) "Resize agent inspector" else "Resize agent tasks"
    VerticalDragHandle(resize, Modifier.workspaceResize(true, resize, reset, name))
    return layout.paneWidth(available, inspector)
}
