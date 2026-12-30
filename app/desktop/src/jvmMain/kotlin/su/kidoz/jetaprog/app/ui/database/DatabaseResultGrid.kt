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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.ViewColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.GRID_CHANGE_LIMIT
import su.kidoz.jetaprog.app.database.GridChanges
import su.kidoz.jetaprog.app.database.QueryContext
import su.kidoz.jetaprog.app.database.SqlIntent
import su.kidoz.jetaprog.app.database.SqlRun
import su.kidoz.jetaprog.app.database.TransferKind
import su.kidoz.jetaprog.app.database.TransferOptions
import su.kidoz.jetaprog.app.database.pageTarget
import su.kidoz.jetaprog.app.database.transferScope
import su.kidoz.jetaprog.app.database.transferSource
import su.kidoz.jetaprog.app.keymap.EditorActions
import su.kidoz.jetaprog.app.keymap.LocalKeymapManager
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IdeContextMenuItem
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.VerticalDragHandle
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.editor.editorBindings
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseQueryResult

internal class GridMemory {
    var pages by mutableStateOf(emptyMap<Long?, Int>())
    var layouts by mutableStateOf(emptyMap<Long?, GridLayout>())
    var selections by mutableStateOf(emptyMap<Long?, SelectedCell?>())
    var filters by mutableStateOf(emptyMap<Long?, String>())

    private val positions = mutableMapOf<Long?, Pair<ScrollState, LazyListState>>()

    fun position(id: Long?): Pair<ScrollState, LazyListState> =
        positions.getOrPut(id) { ScrollState(0) to LazyListState() }

    fun reset(id: Long?) {
        pages = pages - id
        positions.remove(id)
    }

