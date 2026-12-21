package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.GitViewModel
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.GitIntegration
import su.kidoz.jetaprog.vcs.VcsBranch
import su.kidoz.jetaprog.vcs.VcsChangeType
import su.kidoz.jetaprog.vcs.VcsRefKind

@Composable
internal fun GitHistoryBranches(
    state: VcsState,
    viewModel: VcsReviewModel,
    prepare: suspend () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalIntelliJColors.current
    var query by rememberSaveable { mutableStateOf("") }
    var regex by rememberSaveable { mutableStateOf(false) }
    val branches =
        remember(state.branches, state.remoteBranches) {
            (state.branches + state.remoteBranches).sortedWith(
                compareBy<VcsBranch> { it.isRemote }.thenByDescending { it.isCurrent }.thenBy { it.name },
            )
        }
    val matches = historyMatches(branches, query, regex, VcsBranch::fields)
    val target = state.historyBranch
    Column(modifier.background(palette.toolWindowBackground)) {
        Row(
            Modifier.fillMaxWidth().height(Dimensions.gitLogTabStripHeight.dp).padding(horizontal = Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            LogSearchField(query, { query = it }, "Branch or hash", Modifier.weight(1f))
            SearchOptionToggle(".*", "Branch regular expression", regex) { regex = !regex }
        }
        BranchRow(null, target == null, onClick = { viewModel.showHistory(null) })
        LazyColumn(Modifier.weight(1f)) {
            if (matches.items.isEmpty()) {
                item {
                    Text(
                        matches.error ?: "No matching branches",
                        color = palette.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(Spacing.sm.dp),
                    )
                }
            }
            for ((group, refs) in matches.items.groupBy { it.groupLabel() }) {
                item {
                    Text(
                        group,
                        color = palette.textMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                    )
                }
                items(refs, key = { it.fullRef }) { branch ->
                    BranchRow(branch, target?.fullRef == branch.fullRef, onClick = { viewModel.showHistory(branch) }) {
                        if (viewModel is GitViewModel && !branch.isRemote && !branch.isCurrent) {
                            DeleteBranchAction(branch, state, viewModel)
                        }
                    }
                }
            }
        }
        if (viewModel is GitViewModel && target != null && !target.isCurrent &&
            state.branch != null && state.integration == null
        ) {
            IntegrationActions(
                state.branch,
                target,
                !state.isBusy,
                state.repositoryPath,
                onPlan = { viewModel.previewRebase(state.branch, target) },
            ) { operation ->
                viewModel.integrate(operation, state.branch, target, prepare)
            }
        }
    }
}

private fun VcsBranch.groupLabel(): String =
    when (kind) {
        VcsRefKind.BRANCH -> if (isRemote) "Remote" else "Local"
        VcsRefKind.HEAD -> "Branch heads"
        VcsRefKind.BOOKMARK -> "Bookmarks"
    }

@Composable
private fun BranchRow(
    branch: VcsBranch?,
    active: Boolean,
    onClick: () -> Unit,
    action: @Composable () -> Unit = {},
) {
    val palette = LocalIntelliJColors.current
    val name =
        if (branch?.kind == VcsRefKind.HEAD) {
            "${branch.name} · ${branch.sha?.take(7)}"
        } else {
            branch?.name ?: "All branches"
        }
    val tip = branch?.sha?.let { "$name · $it" } ?: name
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dimensions.gitChangeRowHeight.dp)
            .background(if (active) palette.treeSelectionBackground else Color.Transparent)
            .semantics { selected = active }
            .clickable(onClick = onClick)
            .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        val current = branch?.isCurrent == true
        Icon(
            if (current) Icons.Default.Check else Icons.Default.AccountTree,
            if (current) "Current branch" else null,
            tint = if (current) palette.success else palette.textMuted,
            modifier = Modifier.size(Dimensions.iconSm.dp),
        )
        Box(Modifier.weight(1f)) {
            ToolWindowTooltip(tip) {
                Text(
                    name,
                    color = palette.textPrimary,
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        action()
    }
}

@Composable
private fun DeleteBranchAction(
    branch: VcsBranch,
    state: VcsState,
    viewModel: GitViewModel,
) {
    val enabled = !state.isBusy && state.integration == null
    var confirming by remember(viewModel, state.repositoryPath, branch, enabled) { mutableStateOf(false) }
    ToolWindowButton(
        icon = Icons.Default.Delete,
        onClick = { confirming = true },
        contentDescription = "Delete branch ${branch.name}",
        enabled = enabled,
        tint = LocalIntelliJColors.current.textMuted,
    )
    if (confirming) {
        ConfirmationDialog(
            title = "Delete branch?",
            message =
                "Delete local branch \"${branch.name}\"? " +
                    "Git refuses to delete branches that are not fully merged.\n\n${state.repositoryPath}",
            confirmLabel = "Delete",
            onConfirm = {
                confirming = false
                viewModel.deleteBranch(branch.name)
            },
            onDismiss = { confirming = false },
        )
    }
}

@Composable
private fun IntegrationActions(
    current: String,
    target: VcsBranch,
    enabled: Boolean,
    root: String,
    onPlan: () -> Unit,
    onConfirm: (GitIntegration) -> Unit,
) {
    var pending by remember(current, target) { mutableStateOf<GitIntegration?>(null) }
    Row(Modifier.fillMaxWidth().padding(Spacing.xs.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        IntelliJButton("Merge…", { pending = GitIntegration.MERGE }, Modifier.weight(1f), enabled = enabled)
        IntelliJButton("Rebase…", { pending = GitIntegration.REBASE }, Modifier.weight(1f), enabled = enabled)
    }
    IntelliJButton("Interactive rebase…", onPlan, Modifier.fillMaxWidth().padding(Spacing.xs.dp), enabled = enabled)
    pending?.let { operation ->
        val rebase = operation == GitIntegration.REBASE
        val label = if (rebase) "Rebase" else "Merge"
        val message =
            if (rebase) {
                "Replay commits from $current onto ${target.name}? This rewrites the history of $current. " +
                    "Avoid rebasing commits others depend on."
            } else {
                "Merge ${target.name} into the checked out branch $current?"
            }
        ConfirmationDialog(
            title = "$label branches",
            message = "$message\n\n$root",
            confirmLabel = label,
            destructive = rebase,
            onConfirm = {
                pending = null
                onConfirm(operation)
            },
            onDismiss = { pending = null },
        )
    }
}

@Composable
internal fun IntegrationRecovery(
    state: VcsState,
    viewModel: GitViewModel,
    prepare: suspend () -> Boolean,
) {
    val operation = state.integration ?: return
    val name = operation.name.lowercase()
    val conflicts = state.unstaged.filter { it.type == VcsChangeType.CONFLICTED }
    val current = conflicts.find { it == state.selected } ?: conflicts.firstOrNull()
    val conflicted = current != null
    var confirmAbort by remember(operation) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
        Text(
            if (conflicted) {
                "Resolve and stage conflicts to continue $name."
            } else {
                "Review staged changes to continue $name."
            },
            color = LocalIntelliJColors.current.textPrimary,
            fontSize = 12.sp,
        )
        if (current != null) {
            IntelliJButton(
                "Resolve ${current.fileName()}…",
                { viewModel.openConflict(current.path, prepare) },
                Modifier.fillMaxWidth(),
                enabled = !state.isBusy,
            )
        }
        IntelliJButton(
            "Continue $name",
            { viewModel.finishIntegration(operation, abort = false) },
            Modifier.fillMaxWidth(),
            enabled = !state.isBusy && !conflicted,
        )
        IntelliJButton("Abort $name…", { confirmAbort = true }, Modifier.fillMaxWidth(), enabled = !state.isBusy)
    }
    if (confirmAbort) {
        ConfirmationDialog(
            title = "Abort $name?",
            message = "Abort $name? Conflict resolutions may be lost.\n\n${state.repositoryPath}",
            confirmLabel = "Abort $name",
            onConfirm = {
                confirmAbort = false
                viewModel.finishIntegration(operation, abort = true)
            },
            onDismiss = { confirmAbort = false },
        )
    }
}
