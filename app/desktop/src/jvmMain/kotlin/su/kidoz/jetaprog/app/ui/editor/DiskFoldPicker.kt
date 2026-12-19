package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.PopupListRow
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.components.revealSelection
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val COPY_SUCCESS_MS = 2000L

internal val foldPickerKey = KeyboardShortcut(Key.DirectionDown, alt = true)

@Composable
internal fun FoldPickerTrigger(
    label: String,
    expanded: Boolean,
    backShortcut: KeyboardShortcut?,
    onOpen: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val name = "Choose matching fold"
    val key = foldPickerKey.takeUnless { it == backShortcut }?.toDisplayString(DefaultKeymap.isMac)
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    ToolWindowTooltip(if (key == null) name else "$name ($key)", enabled = !expanded) {
        Row(
            Modifier
                .background(if (hovered || expanded) colors.surfaceHover else Color.Transparent, shape)
                .focusOutline()
                .semantics {
                    contentDescription = name
                    stateDescription = "$label, ${if (expanded) "expanded" else "collapsed"}"
                    liveRegion = LiveRegionMode.Polite
                }.onPreviewKeyEvent {
                    if (it.isAltPressed || it.isCtrlPressed || it.isMetaPressed) return@onPreviewKeyEvent false
                    if (it.key != Key.DirectionDown && it.key != Key.DirectionUp) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyDown) onOpen()
                    true
                }.clickable(
                    interactionSource = interaction,
                    indication = null,
                    role = Role.DropdownList,
                    onClick = onOpen,
                ).padding(Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, maxLines = 1)
            Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(Dimensions.iconMd.dp), tint = colors.textSecondary)
        }
    }
}

@Composable
internal fun DiskFoldPicker(
    groups: DiskFoldNavigation,
    diff: DiskDiff,
    filePath: String,
    backShortcut: KeyboardShortcut?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    copyText: suspend (String) -> Boolean,
    locate: (Int) -> Unit,
) {
    var height by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        MatchingFoldButtons(groups.position, groups.total, backShortcut, expanded, { onExpandedChange(true) }) {
            locate(groups.move(it))
        }
        if (expanded) {
            FoldMenu(groups, diff, filePath, height, { onExpandedChange(false) }, copyText) { index ->
                onExpandedChange(false)
                locate(groups.choose(index))
            }
        }
    }
}

// Positions in the filtered list are local to the popup. Only original fold indices reach navigation.
private class FoldChoices(
    private val groups: DiskFoldNavigation,
    diff: DiskDiff,
) {
    // Opening the picker still formats only visible rows. Cache the bounded excerpts on first input.
    private val previews by lazy(LazyThreadSafetyMode.NONE) {
        val plain = SpanStyle()
        List(groups.total) { groups.firstHit(it).foldPreview(diff, plain).text }
    }
    val inspection = FoldInspection()
    private var filtered by mutableStateOf<List<Int>?>(null)
    var query by mutableStateOf("")
        private set
    var cursor by mutableIntStateOf(groups.position?.minus(1) ?: 0)
    val size: Int get() = filtered?.size ?: groups.total

    operator fun get(position: Int): Int = filtered?.get(position) ?: position

    fun filter(value: String) {
        if (value == query) return
        query = value
        val rows =
            if (value.isEmpty()) null else previews.indices.filter { previews[it].contains(value, ignoreCase = true) }
        inspection.clearHover()
        if (rows?.isEmpty() == true && inspection.pinned) inspection.toggle()
        filtered = rows
        val current = groups.position?.minus(1) ?: 0
        cursor = rows?.indexOf(current)?.coerceAtLeast(0) ?: current
    }
}