    fun retain(ids: Set<Long?>) {
        pages = pages.filterKeys { it in ids }
        positions.keys.retainAll(ids)
        layouts = layouts.filterKeys { it in ids }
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
    val anchorRow: Int = rowIndex,
    val anchorColumn: Int = columnIndex,
) {
    val rows: IntRange get() = minOf(anchorRow, rowIndex)..maxOf(anchorRow, rowIndex)
    val fields: IntRange get() = minOf(anchorColumn, columnIndex)..maxOf(anchorColumn, columnIndex)
    val multiple: Boolean get() = anchorRow != rowIndex || anchorColumn != columnIndex
    val summary: String get() {
        val height = if (rows.count() == 1) "1 row" else "${rows.count()} rows"
        val width = if (fields.count() == 1) "1 column" else "${fields.count()} columns"
        return "$height × $width"
    }
}

@Composable
internal fun QueryResultGrid(
    original: DatabaseQueryResult,
    focus: FocusRequester,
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
    val default = remember(visible.columns) { GridLayout(visible.columns.indices.toList()) }
    val storageKey = remember(run?.id, visible.columns) { layoutKey(run, visible) }
    val layout = memory.layouts[id] ?: default
    val scope = rememberCoroutineScope()
    var notice by remember(id) { mutableStateOf<String?>(null) }
    LaunchedEffect(id, storageKey) {
        if (id !in memory.layouts && visible.columns.isNotEmpty()) {
            val saved = withContext(Dispatchers.IO) { loadLayout(storageKey, default) }
            if (id !in memory.layouts && selections[id] == null) {
                memory.layouts = memory.layouts + (id to saved)
            }
        }
    }

    fun setLayout(next: GridLayout) {
        memory.layouts = memory.layouts + (id to next)
        if (layout.copy(widths = next.widths, roomy = next.roomy) != next) {
            if (layout.order == next.order && layout.hidden == next.hidden && layout.frozen == next.frozen) {
                // Keep the focused header and horizontal position when cycling a local sort.
                memory.pages = memory.pages - id
                memory.position(id).second.requestScrollToItem(0)
            } else {
                memory.reset(id)
            }
            selections = selections - id
        }
    }
    val searchFocus = remember { FocusRequester() }
    val editable =
        run != null && identities && run.transaction != null && run.transaction == state.transaction?.token &&
            !state.showPinned && !state.isBusy
    val draft = state.transaction?.changes?.takeIf { editable && it.runId == id }
    val view = layout.copy(widths = emptyMap(), roomy = null)
    val background =
        (filter.isNotBlank() || layout.sort != null) &&
            visible.rows.size.toLong() * visible.columns.size >= 50_000
    var loaded by remember(id, visible, filter, view, draft) {
        mutableStateOf(if (background) null else view.project(visible, filter, draft))
    }
    if (loaded == null) {
        LaunchedEffect(id, visible, filter, view, draft) {
            if (filter.isNotBlank()) kotlinx.coroutines.delay(100)
            loaded = withContext(Dispatchers.Default) { view.project(visible, filter, draft) }
        }
    }
    val complete =
        loaded
            ?: GridProjection(
                visible.copy(
                    columns =
                        view.visible.map {
                            visible.columns[it]
                        },
                    rows = emptyList(),
                ),
                emptyList(),
                view.visible,
            )
    val page = (memory.pages[id] ?: 0).coerceIn(0, complete.rows.lastIndex.coerceAtLeast(0) / GRID_PAGE_SIZE)
    val projection = remember(complete, page) { complete.page(page) }
    val result = projection.result
    val pageStart = page * GRID_PAGE_SIZE + (run?.serverPage?.index ?: 0) * (run?.previewLimit ?: 0)
    val selectedCell =
        selections[id]
            ?.takeIf {
                it.rowIndex in result.rows.indices && it.columnIndex in result.columns.indices
            }?.let { cell ->
                cell.copy(value = result.rows[cell.rowIndex][cell.columnIndex])
            }
    val row = selectedCell?.let { projection.rows[it.rowIndex] }
    val field = selectedCell?.let { projection.fields[it.columnIndex] }
    var input by remember(id, selectedCell, editable, draft) { mutableStateOf<TextFieldState?>(null) }

    fun stageValue(value: String?) {
        if (editable && row != null && field != null && value != selectedCell.value) {
            val base = draft ?: GridChanges(run.id)
            dispatch(SqlIntent.Stage(base.change(row, field, original.rows[row][field], value)))
        }
        input = null
        focus.requestFocus()
    }

    fun finishInline(accept: Boolean) {
        val value = input?.text?.toString()
        if (accept && value != null && !(selectedCell?.value == null && value.isEmpty())) {
            stageValue(value)
        } else {
            input = null
            focus.requestFocus()
        }
    }
    val clipboard = LocalClipboard.current
    val currentTarget by rememberUpdatedState(Triple(selectedCell, projection, draft))
    var pasting by remember(id) { mutableStateOf(false) }

    fun copyCells() {
        val selection = selectedCell ?: return
        scope.launch {
            try {
                clipboard.writeGridCells(selection, result)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notice = error.message ?: "Clipboard unavailable"
            }
        }
    }

    fun paste() {
        val cell = selectedCell ?: return
        if (!editable || pasting) return
        pasting = true
        scope.launch {
            try {
                val text = clipboard.gridText()
                val base = draft ?: GridChanges(run.id)
                val next = withContext(Dispatchers.Default) { cell.paste(text, projection, original, base) }
                if (currentTarget != Triple(cell, projection, draft)) {
                    notice = "Selection changed. Paste again."
                } else if (next != base) {
                    dispatch(SqlIntent.Stage(next))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                notice = error.message ?: "Clipboard unavailable"
            } finally {
                pasting = false
            }
        }
    }

    fun move(forward: Boolean) {
        if (editable && id != null) dispatch(SqlIntent.MoveEdit(id, forward))
    }
    val undo = editable && state.transaction.undo.isNotEmpty()
    val redo = editable && state.transaction.redo.isNotEmpty()
    var dialog by remember(id, filter) { mutableStateOf<GridDialog?>(null) }
    val dismiss = { dialog = null }
    val source =
        remember(run?.origin, state.profiles, state.schemasByProfileId) {
            run?.origin?.resolve(state)?.takeIf { it.table.columns.isNotEmpty() }
        }
    val browse =
        run?.takeIf { it.previewLimit != null }?.let {
            SqlIntent.FetchPage(it.id, 0).takeIf { action -> state.pageTarget(action) != null }
        }
    var filterSource by remember(id) { mutableStateOf(false) }
    if (source != null && filterSource) {
        val initial = state.activeFilter.takeIf { state.run?.id == id && !state.showPinned }
        SourceFilterDialog(state, source, initial, dispatch) { filterSource = false }
    }
    var transfer by remember(id) { mutableStateOf<TransferKind?>(null) }
    var preset by remember(id) { mutableStateOf<TransferOptions?>(null) }
    var history by remember(id) { mutableStateOf(false) }
    val matching = run != null && state.transferSource(run) != null
    val transferable = !state.isBusy && draft == null && loaded != null && run != null
    if (history && run != null) {
        TransferHistory(state, { item ->
            item.scope == run.transferScope() &&
                when (item.kind) {
                    TransferKind.VISIBLE -> transferable
                    TransferKind.MATCHING -> matching && transferable
                    TransferKind.IMPORT -> editable
                }
        }, { item ->
            preset = item.options
            transfer = item.kind
            history = false
        }, dispatch) { history = false }
    }
    transfer?.let { kind ->
        if (run != null && !state.isBusy && (kind != TransferKind.MATCHING || matching)) {
            GridTransferDialog(state, run, complete.result, visible, kind, preset, dispatch, { transfer = null })
        }
    }
    if (dialog == GridDialog.PLAN) PlanDialog(original, dismiss)
    if (dialog == GridDialog.COLUMNS) {
        GridColumnsDialog(visible, layout, ::setLayout, {
            val current = layout
            scope.launch {
                notice =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            saveLayout(
                                storageKey,
                                current,
                            )
                        }.fold({ "Layout saved" }, { "Could not save layout" })
                    }
            }
            dismiss()
        }, dismiss)
    }
    if (editable) {
        val changes = draft ?: GridChanges(run.id)
        dialog?.takeIf { it == GridDialog.EDIT || it == GridDialog.INSERT || it == GridDialog.REVIEW }?.let {
            GridEditor(it, run, original, changes, projection.rows, row, field, dispatch, dismiss)
        }
    }
    var copying by remember(id, filter) { mutableStateOf(false) }
    var confirmCopy by remember(id, filter) { mutableStateOf(false) }
    var record by remember(id, filter) { mutableStateOf(false) }

