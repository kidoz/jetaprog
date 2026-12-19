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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.input.key.Key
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.keymap.DefaultKeymap
import su.kidoz.jetaprog.app.keymap.KeyboardShortcut
import su.kidoz.jetaprog.app.keymap.primaryShortcut
import su.kidoz.jetaprog.app.ui.components.ToolWindowTooltip
import su.kidoz.jetaprog.app.ui.components.focusOutline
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
        LaunchedEffect(target, overPanel, pinned) {
            if (pinned || overPanel) return@LaunchedEffect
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

@Composable
private fun FoldCopyButton(
    action: FoldCopy,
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
            result?.success == false -> "Retry copy"
            split && action == FoldCopy.EDITOR -> "Editor ${source.editor}"
            split && action == FoldCopy.DISK -> "Disk ${source.disk}"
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
    ToolWindowTooltip(hint, enabled = action != FoldCopy.LINE && result == null) {
        Row(
            Modifier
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
        Row(
            Modifier.padding(start = Spacing.md.dp, end = Spacing.sm.dp, top = Spacing.xs.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (split) fold else "$fold · Line ${source.editor}",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelMedium,
                )
                if (scroll.canScrollForward || scroll.canScrollBackward) {
                    Text("PgUp / PgDn", color = colors.textSecondary, style = MaterialTheme.typography.labelMedium)
                }
            }
            FoldCopyButton(FoldCopy.EDITOR, source, feedback, copy)
            if (split) FoldCopyButton(FoldCopy.DISK, source, feedback, copy)
            FoldCopyButton(FoldCopy.LINE, source, feedback, copy)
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
    }
}
