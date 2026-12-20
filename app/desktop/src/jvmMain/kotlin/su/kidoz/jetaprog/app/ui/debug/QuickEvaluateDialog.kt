package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ListDragHandle
import su.kidoz.jetaprog.app.ui.components.ListDragKey
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.listDrag
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.panels.SearchOptionToggle
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.TextSearchMatcher
import su.kidoz.jetaprog.editor.search.TextSearchQuery
import kotlin.time.Duration.Companion.seconds

@Composable
internal fun QuickEvaluateDialog(
    evaluation: QuickEvaluation,
    dispatch: (DebugIntent) -> Unit,
    watchedExpressions: Set<String>,
    history: List<String> = emptyList(),
    pins: List<String> = emptyList(),
    onFocusWatch: (String) -> Unit,
) {
    IntelliJDialog(
        onDismissRequest = { dispatch(DebugIntent.CloseQuickEvaluate) },
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = Dimensions.dialogNewProjectWidth.dp,
    ) {
        QuickEvaluateContent(evaluation, dispatch, watchedExpressions, history, pins, onFocusWatch)
    }
}

@Composable
internal fun QuickEvaluateContent(
    evaluation: QuickEvaluation,
    dispatch: (DebugIntent) -> Unit,
    watchedExpressions: Set<String> = emptySet(),
    history: List<String> = emptyList(),
    pins: List<String> = emptyList(),
    onFocusWatch: (String) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val focus = remember { FocusRequester() }
    var input by remember { mutableStateOf(evaluation.expression) }
    val expression = input.trim()
    val ready = expression.isNotEmpty() && !evaluation.loading
    val evaluate: () -> Unit = {
        if (ready) dispatch(DebugIntent.EvaluateExpression(expression))
    }
    val prefill: (String) -> Unit = { next ->
        input = next
        focus.requestFocus()
        dispatch(DebugIntent.OpenQuickEvaluate(next))
    }
    val actions =
        DebugRowActions(watchedExpressions, dispatch, openQuickEvaluate = prefill) { existing ->
            dispatch(DebugIntent.CloseQuickEvaluate)
            onFocusWatch(existing)
        }
    LaunchedEffect(focus) { focus.requestFocus() }
    Column(Modifier.fillMaxWidth().padding(Spacing.lg.dp), verticalArrangement = Arrangement.spacedBy(Spacing.md.dp)) {
        Text("Quick Evaluate", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
        QuickEvaluateInput(
            input = input,
            onValueChange = { input = it },
            focus = focus,
            history = history,
            pins = pins,
            loading = evaluation.loading,
            evaluate = evaluate,
            recall = prefill,
            rowActions = actions,
        )
        if (evaluation.loading) {
            Text("Evaluating…", color = colors.textSecondary)
        } else if (evaluation.expression == expression) {
            QuickEvaluateResult(evaluation, actions)
        }
        HorizontalDivider(color = colors.border)
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            if (expression in watchedExpressions) {
                IntelliJButton(
                    "Focus Existing Watch",
                    { actions.focus(expression) },
                    enabled = ready,
                )
            } else {
                IntelliJButton(
                    "Add to Watches",
                    { dispatch(DebugIntent.AddWatch(expression)) },
                    enabled = ready,
                )
                IntelliJButton(
                    "Add as Disabled Watch",
                    { dispatch(DebugIntent.AddWatch(expression, enabled = false)) },
                    enabled = ready,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                IntelliJButton("Close", { dispatch(DebugIntent.CloseQuickEvaluate) })
                IntelliJButton("Evaluate", evaluate, style = ButtonStyle.PRIMARY, enabled = ready)
            }
        }
    }
}

private val historyUpShortcut = KeyboardShortcut(Key.DirectionUp, alt = true)
private val historyDownShortcut = KeyboardShortcut(Key.DirectionDown, alt = true)
private val removeHistoryShortcut = KeyboardShortcut(Key.Delete, shift = true)
private val matchCaseShortcut = KeyboardShortcut(Key.C, alt = true, meta = DefaultKeymap.isMac)
private val wholeWordsShortcut = KeyboardShortcut(Key.W, alt = true, meta = DefaultKeymap.isMac)
private val regexShortcut = KeyboardShortcut(Key.R, alt = true, meta = DefaultKeymap.isMac)
private val clearSearchShortcut = KeyboardShortcut(Key.X, alt = true, meta = DefaultKeymap.isMac)
private val resetOptionsShortcut = clearSearchShortcut.copy(shift = true)
private val previewShortcut = KeyboardShortcut(Key.F1)
private val nextPreviewMatch = KeyboardShortcut(Key.F3)
private val previousPreviewMatch = KeyboardShortcut(Key.F3, shift = true)
private val watchShortcut = KeyboardShortcut(Key.Enter, shift = true)
private val watchNumPadShortcut = watchShortcut.copy(key = Key.NumPadEnter)
private val pinHistoryShortcut = KeyboardShortcut(Key.P, ctrl = !DefaultKeymap.isMac, meta = DefaultKeymap.isMac)

@Composable
private fun QuickEvaluateInput(
    input: String,
    onValueChange: (String) -> Unit,
    focus: FocusRequester,
    history: List<String>,
    pins: List<String>,
    loading: Boolean,
    evaluate: () -> Unit,
    recall: (String) -> Unit,
    rowActions: DebugRowActions,
) {
    val available = (pins.isNotEmpty() || history.isNotEmpty()) && !loading
    var expanded by remember(available) { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.onSizeChanged { size = it }) {
        IntelliJTextField(
            value = input,
            onValueChange = onValueChange,
            label = "C# expression",
            placeholder = "e.g. count + 1",
            inputModifier =
                Modifier
                    .focusRequester(focus)
                    .onFocusChanged { fieldFocused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (!fieldFocused || event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            available && historyDownShortcut.matches(event) -> expanded = true
                            event.key == Key.Enter || event.key == Key.NumPadEnter -> evaluate()
                            else -> return@onPreviewKeyEvent false
                        }
                        true
                    },
            trailingContent = {
                ToolWindowButton(
                    Icons.Default.History,
                    { expanded = true },
                    "Expression history",
                    enabled = available,
                    showTooltip = !expanded,
                    tooltipText = "Expression history (${historyDownShortcut.toDisplayString(DefaultKeymap.isMac)})",
                    modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                )
            },
        )
        if (expanded) {
            ExpressionHistoryPopup(
                size = size,
                history = history,
                pins = pins,
                recall = recall,
                rowActions = rowActions,
                onDismiss = {
                    expanded = false
                    focus.requestFocus()
                },
            )
        }
    }
}

private data class HistoryResults(
    val hits: Map<String, List<IntRange>> = emptyMap(),
    val error: String? = null,
)

// Let cancellation interrupt backtracking within a single long expression.
private class HistoryRegexInput(
    private val text: String,
    private val checkActive: () -> Unit,
) : CharSequence by text {
    private var reads = 0

    override fun get(index: Int): Char {
        if (++reads % 4096 == 0) checkActive()
        return text[index]
    }

    override fun toString(): String = text
}

private fun matchHistory(
    expressions: Set<String>,
    filter: TextSearchQuery,
    checkActive: () -> Unit = {},
): HistoryResults {
    if (filter.query.isEmpty()) return HistoryResults(expressions.associateWith { emptyList() })
    val pattern = TextSearchMatcher.compile(filter) ?: return HistoryResults(error = "Invalid regular expression")
    val hits = mutableMapOf<String, List<IntRange>>()
    for (expression in expressions) {
        checkActive()
        val input = if (filter.regex) HistoryRegexInput(expression, checkActive) else expression
        val ranges =
            pattern
                .findAll(input)
                .map { it.range }
                .filterNot { it.isEmpty() }
                .toList()
        if (ranges.isNotEmpty()) hits[expression] = ranges
    }
    return HistoryResults(hits)
}

@Composable
private fun historyResults(
    history: List<String>,
    pins: List<String>,
    filter: TextSearchQuery,
): HistoryResults? {
    val expressions = remember(history, pins) { (history + pins).toSet() }
    if (!filter.regex || filter.query.isEmpty()) {
        return remember(expressions, filter) { matchHistory(expressions, filter) }
    }
    var results by remember(expressions, filter) { mutableStateOf<HistoryResults?>(null) }
    LaunchedEffect(expressions, filter) {
        results =
            withContext(Dispatchers.Default) {
                try {
                    withTimeoutOrNull(2.seconds) { matchHistory(expressions, filter) { ensureActive() } }
                        ?: HistoryResults(error = "Search timed out. Simplify the expression.")
                } catch (_: StackOverflowError) {
                    HistoryResults(error = "Regular expression is too complex")
                }
            }
    }
    return results
}

private sealed interface HistoryRow {
    data class Expression(
        val text: String,
    ) : HistoryRow

    data class Action(
        val label: String,
        val intent: DebugIntent,
    ) : HistoryRow
}

private fun historyActions(
    query: String,
    hasPins: Boolean,
    hasRecent: Boolean,
): List<HistoryRow.Action> =
    when {
        query.isNotEmpty() -> {
            emptyList()
        }

        hasPins && hasRecent -> {
            listOf(
                HistoryRow.Action("Clear Unpinned History", DebugIntent.ClearUnpinnedEvaluationHistory),
                HistoryRow.Action("Clear All History", DebugIntent.ClearEvaluationHistory),
            )
        }

        else -> {
            listOf(HistoryRow.Action("Clear History", DebugIntent.ClearEvaluationHistory))
        }
    }

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun ExpressionHistoryPopup(
    size: IntSize,
    history: List<String>,
    pins: List<String>,
    recall: (String) -> Unit,
    rowActions: DebugRowActions,
    onDismiss: () -> Unit,
) {
    var filter by remember { mutableStateOf(TextSearchQuery("")) }
    val query = filter.query
    val results = historyResults(history, pins, filter)
    val hits = results?.hits.orEmpty()
    val visiblePins = remember(pins, hits) { pins.filter { it in hits } }
    val matches =
        remember(history, visiblePins, hits) {
            (visiblePins + history.filter { it in hits }).map { HistoryRow.Expression(it) }
        }
    val actions = historyActions(query, pins.isNotEmpty(), history.isNotEmpty())
    val rows = matches + actions
    // Keep the selected expression across option changes, but never activate stale results while searching.
    var requested by remember(query) { mutableStateOf<HistoryRow?>(null) }
    var previewEntry by remember(query) { mutableStateOf<HistoryRow.Expression?>(null) }
    val selection = requested?.takeIf { it in rows } ?: matches.firstOrNull()
    val preview = previewEntry?.takeIf { it == selection }
    LaunchedEffect(rows, results != null) {
        if (results != null && requested != selection) {
            requested = selection
            previewEntry = null
        }
    }
    val previewScroll = remember(preview) { ScrollState(0) }
    // A step can reveal a single match again after manual scrolling.
    var previewStep by remember(preview, filter) { mutableIntStateOf(0) }
    val search = remember { FocusRequester() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var failedCopy by remember(filter) { mutableStateOf<String?>(null) }
    val dispatch = rowActions.dispatch

    fun select(row: HistoryRow?) {
        if (row != previewEntry) previewEntry = null
        requested = row
        search.requestFocus()
    }

    fun applyOptions(next: TextSearchQuery) {
        filter = next
        search.requestFocus()
    }

    val toggleMatchCase = { applyOptions(filter.copy(caseSensitive = !filter.caseSensitive)) }
    val toggleWholeWords = { applyOptions(filter.copy(wholeWord = !filter.wholeWord)) }
    val toggleRegex = { applyOptions(filter.copy(regex = !filter.regex)) }
    val clearSearch = { applyOptions(filter.copy(query = "")) }
    val defaultFilter = TextSearchQuery(query)
    val canResetOptions = filter != defaultFilter
    val resetOptions = { applyOptions(defaultFilter) }

    fun togglePreview(entry: HistoryRow.Expression) {
        select(entry)
        previewEntry = if (preview == entry) null else entry
    }

    fun moveMatch(direction: Int) {
        if (preview == null || query.isEmpty()) return
        previewStep += direction
        search.requestFocus()
    }

    fun pagePreview(direction: Int) {
        scope.launch { previewScroll.scrollBy(direction * previewScroll.viewportSize.toFloat()) }
    }

    fun copyExpression(entry: HistoryRow.Expression) {
        select(entry)
        scope.launch {
            failedCopy = if (clipboard.copyDebugText(entry.text)) null else entry.text
        }
    }

    fun addDisabledWatch(entry: HistoryRow.Expression) {
        if (entry.text in rowActions.watched) return
        select(entry)
        dispatch(DebugIntent.AddWatch(entry.text, enabled = false))
    }

    fun togglePin(entry: HistoryRow.Expression) {
        select(entry)
        dispatch(DebugIntent.SetEvaluationHistoryPinned(entry.text, entry.text !in pins))
    }

    fun movePin(
        index: Int,
        target: Int,
    ) {
        if (index !in visiblePins.indices || target !in visiblePins.indices) return
        select(matches[index])
        val earlier = visiblePins[minOf(index, target)]
        val later = visiblePins[maxOf(index, target)]
        dispatch(DebugIntent.SwapPinnedEvaluations(earlier, later))
    }

    fun removeEntry(entry: HistoryRow.Expression) {
        if (history.size + pins.size == 1) {
            onDismiss()
        } else {
            if (selection == entry || selection is HistoryRow.Action) {
                val index = matches.indexOf(entry)
                select(matches.getOrNull(index + 1) ?: matches.getOrNull(index - 1))
            } else {
                search.requestFocus()
            }
        }
        dispatch(DebugIntent.RemoveEvaluationHistoryEntry(entry.text))
    }

    fun activate(row: HistoryRow) {
        onDismiss()
        when (row) {
            is HistoryRow.Expression -> recall(row.text)
            is HistoryRow.Action -> dispatch(row.intent)
        }
    }

    Popup(
        offset = IntOffset(0, size.height),
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            val selected = rows.indexOf(selection)
            val entry = selection as? HistoryRow.Expression
            when {
                historyUpShortcut.matches(event) -> movePin(selected, selected - 1)
                historyDownShortcut.matches(event) -> movePin(selected, selected + 1)
                watchShortcut.matches(event) || watchNumPadShortcut.matches(event) -> entry?.let(::addDisabledWatch)
                matchCaseShortcut.matches(event) -> toggleMatchCase()
                wholeWordsShortcut.matches(event) -> toggleWholeWords()
                regexShortcut.matches(event) -> toggleRegex()
                query.isNotEmpty() && clearSearchShortcut.matches(event) -> clearSearch()
                canResetOptions && resetOptionsShortcut.matches(event) -> resetOptions()
                previewShortcut.matches(event) -> entry?.let(::togglePreview)
                nextPreviewMatch.matches(event) -> moveMatch(1)
                previousPreviewMatch.matches(event) -> moveMatch(-1)
                preview != null && event.key == Key.Escape -> previewEntry = null
                preview != null && event.key == Key.PageDown -> pagePreview(1)
                preview != null && event.key == Key.PageUp -> pagePreview(-1)
                event.isCopyExpressionShortcut() -> entry?.let(::copyExpression)
                pinHistoryShortcut.matches(event) -> entry?.let(::togglePin)
                removeHistoryShortcut.matches(event) -> entry?.let(::removeEntry)
                event.key == Key.Escape || event.key == Key.Tab -> onDismiss()
                event.key == Key.Enter || event.key == Key.NumPadEnter -> selection?.let(::activate)
                event.key == Key.DirectionDown -> select(rows.getOrNull(selected + 1) ?: rows.firstOrNull())
                event.key == Key.DirectionUp -> select(rows.getOrNull(selected - 1) ?: rows.lastOrNull())
                query.isEmpty() && event.key == Key.MoveHome -> select(rows.firstOrNull())
                query.isEmpty() && event.key == Key.MoveEnd -> select(rows.lastOrNull())
                else -> return@Popup false
            }
            true
        },
    ) {
        val colors = LocalIntelliJColors.current
        val selected = rows.indexOf(selection)
        var draggedPin by remember { mutableStateOf<String?>(null) }
        val highlighted = draggedPin?.let { HistoryRow.Expression(it) } ?: selection
        val list = rememberLazyListState()
        val shortcut = removeHistoryShortcut.toDisplayString(DefaultKeymap.isMac)
        val watchTooltip = "Add as Disabled Watch (${watchShortcut.toDisplayString(DefaultKeymap.isMac)})"
        val pinShortcut = pinHistoryShortcut.toDisplayString(DefaultKeymap.isMac)
        LaunchedEffect(search) { search.requestFocus() }
        LaunchedEffect(rows, selected, preview) { if (selected >= 0) list.revealSelection(selected) }
        Column(
            Modifier
                .width(with(LocalDensity.current) { size.width.toDp() })
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(bottom = Spacing.xs.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(Spacing.sm.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJTextField(
                    value = query,
                    onValueChange = { filter = filter.copy(query = it) },
                    placeholder = "Search history",
                    error = results?.error,
                    inputModifier = Modifier.focusRequester(search).semantics { contentDescription = "Search history" },
                    modifier = Modifier.weight(1f),
                    trailingContent = {
                        if (query.isNotEmpty()) {
                            HistorySearchActions(
                                count = matches.size.takeIf { results != null && results.error == null },
                                total = pins.size + history.size,
                                onClear = clearSearch,
                            )
                        }
                    },
                )
                SearchOptionToggle("Aa", "Match case", filter.caseSensitive, toggleMatchCase)
                SearchOptionToggle("W", "Whole words", filter.wholeWord, toggleWholeWords)
                SearchOptionToggle(".*", "Regular expression", filter.regex, toggleRegex)
                ToolWindowButton(
                    Icons.Default.RestartAlt,
                    resetOptions,
                    "Reset search options",
                    enabled = canResetOptions,
                    tooltipText = "Reset search options (${resetOptionsShortcut.toDisplayString(DefaultKeymap.isMac)})",
                )
            }
            LazyColumn(
                state = list,
                modifier =
                    Modifier.weight(1f, fill = false).listDrag(
                        list,
                        visiblePins,
                        lastDropIndex = visiblePins.lastIndex,
                        onDragSource = { draggedPin = it },
                    ) { source, target ->
                        select(HistoryRow.Expression(source))
                        dispatch(DebugIntent.MovePinnedEvaluation(source, target, visiblePins))
                    },
            ) {
                if (matches.isEmpty() && results?.error == null) {
                    item {
                        Text(
                            if (results == null) "Searching…" else "No matching expressions",
                            color = colors.textSecondary,
                            modifier = Modifier.padding(Spacing.sm.dp),
                        )
                    }
                }
                itemsIndexed(
                    matches,
                    key = { index, entry ->
                        if (index in visiblePins.indices) {
                            ListDragKey(entry.text)
                        } else {
                            entry.text
                        }
                    },
                ) { index, entry ->
                    val expression = entry.text
                    val pinned = index in visiblePins.indices
                    val movable = pinned && visiblePins.size > 1
                    var clipped by remember(size.width, movable) { mutableStateOf(false) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (movable) ListDragHandle("Reorder pin $expression")
                        val isSelected = highlighted == entry
                        PopupListRow(selected = isSelected, onClick = { activate(entry) }) {
                            HistoryLabel(
                                historyText(expression, hits.getValue(expression), isSelected),
                                Modifier.weight(1f),
                            ) { clipped = it }
                            val expanded = preview == entry
                            if (clipped || expanded) {
                                ToolWindowButton(
                                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    { togglePreview(entry) },
                                    if (expanded) "Hide preview of $expression" else "Preview $expression",
                                    tooltipText = if (expanded) "Hide preview (F1)" else "Preview expression (F1)",
                                )
                            }
                            if (movable) {
                                PinMoveButtons(expression, index, visiblePins.lastIndex, ::movePin)
                            }
                            CopyExpressionButton(expression, retry = failedCopy == expression) {
                                copyExpression(entry)
                            }
                            val watched = expression in rowActions.watched
                            ToolWindowButton(
                                if (watched) Icons.Default.Check else Icons.Default.Add,
                                { addDisabledWatch(entry) },
                                if (watched) "$expression already in Watches" else "Add $expression as disabled watch",
                                enabled = !watched,
                                tooltipText = if (watched) "Already in Watches" else watchTooltip,
                            )
                            val action = if (pinned) "Unpin" else "Pin"
                            ToolWindowButton(
                                if (pinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                                { togglePin(entry) },
                                "$action $expression",
                                tint = if (pinned) colors.accent else colors.iconDefault,
                                tooltipText = "$action expression ($pinShortcut)",
                            )
                            ToolWindowButton(
                                Icons.Default.Close,
                                { removeEntry(entry) },
                                "Remove $expression from history",
                                tooltipText = "Remove from history ($shortcut)",
                            )
                        }
                    }
                }
                itemsIndexed(actions) { index, action ->
                    if (index == 0) {
                        HorizontalDivider(Modifier.padding(vertical = Spacing.xs.dp), color = colors.divider)
                    }
                    PopupListRow(selected = highlighted == action, onClick = { activate(action) }) {
                        Text(action.label, color = colors.textPrimary)
                    }
                }
            }
            preview?.let {
                HistoryPreview(it.text, hits.getValue(it.text), filter, previewScroll, previewStep, ::moveMatch)
            }
        }
    }
}

@Composable
private fun HistorySearchActions(
    count: Int?,
    total: Int,
    onClear: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
    ) {
        if (count != null) {
            val noun = if (total == 1) "expression" else "expressions"
            Text(
                "$count of $total $noun",
                modifier = Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
                color = LocalIntelliJColors.current.textSecondary,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
        }
        ToolWindowButton(
            Icons.Default.Close,
            onClear,
            "Clear search",
            tooltipText = "Clear search (${clearSearchShortcut.toDisplayString(DefaultKeymap.isMac)})",
        )
    }
}

@Composable
private fun historyText(
    expression: String,
    matches: List<IntRange>,
    selected: Boolean,
    current: Int? = null,
): AnnotatedString {
    val colors = LocalIntelliJColors.current
    return remember(expression, matches, selected, current, colors) {
        if (matches.isEmpty()) return@remember AnnotatedString(expression)
        val active =
            SpanStyle(
                background = colors.findMatchStripe,
                color = colors.buttonPrimaryForeground,
                fontWeight = FontWeight.Bold,
            )
        val other = active.copy(background = colors.accentSubtle, color = colors.textPrimary)
        buildAnnotatedString {
            append(expression)
            matches.forEachIndexed { index, match ->
                val style = if (selected && (current == null || current == index)) active else other
                addStyle(style, match.first, match.last + 1)
            }
        }
    }
}

private const val HISTORY_CONTEXT = 16

// Keep the first match visible, retaining nearby code when the full prefix would be clipped.
private fun AnnotatedString.historySnippet(fits: (AnnotatedString) -> Boolean): AnnotatedString {
    val first = spanStyles.firstOrNull() ?: return this
    if (first.start == 0) return this
    val ellipsis = AnnotatedString("…")

    fun showsMatch(start: Int): Boolean {
        val prefix = if (start == 0) subSequence(0, first.end) else ellipsis + subSequence(start, first.end)
        return fits(if (first.end == length) prefix else prefix + ellipsis)
    }

    val lineStart = text.lastIndexOf('\n', first.start) + 1
    if (lineStart == 0 && showsMatch(0)) return this
    var start = maxOf(lineStart, first.start - HISTORY_CONTEXT)
    if (start > lineStart) {
        // Prefer a complete member name and avoid cutting through a surrogate pair.
        val dot = text.indexOf('.', start)
        if (dot in start until first.start - 1) start = dot + 1
        if (text[start].isLowSurrogate()) start++
    }
    if (start == 0 || !showsMatch(start)) start = first.start
    return ellipsis + subSequence(start, length)
}

@Composable
private fun HistoryLabel(
    full: AnnotatedString,
    modifier: Modifier,
    onClipped: (Boolean) -> Unit,
) {
    val style = LocalTextStyle.current.copy(fontFamily = JetaProgFonts.codeFont)
    BoxWithConstraints(modifier) {
        val label =
            if (full.spanStyles.isEmpty()) {
                full
            } else {
                val width = constraints.maxWidth
                val measure = rememberTextMeasurer()
                remember(full, width, style, measure) {
                    full.historySnippet { measure.measure(it, style, softWrap = false).size.width <= width }
                }
            }
        val shortened = label != full
        Text(
            label,
            style = style,
            color = LocalIntelliJColors.current.textPrimary,
            modifier = if (shortened) Modifier.clearAndSetSemantics { text = full } else Modifier,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { onClipped(shortened || it.hasVisualOverflow || it.isLineEllipsized(0)) },
        )
    }
}

@Composable
private fun HistoryPreview(
    expression: String,
    matches: List<IntRange>,
    filter: TextSearchQuery,
    scroll: ScrollState,
    step: Int,
    move: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val current = if (matches.isEmpty()) null else step.mod(matches.size)
    val text = historyText(expression, matches, selected = true, current = current)
    var layout by remember(scroll) { mutableStateOf<TextLayoutResult?>(null) }
    // An option change should reveal the current hit even if its offsets are unchanged.
    LaunchedEffect(scroll, layout, step, filter) {
        val result = layout ?: return@LaunchedEffect
        if (current == null) return@LaunchedEffect
        val match = matches[current]
        val top = result.getLineTop(result.getLineForOffset(match.first)).toInt()
        val bottom = result.getLineBottom(result.getLineForOffset(match.last)).toInt()
        if (top < scroll.value || bottom > scroll.value + scroll.viewportSize) scroll.scrollTo(top)
    }
    HorizontalDivider(color = colors.divider)
    val scrollable = scroll.canScrollForward || scroll.canScrollBackward
    Column(Modifier.fillMaxWidth().padding(Spacing.sm.dp), verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Full expression", color = colors.textSecondary)
            Spacer(Modifier.weight(1f))
            if (scrollable) Text("Page Up / Page Down", color = colors.textSecondary)
            if (current != null) {
                Text(
                    "${current + 1} of ${matches.size}",
                    color = colors.textPrimary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                ToolWindowButton(Icons.Default.KeyboardArrowUp, { move(-1) }, "Previous match (Shift+F3)")
                ToolWindowButton(Icons.Default.KeyboardArrowDown, { move(1) }, "Next match (F3)")
            }
        }
        Box(Modifier.fillMaxWidth().heightIn(max = Dimensions.popupCompletionDocHeightMax.dp)) {
            Text(
                text,
                fontFamily = JetaProgFonts.codeFont,
                color = colors.textPrimary,
                onTextLayout = { layout = it },
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(end = Spacing.md.dp)
                        .verticalScroll(scroll)
                        .semantics { contentDescription = "Expression preview" },
            )
            if (scrollable) {
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd))
            }
        }
    }
}

@Composable
private fun PinMoveButtons(
    expression: String,
    index: Int,
    lastIndex: Int,
    move: (Int, Int) -> Unit,
) {
    ToolWindowButton(
        Icons.Default.ArrowUpward,
        { move(index, index - 1) },
        "Move pin $expression up",
        enabled = index > 0,
        tooltipText = "Move pin up (${historyUpShortcut.toDisplayString(DefaultKeymap.isMac)})",
    )
    ToolWindowButton(
        Icons.Default.ArrowDownward,
        { move(index, index + 1) },
        "Move pin $expression down",
        enabled = index < lastIndex,
        tooltipText = "Move pin down (${historyDownShortcut.toDisplayString(DefaultKeymap.isMac)})",
    )
}

@Composable
private fun QuickEvaluateResult(
    evaluation: QuickEvaluation,
    actions: DebugRowActions,
) {
    val value = evaluation.error ?: evaluation.result ?: return
    val colors = LocalIntelliJColors.current
    val title =
        when {
            evaluation.error != null -> "Evaluation failed"
            !evaluation.type.isNullOrBlank() -> "Result · ${evaluation.type}"
            else -> "Result"
        }
    val bounds = Modifier.heightIn(max = Dimensions.popupListMaxHeight.dp)
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
        Text(title, color = colors.textSecondary)
        if (evaluation.variables.isNotEmpty()) {
            VariableList(evaluation.variables, bounds, actions, rootExpression = evaluation.expression) {
                actions.dispatch(DebugIntent.ToggleEvaluationVariable(it))
            }
        } else {
            SelectionContainer {
                Text(
                    value,
                    fontFamily = JetaProgFonts.codeFont,
                    color = if (evaluation.error != null) colors.error else colors.textPrimary,
                    modifier = bounds.verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}