    fun copyRows() {
        copying = true
        scope.launch {
            try {
                val csv = withContext(Dispatchers.Default) { resultToCsv(complete.result) }
                copyToClipboard(csv)
            } finally {
                copying = false
            }
        }
    }
    if (confirmCopy) {
        ConfirmationDialog(
            title = "Copy displayed values?",
            message = result.warnings.joinToString("\n"),
            confirmLabel = "Copy visible",
            destructive = false,
            onConfirm = {
                confirmCopy = false
                copyRows()
            },
            onDismiss = { confirmCopy = false },
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val available = maxWidth / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val tight = available < Dimensions.databaseConsoleBarCompactWidth.dp
            val filterWidth = if (tight) maxWidth / 3 else Dimensions.databaseResultCellWidth.dp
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
                    if (loaded == null) {
                        "Updating rows…"
                    } else if (result.columns.isEmpty()) {
                        val count = result.affectedRows ?: 0L
                        val rows = if (count == 1L) "row" else "rows"
                        "$count $rows affected · ${result.elapsedMillis} ms"
                    } else {
                        val limitNote =
                            when {
                                run?.serverPage != null -> ""
                                result.truncated && run != null -> " · more available"
                                result.truncated -> " (limit ${context?.rowLimit ?: result.rows.size})"
                                run?.previewLimit != null -> " · Preview up to ${run.previewLimit}"
                                else -> ""
                            }
                        if (filter.isNotBlank()) {
                            "${complete.rows.size} of ${visible.rows.size} loaded rows$limitNote"
                        } else {
                            if (tight) {
                                "${complete.rows.size} loaded$limitNote"
                            } else {
                                "${complete.rows.size} rows$limitNote · ${result.columns.size} cols" +
                                    " · ${result.elapsedMillis} ms"
                            }
                        }
                    }
                Text(
                    text =
                        if (run != null) {
                            when {
                                run.context.explain -> "Explain · $status"
                                run.sourceFiltered -> "Source filter · $status"
                                else -> status
                            }
                        } else if (context == null) {
                            status
                        } else {
                            val plan = if (context.explain) "Explain · " else ""
                            "$plan${context.profileName} · $status"
                        },
                    maxLines = if (tight) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = JetaProgFonts.codeFont,
                    modifier = Modifier.weight(1f),
                )
                if (result.columns.isNotEmpty()) {
                    val room = (draft?.size ?: 0) < GRID_CHANGE_LIMIT
                    if (editable && !tight) IntelliJButton("Add row", { dialog = GridDialog.INSERT }, enabled = room)
                    IntelliJTextField(
                        value = filter,
                        onValueChange = {
                            filters = filters + (id to it)
                            selections = selections - id
                            memory.reset(id)
                        },
                        inputModifier =
                            Modifier
                                .focusRequester(searchFocus)
                                .semantics { contentDescription = "Filter loaded rows" }
                                .onPreviewKeyEvent { event ->
                                    if (event.type == KeyEventType.KeyDown && event.key == Key.Escape) {
                                        focus.requestFocus()
                                        true
                                    } else {
                                        false
                                    }
                                },
                        placeholder = "Filter loaded rows",
                        modifier = Modifier.width(filterWidth),
                    )
                    val copyLabel = "Copy ${complete.rows.size} visible rows as CSV"
                    val copy = {
                        if (result.warnings.isNotEmpty()) confirmCopy = true else copyRows()
                    }
                    if (tight) {
                        ToolWindowButton(
                            Icons.Default.ContentCopy,
                            copy,
                            copyLabel,
                            enabled =
                                !copying && loaded != null,
                        )
                    } else {
                        IntelliJButton(
                            modifier = Modifier.semantics { contentDescription = copyLabel },
                            text =
                                if (copying) {
                                    "Copying…"
                                } else if (filter.isBlank()) {
                                    "Copy CSV"
                                } else {
                                    "Copy visible"
                                },
                            enabled = !copying && loaded != null,
                            onClick = copy,
                            icon = Icons.Default.ContentCopy,
                        )
                    }
                    if (context?.explain == true && run == null &&
                        !tight
                    ) {
                        IntelliJButton("Plan", { dialog = GridDialog.PLAN })
                    }
                    if (available >= Dimensions.databaseConsoleBarCompactWidth.dp) {
                        ToolWindowButton(
                            Icons.Default.ViewColumn,
                            { dialog = GridDialog.COLUMNS },
                            "Manage result columns",
                            enabled = input == null,
                        )
                    }
                    DatabaseActions("Grid actions") {
                        if (source != null) {
                            add(IdeContextMenuItem("Filter at source…", { filterSource = true }))
                        }
                        if (browse != null) {
                            val currentPage = run.serverPage
                            if (currentPage == null) {
                                add(
                                    IdeContextMenuItem(
                                        "Browse server pages",
                                        { dispatch(browse) },
                                        enabled = !state.isBusy,
                                    ),
                                )
                            } else {
                                val reload = browse.copy(index = currentPage.index)
                                add(
                                    IdeContextMenuItem(
                                        "Reload server page",
                                        { dispatch(reload) },
                                        enabled = !state.isBusy,
                                    ),
                                )
                                add(
                                    IdeContextMenuItem(
                                        "First server page",
                                        { dispatch(browse) },
                                        enabled = !state.isBusy,
                                    ),
                                )
                            }
                        }
                        if (context?.explain ==
                            true
                        ) {
                            add(IdeContextMenuItem("Execution plan…", { dialog = GridDialog.PLAN }))
                        }
                        add(IdeContextMenuItem("Columns…", { dialog = GridDialog.COLUMNS }))
                        add(
                            IdeContextMenuItem(
                                "Export visible data…",
                                {
                                    preset = null
                                    transfer = TransferKind.VISIBLE
                                },
                                enabled = transferable,
                            ),
                        )
                        if (matching) {
                            add(
                                IdeContextMenuItem("Export all matching rows…", {
                                    preset = null
                                    transfer = TransferKind.MATCHING
                                }, enabled = transferable),
                            )
                        }
                        if (state.transfers.isNotEmpty()) {
                            add(IdeContextMenuItem("Transfer history…", { history = true }))
                        }
                        add(
                            IdeContextMenuItem(
                                "Clear sort",
                                { setLayout(layout.copy(sort = null)) },
                                enabled =
                                    layout.sort != null,
                            ),
                        )
                        if (editable) {
                            add(IdeContextMenuItem("Paste cells", ::paste, enabled = selectedCell != null && !pasting))
                            add(IdeContextMenuItem("Undo edit", { move(false) }, enabled = undo))
                            add(IdeContextMenuItem("Redo edit", { move(true) }, enabled = redo))
                            add(IdeContextMenuItem("Add row", { dialog = GridDialog.INSERT }, enabled = room))
                            add(
                                IdeContextMenuItem("Import rows…", {
                                    preset = null
                                    transfer = TransferKind.IMPORT
                                }, enabled = room),
                            )
                            val changes = draft ?: GridChanges(run.id)
                            val label = if (row in changes.deletes) "Undo delete" else "Stage row deletion"
                            add(
                                IdeContextMenuItem(label, {
                                    if (row != null) dispatch(SqlIntent.Stage(changes.remove(row)))
                                }, enabled = row != null),
                            )
                        }
                    }
                }
            }
        }
        if (run?.previewLimit != null) PreviewPager(state, run, original, dispatch)
        if (complete.rows.size > GRID_PAGE_SIZE) {
            fun go(next: Int) {
                selections = selections - id
                memory.reset(id)
                memory.pages = memory.pages + (id to next)
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val start = page * GRID_PAGE_SIZE
                Text(
                    "Rows ${start + 1}–${start + result.rows.size} of ${complete.rows.size}",
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                IntelliJButton("Previous", { go(page - 1) }, enabled = page > 0)
                IntelliJButton("Next", { go(page + 1) }, enabled = start + result.rows.size < complete.rows.size)
            }
        }
        if (loaded != null && result.columns.isNotEmpty() && result.rows.isEmpty()) {
            Row(Modifier.fillMaxWidth().padding(Spacing.sm.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (filter.isBlank()) "Query returned 0 rows" else "No loaded rows match",
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (filter.isNotBlank()) {
                    IntelliJButton("Clear filter", {
                        filters = filters - id
                        memory.reset(id)
                    })
                }
            }
        }
        notice?.let { text ->
            LaunchedEffect(text) {
                kotlinx.coroutines.delay(2500)
                notice = null
            }
            InlineStatus(text, colors.textSecondary)
        }
        if (draft != null || redo) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    when {
                        draft == null -> "No local edits"
                        compact && draft.size == 1 -> "1 local edit"
                        compact -> "${draft.size} local edits"
                        else -> "Local · ${draft.summary()}"
                    },
                    color = colors.warning,
                    modifier = Modifier.weight(1f),
                )
                ToolWindowButton(Icons.AutoMirrored.Filled.Undo, { move(false) }, "Undo edit", enabled = undo)
                ToolWindowButton(Icons.AutoMirrored.Filled.Redo, { move(true) }, "Redo edit", enabled = redo)
                if (draft != null) IntelliJButton("Review changes…", { dialog = GridDialog.REVIEW })
            }
        }
        result.warnings.forEach { warning ->
            InlineStatus(warning, colors.warning)
        }

        if (result.columns.isNotEmpty()) {
            val position = memory.position(id)
            val roomy = layout.roomy ?: (state.layouts[context?.profileId]?.roomy == true)
            val rowHeight = Dimensions.databaseResultRowHeight + if (roomy) Spacing.sm else 0
            key(id, position) {
                CompositionLocalProvider(
                    LocalGridRowHeight provides rowHeight.dp * LocalDensity.current.fontScale.coerceAtLeast(1f),
                ) {
                    ResultViewport(
                        layout = layout,
                        change = ::setLayout,
                        projection = projection,
                        draft = draft,
                        focus = focus,
                        position = position,
                        result = result,
                        selection = selectedCell,
                        pageStart = pageStart,
                        editable = editable,
                        find = { searchFocus.requestFocus() },
                        copy = ::copyCells,
                        paste = ::paste,
                        move = ::move,
                        input = input,
                        startEdit = {
                            val value = selectedCell?.value.orEmpty()
                            input = TextFieldState(value, TextRange(0, value.length))
                        },
                        finish = ::finishInline,
                        onSelect = {
                            input = null
                            selections = selections + (id to it)
                        },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
            selectedCell?.let { cell ->
                if (input != null) {
                    Row(
                        Modifier.fillMaxWidth().background(colors.surfaceElevated).padding(Spacing.xs.dp),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Row ${pageStart + cell.rowIndex + 1} · ${cell.columnLabel} · " +
                                "Was ${cell.value?.let { "\"$it\"" } ?: "NULL"}",
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        DatabaseActions("Stage a special value") {
                            add(IdeContextMenuItem("Stage NULL", { stageValue(null) }, enabled = cell.value != null))
                            add(
                                IdeContextMenuItem(
                                    "Stage empty string",
                                    { stageValue("") },
                                    enabled = cell.value != "",
                                ),
                            )
                        }
                        IntelliJButton("Cancel", { finishInline(false) })
                        IntelliJButton("Stage edit", { finishInline(true) }, style = ButtonStyle.PRIMARY)
                    }
                    return@let
                }
                if (record) RecordDialog(complete.result, page * GRID_PAGE_SIZE + cell.rowIndex) { record = false }
                CellInspectorBar(
                    onRecord = { record = true },
                    cell = cell,
                    pageStart = pageStart,
                    compact = compact,
                    onCopy = ::copyCells,
                    onPaste = if (editable) ::paste else null,
                    onEdit =
                        if (editable && !cell.multiple && row !in draft?.deletes.orEmpty() &&
                            row != null && field != null && original.rows[row][field]?.endsWith("…") != true
                        ) {
                            { dialog = GridDialog.EDIT }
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ResultViewport(
    layout: GridLayout,
    change: (GridLayout) -> Unit,
    projection: GridProjection,
    draft: GridChanges?,
    focus: FocusRequester,
    position: Pair<ScrollState, LazyListState>,
    result: DatabaseQueryResult,
    selection: SelectedCell?,
    pageStart: Int,
    editable: Boolean,
    find: () -> Unit,
    copy: () -> Unit,
    paste: () -> Unit,
    move: (Boolean) -> Unit,
    input: TextFieldState?,
    startEdit: () -> Unit,
    finish: (Boolean) -> Unit,
    onSelect: (SelectedCell?) -> Unit,
    modifier: Modifier,
) {
    val colors = LocalIntelliJColors.current
    val density = LocalDensity.current
    val measured = remember(result) { computeColumnWidths(result) }
    val widths =
        remember(measured, layout) {
            measured.mapIndexed { i, width -> layout.widths[projection.fields[i]]?.dp ?: width }
        }
    val columns = remember(widths, density) { ResultColumns(widths, density) }
    val (horizontal, list) = position
    val manager = LocalKeymapManager.current
    val bindings = editorBindings()
    var gridFocused by remember { mutableStateOf(false) }
    var shiftClick by remember { mutableStateOf(false) }
    val canEdit =
        editable && selection != null && !selection.multiple &&
            projection.rows[selection.rowIndex] !in draft?.deletes.orEmpty() &&
            selection.value?.endsWith("…") != true && selection.value?.any { it == '\n' || it == '\r' } != true

    fun select(
        row: Int,
        col: Int,
        extend: Boolean,
    ) {
        if (result.rows.isEmpty()) return
        val r = row.coerceIn(result.rows.indices)
        val c = col.coerceIn(result.columns.indices)
        val column = result.columns[c]
        onSelect(
            SelectedCell(
                r,
                c,
                column.label,
                column.typeName,
                result.rows[r].getOrNull(c),
                if (extend) selection?.anchorRow ?: 0 else r,
                if (extend) selection?.anchorColumn ?: 0 else c,
            ),
        )
    }

    BoxWithConstraints(modifier) {
        val viewport = constraints.maxWidth
        val frozen =
            layout.frozen != null && widths.size > 1 &&
                columns.offsets[1] + columns.gutter +
                with(
                    density,
                ) { Dimensions.databaseResultCellMinWidth.dp.roundToPx() } <=
                viewport
        val visible by remember(columns, horizontal, viewport) {
            derivedStateOf { columns.visible(horizontal.value, viewport) }
        }
        LaunchedEffect(selection, viewport, constraints.maxHeight, frozen) {
            if (selection != null) {
                list.revealSelection(selection.rowIndex)
                if (!frozen || selection.columnIndex > 0) {
                    val inset = if (frozen) columns.offsets[1] else 0
                    val offset = columns.reveal(selection.columnIndex, horizontal.value, viewport)
                    horizontal.scrollTo(offset.coerceAtMost(columns.offsets[selection.columnIndex] - inset))
                }
            }
        }
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .focusRequester(focus)
                    .onFocusChanged { gridFocused = it.isFocused }
                    .focusOutline()
                    .semantics {
                        contentDescription = "Query results"
                        collectionInfo = CollectionInfo(result.rows.size, result.columns.size)
                        selection?.let {
                            stateDescription =
                                if (it.multiple) {
                                    it.summary
                                } else {
                                    "Row ${pageStart + it.rowIndex + 1}, ${it.columnLabel}, " +
                                        "${it.columnType}, ${it.value.accessibleValue()}"
                                }
                        }
                    }.onPointerEvent(PointerEventType.Press, PointerEventPass.Initial) {
                        shiftClick = it.keyboardModifiers.isShiftPressed
                    }.onPreviewKeyEvent { event ->
                        if (!gridFocused || input != null || event.type != KeyEventType.KeyDown) {
                            return@onPreviewKeyEvent false
                        }
                        val action = manager?.findAction(event) ?: bindings.findAction(event)
                        if (action == EditorActions.FIND) {
                            find()
                            return@onPreviewKeyEvent true
                        }
                        if (editable && (action == EditorActions.UNDO || action == EditorActions.REDO)) {
                            move(action == EditorActions.REDO)
                            return@onPreviewKeyEvent true
                        }
                        if (editable && selection != null && primaryShortcut(Key.V).matches(event)) {
                            paste()
                            return@onPreviewKeyEvent true
                        }
                        if (selection != null && primaryShortcut(Key.C).matches(event)) {
                            copy()
                            return@onPreviewKeyEvent true
                        }
                        val row = selection?.rowIndex ?: 0
                        val col = selection?.columnIndex ?: 0
                        val command = event.isMetaPressed || event.isCtrlPressed
                        val page = (list.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
                        when (event.key) {
                            Key.DirectionRight -> {
                                select(row, col + 1, event.isShiftPressed)
                            }

                            Key.DirectionLeft -> {
                                select(row, col - 1, event.isShiftPressed)
                            }

                            Key.DirectionDown -> {
                                select(row + 1, col, event.isShiftPressed)
                            }

                            Key.DirectionUp -> {
                                select(row - 1, col, event.isShiftPressed)
                            }

                            Key.PageUp -> {
                                select(row - page, col, event.isShiftPressed)
                            }

                            Key.PageDown -> {
                                select(row + page, col, event.isShiftPressed)
                            }

                            Key.MoveHome -> {
                                select(if (command) 0 else row, 0, event.isShiftPressed)
                            }

                            Key.MoveEnd -> {
                                select(
                                    if (command) result.rows.lastIndex else row,
                                    result.columns.lastIndex,
                                    event.isShiftPressed,
                                )
                            }

                            Key.Enter, Key.NumPadEnter -> {
                                if (canEdit) startEdit() else select(row, col, false)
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
                    }.focusable()
                    .horizontalScroll(horizontal),
        ) {
            ResultRow(columns, visible, horizontal, "#", true, colors.surfaceContainer, frozen) { index ->
                val column = result.columns[index]
                val field = projection.fields[index]
                Box(Modifier.width(widths[index]).height(gridHeaderHeight())) {
                    HeaderResultCell(
                        column.label,
                        column.typeName,
                        widths[index],
                        if (layout.sort == field) layout.descending else null,
                    ) { change(layout.cycle(field)) }
                    VerticalDragHandle(
                        { delta -> change(layout.resize(field, widths[index].value + delta.value)) },
                        Modifier.align(Alignment.CenterEnd).semantics { contentDescription = "Resize ${column.label}" },
                    )
                }
            }
            LazyColumn(state = list, modifier = Modifier.weight(1f)) {
                itemsIndexed(result.rows) { rowIndex, row ->
                    val fill = if (rowIndex % 2 == 1) colors.surface else colors.background
                    val original = projection.rows[rowIndex]
                    val deleted = original in draft?.deletes.orEmpty()
                    val changed = draft?.updates?.get(original)
                    val mark =
                        when {
                            deleted -> "−"
                            changed != null -> "*"
                            else -> ""
                        }
                    val background = if (deleted) colors.warning.copy(alpha = 0.16f) else fill
                    ResultRow(
                        columns,
                        visible,
                        horizontal,
                        "$mark${pageStart + rowIndex + 1}",
                        false,
                        background,
                        frozen,
                    ) { index ->
                        val active = selection?.rowIndex == rowIndex && selection.columnIndex == index
                        if (input != null && active) {
                            InlineGridCell(widths[index], selection, input, finish)
                        } else {
                            DataResultCell(
                                rowIndex = rowIndex,
                                columnIndex = index,
                                value = row.getOrNull(index),
                                width = widths[index],
                                changed = projection.fields[index] in changed.orEmpty(),
                                selected = selection != null && rowIndex in selection.rows && index in selection.fields,
                                active = active,
                                onClick = {
                                    focus.requestFocus()
                                    if (active && canEdit && !shiftClick) {
                                        startEdit()
                                    } else {
                                        select(rowIndex, index, shiftClick)
                                    }
                                    shiftClick = false
                                },
                            )
                        }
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
                    .padding(top = gridHeaderHeight()),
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
    frozen: Boolean,
    cell: @Composable (Int) -> Unit,
) {
    val density = LocalDensity.current
    Row(Modifier.background(fill)) {
        Box(Modifier.zIndex(1f).offset { IntOffset(horizontal.value, 0) }.background(fill)) {
            RowNumberCell(number, header)
        }
        val start = if (frozen) 1 else 0
        if (frozen) {
            Box(Modifier.zIndex(1f).offset { IntOffset(horizontal.value, 0) }.background(fill)) { cell(0) }
        }
        val gap = (columns.offsets[visible.first] - columns.offsets[start]).coerceAtLeast(0)
        Spacer(Modifier.width(with(density) { gap.toDp() }))
        for (index in visible) if (index >= start) cell(index)
        val after = columns.offsets.last() - columns.offsets[visible.last + 1]
        Spacer(Modifier.width(with(density) { after.toDp() }))
    }
}

@Composable
private fun gridHeaderHeight(): Dp =
    Dimensions.databaseResultHeaderHeight.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)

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
                        gridHeaderHeight()
                    } else {
                        LocalGridRowHeight.current
                    },
                ).border(Dimensions.editorGuideWidth.dp, colors.borderSubtle)
                .padding(horizontal = Spacing.xs.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(
            text = text,
            color = colors.textSecondary,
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
    descending: Boolean?,
    sort: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val direction =
        when (descending) {
            null -> "Unsorted"
            false -> "Ascending"
            true -> "Descending"
        }
    val action =
        when (descending) {
            null -> "Sort loaded rows ascending"
            false -> "Sort loaded rows descending"
            true -> "Restore original order"
        }
    Column(
        modifier =
            Modifier
                .width(width)
                .height(gridHeaderHeight())
                .background(if (descending == null) Color.Transparent else colors.treeSelectionBackground)
                .focusOutline(colors.textLink)
                .semantics {
                    heading()
                    stateDescription = "$direction, loaded rows only"
                }.clickable(role = Role.Button, onClickLabel = action, onClick = sort)
                .border(Dimensions.editorGuideWidth.dp, colors.borderSubtle)
                .padding(horizontal = Spacing.sm.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f, fill = false),
                color = colors.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = JetaProgFonts.codeFont,
                lineHeight = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (descending != null) {
                Icon(
                    if (descending) Icons.Default.ArrowDownward else Icons.Default.ArrowUpward,
                    contentDescription = null,
                    tint = colors.treeForeground,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
            }
        }
        Text(
            text = if (descending == null) typeName else "Local · $typeName",
            color = if (descending == null) colors.textSecondary else colors.treeForeground,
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
    rowIndex: Int,
    columnIndex: Int,
    value: String?,
    width: Dp,
    changed: Boolean,
    selected: Boolean,
    active: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()

    val background =
        when {
            selected -> colors.treeSelectionBackground
            changed -> colors.warning.copy(alpha = 0.2f)
            isHovered -> colors.treeHoverBackground
            else -> Color.Transparent
        }

    Box(
        modifier =
            Modifier
                .width(width)
                .height(LocalGridRowHeight.current)
                .background(background)
                .border(
                    Dimensions.editorGuideWidth.dp,
                    if (active) colors.textLink else colors.borderSubtle,
                ).hoverable(interactionSource)
                .focusProperties { canFocus = false }
                .semantics {
                    this.selected = selected
                    collectionItemInfo = CollectionItemInfo(rowIndex, 1, columnIndex, 1)
                    if (value.isNullOrEmpty() || value == "NULL") stateDescription = value.accessibleValue()
                }.clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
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
                    color = colors.textSecondary,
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
    onRecord: () -> Unit,
    cell: SelectedCell,
    pageStart: Int,
    compact: Boolean,
    onPaste: (() -> Unit)?,
    onCopy: () -> Unit,
    onEdit: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val height = if (compact) Dimensions.inputHeight + Spacing.sm else Dimensions.databaseCellInspectorHeight
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .height(height.dp)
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
                text =
                    if (cell.multiple) {
                        cell.summary
                    } else {
                        "Row ${pageStart + cell.rowIndex + 1} · ${cell.columnLabel} (${cell.columnType})"
                    },
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = JetaProgFonts.codeFont,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (onPaste != null) {
                ToolWindowButton(Icons.Default.ContentPaste, onPaste, "Paste cells")
            }
            if (!cell.multiple) IntelliJButton("Record", onRecord)
            if (onEdit != null) {
                IntelliJButton("Edit…", onEdit)
            }
            ToolWindowButton(
                icon = Icons.Default.ContentCopy,
                onClick = onCopy,
                contentDescription = if (cell.multiple) "Copy selected cells" else "Copy cell value",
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
                    text = if (cell.multiple) "Copy as tab-separated text" else cell.value ?: "NULL",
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

private fun String?.accessibleValue(): String =
    when (this) {
        null -> "SQL NULL"
        "" -> "Empty string"
        "NULL" -> "Text NULL"
        else -> cellPreview()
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

@Composable
private fun RecordDialog(
    result: DatabaseQueryResult,
    row: Int,
    dismiss: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    IntelliJDialog(onDismissRequest = dismiss) {
        Column(Modifier.padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
            Text("Record ${row + 1} · ${result.columns.size} fields", color = colors.textPrimary)
            LazyColumn(Modifier.weight(1f, fill = false)) {
                itemsIndexed(result.columns) { index, column ->
                    val value = result.rows[row].getOrNull(index)
                    Text(
                        "${column.label} · ${column.typeName}",
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = Spacing.md.dp),
                    )
                    val json =
                        remember(value) {
                            if (value != null && (value.startsWith("{") || value.startsWith("[")) &&
                                !value.endsWith("…")
                            ) {
                                runCatching { Json.parseToJsonElement(value) }.getOrNull()
                            } else {
                                null
                            }
                        }
                    var expanded by remember(value) { mutableStateOf(false) }
                    if (json != null) {
                        IntelliJButton(if (expanded) "Show raw" else "Expand JSON", { expanded = !expanded })
                    }
                    SelectionContainer {
                        Text(
                            if (json != null && expanded) {
                                prettyJson.encodeToString(JsonElement.serializer(), json)
                            } else {
                                value?.ifEmpty { "(empty string)" } ?: "NULL"
                            },
                            color = colors.textPrimary,
                            fontFamily = JetaProgFonts.codeFont,
                        )
                    }
                }
            }
            IntelliJButton("Close", dismiss)
        }
    }
}

private val prettyJson = Json { prettyPrint = true }
