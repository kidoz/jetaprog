package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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
    backShortcut: KeyboardShortcut?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    locate: (Int) -> Unit,
) {
    var height by remember { mutableIntStateOf(0) }
    Box(Modifier.onSizeChanged { height = it.height }) {
        MatchingFoldButtons(groups.position, groups.total, backShortcut, expanded, { onExpandedChange(true) }) {
            locate(groups.move(it))
        }
        if (expanded) {
            FoldMenu(groups, diff, height, { onExpandedChange(false) }) { index ->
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
        filtered = rows
        val current = groups.position?.minus(1) ?: 0
        cursor = rows?.indexOf(current)?.coerceAtLeast(0) ?: current
    }
}

@Composable
private fun FoldMenu(
    groups: DiskFoldNavigation,
    diff: DiskDiff,
    height: Int,
    dismiss: () -> Unit,
    choose: (Int) -> Unit,
) {
    val current = groups.position?.minus(1)
    val choices = remember(groups, diff) { FoldChoices(groups, diff) }
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, height),
        onDismissRequest = dismiss,
        properties = PopupProperties(focusable = true),
        onPreviewKeyEvent = { event ->
            if (event.type != KeyEventType.KeyDown) return@Popup false
            if (event.key == Key.Spacebar && choices.query.isNotEmpty()) return@Popup false
            val count = choices.size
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
        Column(
            Modifier
                .width(Dimensions.popupCompletionWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .heightIn(max = Dimensions.popupListMaxHeight.dp)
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
                Box {
                    LazyColumn(state = list) {
                        items(choices.size) { position ->
                            val index = choices[position]
                            FoldChoice(index, groups, diff, current == index, choices.cursor == position) {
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
        }
    }
}

@Composable
private fun FoldFilterField(
    choices: FoldChoices,
    total: Int,
) {
    val focus = remember { FocusRequester() }
    val label = "Filter fold previews"
    LaunchedEffect(Unit) { focus.requestFocus() }
    IntelliJTextField(
        value = choices.query,
        onValueChange = choices::filter,
        modifier = Modifier.padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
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
    PopupListRow(
        selected = selected,
        onClick = choose,
        modifier = Modifier.semantics { if (current) stateDescription = "Current fold" },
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
                    if (fold.count == 1) "1 match" else "${fold.count} matches",
                    style = style,
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                )
            }
            Text(
                preview,
                fontFamily = JetaProgFonts.codeFont,
                style = MaterialTheme.typography.bodySmall,
                color = if (selected) colors.textPrimary else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private const val PREVIEW_CONTEXT = 12
private const val PREVIEW_LIMIT = 96

// Work on a small window around the original hit, even on a generated line with a very long prefix.
internal fun DiskHit.foldPreview(
    diff: DiskDiff,
    highlight: SpanStyle,
): AnnotatedString {
    val text = (if (disk) diff.disk else diff.editor)[row].text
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
