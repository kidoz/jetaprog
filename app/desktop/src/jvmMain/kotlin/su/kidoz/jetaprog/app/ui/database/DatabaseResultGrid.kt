package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.updateSql
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult

internal class GridMemory {
    var selections by mutableStateOf(emptyMap<Long?, SelectedCell?>())
    var filters by mutableStateOf(emptyMap<Long?, String>())

    fun retain(ids: Set<Long?>) {
        selections = selections.filterKeys { it in ids }
        filters = filters.filterKeys { it in ids }
    }
}

internal data class SelectedCell(
    val rowIndex: Int,
    val columnIndex: Int,
    val columnLabel: String,
    val columnType: String,
    val value: String?,
)

@Composable
internal fun QueryResultGrid(
    original: DatabaseQueryResult,
    memory: GridMemory,
    run: SqlRun?,
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
    context: QueryContext?,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIntelliJColors.current
    val id = run?.id
    var selections by memory::selections
    var filters by memory::filters
    val selectedCell = selections[id]
    val filter = filters[id].orEmpty()
    val identities = run?.table != null
    val visible =
        remember(original, identities) {
            if (identities) {
                original.copy(
                    columns = original.columns.dropLast(2),
                    rows =
                        original.rows.map {
                            it.dropLast(2)
                        },
                )
            } else {
                original
            }
        }
    val indices =
        remember(visible, filter) {
            visible.rows.indices.filter { index ->
                filter.isBlank() || visible.rows[index].any { (it ?: "NULL").contains(filter, ignoreCase = true) }
            }
        }
    val result =
        remember(visible, indices) {
            if (indices.size == visible.rows.size) visible else visible.copy(rows = indices.map { visible.rows[it] })
        }
    var editing by remember(id, filter) { mutableStateOf<SelectedCell?>(null) }
    var copying by remember(result) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Column(modifier = modifier.fillMaxWidth()) {
        // Result status strip + CSV copy
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(colors.surface)
                    .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val status =
                if (result.columns.isEmpty()) {
                    "${result.affectedRows ?: 0} rows affected · ${result.elapsedMillis} ms"
                } else {
                    val limitNote = if (result.truncated) " (limit ${context?.rowLimit ?: result.rows.size})" else ""
                    if (filter.isNotBlank()) {
                        "${result.rows.size} of ${visible.rows.size} loaded rows$limitNote · Local filter"
                    } else {
                        "${result.rows.size} rows$limitNote · ${result.columns.size} cols · ${result.elapsedMillis} ms"
                    }
                }
            Text(
                text =
                    if (context == null) {
                        status
                    } else {
                        val plan = if (context.explain) "Explain · " else ""
                        "$plan${context.profileName} · $status"
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontFamily = JetaProgFonts.codeFont,
                modifier = Modifier.weight(1f),
            )
            if (result.columns.isNotEmpty()) {
                IntelliJTextField(
                    value = filter,
                    onValueChange = {
                        filters = filters + (id to it)
                        selections = selections - id
                    },
                    inputModifier = Modifier.semantics { contentDescription = "Filter loaded rows" },
                    placeholder = "Filter loaded rows",
                    modifier = Modifier.width(Dimensions.databaseResultCellWidth.dp),
                )
                IntelliJButton(
                    text =
                        if (copying) {
                            "Copying…"
                        } else if (filter.isBlank()) {
                            "Copy CSV"
                        } else {
                            "Copy visible"
                        },
                    enabled = !copying,
                    onClick = {
                        copying = true
                        scope.launch {
                            try {
                                val csv = withContext(Dispatchers.Default) { resultToCsv(result) }
                                copyToClipboard(csv)
                            } finally {
                                copying = false
                            }
                        }
                    },
                    icon = Icons.Default.ContentCopy,
                )
            }
        }

        editing?.let { cell ->
            if (run != null && run.transaction != null && run.transaction == state.transaction?.token) {
                var value by remember { mutableStateOf(cell.value.orEmpty()) }
                IntelliJDialog(onDismissRequest = { editing = null }) {
                    Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        Text(
                            "Review update · ${run.context.profileName} · row ${cell.rowIndex + 1}",
                            color = colors.textPrimary,
                        )
                        Text(run.updateSql(original, cell.columnIndex), color = colors.textSecondary)
                        IntelliJTextField(value, { value = it }, label = cell.columnLabel)
                        Text("Changes remain pending until Commit.", color = colors.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                            IntelliJButton("Cancel", { editing = null })
                            IntelliJButton("Apply to transaction", {
                                editing = null
                                dispatch(SqlIntent.EditCell(run.id, indices[cell.rowIndex], cell.columnIndex, value))
                            }, enabled = value != cell.value)
                        }
                    }
                }
            }
        }
        result.warnings.forEach { warning ->
            InlineStatus(warning, colors.warning)
        }

        if (result.columns.isNotEmpty()) {
            ResultViewport(
                result = result,
                selection = selectedCell,
                onSelect = { selections = selections + (id to it) },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )

            selectedCell?.let { cell ->
                CellInspectorBar(
                    cell = cell,
                    compact = compact,
                    onCopy = { copyToClipboard(cell.value ?: "NULL") },
                    onEdit =
                        if (identities && state.transaction?.token == run.transaction && !state.showPinned &&
                            !state.isBusy && cell.value?.endsWith("…") != true
                        ) {
                            { editing = cell }
                        } else {
                            null
                        },
                    onDismiss = { selections = selections - id },
                )
            }
        }
    }
}

