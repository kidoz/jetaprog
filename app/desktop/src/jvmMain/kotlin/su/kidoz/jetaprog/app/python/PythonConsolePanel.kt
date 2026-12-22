package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

@Composable
internal fun PythonConsolePanel(
    model: PythonConsoleModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    PythonConsoleContent(state, model::dispatch, modifier)
}

@Composable
internal fun PythonConsoleContent(
    state: PythonConsoleState,
    dispatch: (PythonConsoleIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val colors = LocalIntelliJColors.current

    LaunchedEffect(state.entries.size) {
        if (state.entries.isNotEmpty()) listState.animateScrollToItem(state.entries.lastIndex)
    }

    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (state.interpreterRunning) "Python REPL · running" else "Python REPL · stopped",
                color = if (state.interpreterRunning) colors.success else colors.textSecondary,
                style = MaterialTheme.typography.labelMedium,
            )
            IntelliJButton("From editor", { dispatch(PythonConsoleIntent.RunFromEditor) })
            IntelliJButton("Restart", { dispatch(PythonConsoleIntent.Restart) })
            if (state.busy) {
                IntelliJButton("Interrupt / Stop", { dispatch(PythonConsoleIntent.Stop) }, style = ButtonStyle.DANGER)
            }
            IntelliJButton("Clear", { dispatch(PythonConsoleIntent.Clear) })
        }
        HorizontalDivider(color = colors.border)

        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            items(state.entries, key = { it.id }) { entry ->
                Column(Modifier.fillMaxWidth().padding(top = Spacing.xs.dp)) {
                    if (!entry.isSystem || entry.stderr.isBlank()) {
                        Text(
                            text =
                                if (entry.isSystem) {
                                    entry.command
                                } else {
                                    ">>> ${entry.command.replace(
                                        "\n",
                                        "\n... ",
                                    )}"
                                },
                            color = colors.accent,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    SelectionContainer {
                        Column {
                            if (entry.stdout.isNotEmpty()) {
                                Text(
                                    entry.stdout,
                                    color = colors.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            if (entry.stderr.isNotEmpty()) {
                                Text(
                                    entry.stderr,
                                    color = if (entry.isSystem) colors.textSecondary else colors.error,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                    if (entry.pending) {
                        Text("Running…", color = colors.textMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }

        HorizontalDivider(color = colors.border)
        Column(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            IntelliJTextField(
                value = state.input,
                onValueChange = { dispatch(PythonConsoleIntent.InputChange(it)) },
                placeholder = "Python expression or statement…",
                singleLine = false,
                modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.xxl.dp * 2),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton(
                    "Run",
                    { dispatch(PythonConsoleIntent.RunInput) },
                    enabled = state.input.isNotBlank(),
                    style = ButtonStyle.PRIMARY,
                )
                IntelliJButton(
                    "↑ History",
                    { dispatch(PythonConsoleIntent.HistoryPrevious) },
                    enabled = state.history.isNotEmpty(),
                )
                IntelliJButton(
                    "↓ History",
                    { dispatch(PythonConsoleIntent.HistoryNext) },
                    enabled = state.history.isNotEmpty(),
                )
            }
        }
    }
}
