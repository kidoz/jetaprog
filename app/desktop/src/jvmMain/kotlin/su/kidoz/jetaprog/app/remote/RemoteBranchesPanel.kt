package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteBranchesPanel(
    state: BranchState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val committed = state.status.head != "(initial)"
    if (state.creating || state.selected != null) {
        ReviewBranch(state, dispatch)
        return
    }
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            state.status.label,
            Modifier.weight(1f),
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        IntelliJButton("Refresh", { dispatch(BranchIntent.Refresh) })
        IntelliJButton("New branch…", { dispatch(BranchIntent.New) }, style = ButtonStyle.PRIMARY, enabled = committed)
    }
    if (!committed) {
        Text("Make the first commit on the host to enable branch changes.", color = colors.textSecondary)
    }
    IntelliJTextField(
        state.filter,
        { dispatch(BranchIntent.Filter(it)) },
        placeholder = "Filter by branch or upstream",
        inputModifier = Modifier.semantics { contentDescription = "Filter branches" },
    )
    val rows =
        remember(state.list, state.filter) {
            val term = state.filter.trim()
            state.list.refs
                .filter {
                    it.name.contains(term, ignoreCase = true) || it.upstream.contains(term, ignoreCase = true)
                }.sortedBy { it.ref != state.list.current }
        }
    HorizontalDivider(color = colors.border)
    if (rows.isEmpty()) {
        Text(if (state.filter.isBlank()) "No branches yet." else "No matching branches.", color = colors.textSecondary)
    } else {
        key(state.filter, state.list.current) {
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
                items(rows, key = { it.ref }) { branch ->
                    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
                        val current = branch.ref == state.list.current
                        Column(Modifier.weight(1f)) {
                            Text(
                                branch.name,
                                color = if (current) colors.accent else colors.textPrimary,
                                fontFamily = JetaProgFonts.codeFont,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${branch.oid.take(8)} · ${branch.description}",
                                color = colors.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!current && committed && state.list.current.isNotEmpty()) {
                            IntelliJButton(
                                "Compare…",
                                { dispatch(IntegrationIntent.Compare(branch.ref)) },
                                Modifier.semantics { contentDescription = "Compare ${branch.name}" },
                            )
                        }
                        when {
                            current -> {
                                Text("Current", color = colors.success)
                            }

                            branch.busy -> {
                                Text("In use", color = colors.textSecondary)
                            }

                            else -> {
                                val verb = if (branch.remote) "Track" else "Switch"
                                IntelliJButton(
                                    "$verb…",
                                    { dispatch(BranchIntent.Choose(branch.ref)) },
                                    Modifier.semantics { contentDescription = "$verb ${branch.name}" },
                                    enabled = committed,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    HorizontalDivider(color = colors.border)
    Text("Tracking uses the host’s last fetch. Refresh reads the host only.", color = colors.textSecondary)
}

@Composable
private fun ReviewBranch(
    state: BranchState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val selected = state.selected
    if (state.creating) {
        val source = if (selected == null) state.status.label else "${selected.name} · ${selected.oid.take(8)}"
        Text("From $source", color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
        IntelliJTextField(
            state.name,
            { dispatch(BranchIntent.Name(it)) },
            label = "Local branch name",
            placeholder = "feature/cart",
            error = state.problem?.takeIf { state.name.isNotEmpty() },
        )
        if (selected != null) {
            Text("The new branch will track ${selected.name}.", color = colors.textSecondary)
        }
        Text("Creates a branch on the host. The current checkout stays open.", color = colors.textSecondary)
        IntelliJButton(
            "Create branch",
            { dispatch(BranchIntent.Confirm) },
            style = ButtonStyle.PRIMARY,
            enabled = state.problem == null,
        )
    } else {
        val branch = checkNotNull(selected)
        Text("From ${state.status.label}", color = colors.textSecondary, fontFamily = JetaProgFonts.codeFont)
        Text(
            "To ${branch.name} · ${branch.oid.take(8)}",
            color = colors.textPrimary,
            fontFamily = JetaProgFonts.codeFont,
        )
        Text(branch.description, color = colors.textSecondary)
        HorizontalDivider(color = colors.border)
        Text(
            "Switching updates files on the host and clears download selections. Your local copy stays unchanged.",
            color = colors.textPrimary,
        )
        Text("Staged, modified or untracked files will block the switch.", color = colors.warning)
        IntelliJButton("Switch on host", { dispatch(BranchIntent.Confirm) }, style = ButtonStyle.PRIMARY)
    }
}