@Composable
private fun FoldMenu(
    groups: DiskFoldNavigation,
    diff: DiskDiff,
    filePath: String,
    height: Int,
    dismiss: () -> Unit,
    copyText: suspend (String) -> Boolean,
    choose: (Int) -> Unit,
) {
    val current = groups.position?.minus(1)
    val choices = remember(groups, diff) { FoldChoices(groups, diff) }
    val inspection = choices.inspection
    val filterFocus = inspection.filterFocus
    inspection.TrackHover()
    val showing = if (inspection.pinned) choices[choices.cursor] else inspection.hovered
    val selected = showing ?: if (choices.size > 0) choices[choices.cursor] else null
    val source =
        remember(groups, diff, filePath, selected) {
            selected?.let { FoldSource(filePath, diff, groups.firstHit(it)) }
        }
    val line =
        remember(source, showing) {
            if (showing != null && source != null) FoldLine(source.text, source.hit) else null
        }
    val scroll = remember(line) { LazyListState(line?.initial ?: 0) }
    val scope = rememberCoroutineScope()
    var feedback by remember(source, showing, choices.query) { mutableStateOf<CopyFeedback?>(null) }
    var copyJob by remember { mutableStateOf<Job?>(null) }

    fun copy(action: FoldCopy) {
        if (source == null || choices.size == 0) return
        val target = if (action == FoldCopy.DISK && source.editor == source.disk) FoldCopy.EDITOR else action
        copyJob?.cancel()
        copyJob =
            scope.launch {
                val copied = copyText(source.value(target))
                feedback = CopyFeedback(target, copied)
                // Keep failures until another copy or a change of preview, selection or filter.
                if (copied) {
                    filterFocus.requestFocus()
                    delay(COPY_SUCCESS_MS)
                    feedback = null
                }
            }
    }

    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, height),
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            val count = choices.size
            if (event.key == Key.Tab && showing != null && source != null) {
                if (event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return@Popup false
                inspection.moveFocus(source.editor != source.disk, event.isShiftPressed)
                return@Popup true
            }
            // Let the focused button consume both halves of a native keyboard click.
            if (inspection.actionFocused) {
                when (event.key) {
                    Key.Enter, Key.NumPadEnter, Key.Spacebar -> return@Popup false
                    Key.DirectionUp, Key.DirectionDown, Key.MoveHome, Key.MoveEnd -> filterFocus.requestFocus()
                    else -> Unit
                }
            }
            if (event.key == Key.Spacebar && choices.query.isNotEmpty()) return@Popup false
            FoldCopy.entries.firstOrNull { it.shortcut.matches(event) }?.let {
                copy(it)
                return@Popup true
            }
            if (event.key == Key.F1 && !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed) {
                if (inspection.actionFocused) {
                    inspection.closePreview()
                } else if (count > 0) {
                    inspection.toggle()
                }
                return@Popup true
            }
            if (showing != null && (event.key == Key.PageDown || event.key == Key.PageUp)) {
                scope.launch { scroll.pageLine(if (event.key == Key.PageDown) 1 else -1) }
                return@Popup true
            }
            if (event.key == Key.Escape && showing != null) {
                inspection.closePreview()
                return@Popup true
            }
            // Keep the pointed line available during a copy chord or while its buttons have focus.
            val modified = event.isCtrlPressed || event.isMetaPressed || event.isShiftPressed || event.isAltPressed
            if (!modified && !inspection.actionFocused) inspection.clearHover()
            when (event.key) {
                Key.Tab, Key.Escape -> dismiss()
                Key.DirectionDown -> if (count > 0) choices.cursor = (choices.cursor + 1).mod(count)
                Key.DirectionUp -> if (count > 0) choices.cursor = (choices.cursor - 1).mod(count)
                Key.MoveHome -> choices.cursor = 0
                Key.MoveEnd -> if (count > 0) choices.cursor = count - 1
                Key.Spacebar, Key.Enter, Key.NumPadEnter -> if (count > 0) choose(choices[choices.cursor])
                else -> return@Popup false
            }
            true
        },
    ) {
        val retry = feedback?.takeUnless { it.success }?.action
        val confirmation = feedback?.takeIf { it.success }
        Column(
            Modifier
                .width(Dimensions.popupCompletionWidth.dp)
                .onGloballyPositioned { inspection.pickerBounds = IntRect(it.positionInWindow().round(), it.size) }
                .popupChrome(Dimensions.cornerRadius.dp)
                .padding(vertical = Spacing.xs.dp),
        ) {
            FoldFilterField(choices, groups.total)
            if (choices.size == 0) {
                Text(
                    "No matching previews",
                    Modifier.padding(Spacing.md.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = LocalIntelliJColors.current.textSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                val list = rememberLazyListState(initialFirstVisibleItemIndex = choices.cursor)
                LaunchedEffect(choices.query, choices.cursor) { list.revealSelection(choices.cursor) }
                Box(Modifier.weight(1f, fill = false).heightIn(max = Dimensions.popupListMaxHeight.dp)) {
                    LazyColumn(state = list) {
                        items(choices.size) { position ->
                            val index = choices[position]
                            FoldChoice(
                                index,
                                groups,
                                diff,
                                current == index,
                                choices.cursor == position,
                                choices,
                                if (showing == null && choices.cursor == position) confirmation else null,
                            ) {
                                choose(index)
                            }
                        }
                    }
                    Box(Modifier.matchParentSize()) {
                        VerticalScrollbar(
                            rememberScrollbarAdapter(list),
                            Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        )
                    }
                }
            }
            if (showing != null && source != null && line != null) {
                FoldFullLine(showing, source, choices.query, line, scroll, inspection, feedback) { copy(it) }
            } else if (source != null && retry != null) {
                CopyRetryHint(source, retry, focused = false)
            }
        }
    }
}

@Composable
private fun FoldFilterField(
    choices: FoldChoices,
    total: Int,
) {
    val focus = choices.inspection.filterFocus
    val label = "Filter fold previews"
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FoldInput(choices, total, focus, label, Modifier.weight(1f))
        val inspection = choices.inspection
        val colors = LocalIntelliJColors.current
        val enabled = choices.size > 0
        val action = if (inspection.pinned) "Hide line" else "Full line"
        Row(
            Modifier
                .focusOutline()
                .semantics { contentDescription = "$action (F1)" }
                .clickable(enabled = enabled, role = Role.Button) {
                    inspection.toggle()
                    focus.requestFocus()
                }.padding(horizontal = Spacing.xs.dp, vertical = Spacing.sm.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tint = if (enabled) colors.textPrimary else colors.textDisabled
            Text(action, color = tint, style = MaterialTheme.typography.labelMedium)
            Text("F1", color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun FoldInput(
    choices: FoldChoices,
    total: Int,
    focus: FocusRequester,
    label: String,
    modifier: Modifier,
) {
    IntelliJTextField(
        value = choices.query,
        onValueChange = choices::filter,
        modifier = modifier,
        inputModifier = Modifier.focusRequester(focus).semantics { contentDescription = label },
        placeholder = label,
        trailingContent = {
            if (choices.query.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                ) {
                    Text(
                        if (total == 1) "${choices.size} of 1 fold" else "${choices.size} of $total folds",
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = LocalIntelliJColors.current.textSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    ToolWindowButton(Icons.Filled.Close, {
                        choices.filter("")
                        focus.requestFocus()
                    }, "Clear fold filter")
                }
            }
        },
    )
}

@Composable
private fun FoldChoice(
    index: Int,
    groups: DiskFoldNavigation,
    diff: DiskDiff,
    current: Boolean,
    selected: Boolean,
    choices: FoldChoices,
    feedback: CopyFeedback?,
    choose: () -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val style = MaterialTheme.typography.bodyMedium
    val fold = groups[index]
    val location = fold.location(diff)
    val height = Dimensions.popupRowHeightCompact * if ('\n' in location) 3 else 2
    val preview =
        remember(groups, diff, index, colors, selected) {
            val highlight =
                SpanStyle(
                    background = if (selected) colors.findMatchStripe else colors.accentSubtle,
                    color = if (selected) colors.buttonPrimaryForeground else colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                )
            groups.firstHit(index).foldPreview(diff, highlight)
        }
    val source = groups.firstHit(index).sourceLine(diff)
    var clipped by remember(preview, choices.query) { mutableStateOf(false) }
    PopupListRow(
        selected = selected,
        onClick = choose,
        modifier =
            Modifier
                .inspectOnHover(choices.inspection, index, clipped)
                .semantics { if (current) stateDescription = "Current fold" },
        height = height.dp,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Box(Modifier.size(Dimensions.iconMd.dp)) {
            if (current) Icon(Icons.Filled.Check, null, tint = colors.textPrimary)
        }
        Column(Modifier.weight(1f).padding(end = Spacing.xs.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Fold ${index + 1}", Modifier.weight(1f), style = style, color = colors.textPrimary)
                Text(location, Modifier.weight(2f), style = style, color = colors.textPrimary)
                Text(
                    feedback?.status ?: if (fold.count == 1) "1 match" else "${fold.count} matches",
                    modifier = Modifier.semantics { if (feedback != null) liveRegion = LiveRegionMode.Polite },
                    style = style,
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                )
            }
            FoldPreviewText(preview, choices.query, if (selected) colors.textPrimary else colors.textSecondary) {
                clipped = it || source.length > preview.length
            }
        }
    }
}

@Composable
private fun FoldPreviewText(
    preview: AnnotatedString,
    filter: String,
    color: Color,
    onClipped: (Boolean) -> Unit,
) {
    val style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetaProgFonts.codeFont)
    BoxWithConstraints {
        val content =
            if (filter.isEmpty()) {
                preview
            } else {
                val measure = rememberTextMeasurer()
                val width = constraints.maxWidth
                remember(preview, filter, style, measure, width) {
                    preview.highlightFoldFilter(filter) {
                        measure.measure(it, style, softWrap = false, maxLines = 1).size.width <= width
                    }
                }
            }
        Text(
            content,
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = {
                val width = it.multiParagraph.intrinsics.maxIntrinsicWidth
                onClipped(content.text != preview.text || width > constraints.maxWidth)
            },
        )
    }
}

internal fun DiskHit.sourceLine(diff: DiskDiff): String = (if (disk) diff.disk else diff.editor)[row].text

private const val PREVIEW_CONTEXT = 12
internal const val PREVIEW_LIMIT = 96

// Work on a small window around the original hit, even on a generated line with a very long prefix.
internal fun DiskHit.foldPreview(
    diff: DiskDiff,
    highlight: SpanStyle,
): AnnotatedString {
    val text = sourceLine(diff)
    var start = if (match.start > PREVIEW_CONTEXT * 2) match.start - PREVIEW_CONTEXT else 0
    var end = start + minOf(PREVIEW_LIMIT, text.length - start)
    if (text.getOrNull(start)?.isLowSurrogate() == true) start++
    if (text.getOrNull(end)?.isLowSurrogate() == true) end--
    return buildAnnotatedString {
        if (start > 0) append("…")
        append(text.substring(start, match.start).trimStart().replace('\t', ' '))
        withStyle(highlight) {
            val found = text.substring(match.start, minOf(match.end, end))
            if (found.isBlank()) append(AnnotatedString(found).withVisibleWhitespace()) else append(found)
        }
        if (match.end < end) append(text.substring(match.end, end).trimEnd().replace('\t', ' '))
        if (end < text.length) append("…")
    }
}

// Underline the filter independently so overlapping text keeps the original Find colors.
internal fun AnnotatedString.highlightFoldFilter(
    filter: String,
    fits: (AnnotatedString) -> Boolean,
): AnnotatedString {
    if (filter.isEmpty()) return this
    val first = text.indexOf(filter, ignoreCase = true)
    if (first < 0) return this
    val marked =
        buildAnnotatedString {
            append(this@highlightFoldFilter)
            val underline = SpanStyle(fontWeight = FontWeight.Bold, textDecoration = TextDecoration.Underline)
            var start = first
            while (start >= 0) {
                addStyle(underline, start, start + filter.length)
                start = text.indexOf(filter, start + filter.length, ignoreCase = true)
            }
        }
    if (first == 0) return marked

    // Reserve room for the trailing ellipsis that Text adds when the rest of the line overflows.
    val ellipsis = AnnotatedString("…")

    fun AnnotatedString.showsMatch(end: Int): Boolean =
        fits(if (end == length) this else subSequence(0, end) + ellipsis)

    if (marked.showsMatch(first + filter.length)) return marked

    // Keep both matches if possible, trimming the intervening code before dropping the Find hit.
    val find = spanStyles.single()
    if (find.end < first) {
        val anchor = marked.subSequence(find.start, find.end) + ellipsis
        val start = maxOf(find.end + 1, first - PREVIEW_CONTEXT)
        // Prefer a complete path segment over the tail of a directory name.
        var context = (start until first - 1).firstOrNull { text[it] == '/' || text[it] == '\\' } ?: start
        if (context < first && text[context].isLowSurrogate()) context++
        val compact = anchor + marked.subSequence(context, length)
        if (compact.showsMatch(anchor.length + first - context + filter.length)) return compact
        val adjacent = anchor + marked.subSequence(first, length)
        if (adjacent.showsMatch(anchor.length + filter.length)) return adjacent
    }
    return ellipsis + marked.subSequence(first, length)
}