/** Pixel offsets include individual column rounding at fractional display scales. */
private class ResultColumns(
    val widths: List<Dp>,
    density: androidx.compose.ui.unit.Density,
) {
    val offsets = IntArray(widths.size + 1)
    val gutter = with(density) { Dimensions.databaseResultRowNumberWidth.dp.roundToPx() }

    init {
        with(density) {
            for (i in widths.indices) offsets[i + 1] = offsets[i] + widths[i].roundToPx()
        }
    }

    private fun columnAt(x: Int): Int {
        val found = offsets.binarySearch(x)
        return (if (found >= 0) found else -found - 2).coerceIn(widths.indices)
    }

    fun visible(
        scroll: Int,
        viewport: Int,
    ): IntRange = columnAt(scroll)..columnAt(scroll + (viewport - gutter).coerceAtLeast(0))

    fun reveal(
        column: Int,
        scroll: Int,
        viewport: Int,
    ): Int {
        val available = (viewport - gutter).coerceAtLeast(0)
        return maxOf(scroll, offsets[column + 1] - available).coerceAtMost(offsets[column])
    }
}

@Composable
private fun ResultViewport(
    result: DatabaseQueryResult,
    selection: SelectedCell?,
    onSelect: (SelectedCell?) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val density = LocalDensity.current
    val widths = remember(result) { computeColumnWidths(result) }
    val columns = remember(widths, density) { ResultColumns(widths, density) }
    val horizontal = rememberScrollState()
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }

    fun select(
        row: Int,
        col: Int,
    ) {
        if (result.rows.isEmpty()) return
        val r = row.coerceIn(result.rows.indices)
        val c = col.coerceIn(result.columns.indices)
        val column = result.columns[c]
        onSelect(SelectedCell(r, c, column.label, column.typeName, result.rows[r].getOrNull(c)))
    }

    LaunchedEffect(result) {
        horizontal.scrollTo(0)
        list.scrollToItem(0)
    }

    BoxWithConstraints(modifier) {
        val viewport = constraints.maxWidth
        val visible by remember(columns, horizontal, viewport) {
            derivedStateOf { columns.visible(horizontal.value, viewport) }
        }
        LaunchedEffect(selection, viewport, constraints.maxHeight) {
            if (selection != null) {
                list.revealSelection(selection.rowIndex)
                horizontal.scrollTo(columns.reveal(selection.columnIndex, horizontal.value, viewport))
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusRequester(focus)
                    .focusOutline()
                    .semantics { contentDescription = "Query results" }
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val row = selection?.rowIndex ?: 0
                        val col = selection?.columnIndex ?: 0
                        val command = event.isMetaPressed || event.isCtrlPressed
                        val page = (list.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
                        when (event.key) {
                            Key.DirectionRight -> {
                                select(row, col + 1)
                            }

                            Key.DirectionLeft -> {
                                select(row, col - 1)
                            }

                            Key.DirectionDown -> {
                                select(row + 1, col)
                            }

                            Key.DirectionUp -> {
                                select(row - 1, col)
                            }

                            Key.PageUp -> {
                                select(row - page, col)
                            }

                            Key.PageDown -> {
                                select(row + page, col)
                            }

                            Key.MoveHome -> {
                                select(if (command) 0 else row, 0)
                            }

                            Key.MoveEnd -> {
                                select(if (command) result.rows.lastIndex else row, result.columns.lastIndex)
                            }

                            Key.Enter, Key.NumPadEnter -> {
                                select(row, col)
                            }

                            Key.C -> {
                                if (!command || selection == null) return@onPreviewKeyEvent false
                                copyToClipboard(selection.value ?: "NULL")
                            }

                            Key.Escape -> {
                                if (selection == null) return@onPreviewKeyEvent false
                                onSelect(null)
                            }

                            else -> {
                                return@onPreviewKeyEvent false
                            }
                        }
                        true
                    }.focusable(enabled = result.rows.isNotEmpty())
                    .horizontalScroll(horizontal),
        ) {
            ResultRow(columns, visible, horizontal, "#", true, colors.surfaceContainer) { index ->
                val column = result.columns[index]
                HeaderResultCell(column.label, column.typeName, widths[index])
            }
            LazyColumn(state = list, modifier = Modifier.weight(1f)) {
                itemsIndexed(result.rows) { rowIndex, row ->
                    val fill = if (rowIndex % 2 == 1) colors.surface else colors.background
                    ResultRow(columns, visible, horizontal, (rowIndex + 1).toString(), false, fill) { index ->
                        DataResultCell(
                            value = row.getOrNull(index),
                            width = widths[index],
                            selected = selection?.rowIndex == rowIndex && selection.columnIndex == index,
                            onClick = {
                                focus.requestFocus()
                                select(rowIndex, index)
                            },
                        )
                    }
                }
            }
        }
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(list),
            modifier =
                Modifier
                    .align(
                        Alignment.CenterEnd,
                    ).fillMaxHeight()
                    .padding(top = Dimensions.databaseResultHeaderHeight.dp),
        )
        HorizontalScrollbar(
            adapter = rememberScrollbarAdapter(horizontal),
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
        )
    }
}

