package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsRoot
import su.kidoz.jetaprog.app.viewmodel.VcsWorkspaceState
import su.kidoz.jetaprog.vcs.VcsChangeType

/** One root drives the sidebar, editor preview and history, even when opened independently. */
@Composable
internal fun RepositoryPicker(
    workspace: VcsWorkspaceState,
    onSelectRoot: (VcsRoot) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by workspace.model.state.collectAsState()
    IntelliJDropdown(
        workspace.root,
        workspace.roots,
        onSelectRoot,
        modifier = modifier,
        itemToString = { "${it.system.label} · ${java.io.File(it.path).name}  (${it.path})" },
        accessibleLabel = "Repository root",
        enabled = !state.isBusy,
    )
}

@Composable
internal fun VcsChangesPanel(
    workspace: VcsWorkspaceState,
    onSelectRoot: (VcsRoot) -> Unit,
    modifier: Modifier,
    onShowHistory: (() -> Unit)?,
    onPreview: () -> Unit,
    onSaveOpenDocuments: suspend () -> Boolean,
    onOpenFile: (String) -> Unit,
    onGitignoreUpdated: () -> Unit,
    onInitialize: (() -> Unit)? = null,
) {
    val model = workspace.model
    Column(modifier.fillMaxSize()) {
        if (workspace.roots.size > 1) {
            RepositoryPicker(workspace, onSelectRoot, Modifier.fillMaxWidth())
        }
        key(workspace.root) {
            if (model is GitViewModel) {
                GitPanel(
                    model,
                    Modifier.weight(1f),
                    onSaveOpenDocuments,
                    onOpenFile,
                    onGitignoreUpdated,
                    onPreview,
                    onShowHistory,
                    onInitialize = onInitialize,
                )
            } else {
                WorkingCopyChanges(model, onPreview, onShowHistory, onOpenFile)
            }
        }
    }
}

@Composable
private fun WorkingCopyChanges(
    model: VcsReviewModel,
    onPreview: () -> Unit,
    onShowHistory: (() -> Unit)?,
    onOpenFile: (String) -> Unit,
) {
    val state by model.state.collectAsState()
    val palette = LocalIntelliJColors.current
    Column(Modifier.fillMaxSize().background(palette.toolWindowBackground)) {
        Row(Modifier.fillMaxWidth().padding(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
            val label = listOfNotNull(state.system.label, state.branch).joinToString(" · ")
            Text(label, color = palette.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
            onShowHistory?.let { ToolWindowButton(Icons.Default.History, it, "Show history") }
            ToolWindowButton(Icons.Default.Refresh, model::refresh, "Refresh changes", enabled = !state.isBusy)
        }
        state.error?.let {
            Text(
                it,
                color = palette.error,
                fontSize = 12.sp,
                modifier = Modifier.padding(Spacing.sm.dp),
            )
        }
        val text = if (state.isBusy) "Refreshing…" else "${state.unstaged.size} working changes"
        Text(text, color = palette.textMuted, fontSize = 12.sp, modifier = Modifier.padding(Spacing.sm.dp))
        LazyColumn(Modifier.fillMaxSize()) {
            items(state.unstaged, key = { it.path }) { change ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(Dimensions.gitChangeRowHeight.dp)
                        .background(
                            if (state.selected ==
                                change
                            ) {
                                palette.treeSelectionBackground
                            } else {
                                Color.Transparent
                            },
                        ).clickable {
                            if (change.type == VcsChangeType.UNTRACKED) {
                                onOpenFile(change.path)
                            } else {
                                model.select(change)
                                onPreview()
                            }
                        }.padding(horizontal = Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Text(change.type.statusLabel(), color = change.type.statusColor(), fontSize = 12.sp)
                    Text(
                        change.path,
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
