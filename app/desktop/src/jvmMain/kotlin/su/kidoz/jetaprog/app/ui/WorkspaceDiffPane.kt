package su.kidoz.jetaprog.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import su.kidoz.jetaprog.app.WorkspaceRecovery
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.panels.DiffEditor
import su.kidoz.jetaprog.app.ui.panels.VcsMainArea
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.VcsWorkspaceState
import su.kidoz.jetaprog.vcs.VcsChange

@Composable
internal fun WorkspaceDiffPane(
    recovery: MutableStateFlow<WorkspaceRecovery>,
    workspace: VcsWorkspaceState,
    editor: DiffEditor?,
    openFile: (String) -> Unit,
) {
    val state by workspace.model.state.collectAsState()
    val changes = state.unstaged + state.staged
    val change = state.selected
    val root = workspace.root.label
    LaunchedEffect(workspace.model, changes, change, state.selectedCommitFile) {
        if (state.selectedCommitFile != null) return@LaunchedEffect
        if (change != null) {
            recovery.update { it.copy(diffRoot = root, diffPath = change.path, diffStaged = change.staged) }
        } else {
            val saved = recovery.value
            val previous =
                changes.find {
                    root == saved.diffRoot && it.path == saved.diffPath && it.staged == saved.diffStaged
                }
            (previous ?: changes.firstOrNull())?.let(workspace.model::select)
        }
    }
    Column(Modifier.fillMaxSize()) {
        if (changes.isNotEmpty()) {
            IntelliJDropdown<VcsChange?>(
                change,
                changes,
                { it?.let(workspace.model::select) },
                Modifier.fillMaxWidth().padding(Spacing.xs.dp),
                itemToString = {
                    when {
                        it == null -> "Choose a change"
                        it.staged -> "Staged · ${it.path}"
                        else -> it.path
                    }
                },
                accessibleLabel = "Compare file",
            )
        }
        if (change != null || state.selectedCommitFile != null) {
            VcsMainArea(workspace.model, Modifier.weight(1f), openFile, rootLabel = root, diffEditor = editor)
        } else {
            Text(
                state.error ?: "No changes to review",
                color = LocalIntelliJColors.current.textSecondary,
                modifier = Modifier.padding(Spacing.md.dp),
            )
        }
    }
}
