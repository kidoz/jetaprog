package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.IntOffset
import su.kidoz.jetaprog.app.ui.components.IdeContextMenu
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem

/** An entry in the project tree context menu. */
public data class ProjectTreeMenuItem(
    /** Label shown to the user. */
    val label: String,
    /** Invoked when the entry is chosen. */
    val onClick: () -> Unit,
    /** Renders the entry in the error color, for destructive actions. */
    val isDestructive: Boolean = false,
    /** Draws a horizontal separator above this entry. */
    val startsGroup: Boolean = false,
    /** Effective keyboard shortcut, when assigned. */
    val shortcut: String? = null,
)

/**
 * Context menu for a project tree row, anchored at the click position.
 *
 * The tree's entries on the IDE's shared context menu ([IdeContextMenu]), so it
 * looks and behaves like every other one: the destructive entries form their own
 * group below a separator, and the arrow keys, Enter and Escape work.
 */
@Composable
public fun ProjectTreeContextMenu(
    offset: IntOffset,
    items: List<ProjectTreeMenuItem>,
    onDismiss: () -> Unit,
) {
    IdeContextMenu(
        offset = offset,
        entries =
            items.mapIndexed { index, item ->
                IdeContextMenuItem(
                    label = item.label,
                    onClick = item.onClick,
                    shortcut = item.shortcut,
                    isDestructive = item.isDestructive,
                    startsGroup = index > 0 && (item.startsGroup || item.isDestructive),
                )
            },
        onDismiss = onDismiss,
    )
}
