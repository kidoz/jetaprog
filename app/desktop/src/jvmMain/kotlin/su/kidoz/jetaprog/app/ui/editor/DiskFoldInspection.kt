package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.ui.components.focusOutline
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing

private const val HOVER_DELAY_MS = 350L
private const val LEAVE_DELAY_MS = 250L
private const val CHUNK_SIZE = 512
private const val LEADING_CONTEXT = 24

// Keep the first hit near the top and lay out only the visible parts of generated lines.
internal class FoldLine(
    private val source: String,
    private val hit: DiskHit,
) {
    private val anchor = if (hit.match.start < PREVIEW_LIMIT) 0 else hit.match.start - LEADING_CONTEXT
    val initial = (anchor + CHUNK_SIZE - 1) / CHUNK_SIZE
    val count = initial + (source.length - anchor - 1) / CHUNK_SIZE + 1

    private fun boundary(index: Int): Int {
        if (index <= 0) return 0
        if (index >= count) return source.length
        val offset = anchor + (index - initial) * CHUNK_SIZE
        // Prefer whitespace at a wrap point, with a bounded look back for unbroken identifiers.
        val limit = maxOf(0, offset - LEADING_CONTEXT)
        for (i in offset - 1 downTo limit) {
            if (source[i].isWhitespace()) return i + 1
        }
        return if (source[offset].isLowSurrogate()) offset - 1 else offset
    }

    fun chunk(
        index: Int,
        style: SpanStyle,
        filter: String,
    ): AnnotatedString {
        val start = boundary(index)
        val end = boundary(index + 1)
        val code =
            buildAnnotatedString {
                append(source.substring(start, end))
                val left = maxOf(start, hit.match.start)
                val right = minOf(end, hit.match.end)
                if (left < right) addStyle(style, left - start, right - start)
            }
        return code.highlightFoldFilter(filter) { true }
    }
}

internal class FoldInspection {
    val panel = MutableInteractionSource()
    var pinned by mutableStateOf(false)
        private set
    var pointer by mutableStateOf<Int?>(null)
    var hovered by mutableStateOf<Int?>(null)
        private set

    val filterFocus = FocusRequester()
    private val buttons = FoldCopy.entries.associateWith { FocusRequester() }
    var pickerBounds by mutableStateOf(IntRect.Zero)
    var focused by mutableStateOf<FoldCopy?>(null)
        private set
    val actionFocused: Boolean get() = focused != null

    fun buttonFocus(action: FoldCopy): Modifier =
        Modifier.focusRequester(buttons.getValue(action)).onFocusChanged {
            if (it.isFocused) {
                focused = action
            } else if (focused == action) {
                focused = null
            }
        }

    // A null stop is the filter. Hints and keyboard traversal share the same order.
    private val sharedStops = listOf(null, FoldCopy.EDITOR, FoldCopy.LINE)
    private val splitStops = listOf(null, FoldCopy.EDITOR, FoldCopy.DISK, FoldCopy.LINE)

    fun focusTarget(
        split: Boolean,
        reverse: Boolean,
    ): FoldCopy? {
        val stops = if (split) splitStops else sharedStops
        val step = if (reverse) -1 else 1
        return stops[(stops.indexOf(focused) + step).mod(stops.size)]
    }

    fun moveFocus(
        split: Boolean,
        reverse: Boolean,
    ) {
        val target = focusTarget(split, reverse)
        val requester = target?.let(buttons::getValue) ?: filterFocus
        requester.requestFocus()
    }

    fun closePreview() {
        filterFocus.requestFocus()
        clearHover()
        pinned = false
    }

    fun clearHover() {
        pointer = null
        hovered = null
    }

    fun toggle() {
        clearHover()
        pinned = !pinned
    }

    @Composable
    fun TrackHover() {
        val overPanel by panel.collectIsHoveredAsState()
        val target = pointer
        val hold = pinned || overPanel || actionFocused
        LaunchedEffect(target, hold) {
            if (hold) return@LaunchedEffect
            // Give the pointer time to cross other rows on its way to the scrollbar.
            delay(if (target == null) LEAVE_DELAY_MS else HOVER_DELAY_MS)
            hovered = target
        }
    }
}

@Composable
internal fun Modifier.inspectOnHover(
    inspection: FoldInspection,
    index: Int,
    clipped: Boolean,
): Modifier {
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    DisposableEffect(hovered, index, clipped, inspection) {
        if (hovered && clipped && !inspection.pinned) inspection.pointer = index
        onDispose {
            if (inspection.pointer == index) inspection.pointer = null
        }
    }
    return hoverable(source)
}

internal suspend fun LazyListState.pageLine(direction: Int) {
    val height = layoutInfo.viewportSize.height
    scrollBy(direction * height * 0.85f)
}

internal enum class FoldCopy(
    val shortcut: KeyboardShortcut,
) {
    LINE(primaryShortcut(Key.C, shift = true)),
    EDITOR(primaryShortcut(Key.C, alt = true)),
    DISK(primaryShortcut(Key.C, shift = true, alt = true)),
    ;

    val keys = shortcut.toDisplayString(DefaultKeymap.isMac)
}

