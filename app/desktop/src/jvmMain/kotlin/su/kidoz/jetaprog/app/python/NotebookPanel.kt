package su.kidoz.jetaprog.app.python

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.image.ImagePreview
import su.kidoz.jetaprog.app.image.decodeImage
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import java.util.Base64

@Composable
internal fun NotebookPanel(
    model: NotebookModel,
    modifier: Modifier = Modifier,
) {
    val state by model.state.collectAsState()
    NotebookContent(state, model::dispatch, modifier)
}

@Composable
internal fun NotebookContent(
    state: NotebookState,
    dispatch: (NotebookIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current

    Column(modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJTextField(
                    value = state.pathInput,
                    onValueChange = { dispatch(NotebookIntent.PathInputChange(it)) },
                    placeholder = "/path/to/notebook.ipynb",
                    modifier = Modifier.weight(1f),
                )
                IntelliJButton("Load", { dispatch(NotebookIntent.Load(state.pathInput)) })
                IntelliJButton("Load active .ipynb", { dispatch(NotebookIntent.OpenActiveFile) })
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton(
                    "Run all cells",
                    { dispatch(NotebookIntent.RunAll) },
                    enabled = state.cells.isNotEmpty() && state.runningCellIds.isEmpty(),
                    style = ButtonStyle.PRIMARY,
                )
                IntelliJButton(
                    "Save .ipynb",
                    { dispatch(NotebookIntent.Save) },
                    enabled =
                        state.path.isNotEmpty() && state.dirty,
                )
                IntelliJButton(
                    "Interrupt kernel",
                    { dispatch(NotebookIntent.InterruptKernel) },
                    enabled =
                        state.kernelRunning || state.runningCellIds.isNotEmpty(),
                )
                IntelliJButton("Restart kernel", { dispatch(NotebookIntent.RestartKernel) })
                IntelliJButton("+ Code", { dispatch(NotebookIntent.AddCell()) })
                IntelliJButton("+ Markdown", { dispatch(NotebookIntent.AddCell(type = NotebookCellType.Markdown)) })
                Text(
                    if (state.kernelRunning) "kernel: running" else "kernel: idle",
                    color = if (state.kernelRunning) colors.success else colors.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            state.message?.let {
                Text(it, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        HorizontalDivider(color = colors.border)

        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().padding(Spacing.md.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            items(state.cells, key = { it.id }) { cell ->
                NotebookCellCard(cell, dispatch)
            }
        }
    }
}

@Composable
private fun NotebookCellCard(
    cell: NotebookCell,
    dispatch: (NotebookIntent) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(
        Modifier.fillMaxWidth().background(colors.surface).padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val countLabel =
                if (cell.type ==
                    NotebookCellType.Code
                ) {
                    " [${cell.executionCount?.toString() ?: " "}]"
                } else {
                    ""
                }
            Text(
                cell.type.wire.uppercase() + countLabel,
                color = colors.textSecondary,
                style = MaterialTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                if (cell.type == NotebookCellType.Code) {
                    IntelliJButton("Run cell", { dispatch(NotebookIntent.RunCell(cell.id)) })
                }
                IntelliJButton("+ After", { dispatch(NotebookIntent.AddCell(afterCellId = cell.id)) })
                IntelliJButton("Delete", { dispatch(NotebookIntent.DeleteCell(cell.id)) })
            }
        }
        IntelliJTextField(
            value = cell.source,
            onValueChange = { dispatch(NotebookIntent.EditCellSource(cell.id, it)) },
            singleLine = false,
            modifier = Modifier.fillMaxWidth().heightIn(min = Spacing.xxl.dp * 2),
        )
        for ((index, output) in cell.outputs.withIndex()) {
            NotebookOutputView(output, cell.id + "-" + index)
        }
    }
}

@Composable
private fun NotebookOutputView(
    output: NotebookOutput,
    keyId: String,
) {
    val colors = LocalIntelliJColors.current
    when (output.kind) {
        NotebookOutputKind.Png -> {
            val b64 = output.pngBase64.orEmpty()
            var preview by remember(b64, keyId) {
                mutableStateOf<ImagePreview?>(null)
            }
            LaunchedEffect(b64, keyId) {
                var loaded: ImagePreview? = null
                try {
                    loaded =
                        withContext(Dispatchers.Default) {
                            decodeImage(Base64.getDecoder().decode(b64))
                        }
                    preview = loaded
                    awaitCancellation()
                } finally {
                    loaded?.close()
                }
            }
            val bmp = preview?.bitmap
            if (bmp != null) {
                Image(
                    bitmap = bmp,
                    contentDescription = "Notebook plot output",
                    modifier = Modifier.fillMaxWidth(0.75f).padding(top = Spacing.xs.dp),
                    contentScale = ContentScale.FillWidth,
                )
            } else {
                Text(
                    "PNG output (${b64.length} chars)",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        NotebookOutputKind.Stdout,
        NotebookOutputKind.Result,
        NotebookOutputKind.Stderr,
        NotebookOutputKind.Error,
        NotebookOutputKind.Html,
        -> {
            SelectionContainer {
                Text(
                    text = output.text,
                    color =
                        when (output.kind) {
                            NotebookOutputKind.Error -> colors.error
                            NotebookOutputKind.Stderr -> colors.warning
                            NotebookOutputKind.Result -> colors.accent
                            NotebookOutputKind.Html -> colors.textSecondary
                            else -> colors.textPrimary
                        },
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
