package su.kidoz.jetaprog.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.dialogs.DialogContainer
import su.kidoz.jetaprog.app.ui.dialogs.DialogOverlay
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.welcome.RecentProject

@Composable
internal fun ManageRecentProjects(
    projects: List<RecentProject>,
    actions: RecentProjectActions,
    close: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    DialogOverlay(isVisible = true, onDismiss = close) {
        DialogContainer(Modifier.width(Dimensions.dialogNewProjectWidth.dp)) {
            Text("Manage Recent Projects", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                "Removing a project from this list keeps its files on disk.",
                color = colors.textSecondary,
                fontSize = 12.sp,
                modifier = Modifier.padding(top = Spacing.xs.dp, bottom = Spacing.md.dp),
            )
            HorizontalDivider(color = colors.border)
            if (projects.isEmpty()) {
                Text("No other recent projects", color = colors.textPrimary, fontSize = 13.sp)
            }
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = Dimensions.popupListMaxHeight.dp)) {
                items(projects, key = { it.path }) { project ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        ProjectLabel(project, Modifier.weight(1f))
                        val label = if (project.pinned) "Unpin" else "Pin"
                        IntelliJButton(
                            label,
                            { actions.pin(project.path, !project.pinned) },
                            Modifier.width((Spacing.xl * 3).dp).semantics {
                                contentDescription =
                                    "$label ${project.path}"
                            },
                        )
                        IntelliJButton(
                            "Remove",
                            { actions.remove(project.path) },
                            Modifier.semantics { contentDescription = "Remove ${project.path}" },
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.border)
            Row(Modifier.fillMaxWidth().padding(top = Spacing.md.dp), horizontalArrangement = Arrangement.End) {
                IntelliJButton("Done", close, style = ButtonStyle.PRIMARY)
            }
        }
    }
}
