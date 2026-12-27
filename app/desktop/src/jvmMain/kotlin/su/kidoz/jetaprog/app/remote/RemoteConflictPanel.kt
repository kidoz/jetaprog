package su.kidoz.jetaprog.app.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.panels.ConflictPane
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun ColumnScope.RemoteConflictPanel(
    state: ConflictState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val file = state.file
    Text(
        file.path,
        color = colors.textPrimary,
        fontFamily = JetaProgFonts.codeFont,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    when (state.overlay) {
        ConflictOverlay.VERSIONS -> {
            if (file.base == null) Text("Both sides added this file. No common base.", color = colors.textSecondary)
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = space) {
                val pane = Modifier.weight(1f).fillMaxHeight()
                ConflictPane(file.currentLabel, file.ours, pane)
                if (file.base != null) ConflictPane("Base", file.base, pane)
                ConflictPane(file.incomingLabel, file.theirs, pane)
            }
        }

        ConflictOverlay.DISCARD -> {
            ConfirmAction("Discard this resolution?", "Discard edits", { dispatch(ExplorerIntent.Back) }) {
                dispatch(ConflictIntent.Discard)
            }
        }

        ConflictOverlay.CONFIRM -> {
            ConflictPane("Result", state.text, Modifier.fillMaxWidth().weight(1f))
            val warning =
                if (state.text.isEmpty()) {
                    "This empties the file and stages it on the host."
                } else {
                    "Replace the working file and stage only this resolution on the host."
                }
            Text(warning, color = colors.warning)
            IntelliJButton("Save and stage", { dispatch(ConflictIntent.Stage) }, style = ButtonStyle.PRIMARY)
        }

        null -> {
            if (state.interrupted) {
                Text("Copy your draft before leaving this view.", color = colors.warning)
                ConflictPane("Draft", state.text, Modifier.fillMaxWidth().weight(1f))
            } else {
                ConflictWorkspace(state, dispatch)
            }
        }
    }
}

@Composable
private fun ColumnScope.ConflictWorkspace(
    state: ConflictState,
    dispatch: (ExplorerIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val space = Arrangement.spacedBy(Spacing.sm.dp)
    val block = state.block
    val manual = state.editing || block == null
    FlowRow(horizontalArrangement = space, verticalArrangement = space) {
        IntelliJButton("Compare versions", { dispatch(ConflictIntent.Compare) })
        if (block != null) {
            IntelliJButton(if (manual) "Show conflicts" else "Edit result", { dispatch(ConflictIntent.ToggleEditor) })
        }
        if (state.previous != null) IntelliJButton("Undo choice", { dispatch(ConflictIntent.Undo) })
    }
    if (!manual) {
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text("Conflict ${state.index + 1} of ${state.blocks.size}", Modifier.weight(1f), color = colors.warning)
            if (state.blocks.size > 1) {
                IntelliJButton(
                    "Previous",
                    { dispatch(ConflictIntent.Select(state.index - 1)) },
                    enabled = state.index > 0,
                )
                IntelliJButton(
                    "Next",
                    { dispatch(ConflictIntent.Select(state.index + 1)) },
                    enabled = state.index < state.blocks.lastIndex,
                )
            }
        }
        key(block.range, block.left, block.right) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = space) {
                val pane = Modifier.weight(1f).fillMaxHeight()
                ConflictPane(state.file.currentLabel, block.left, pane)
                ConflictPane(state.file.incomingLabel, block.right, pane)
            }
        }
        HorizontalDivider(color = colors.border)
        FlowRow(horizontalArrangement = space, verticalArrangement = space) {
            IntelliJButton("Take left", { dispatch(ConflictIntent.Take(ConflictChoice.OURS)) })
            IntelliJButton("Take right", { dispatch(ConflictIntent.Take(ConflictChoice.THEIRS)) })
            IntelliJButton("Take both", { dispatch(ConflictIntent.Take(ConflictChoice.BOTH)) })
        }
    } else {
        ConflictPane("Result", state.text, Modifier.fillMaxWidth().weight(1f), highlight = block?.range) {
            dispatch(ConflictIntent.Edit(it))
        }
        val problem = state.problem
        Row(horizontalArrangement = space, verticalAlignment = Alignment.CenterVertically) {
            Text(
                problem ?: "Ready to stage.",
                Modifier.weight(1f),
                color = if (problem == null) colors.success else colors.warning,
            )
            IntelliJButton(
                "Review resolution…",
                { dispatch(ConflictIntent.Review) },
                style = ButtonStyle.PRIMARY,
                enabled = problem == null,
            )
        }
    }
}
