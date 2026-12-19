package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.CommandPopup
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.distinctTabNames
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

/** A separate focus target keeps navigation independent of the row's enable/disable control. */
@Composable
internal fun BreakpointLink(
    label: String,
    targets: List<BreakpointView>,
    open: (SourceLocation) -> Unit,
) {
    val single = targets.singleOrNull()
    var expanded by remember(targets.map { it.location }) { mutableStateOf(false) }
    var height by remember { mutableStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        Text(
            text = label,
            color = LocalIntelliJColors.current.textLink,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .focusOutline()
                    .clickable(
                        role = Role.Button,
                        onClickLabel = if (single == null) "Choose dependent breakpoint" else "Go to ${single.id}",
                    ) {
                        if (single == null) expanded = true else open(single.location)
                    }.padding(vertical = Spacing.xxs.dp),
        )
        if (expanded) {
            DependentBreakpointMenu(targets, IntOffset(0, height), open) { expanded = false }
        }
    }
}

/** Resolve labels from the current source lines, including same-named files in separate directories. */
@Composable
internal fun DependentBreakpointMenu(
    targets: List<BreakpointView>,
    offset: IntOffset,
    open: (SourceLocation) -> Unit,
    dismiss: () -> Unit,
) {
    val labels = distinctTabNames(targets.map { it.id })
    CommandPopup(
        offset = offset,
        entries = targets.mapIndexed { index, bp -> IdeContextMenuItem(labels[index], { open(bp.location) }) },
        initialIndex = 0,
        onDismiss = dismiss,
    )
}
