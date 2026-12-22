package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.delay
import su.kidoz.jetaprog.app.ui.components.popupChrome
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.editor.search.FindMatch
import su.kidoz.jetaprog.editor.state.DiagnosticSeverity
import su.kidoz.jetaprog.editor.state.LineChangeMarker
import su.kidoz.jetaprog.editor.syntax.Diagnostic
import kotlin.math.roundToInt

private const val PREVIEW_DELAY_MS = 350L
private const val PREVIEW_CONTEXT = 2
private const val PREVIEW_COLUMNS = 120

/** Separate lanes keep a search hit and a change visible even on a line with an error. */
private enum class Lane { CHANGE, FIND, DIAGNOSTIC }

private data class Mark(
    val lane: Lane,
    val first: Int,
    val last: Int,
    val color: Color,
    val message: String? = null,
)

private fun scrollbarMarks(
    layout: TextLayoutResult,
    lines: EditorLineIndex,
    projection: FoldProjection,
    viewport: EditorViewport?,
    diagnostics: List<Diagnostic>,
    changes: Map<Int, LineChangeMarker>,
    matches: List<FindMatch>,
    palette: IntelliJPalette,
): List<Mark> {
    // Use the field's measured rows so both wrapped lines and collapsed imports map to the thumb.
    fun row(offset: Int): Int =
        if (viewport != null) {
            viewport.wraps?.row(offset) ?: lines.lineOfOffset(offset)
        } else {
            layout.getLineForOffset(
                projection.originalToTransformed(offset).coerceIn(0, layout.layoutInput.text.length),
            )
        }

    return buildList {
        for ((line, change) in changes) {
            if (line !in 0 until lines.lineCount) continue
            val start = row(lines.start(line))
            add(Mark(Lane.CHANGE, start, start, change.toGutterColor(palette)))
        }
        var previous = -1
        for (match in matches) {
            val start = row(match.start)
            if (start != previous) add(Mark(Lane.FIND, start, start, palette.findMatchStripe))
            previous = start
        }
        // Paint errors last. Hit testing uses the same order, in reverse.
        for (issue in diagnostics.sortedByDescending { it.severity }) {
            val color =
                when (issue.severity) {
                    DiagnosticSeverity.ERROR -> palette.diagnosticErrorStripe
                    DiagnosticSeverity.WARNING -> palette.diagnosticWarningStripe
                    DiagnosticSeverity.INFORMATION -> palette.diagnosticInfoStripe
                    DiagnosticSeverity.HINT -> palette.diagnosticHintStripe
                }
            val start = lines.offset(issue.range.start)
            val end = (lines.offset(issue.range.end) - 1).coerceAtLeast(start)
            add(Mark(Lane.DIAGNOSTIC, row(start), row(end), color, issue.message))
        }
    }
}

private data class Target(
    val row: Int,
    val mark: Mark?,
)

/** Use the same coordinates for painting, previewing and clicking, even when the file fits. */
private class Track(
    private val layout: TextLayoutResult?,
    val marks: List<Mark>,
    private val markHeight: Float,
    private val padding: Int,
    private val rows: Int?,
    private val wraps: WrappedRows?,
    scroll: ScrollState,
) {
    private val scale = scroll.viewportSize / (scroll.maxValue.toFloat() + scroll.viewportSize).coerceAtLeast(1f)

    fun center(row: Int): Float {
        val text = layout ?: return 0f
        if (wraps != null) return padding + (wraps.top(row) + wraps.top(row + 1)) / 2f
        if (rows != null) return padding + (row + 0.5f) * text.size.height / rows
        return padding + (text.getLineTop(row) + text.getLineBottom(row)) / 2
    }

    fun top(mark: Mark): Float = center(mark.first) * scale - markHeight / 2

    fun bottom(mark: Mark): Float = center(mark.last) * scale + markHeight / 2

    fun target(
        position: Offset,
        width: Int,
    ): Target? {
        val text = layout ?: return null
        if (scale <= 0f) return null
        val y = position.y / scale - padding
        if (y > text.getLineBottom(text.lineCount - 1)) return null
        val lane = (position.x * Lane.entries.size / width.coerceAtLeast(1)).toInt()
        val mark = marks.lastOrNull { it.lane.ordinal == lane && position.y in top(it)..bottom(it) }
        val row =
            if (wraps != null) {
                wraps.rowAt(y.toInt())
            } else if (rows != null) {
                (y * rows / text.size.height).toInt().coerceIn(0, rows - 1)
            } else {
                text.getLineForVerticalPosition(y.coerceAtLeast(0f))
            }
        return Target(if (mark == null) row else row.coerceIn(mark.first, mark.last), mark)
    }
}

