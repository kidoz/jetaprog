package su.kidoz.jetaprog.app.ui.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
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
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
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
    var query by remember { mutableStateOf("") }
    val visiblePins = remember(pins, query) { pins.filter { it.contains(query, ignoreCase = true) } }
    val matches =
        remember(history, visiblePins, query) {
            val recent = history.filter { it.contains(query, ignoreCase = true) }
            (visiblePins + recent).map { HistoryRow.Expression(it) }
        }
    val actions = historyActions(query, pins.isNotEmpty(), history.isNotEmpty())
    val rows = matches + actions
    // Keep the same expression selected when pinning moves it. Commands have their own identities.
    var selection by remember(query) { mutableStateOf<HistoryRow?>(matches.firstOrNull()) }
    val search = remember { FocusRequester() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var failedCopy by remember(query) { mutableStateOf<String?>(null) }
    val dispatch = rowActions.dispatch

    fun copyExpression(entry: HistoryRow.Expression) {
        selection = entry
        search.requestFocus()
        scope.launch {
            failedCopy = if (clipboard.copyDebugText(entry.text)) null else entry.text
        }
    }

    fun addDisabledWatch(entry: HistoryRow.Expression) {
        if (entry.text in rowActions.watched) return
        selection = entry
        search.requestFocus()
        dispatch(DebugIntent.AddWatch(entry.text, enabled = false))
    }

    fun togglePin(entry: HistoryRow.Expression) {
        selection = entry
        search.requestFocus()
        dispatch(DebugIntent.SetEvaluationHistoryPinned(entry.text, entry.text !in pins))
    }

    fun movePin(
        index: Int,
        target: Int,
    ) {
        if (index !in visiblePins.indices || target !in visiblePins.indices) return
        selection = matches[index]
        search.requestFocus()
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
                selection = matches.getOrNull(index + 1) ?: matches.getOrNull(index - 1)
            }
            search.requestFocus()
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
                event.isCopyExpressionShortcut() -> entry?.let(::copyExpression)
                pinHistoryShortcut.matches(event) -> entry?.let(::togglePin)
                removeHistoryShortcut.matches(event) -> entry?.let(::removeEntry)
                event.key == Key.Escape || event.key == Key.Tab -> onDismiss()
                event.key == Key.Enter || event.key == Key.NumPadEnter -> selection?.let(::activate)
                event.key == Key.DirectionDown -> selection = rows.getOrNull(selected + 1) ?: rows.firstOrNull()
                event.key == Key.DirectionUp -> selection = rows.getOrNull(selected - 1) ?: rows.lastOrNull()
                query.isEmpty() && event.key == Key.MoveHome -> selection = rows.firstOrNull()
                query.isEmpty() && event.key == Key.MoveEnd -> selection = rows.lastOrNull()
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
        LaunchedEffect(rows, selected) { if (selected >= 0) list.revealSelection(selected) }
        Column(
            Modifier
                .width(with(LocalDensity.current) { size.width.toDp() })
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
                .padding(bottom = Spacing.xs.dp),
        ) {
            IntelliJTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = "Search history",
                inputModifier = Modifier.focusRequester(search).semantics { contentDescription = "Search history" },
                modifier = Modifier.padding(Spacing.sm.dp),
            )
            LazyColumn(
                state = list,
                modifier =
                    Modifier.debugListDrag(
                        list,
                        visiblePins,
                        lastDropIndex = visiblePins.lastIndex,
                        onDragSource = { draggedPin = it },
                    ) { source, target ->
                        selection = HistoryRow.Expression(source)
                        search.requestFocus()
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
                            DebugDragKey(entry.text)
                        } else {
                            entry.text
                        }
                    },
                ) { index, entry ->
                    val expression = entry.text
                    val pinned = index in visiblePins.indices
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (pinned && visiblePins.size > 1) DebugDragHandle("Reorder pin $expression")
                        PopupListRow(selected = highlighted == entry, onClick = { activate(entry) }) {
                            Text(
                                expression,
                                modifier = Modifier.weight(1f),
                                color = colors.textPrimary,
                                fontFamily = JetaProgFonts.codeFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (pinned && visiblePins.size > 1) {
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
