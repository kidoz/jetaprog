package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntOffset
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem

internal enum class TreeMenu { ACTIONS, PROPERTIES, TRIGGER }

@Composable
internal fun BreakpointTreeMenu(
    page: TreeMenu,
    bp: BreakpointView,
    markers: List<BreakpointView>,
    anchor: IntOffset,
    dispatch: (DebugIntent) -> Unit,
    show: (TreeMenu?) -> Unit,
) {
    val dismiss = { show(null) }
    if (page == TreeMenu.PROPERTIES) {
        if (bp.logMessage != null) {
            LogpointEditor(bp, bp.line, anchor.y, dismiss) {
                dispatch(DebugIntent.SetLogpoint(bp.file, bp.line, it))
                dismiss()
            }
        } else {
            BreakpointProperties(
                file = bp.file,
                line = bp.line,
                current = bp,
                markers = markers,
                groups = markers.mapNotNull { it.group }.distinct().sorted(),
                top = anchor.y,
                dispatch = dispatch,
                dismiss = dismiss,
            )
        }
        return
    }

    val logpoint = bp.logMessage != null
    val options = remember(bp, markers) { if (logpoint) emptyList() else bp.triggerOptions(markers) }
    if (page == TreeMenu.TRIGGER) {
        TriggerMenu(bp, options, anchor, dispatch, dismiss)
        return
    }

    val action = if (bp.enabled) "Disable" else "Enable"
    val kind = if (logpoint) "Logpoint" else "Breakpoint"
    CommandPopup(
        offset = anchor,
        entries =
            buildList {
                val edit = if (logpoint) "Edit Logpoint…" else "Breakpoint Properties…"
                add(IdeContextMenuItem(edit, { show(TreeMenu.PROPERTIES) }))
                add(
                    IdeContextMenuItem("$action $kind", {
                        dispatch(DebugIntent.SetBreakpointEnabled(bp.id, !bp.enabled))
                    }),
                )
                if (!logpoint && (bp.dependsOn != null || options.isNotEmpty())) {
                    val label = if (bp.dependsOn == null) "Set Trigger…" else "Change Trigger…"
                    add(IdeContextMenuItem(label, { show(TreeMenu.TRIGGER) }, startsGroup = true))
                }
            },
        initialIndex = 0,
        onDismiss = dismiss,
    )
}

@Composable
private fun TriggerMenu(
    bp: BreakpointView,
    options: List<BreakpointView>,
    anchor: IntOffset,
    dispatch: (DebugIntent) -> Unit,
    dismiss: () -> Unit,
) {
    val labels = remember(options) { options.triggerLabels() }
    val choices = listOf(null) + options
    // A missing trigger is unresolved, so choosing Immediately must still clear its saved key.
    val selected = if (bp.dependsOn == null) 0 else choices.indexOfFirst { it?.triggerKey == bp.dependsOn }
    CommandPopup(
        offset = anchor,
        entries =
            choices.mapIndexed { index, target ->
                val label = if (target == null) "Immediately" else labels.getValue(target.id)
                IdeContextMenuItem(label, {
                    if (index != selected) {
                        dispatch(
                            DebugIntent.SetBreakpointProperties(
                                file = bp.file,
                                line = bp.line,
                                enabled = bp.enabled,
                                temporary = bp.temporary,
                                condition = bp.condition,
                                hitCount = bp.hitCount,
                                create = false,
                                group = bp.group,
                                triggerId = target?.id,
                            ),
                        )
                    }
                })
            },
        initialIndex = selected.coerceAtLeast(0),
        checkedIndex = selected,
        onDismiss = dismiss,
    )
}