/** Map the thumb's travel, including its minimum size, to the full scroll range. */
private class Thumb(
    scroll: ScrollState,
    trackHeight: Float,
    minimum: Float,
) {
    private val range = scroll.maxValue.toFloat()
    private val extent = (range + scroll.viewportSize).coerceAtLeast(1f)
    private val proportionalHeight = trackHeight * scroll.viewportSize / extent
    val height = proportionalHeight.coerceIn(minimum.coerceAtMost(trackHeight), trackHeight)
    private val travel = trackHeight - height
    val top = travel * scroll.value / range.coerceAtLeast(1f)

    fun offset(top: Float): Float = if (travel > 0) range * (top / travel).coerceIn(0f, 1f) else 0f
}

/** A single right-hand scrollbar, shared by the editor and its document markers. */
@Composable
internal fun EditorScrollbar(
    scroll: ScrollState,
    layout: State<TextLayoutResult?>,
    lines: EditorLineIndex,
    projection: FoldProjection,
    viewport: EditorViewport?,
    diagnostics: List<Diagnostic>,
    changes: Map<Int, LineChangeMarker>,
    matches: List<FindMatch>,
) {
    val palette = LocalIntelliJColors.current
    val style = LocalScrollbarStyle.current
    val minimum = with(LocalDensity.current) { style.minimalHeight.toPx() }
    val markHeight = with(LocalDensity.current) { Dimensions.editorScrollbarMarkHeight.dp.toPx() }
    // A tab change may reach composition before the field reports its new line count.
    val measured =
        layout.value?.takeIf {
            viewport == null || viewport.wraps != null || it.lineCount == viewport.displayLineCount
        }
    val marks =
        remember(measured, projection, viewport, diagnostics, changes, matches, palette) {
            measured
                ?.let {
                    scrollbarMarks(
                        it,
                        lines,
                        projection,
                        viewport,
                        diagnostics,
                        changes,
                        matches,
                        palette,
                    )
                }.orEmpty()
        }
    val padding = with(LocalDensity.current) { Spacing.xs.dp.roundToPx() }
    val sourceRows = viewport?.let { it.wraps?.size ?: lines.lineCount }
    val track =
        remember(
            measured,
            marks,
            markHeight,
            padding,
            sourceRows,
            viewport?.wraps,
            scroll.maxValue,
            scroll.viewportSize,
        ) {
            Track(measured, marks, markHeight, padding, sourceRows, viewport?.wraps, scroll)
        }
    val currentTrack by rememberUpdatedState(track)
    var hover by remember(scroll) { mutableStateOf<Offset?>(null) }
    var dragging by remember(scroll) { mutableStateOf(false) }
    val width = Dimensions.editorScrollbarWidth.dp
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(palette.gutterBackground)
            .semantics { contentDescription = "Editor scrollbar" }
            .scrollable(scroll, Orientation.Vertical, reverseDirection = true)
            .pointerInput(scroll) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        hover =
                            when (event.type) {
                                PointerEventType.Enter, PointerEventType.Move -> event.changes.firstOrNull()?.position
                                else -> null
                            }
                    }
                }
            }.pointerInput(scroll, minimum) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.type != PointerType.Mouse ||
                        !currentEvent.buttons.isPrimaryPressed
                    ) {
                        return@awaitEachGesture
                    }
                    down.consume()
                    dragging = true
                    try {
                        val thumb = Thumb(scroll, size.height.toFloat(), minimum)
                        val target = currentTrack.target(down.position, size.width)
                        var grab = down.position.y - thumb.top
                        val onThumb = grab in 0f..thumb.height
                        val markedCenter = target?.takeIf { it.mark != null }?.let { currentTrack.center(it.row) }
                        if (!onThumb) {
                            val extent = scroll.maxValue.toFloat() + scroll.viewportSize
                            val center = markedCenter ?: (extent * down.position.y / size.height)
                            scroll.dispatchRawDelta(center - scroll.viewportSize / 2f - scroll.value)
                            grab = down.position.y - Thumb(scroll, size.height.toFloat(), minimum).top
                        }
                        var moved = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull() ?: break
                            if (!change.pressed) {
                                // A marker can be under the minimum-size thumb but outside the viewport.
                                if (onThumb && !moved && markedCenter != null) {
                                    scroll.dispatchRawDelta(markedCenter - scroll.viewportSize / 2f - scroll.value)
                                }
                                break
                            }
                            if (change.position == down.position && !moved) continue
                            moved = true
                            change.consume()
                            // Layout can resend the same pointer position. Round the absolute target
                            // so fractional deltas cannot keep moving the viewport between two pixels.
                            val targetOffset = thumb.offset(change.position.y - grab).roundToInt()
                            scroll.dispatchRawDelta((targetOffset - scroll.value).toFloat())
                        }
                    } finally {
                        dragging = false
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            if (scroll.maxValue > 0) {
                val thumb = Thumb(scroll, size.height, minimum)
                drawRect(
                    if (hover != null || dragging) style.hoverColor else style.unhoverColor,
                    Offset(0f, thumb.top),
                    Size(size.width, thumb.height),
                )
            }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer { clip = true }) {
            val laneWidth = size.width / Lane.entries.size
            for (mark in track.marks) {
                val top = track.top(mark)
                drawRect(
                    mark.color,
                    Offset(laneWidth * mark.lane.ordinal, top),
                    Size(
                        laneWidth,
                        track.bottom(mark) - top,
                    ),
                )
            }
        }
        val pointer = hover
        if (pointer != null && !dragging && measured != null && scroll.viewportSize > 0) {
            val widthPx = with(LocalDensity.current) { width.roundToPx() }
            track.target(pointer, widthPx)?.let { target ->
                ScrollbarPreview(measured, lines, projection, viewport, target, pointer.y.roundToInt())
            }
        }
    }
}

