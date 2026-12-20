package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.viewmodel.VcsReviewModel
import su.kidoz.jetaprog.app.viewmodel.VcsState
import su.kidoz.jetaprog.vcs.VcsBranch
import su.kidoz.jetaprog.vcs.VcsRefKind

@Composable
@Suppress("UNUSED_PARAMETER")
internal fun GitHistoryBranches(
    state: VcsState,
    viewModel: VcsReviewModel,
    prepare: suspend () -> Boolean,
    modifier: Modifier = Modifier,
) {
    val palette = LocalIntelliJColors.current
    var query by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf(false) }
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
        BranchRow(null, target == null) { viewModel.showHistory(null) }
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
                    BranchRow(branch, target?.fullRef == branch.fullRef) { viewModel.showHistory(branch) }
                }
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
) {
    val palette = LocalIntelliJColors.current
    val name =
        if (branch?.kind == VcsRefKind.HEAD) {
            "${branch.name} · ${branch.sha?.take(7)}"
        } else {
            branch?.name ?: "All branches"
        }
    val tip = branch?.sha?.let { "$name · $it" } ?: name
    ToolWindowTooltip(tip) {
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
}
