package su.kidoz.jetaprog.app.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.RepositorySetupIntent
import su.kidoz.jetaprog.app.viewmodel.RepositorySetupState
import su.kidoz.jetaprog.vcs.VcsSystem

@Composable
internal fun RepositorySetupDialog(
    state: RepositorySetupState,
    dispatch: (RepositorySetupIntent) -> Unit,
    onBrowse: (String) -> Unit,
) {
    val directory = state.directory ?: return
    val palette = LocalIntelliJColors.current
    val dismiss = { if (!state.busy) dispatch(RepositorySetupIntent.Cancel) }
    IntelliJDialog(dismiss, maxWidth = Dimensions.dialogNewProjectWidth.dp) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.lg.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text("Initialize Repository", style = MaterialTheme.typography.titleMedium, color = palette.textPrimary)
            IntelliJDropdown(
                selectedItem = state.system,
                items = VcsSystem.entries,
                onItemSelected = { dispatch(RepositorySetupIntent.System(it)) },
                modifier = Modifier.fillMaxWidth(),
                label = "Version control system",
                itemToString = { it.label },
                enabled = !state.busy,
            )
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                Text("Directory", style = MaterialTheme.typography.bodyMedium, color = palette.textSecondary)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Text(
                        directory,
                        modifier = Modifier.weight(1f).background(palette.background).padding(Spacing.sm.dp),
                        fontFamily = JetaProgFonts.codeFont,
                        color = palette.textPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    IntelliJButton("Browse…", { onBrowse(directory) }, enabled = !state.busy)
                }
            }
            val hint =
                when (state.system) {
                    VcsSystem.GIT -> "Creates .git here. Existing files stay unstaged and no commit is made."
                    VcsSystem.MERCURIAL -> "Creates .hg here. Files stay untracked. Review only after setup."
                }
            val problem = state.directoryError ?: state.error
            Text(
                problem ?: hint,
                color = if (problem == null) palette.textSecondary else palette.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End)) {
                IntelliJButton("Cancel", dismiss, enabled = !state.busy)
                IntelliJButton(
                    if (state.busy) "Initializing…" else "Initialize ${state.system.label}",
                    { dispatch(RepositorySetupIntent.Initialize) },
                    style = ButtonStyle.PRIMARY,
                    enabled = !state.busy && state.directoryError == null,
                )
            }
        }
    }
}
