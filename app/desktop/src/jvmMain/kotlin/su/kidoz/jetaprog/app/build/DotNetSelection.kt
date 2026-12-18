package su.kidoz.jetaprog.app.build

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.build.dotnet.DotNetWorkspace
import java.io.File

@Composable
internal fun DotNetSelection(
    root: String,
    session: DotNetSession,
) {
    val workspace by session.state.collectAsState()
    DotNetSelection(root, workspace, session::dispatch)
}

@Composable
internal fun DotNetSelection(
    root: String,
    workspace: DotNetWorkspace,
    dispatch: (DotNetIntent) -> Unit,
) {
    if (workspace.entries.isEmpty()) return
    val colors = LocalIntelliJColors.current
    val targets = workspace.targets.filter { it.runnable }

    fun relative(path: String) = File(path).relativeToOrSelf(File(root)).path
    Column(
        modifier = Modifier.fillMaxWidth().padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IntelliJDropdown<String?>(
                selectedItem = workspace.entry,
                items = workspace.entries,
                onItemSelected = { if (it != null) dispatch(DotNetIntent.Open(it)) },
                itemToString = { it?.let(::relative) ?: "Select solution or project" },
                accessibleLabel = ".NET solution or project",
                modifier = Modifier.weight(1f),
                enabled = !workspace.loading,
            )
            if (targets.isNotEmpty()) {
                IntelliJDropdown(
                    selectedItem = workspace.startup,
                    items = targets,
                    onItemSelected = { if (it != null) dispatch(DotNetIntent.Startup(it)) },
                    itemToString = {
                        if (it == null) {
                            "Select startup project and framework"
                        } else {
                            listOfNotNull(relative(it.path), it.framework).joinToString(" · ")
                        }
                    },
                    accessibleLabel = "Startup project and framework",
                    modifier = Modifier.weight(1f),
                    enabled = !workspace.loading,
                )
            }
            IntelliJButton(
                text = if (workspace.loading) "Syncing…" else "Sync .NET",
                enabled = workspace.entry != null && !workspace.loading,
                onClick = { dispatch(DotNetIntent.Sync) },
            )
        }
        val target = workspace.startup ?: workspace.targets.singleOrNull()
        val status =
            listOfNotNull(
                if (!workspace.evaluated) "Estimated · Sync to load MSBuild and Roslyn" else "MSBuild",
                target?.sdkVersion?.let { "SDK $it" },
                target?.language?.let { "C# $it" },
                if (workspace.evaluated && targets.isEmpty()) "No runnable projects" else null,
            ).joinToString(" · ")
        Text(
            text = workspace.problem?.let { "Sync failed · $it" } ?: status,
            style = MaterialTheme.typography.bodySmall,
            color = if (workspace.problem != null) colors.error else colors.textSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
