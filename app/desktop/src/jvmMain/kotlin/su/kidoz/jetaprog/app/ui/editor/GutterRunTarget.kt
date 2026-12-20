package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.opensContextMenu
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.build.dotnet.TestOutcome

/** A launch choice for a source line. Multiple choices share one icon and always open a chooser. */
public class GutterRunTarget internal constructor(
    internal val label: String,
    internal val runLabel: String,
    internal val debugLabel: String?,
    internal val outcome: TestOutcome? = null,
    internal val menuFirst: Boolean = false,
    internal val launch: (debug: Boolean) -> Unit,
)

@Composable
internal fun RunMarker(choices: List<GutterRunTarget>) {
    if (choices.isEmpty()) return
    val target = choices.singleOrNull()
    val colors = LocalIntelliJColors.current
    val context = remember(choices.map { it.label }) { ContextMenuState() }
    val menu = { context.status = ContextMenuState.Status.Open(Rect(Offset.Zero, 0f)) }
    val (icon, tint) =
        when (target?.outcome) {
            TestOutcome.PASSED -> Icons.Default.CheckCircle to colors.success
            TestOutcome.FAILED -> Icons.Default.Error to colors.error
            TestOutcome.SKIPPED -> Icons.Default.SkipNext to colors.textSecondary
            null -> Icons.Default.PlayArrow to colors.success
        }
    val title =
        when {
            target == null -> "Choose run target"
            target.menuFirst -> "Run or debug ${target.label}"
            else -> "${target.runLabel} ${target.label}" + (target.outcome?.let { " (${it.name.lowercase()})" } ?: "")
        }
    ContextMenuArea(
        state = context,
        items = {
            buildList {
                for (choice in choices) {
                    val suffix = if (target == null) " ${choice.label}" else ""
                    add(IdeContextMenuItem(choice.runLabel + suffix, { choice.launch(false) }))
                    choice.debugLabel?.let { add(IdeContextMenuItem(it + suffix, { choice.launch(true) })) }
                }
            }
        },
    ) {
        ToolWindowTooltip(title, beside = true, enabled = context.status is ContextMenuState.Status.Closed) {
            Icon(
                icon,
                contentDescription = title,
                tint = tint,
                modifier =
                    Modifier
                        .size(Dimensions.iconMd.dp)
                        .onPreviewKeyEvent { event ->
                            if (!event.opensContextMenu()) return@onPreviewKeyEvent false
                            menu()
                            true
                        }.clickable(role = Role.Button) {
                            if (target == null || target.menuFirst) menu() else target.launch(false)
                        },
            )
        }
    }
}