/** Keep the row number pinned while the header and cells share one horizontal scroll. */
@Composable
private fun ResultRow(
    columns: ResultColumns,
    visible: IntRange,
    horizontal: ScrollState,
    number: String,
    header: Boolean,
    fill: Color,
    cell: @Composable (Int) -> Unit,
) {
    val density = LocalDensity.current
    Row(Modifier.background(fill)) {
        Box(Modifier.zIndex(1f).offset { IntOffset(horizontal.value, 0) }.background(fill)) {
            RowNumberCell(number, header)
        }
        Spacer(Modifier.width(with(density) { columns.offsets[visible.first].toDp() }))
        for (index in visible) cell(index)
        val after = columns.offsets.last() - columns.offsets[visible.last + 1]
        Spacer(Modifier.width(with(density) { after.toDp() }))
    }
}

@Composable
private fun RowNumberCell(
    text: String,
    header: Boolean,
) {
    val colors = LocalIntelliJColors.current
    Box(
        modifier =
            Modifier
                .width(Dimensions.databaseResultRowNumberWidth.dp)
                .height(
                    if (header) {
                        Dimensions.databaseResultHeaderHeight.dp
                    } else {
                        Dimensions.databaseResultRowHeight.dp
                    },
                ).border(Dimensions.editorGuideWidth.dp, colors.borderSubtle)
                .padding(horizontal = Spacing.xs.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = text,
            color = colors.textMuted,
            fontSize = 10.sp,
            fontFamily = JetaProgFonts.codeFont,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
private fun HeaderResultCell(
    label: String,
    typeName: String,
    width: Dp,
) {
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier
                .width(width)
                .height(Dimensions.databaseResultHeaderHeight.dp)
                .border(Dimensions.editorGuideWidth.dp, colors.borderSubtle)
                .padding(horizontal = Spacing.sm.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = JetaProgFonts.codeFont,
            lineHeight = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = typeName,
            color = colors.textMuted,
            fontSize = 10.sp,
            fontFamily = JetaProgFonts.codeFont,
            lineHeight = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DataResultCell(
    value: String?,
    width: Dp,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val background =
        when {
            selected -> colors.treeSelectionBackground
            isHovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }

    Box(
        modifier =
            Modifier
                .width(width)
                .height(Dimensions.databaseResultRowHeight.dp)
                .background(background)
                .border(
                    Dimensions.editorGuideWidth.dp,
                    if (selected) colors.accent else colors.borderSubtle,
                ).hoverable(interactionSource)
                .focusProperties { canFocus = false }
                .semantics { this.selected = selected }
                .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
                .padding(horizontal = Spacing.sm.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value == null) {
            Box(
                modifier =
                    Modifier
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .background(colors.surfaceContainer)
                        .padding(horizontal = Spacing.xs.dp),
            ) {
                Text(
                    text = "NULL",
                    color = colors.textMuted,
                    fontSize = 10.sp,
                    fontStyle = FontStyle.Italic,
                    fontFamily = JetaProgFonts.codeFont,
                    maxLines = 1,
                )
            }
        } else {
            Text(
                text = value.cellPreview(),
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontFamily = JetaProgFonts.codeFont,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CellInspectorBar(
    cell: SelectedCell,
    compact: Boolean,
    onCopy: () -> Unit,
    onEdit: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(if (compact) Dimensions.panelHeaderHeight.dp else Dimensions.databaseCellInspectorHeight.dp)
                .background(colors.surfaceElevated)
                .border(Dimensions.editorGuideWidth.dp, colors.divider)
                .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text(
                text = "Row ${cell.rowIndex + 1} · ${cell.columnLabel} (${cell.columnType})",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = JetaProgFonts.codeFont,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onEdit != null) {
                IntelliJButton("Edit…", onEdit)
            }
            ToolWindowButton(
                icon = Icons.Default.ContentCopy,
                onClick = onCopy,
                contentDescription = "Copy cell value",
            )
            ToolWindowButton(
                icon = Icons.Default.Close,
                onClick = onDismiss,
                contentDescription = "Close cell inspector",
            )
        }
        if (!compact) {
            SelectionContainer(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = cell.value ?: "NULL",
                    color = if (cell.value == null) colors.textMuted else colors.textPrimary,
                    fontSize = 11.sp,
                    fontStyle = if (cell.value == null) FontStyle.Italic else FontStyle.Normal,
                    fontFamily = JetaProgFonts.codeFont,
                )
            }
        }
    }
}

private fun computeColumnWidths(result: DatabaseQueryResult): List<Dp> {
    val sampleRows = result.rows.take(COLUMN_WIDTH_SAMPLE_ROWS)
    return result.columns.mapIndexed { index, column ->
        val headerChars = maxOf(column.label.length, column.typeName.length)
        val dataChars =
            sampleRows.maxOfOrNull { row ->
                row.getOrNull(index)?.previewLength() ?: NULL_LABEL_LENGTH
            } ?: 0
        val estimatedDp = (maxOf(headerChars, dataChars) * CHAR_WIDTH_DP + CELL_HORIZONTAL_PADDING_DP)
        estimatedDp
            .coerceIn(Dimensions.databaseResultCellMinWidth, Dimensions.databaseResultCellMaxWidth)
            .dp
    }
}

private const val COLUMN_WIDTH_SAMPLE_ROWS = 50
private const val CHAR_WIDTH_DP = 8
private const val CELL_HORIZONTAL_PADDING_DP = 24
private const val NULL_LABEL_LENGTH = 4

private const val CELL_PREVIEW_CHARS = 120

private fun String.previewLength(): Int {
    val bound = minOf(length, CELL_PREVIEW_CHARS)
    for (i in 0 until bound) if (this[i] == '\n' || this[i] == '\r') return i
    return bound
}

private fun String.cellPreview(): String {
    val end =
        when {
            length <= CELL_PREVIEW_CHARS -> length
            this[CELL_PREVIEW_CHARS - 1].isHighSurrogate() -> CELL_PREVIEW_CHARS - 1
            else -> CELL_PREVIEW_CHARS
        }
    val line = take(end).replace('\n', ' ').replace('\r', ' ')
    return if (end < length) "$line…" else line
}