// A fold contains unchanged lines, so both panes have real gutter numbers even after an insertion.
internal class FoldSource(
    private val path: String,
    diff: DiskDiff,
    val hit: DiskHit,
) {
    val editor = checkNotNull(diff.editor[hit.row].number)
    val disk = checkNotNull(diff.disk[hit.row].number)
    val text = hit.sourceLine(diff)

    fun value(action: FoldCopy): String =
        when (action) {
            FoldCopy.LINE -> text
            FoldCopy.EDITOR -> "$path:$editor"
            FoldCopy.DISK -> "$path:$disk"
        }
}

internal class CopyFeedback(
    val action: FoldCopy,
    val success: Boolean,
) {
    val status =
        when {
            !success -> "Clipboard busy"
            action == FoldCopy.LINE -> "Copied"
            else -> "Location copied"
        }
}

// The selected row is above the buttons. Position the hint against the entire picker.
internal class FoldLocationPosition(
    private val picker: IntRect,
    private val gap: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val width = popupContentSize.width
        val height = popupContentSize.height
        val maxX = (windowSize.width - width).coerceAtLeast(0)
        val maxY = (windowSize.height - height).coerceAtLeast(0)
        val left = picker.left - gap - width
        val right = picker.right + gap
        val besideY = (anchorBounds.center.y - height / 2).coerceIn(0, maxY)
        if (left >= 0) return IntOffset(left, besideY)
        if (right <= maxX) return IntOffset(right, besideY)

        val x = (picker.center.x - width / 2).coerceIn(0, maxX)
        val below = picker.bottom + gap
        val above = picker.top - gap - height
        // If neither edge has enough space, prefer the edge that keeps the buttons clear.
        val y =
            when {
                below <= maxY -> below
                above >= 0 -> above
                maxY >= anchorBounds.bottom -> maxY
                else -> 0
            }
        return IntOffset(x, y)
    }
}