@Composable
private fun ScrollbarPreview(
    layout: TextLayoutResult,
    lines: EditorLineIndex,
    projection: FoldProjection,
    viewport: EditorViewport?,
    target: Target,
    y: Int,
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(PREVIEW_DELAY_MS)
        visible = true
    }
    if (!visible) return
    val palette = LocalIntelliJColors.current
    val gap = with(LocalDensity.current) { (Dimensions.editorScrollbarWidth + Spacing.xs).dp.roundToPx() }
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(-gap, y),
        properties = PopupProperties(focusable = false),
    ) {
        Column(
            Modifier
                .widthIn(max = Dimensions.popupHoverWidthMax.dp)
                .semantics { contentDescription = "Code preview" }
                .popupChrome()
                .padding(Spacing.sm.dp),
        ) {
            target.mark?.message?.let { message ->
                Text(message, color = target.mark.color, fontSize = 12.sp, maxLines = 2)
            }
            val first = (target.row - PREVIEW_CONTEXT).coerceAtLeast(0)
            val wraps = viewport?.wraps
            val count = wraps?.size ?: if (viewport != null) lines.lineCount else layout.lineCount
            val content = if (viewport != null) lines.text else layout.layoutInput.text.text
            val last = (target.row + PREVIEW_CONTEXT).coerceAtMost(count - 1)
            for (row in first..last) {
                val start = wraps?.start(row) ?: if (viewport != null) lines.start(row) else layout.getLineStart(row)
                val rowEnd =
                    when {
                        wraps != null -> minOf(lines.end(lines.lineOfOffset(start)), wraps.end(row))
                        viewport != null -> lines.end(row)
                        else -> layout.getLineEnd(row, visibleEnd = true)
                    }
                // During reflow the previous row map may briefly outlive the edited line.
                if (start !in 0..content.length) continue
                val end = rowEnd.coerceIn(start, minOf(content.length, start + PREVIEW_COLUMNS))
                val number = lines.lineOfOffset(projection.transformedToOriginal(start)) + 1
                val code = content.substring(start, end)
                Text(
                    "${number.toString().padStart(4)}  $code",
                    color = if (row == target.row) palette.textPrimary else palette.textSecondary,
                    modifier = if (row == target.row) Modifier.background(palette.editorSelection) else Modifier,
                    fontFamily = JetaProgFonts.codeFont,
                    fontSize = 12.sp,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
