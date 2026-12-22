package su.kidoz.jetaprog.app.ui.panels

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.WrapText
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.CANCELLED_EXECUTION_EXIT_CODE
import su.kidoz.jetaprog.app.OutputHistory
import su.kidoz.jetaprog.app.python.StructguruLogParser
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.configuration.RunOutputLine
import su.kidoz.jetaprog.configuration.RunOutputType

/**
 * Displays streamed output from a cancellable run configuration.
 */
@Composable
public fun RunOutputPanel(
    configurationName: String,
    output: List<RunOutputLine>,
    isRunning: Boolean,
    exitCode: Int?,
    onStop: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
    onEdit: (() -> Unit)? = null,
    onRerun: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val horizontalScrollState = rememberScrollState()

    var wrap by remember { mutableStateOf(true) }
    var structured by remember { mutableStateOf(false) }
    var minLevelRank by remember { mutableStateOf(0) }
    var filterQuery by remember { mutableStateOf("") }
    val hasStructured = remember(output) { StructguruLogParser.hasStructuredLogs(output.map { it.text }) }
    val firstLine = (output as? OutputHistory)?.firstLine ?: 0L
    val selection = listState.rememberOutputSelection(output.size) { firstLine + it }

    Column(
        modifier = modifier.fillMaxSize().background(LocalIntelliJColors.current.background),
    ) {
        RunOutputToolbar(
            configurationName = configurationName,
            isRunning = isRunning,
            exitCode = exitCode,
            onStop = onStop,
            onClear = onClear,
            onEdit = onEdit,
            onRerun = onRerun,
            wrap = wrap,
            onWrap = { wrap = !wrap },
            hasOutput = output.isNotEmpty(),
            structuredVisible = hasStructured,
            structuredActive = structured,
            onToggleStructured = { structured = !structured },
            onLatest =
                if (listState.canScrollForward && output.isNotEmpty()) {
                    {
                        selection.clear()
                        listState.requestScrollToItem(output.lastIndex)
                    }
                } else {
                    null
                },
        )
        HorizontalDivider(color = LocalIntelliJColors.current.divider)

        if (structured && hasStructured) {
            Column(modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.sm.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val levelOptions =
                        listOf(
                            "All levels" to 0,
                            "DEBUG+" to 10,
                            "INFO+" to 20,
                            "WARNING+" to 30,
                            "ERROR+" to 40,
                        )
                    IntelliJDropdown(
                        selectedItem = levelOptions.firstOrNull { it.second == minLevelRank } ?: levelOptions.first(),
                        items = levelOptions,
                        onItemSelected = { minLevelRank = it.second },
                        itemToString = { it.first },
                        modifier = Modifier.weight(1f),
                    )
                    IntelliJTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        label = null,
                        placeholder = "Filter message, logger or request_id…",
                        modifier = Modifier.weight(2f),
                    )
                }
                val records =
                    remember(output, minLevelRank, filterQuery, structured) {
                        val query = filterQuery.trim()
                        output
                            .mapNotNull { StructguruLogParser.parseLine(it.text) }
                            .filter { it.levelRank >= minLevelRank }
                            .filter { record ->
                                query.isBlank() ||
                                    record.message.contains(query, ignoreCase = true) ||
                                    record.logger.contains(query, ignoreCase = true) ||
                                    record.fields.values.any { it.contains(query, ignoreCase = true) }
                            }
                    }
                LazyColumn(
                    modifier = Modifier.fillMaxSize().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    items(records.size) { index ->
                        StructuredLogRow(records[index])
                    }
                }
            }
        } else {
            Box(modifier = Modifier.fillMaxSize()) {
                if (output.isEmpty()) {
                    Text(
                        text = if (isRunning) "Waiting for output…" else "No run output.",
                        color = LocalIntelliJColors.current.textMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.align(Alignment.Center),
                    )
                } else {
                    SelectionContainer(selection) {
                        LazyColumn(
                            state = listState,
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .then(if (wrap) Modifier else Modifier.horizontalScroll(horizontalScrollState))
                                    .padding(Spacing.sm.dp),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
                        ) {
                            items(output.size, key = { firstLine + it }) { index ->
                                val line = output[index]
                                Text(
                                    text = line.text,
                                    color = line.type.outputColor(),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetaProgFonts.codeFont,
                                    softWrap = wrap,
                                )
                            }
                        }
                    }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    )
                    if (!wrap) {
                        HorizontalScrollbar(
                            adapter = rememberScrollbarAdapter(horizontalScrollState),
                            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StructuredLogRow(record: su.kidoz.jetaprog.app.python.StructguruLogRecord) {
    val colors = LocalIntelliJColors.current
    var expanded by remember { mutableStateOf(false) }
    val levelColor =
        when {
            record.levelRank >= 40 -> colors.error
            record.levelRank == 30 -> colors.warning
            record.levelRank == 20 -> colors.success
            else -> colors.textSecondary
        }
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.toolWindowHeader)
            .clickable { expanded = !expanded }
            .padding(Spacing.sm.dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text(record.level, color = levelColor, style = MaterialTheme.typography.labelMedium)
            Text(record.timestamp.take(23), color = colors.textMuted, style = MaterialTheme.typography.labelSmall)
            if (record.logger.isNotBlank()) {
                Text(record.logger, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        Text(
            record.message,
            color = colors.textPrimary,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = JetaProgFonts.codeFont,
        )
        if (record.fields.isNotEmpty()) {
            val summary = record.fields.entries.joinToString("   ") { (k, v) -> "$k=$v" }
            Text(
                summary,
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
        if (expanded && record.stack != null) {
            Text(
                record.stack,
                color = colors.error,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = JetaProgFonts.codeFont,
            )
        }
    }
}

@Composable
private fun RunOutputToolbar(
    configurationName: String,
    isRunning: Boolean,
    exitCode: Int?,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onEdit: (() -> Unit)?,
    onRerun: (() -> Unit)?,
    onLatest: (() -> Unit)?,
    wrap: Boolean,
    onWrap: () -> Unit,
    hasOutput: Boolean,
    structuredVisible: Boolean = false,
    structuredActive: Boolean = false,
    onToggleStructured: (() -> Unit)? = null,
) {
    val status = runOutputStatus(isRunning, exitCode)
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(Dimensions.panelHeaderHeight.dp)
                .background(LocalIntelliJColors.current.toolWindowHeader)
                .padding(horizontal = Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        Icon(
            imageVector = status.icon,
            contentDescription = null,
            tint = status.color,
            modifier = Modifier.size(Dimensions.iconMd.dp),
        )
        Text(
            text = "${status.label} · $configurationName",
            color = status.color,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        onLatest?.let { ToolWindowButton(Icons.Default.KeyboardArrowDown, it, "Jump to latest output") }
        if (structuredVisible && onToggleStructured != null) {
            IntelliJButton(if (structuredActive) "Raw" else "Structured", onToggleStructured)
        }
        ToolWindowButton(
            Icons.AutoMirrored.Filled.WrapText,
            onWrap,
            if (wrap) "Disable line wrap" else "Wrap lines",
            tint = if (wrap) LocalIntelliJColors.current.accent else LocalIntelliJColors.current.iconDefault,
        )
        ToolWindowButton(Icons.Default.DeleteSweep, onClear, "Clear run output", enabled = hasOutput)
        if (isRunning) {
            ToolWindowButton(
                Icons.Default.Stop,
                onStop,
                "Stop run configuration",
                tint = LocalIntelliJColors.current.error,
            )
        } else {
            onEdit?.let { ToolWindowButton(Icons.Default.Edit, it, "Edit configuration") }
            onRerun?.let {
                ToolWindowButton(Icons.Default.Refresh, it, "Rerun $configurationName")
            }
        }
    }
}

@Composable
private fun runOutputStatus(
    isRunning: Boolean,
    exitCode: Int?,
): RunOutputStatus =
    when {
        isRunning -> {
            RunOutputStatus("RUNNING", Icons.Default.PlayArrow, LocalIntelliJColors.current.accent)
        }

        exitCode == 0 -> {
            RunOutputStatus("SUCCESS · Exit 0", Icons.Default.CheckCircle, LocalIntelliJColors.current.success)
        }

        exitCode == CANCELLED_EXECUTION_EXIT_CODE -> {
            RunOutputStatus("STOPPED", Icons.Default.Stop, LocalIntelliJColors.current.textSecondary)
        }

        exitCode == -1 -> {
            RunOutputStatus("FAILED", Icons.Default.Error, LocalIntelliJColors.current.error)
        }

        exitCode != null -> {
            RunOutputStatus(
                "FAILED · Exit $exitCode",
                Icons.Default.Error,
                LocalIntelliJColors.current.error,
            )
        }

        else -> {
            RunOutputStatus("READY", Icons.Default.PlayArrow, LocalIntelliJColors.current.textSecondary)
        }
    }

@Composable
private fun RunOutputType.outputColor(): Color =
    when (this) {
        RunOutputType.INFO -> LocalIntelliJColors.current.textSecondary
        RunOutputType.STDOUT -> LocalIntelliJColors.current.textPrimary
        RunOutputType.STDERR -> LocalIntelliJColors.current.error
        RunOutputType.SUCCESS -> LocalIntelliJColors.current.success
        RunOutputType.ERROR -> LocalIntelliJColors.current.error
    }

private data class RunOutputStatus(
    val label: String,
    val icon: ImageVector,
    val color: Color,
)