@Composable
private fun LocationHint(
    picker: IntRect,
    description: String,
    reference: String,
) {
    val gap = with(LocalDensity.current) { Spacing.sm.dp.roundToPx() }
    val position = remember(picker, gap) { FoldLocationPosition(picker, gap) }
    val colors = LocalIntelliJColors.current
    Popup(
        popupPositionProvider = position,
        properties = PopupProperties(focusable = false, dismissOnBackPress = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier
                .widthIn(max = Dimensions.popupCompletionWidth.dp)
                .popupChrome(Dimensions.cornerRadius.dp)
                .padding(Spacing.sm.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
        ) {
            Text(description, color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
            Text(
                reference,
                color = colors.textPrimary,
                fontFamily = JetaProgFonts.codeFont,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun FoldCopyButton(
    action: FoldCopy,
    inspection: FoldInspection,
    source: FoldSource,
    feedback: CopyFeedback?,
    copy: (FoldCopy) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(Dimensions.cornerRadiusSmall.dp)
    val split = source.editor != source.disk
    val name =
        when (action) {
            FoldCopy.LINE -> "Copy line"
            FoldCopy.EDITOR -> if (split) "Copy editor location" else "Copy location"
            FoldCopy.DISK -> "Copy disk location"
        }
    val result = feedback?.takeIf { it.action == action }
    val label =
        when {
            split && action == FoldCopy.EDITOR -> "Editor ${source.editor}"
            split && action == FoldCopy.DISK -> "Disk ${source.disk}"
            result?.success == false -> "Retry copy"
            result != null -> "Copied"
            else -> name
        }
    val (icon, tint) =
        when (result?.success) {
            true -> Icons.Filled.Check to colors.success
            false -> Icons.Filled.Refresh to colors.warning
            null -> Icons.Filled.ContentCopy to colors.textPrimary
        }
    val description = "$name (${action.keys})"
    val hint = if (action == FoldCopy.LINE) description else "$description\n${source.value(action)}"
    Box {
        if (action != FoldCopy.LINE) {
            var dismissed by remember(source, hovered) { mutableStateOf(false) }
            var ready by remember(source, hovered) { mutableStateOf(false) }
            if (hovered && !dismissed) {
                LaunchedEffect(source, result) {
                    if (result != null) {
                        dismissed = true
                    } else {
                        delay(HOVER_DELAY_MS)
                        ready = true
                    }
                }
            }
            val active = inspection.focused == action || (ready && !dismissed && !inspection.actionFocused)
            if (active && result == null) LocationHint(inspection.pickerBounds, description, source.value(action))
        }
        Row(
            inspection
                .buttonFocus(action)
                .background(if (hovered) colors.buttonBackgroundHover else colors.surfaceElevated, shape)
                .focusOutline()
                .semantics {
                    contentDescription = hint
                    if (result != null) stateDescription = result.status
                    liveRegion = LiveRegionMode.Polite
                }.clickable(interactionSource = interaction, indication = null, role = Role.Button) { copy(action) }
                .padding(Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, Modifier.size(Dimensions.iconMd.dp), tint = tint)
            Text(label, color = colors.textPrimary, style = MaterialTheme.typography.labelMedium)
            if (action == FoldCopy.LINE) {
                Text(action.keys, color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun CopyRetryHint(
    source: FoldSource,
    action: FoldCopy,
    focused: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val editor = source.editor
    val (target, description) =
        when {
            action == FoldCopy.LINE -> "Line text" to "the full line"
            editor == source.disk -> "Location at line $editor" to "the location at line $editor"
            action == FoldCopy.EDITOR -> "Editor $editor" to "the editor location at line $editor"
            else -> "Disk ${source.disk}" to "the disk location at line ${source.disk}"
        }
    // Enter still opens the fold from the filter and activates other buttons when they have focus.
    val key = if (focused) "Enter" else action.keys
    val spoken = key.replace("⌥", "Option ").replace("⇧", "Shift ").replace("⌘", "Command ")
    val style = MaterialTheme.typography.labelMedium
    FlowRow(
        Modifier
            .fillMaxWidth()
            .background(colors.warningMuted)
            .padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp)
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = "Clipboard busy. Press $spoken to retry copying $description."
            },
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Clipboard busy · $target", color = colors.textPrimary, style = style)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(key) }
                append(" to retry")
            },
            color = colors.textPrimary,
            style = style,
        )
    }
}

@Composable
private fun PreviewHints(
    inspection: FoldInspection,
    split: Boolean,
) {
    val colors = LocalIntelliJColors.current
    val key = SpanStyle(color = colors.textPrimary, fontWeight = FontWeight.SemiBold)

    fun destination(reverse: Boolean) =
        when (inspection.focusTarget(split, reverse)) {
            FoldCopy.EDITOR -> if (split) "Editor" else "Location"
            FoldCopy.DISK -> "Disk"
            FoldCopy.LINE -> "Copy line"
            null -> "Filter"
        }

    fun hint(
        shortcut: String,
        action: String,
    ) = buildAnnotatedString {
        withStyle(key) { append(shortcut) }
        append(action)
    }

    val next = destination(reverse = false)
    val previous = destination(reverse = true)
    HorizontalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.divider)
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.popupBackground)
            .padding(start = Spacing.md.dp, end = Spacing.md.dp, top = Spacing.xs.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
    ) {
        Text(
            hint("Tab", " → $next"),
            Modifier.weight(1f).semantics { contentDescription = "Tab focuses $next" },
            color = colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            hint("Shift+Tab", " → $previous"),
            Modifier.weight(1.3f).semantics { contentDescription = "Shift+Tab focuses $previous" },
            color = colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            hint("Esc", " Hide preview"),
            Modifier.semantics { contentDescription = "Escape hides the preview" },
            color = colors.textSecondary,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

@Composable
internal fun FoldFullLine(
    index: Int,
    source: FoldSource,
    filter: String,
    line: FoldLine,
    scroll: LazyListState,
    inspection: FoldInspection,
    feedback: CopyFeedback?,
    copy: (FoldCopy) -> Unit,
) {
    val colors = LocalIntelliJColors.current
    val split = source.editor != source.disk
    val fold = "Fold ${index + 1}"
    val find =
        SpanStyle(
            background = colors.findMatchStripe,
            color = colors.buttonPrimaryForeground,
            fontWeight = FontWeight.Bold,
        )
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated)
            .hoverable(inspection.panel)
            .semantics {
                contentDescription = "Full line for fold ${index + 1}"
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        HorizontalDivider(thickness = Dimensions.dividerThickness.dp, color = colors.divider)
        FlowRow(
            Modifier.fillMaxWidth().padding(start = Spacing.md.dp, end = Spacing.sm.dp, top = Spacing.xs.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                Text(
                    if (split) fold else "$fold · Line ${source.editor}",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
                if (scroll.canScrollForward || scroll.canScrollBackward) {
                    Text("PgUp / PgDn", color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                FoldCopyButton(FoldCopy.EDITOR, inspection, source, feedback, copy)
                if (split) FoldCopyButton(FoldCopy.DISK, inspection, source, feedback, copy)
                FoldCopyButton(FoldCopy.LINE, inspection, source, feedback, copy)
            }
        }
        Box(Modifier.heightIn(max = Dimensions.popupCompletionDocHeightMax.dp)) {
            LazyColumn(
                state = scroll,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.md.dp, vertical = Spacing.xs.dp),
            ) {
                items(line.count) { part ->
                    Text(
                        remember(line, part, find, filter) { line.chunk(part, find, filter) },
                        color = colors.textPrimary,
                        fontFamily = JetaProgFonts.codeFont,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            Box(Modifier.matchParentSize()) {
                VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
        if (feedback != null && !feedback.success) {
            CopyRetryHint(source, feedback.action, inspection.focused == feedback.action)
        }
        PreviewHints(inspection, split)
    }
}
