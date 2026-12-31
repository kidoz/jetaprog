package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowRightAlt
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.debug.BreakpointMark
import su.kidoz.jetaprog.app.ui.debug.BreakpointMarker
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.editor.state.LineChangeMarker

/**
 * Fold region information.
 */
public data class FoldRegion(
    val startLine: Int,
    val endLine: Int,
    val isFolded: Boolean = false,
    /** Accessible name of the folded declaration block. */
    val label: String = "",
)

/**
 * IntelliJ-style line numbers gutter with fold markers.
 */
@Composable
public fun LineNumbers(
    lineCount: Int,
    currentLine: Int,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    foldRegions: List<FoldRegion> = emptyList(),
    onToggleFold: (FoldRegion) -> Unit = {},
    breakpointLines: Set<Int> = emptySet(),
    executionLine: Int? = null,
    onToggleBreakpoint: ((Int) -> Unit)? = null,
    lineChangeMarkers: Map<Int, LineChangeMarker> = emptyMap(),
    visibleSourceLines: List<Int> = UnfoldedLines(lineCount.coerceAtLeast(0)),
    runTargets: Map<Int, List<GutterRunTarget>> = emptyMap(),
    showNumbers: Boolean = true,
    breakpoints: EditorBreakpoints? = null,
    onBreakpointMenu: ((Int) -> Unit)? = null,
    onInspectChange: ((Int) -> Unit)? = null,
    leadingDeletion: Boolean = false,
    annotation: (@Composable (Int) -> Unit)? = null,
) {
    // Calculate width based on number of digits
    val digits = lineCount.toString().length.coerceAtLeast(3)
    val grid = editorTextStyle()
    val digitWidth = with(LocalDensity.current) { (grid.fontSize * 0.65f).toDp() }
    val numberWidth = maxOf(Dimensions.gutterDigitWidth.dp, digitWidth) * digits + Dimensions.gutterInsets.dp
    val hasDebugger = onToggleBreakpoint != null || executionLine != null || breakpointLines.isNotEmpty()
    val baseWidth =
        when {
            showNumbers -> numberWidth
            hasDebugger -> Spacing.xl.dp + Dimensions.iconMd.dp + Dimensions.dividerThickness.dp
            else -> Dimensions.iconMd.dp + Dimensions.dividerThickness.dp
        }
    val debugWidth = if (hasDebugger) baseWidth + Dimensions.iconMd.dp else baseWidth
    val controlsWidth = if (runTargets.isEmpty()) debugWidth else debugWidth + Dimensions.iconMd.dp
    val changeWidth = if (onInspectChange == null) Spacing.none.dp else Dimensions.iconSm.dp
    val gutterWidth =
        controlsWidth + changeWidth + if (annotation == null) Spacing.none.dp else Dimensions.toolWindowMinWidth.dp
    val widthPx = with(LocalDensity.current) { gutterWidth.roundToPx() }
    val tooltipPosition = remember(widthPx) { BreakpointTooltipPosition(widthPx) }

    val rowPixels = with(LocalDensity.current) { grid.lineHeight.roundToPx().coerceAtLeast(1) }
    val wraps = (visibleSourceLines as? WrappedGutter)?.grid

    Row(
        modifier =
            modifier
                .width(gutterWidth)
                .background(LocalIntelliJColors.current.gutterBackground)
                .scrollable(scrollState, Orientation.Vertical, reverseDirection = true),
    ) {
        GutterViewport(scrollState, rowPixels, visibleSourceLines.size, wraps, Modifier.weight(1f)) { index ->
            val pixels = if (wraps == null) rowPixels else wraps.top(index + 1) - wraps.top(index)
            val rowHeight = with(LocalDensity.current) { pixels.toDp() }
            val lineNumber = visibleSourceLines[index] + 1
            if (lineNumber == 0) {
                Spacer(Modifier.height(rowHeight))
                return@GutterViewport
            }
            val isCurrentLine = lineNumber == currentLine
            val foldRegion = foldRegions.find { it.startLine == lineNumber }
            val background = if (isCurrentLine) LocalIntelliJColors.current.editorCaretRow else Color.Transparent
            Row(Modifier.fillMaxWidth().height(rowHeight).background(background)) {
                val source = lineNumber - 1
                val marker = lineChangeMarkers[source]
                annotation?.invoke(source)
                if (onInspectChange != null) {
                    if (marker == null) {
                        Spacer(Modifier.width(changeWidth))
                    } else {
                        val deleted = marker == LineChangeMarker.DELETED
                        val alignment =
                            when {
                                !deleted -> Alignment.Center
                                source == 0 && leadingDeletion -> Alignment.TopCenter
                                else -> Alignment.BottomCenter
                            }
                        Box(
                            Modifier
                                .width(changeWidth)
                                .fillMaxHeight()
                                .clickable(onClickLabel = "Inspect change at line $lineNumber") {
                                    onInspectChange(source)
                                }.semantics { contentDescription = "Inspect change at line $lineNumber" },
                            contentAlignment = alignment,
                        ) {
                            Box(
                                Modifier
                                    .width(Dimensions.gutterChangeWidth.dp)
                                    .height(if (deleted) Dimensions.gutterDeletionHeight.dp else rowHeight)
                                    .background(marker.toGutterColor(LocalIntelliJColors.current)),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    marker?.takeIf { onInspectChange == null }?.let { marker ->
                        val deleted = marker == LineChangeMarker.DELETED
                        Box(
                            modifier =
                                Modifier
                                    .align(if (deleted) Alignment.BottomStart else Alignment.CenterStart)
                                    .width(Dimensions.gutterChangeWidth.dp)
                                    .height(if (deleted) Dimensions.gutterDeletionHeight.dp else rowHeight)
                                    .background(marker.toGutterColor(LocalIntelliJColors.current)),
                        )
                    }
                    val number: @Composable () -> Unit = {
                        if (showNumbers) {
                            Text(
                                text = lineNumber.toString(),
                                style = grid,
                                color =
                                    if (isCurrentLine) {
                                        LocalIntelliJColors.current.lineNumberForegroundActive
                                    } else {
                                        LocalIntelliJColors.current.lineNumberForeground
                                    },
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                modifier = Modifier.padding(start = Spacing.xs.dp, end = Spacing.sm.dp),
                            )
                        }
                    }
                    when {
                        onToggleBreakpoint != null -> {
                            BreakpointTarget(
                                lineNumber,
                                breakpoints,
                                lineNumber in breakpointLines,
                                onToggleBreakpoint,
                                onBreakpointMenu,
                                tooltipPosition,
                                showNumbers,
                                number,
                            )
                        }

                        lineNumber in breakpointLines -> {
                            val placement =
                                if (showNumbers) {
                                    Modifier.padding(end = Spacing.sm.dp)
                                } else {
                                    Modifier.align(Alignment.Center)
                                }
                            Box(placement) {
                                BreakpointMarker(BreakpointMark.ENABLED, false)
                            }
                        }

                        else -> {
                            number()
                        }
                    }
                }
                if (runTargets.isNotEmpty()) {
                    Box(Modifier.width(Dimensions.iconMd.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        runTargets[lineNumber]?.let { RunMarker(it) }
                    }
                }
                FoldTarget(foldRegion, onToggleFold)
                if (hasDebugger) {
                    Box(Modifier.width(Dimensions.iconMd.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        if (lineNumber == executionLine) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowRightAlt,
                                contentDescription = "Execution line",
                                tint = LocalIntelliJColors.current.warning,
                                modifier = Modifier.size(Dimensions.iconMd.dp),
                            )
                        }
                    }
                }
            }
        }
        Box(
            modifier =
                Modifier
                    .width(Dimensions.dividerThickness.dp)
                    .fillMaxHeight()
                    .background(LocalIntelliJColors.current.divider),
        )
    }
}

@Composable
private fun FoldTarget(
    fold: FoldRegion?,
    toggle: (FoldRegion) -> Unit,
) {
    if (fold == null) {
        Spacer(Modifier.width(Dimensions.iconMd.dp))
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val colors = LocalIntelliJColors.current
    Box(
        Modifier
            .width(Dimensions.iconMd.dp)
            .fillMaxHeight()
            .hoverable(interaction)
            .clickable { toggle(fold) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector =
                if (fold.isFolded) Icons.AutoMirrored.Filled.KeyboardArrowRight else Icons.Default.KeyboardArrowDown,
            contentDescription = ((if (fold.isFolded) "Expand " else "Collapse ") + fold.label).trimEnd(),
            tint = if (hovered) colors.textPrimary else colors.textSecondary,
            modifier = Modifier.size(Dimensions.iconXs.dp),
        )
    }
}

private const val GUTTER_BATCH_ROWS = 4

/**
 * Place a window of gutter rows directly from the editor scroll position. A partial
 * row scroll only changes placement. Refresh the gutter in small batches as rows enter.
 */
@Composable
private fun GutterViewport(
    scroll: ScrollState,
    rowPixels: Int,
    count: Int,
    wraps: WrapGrid?,
    modifier: Modifier,
    row: @Composable (Int) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxHeight().clipToBounds()) {
        val top = with(LocalDensity.current) { Spacing.xs.dp.roundToPx() }
        val first by remember(scroll, rowPixels, top, wraps) {
            derivedStateOf {
                val y = (scroll.value - top).coerceAtLeast(0)
                val rowIndex = wraps?.rowAt(y) ?: (y / rowPixels)
                rowIndex / GUTTER_BATCH_ROWS * GUTTER_BATCH_ROWS
            }
        }
        // Include both partially visible rows. The last row may extend past the clip.
        val capacity = (constraints.maxHeight + rowPixels - 1) / rowPixels + GUTTER_BATCH_ROWS
        val start = first
        Column(
            Modifier
                .wrapContentHeight(align = Alignment.Top, unbounded = true)
                .offset { IntOffset(0, top + (wraps?.top(start) ?: (start * rowPixels)) - scroll.value) },
        ) {
            for (index in start until minOf(start + capacity, count)) {
                key(index) { row(index) }
            }
        }
    }
}

/**
 * Gutter bar color for a VCS line change marker.
 */
internal fun LineChangeMarker.toGutterColor(palette: IntelliJPalette): Color =
    when (this) {
        LineChangeMarker.ADDED -> palette.diffAddedGutter
        LineChangeMarker.MODIFIED -> palette.accent
        LineChangeMarker.DELETED -> palette.diffRemovedText
    }
