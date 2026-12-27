package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteGitCommitPanel(
    state: GitCommitState,
    draft: String,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val review = state.review
    if (review.comparison != null) {
        RevisionComparison("HEAD", "Index", review.comparison)
        return
    }
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val problem = draft.commitProblem()
    LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = space) {
        item {
            Text(state.status.label, color = colors.textPrimary, fontFamily = JetaProgFonts.codeFont)
            Text("Author · ${review.author}", color = colors.textSecondary)
            if (review.committer != review.author) Text("Committer · ${review.committer}", color = colors.textSecondary)
        }
        item {
            IntelliJTextField(
                draft,
                { dispatch(GitCommitIntent.Edit(it)) },
                label = "Commit message",
                placeholder = "Subject and optional description",
                singleLine = false,
                error = problem?.takeIf { draft.isNotEmpty() },
                inputModifier = Modifier.heightIn(max = Dimensions.agentIntroMinHeight.dp),
            )
        }
        item {
            Text(
                "Staged · ${review.files.size}",
                color = colors.textPrimary,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        items(review.files, key = { it.path }) { file ->
            GitChangeRow(GitEntry(file.path, file.code + "."), staged = true) {
                dispatch(GitCommitIntent.Diff(file.path))
            }
        }
    }
    HorizontalDivider(color = colors.border)
    Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Runs Git hooks on the host. No push.",
            Modifier.weight(1f),
            color = colors.textSecondary,
        )
        IntelliJButton(
            "Create commit",
            { dispatch(GitCommitIntent.Submit) },
            style = ButtonStyle.PRIMARY,
            enabled = problem == null,
        )
    }
}
