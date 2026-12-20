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
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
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
import kotlinx.coroutines.launch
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

private data class HistoryFilter(
    val query: String = "",
    val matchCase: Boolean = false,
) {
    fun matches(expression: String): Boolean = indexIn(expression, 0) >= 0

    fun indexIn(
        expression: String,
        start: Int,
    ): Int = expression.indexOf(query, start, ignoreCase = !matchCase)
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
    var filter by remember { mutableStateOf(HistoryFilter()) }
    val query = filter.query
    val visiblePins = remember(pins, filter) { pins.filter(filter::matches) }
    val matches =
        remember(history, visiblePins, filter) {
            val recent = history.filter(filter::matches)
            (visiblePins + recent).map { HistoryRow.Expression(it) }
        }
    val actions = historyActions(query, pins.isNotEmpty(), history.isNotEmpty())
    val rows = matches + actions
    // Keep the same expression selected when pinning moves it. Commands have their own identities.
    var selection by remember(query) { mutableStateOf<HistoryRow?>(matches.firstOrNull()) }
    var preview by remember(query) { mutableStateOf<HistoryRow.Expression?>(null) }
    val previewScroll = remember(preview) { ScrollState(0) }
    // A step can reveal a single match again after manual scrolling.
    var previewStep by remember(preview, filter) { mutableIntStateOf(0) }
    val search = remember { FocusRequester() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var failedCopy by remember(filter) { mutableStateOf<String?>(null) }
    val dispatch = rowActions.dispatch

    fun select(row: HistoryRow?) {
        if (row != preview) preview = null
        selection = row
        search.requestFocus()
    }

    val toggleMatchCase: () -> Unit = {
        val next = filter.copy(matchCase = !filter.matchCase)
        filter = next
        val current = selection as? HistoryRow.Expression
        if (next.query.isNotEmpty() && (current == null || !next.matches(current.text))) {
            val first = pins.firstOrNull(next::matches) ?: history.firstOrNull(next::matches)
            select(first?.let { HistoryRow.Expression(it) })
        } else {
            search.requestFocus()
        }
    }

    fun togglePreview(entry: HistoryRow.Expression) {
        select(entry)
        preview = if (preview == entry) null else entry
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
                previewShortcut.matches(event) -> entry?.let(::togglePreview)
                nextPreviewMatch.matches(event) -> moveMatch(1)
                previousPreviewMatch.matches(event) -> moveMatch(-1)
                preview != null && event.key == Key.Escape -> preview = null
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
                    inputModifier = Modifier.focusRequester(search).semantics { contentDescription = "Search history" },
                    modifier = Modifier.weight(1f),
                )
                SearchOptionToggle("Aa", "Match case", filter.matchCase, toggleMatchCase)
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
                if (matches.isEmpty()) {
                    item {
                        Text(
                            "No matching expressions",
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
                                historyText(expression, historyMatches(expression, filter), isSelected),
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
            preview?.let { HistoryPreview(it.text, filter, previewScroll, previewStep, ::moveMatch) }
        }
    }
}

@Composable
private fun historyMatches(
    expression: String,
    filter: HistoryFilter,
): List<IntRange> =
    remember(expression, filter) {
        buildList {
            if (filter.query.isEmpty()) return@buildList
            var start = filter.indexIn(expression, 0)
            while (start >= 0) {
                val end = start + filter.query.length
                add(start until end)
                start = filter.indexIn(expression, end)
            }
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
    filter: HistoryFilter,
    scroll: ScrollState,
    step: Int,
    move: (Int) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val matches = historyMatches(expression, filter)
    val current = if (matches.isEmpty()) null else step.mod(matches.size)
    val text = historyText(expression, matches, selected = true, current = current)
    var layout by remember(scroll) { mutableStateOf<TextLayoutResult?>(null) }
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
