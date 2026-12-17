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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowRightAlt
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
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
    onToggleBreakpoint: (Int) -> Unit = {},
    lineChangeMarkers: Map<Int, LineChangeMarker> = emptyMap(),
    visibleSourceLines: List<Int> = UnfoldedLines(lineCount.coerceAtLeast(0)),
    testTargets: Map<Int, String> = emptyMap(),
    onTest: (String, Boolean) -> Unit = { _, _ -> },
) {
    // Calculate width based on number of digits
    val digits = lineCount.toString().length.coerceAtLeast(3)
    val grid = editorTextStyle()
    val digitWidth = with(LocalDensity.current) { (grid.fontSize * 0.65f).toDp() }
    val gutterWidth = maxOf(Dimensions.gutterDigitWidth.dp, digitWidth) * digits + Dimensions.gutterInsets.dp

    val rowPixels = with(LocalDensity.current) { grid.lineHeight.roundToPx().coerceAtLeast(1) }
    val wraps = (visibleSourceLines as? WrappedGutter)?.grid

    Row(
        modifier =
            modifier
                .width(if (testTargets.isEmpty()) gutterWidth else gutterWidth + Dimensions.iconMd.dp)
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
                Box(
                    modifier =
                        Modifier
                            .width(Dimensions.iconMd.dp)
                            .fillMaxHeight()
                            .then(
                                if (foldRegion != null) {
                                    Modifier.clickable { onToggleFold(foldRegion) }
                                } else {
                                    val action = if (lineNumber in breakpointLines) "Remove" else "Set"
                                    Modifier
                                        .semantics {
                                            contentDescription = "$action breakpoint on line $lineNumber"
                                        }.clickable { onToggleBreakpoint(lineNumber) }
                                },
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        foldRegion != null -> {
                            val interactionSource = remember { MutableInteractionSource() }
                            val isHovered by interactionSource.collectIsHoveredAsState()

                            Icon(
                                imageVector =
                                    if (foldRegion.isFolded) {
                                        Icons.AutoMirrored.Filled.KeyboardArrowRight
                                    } else {
                                        Icons.Default.KeyboardArrowDown
                                    },
                                contentDescription =
                                    (if (foldRegion.isFolded) "Expand" else "Collapse") +
                                        foldRegion.label
                                            .takeIf { it.isNotEmpty() }
                                            ?.let { " $it" }
                                            .orEmpty(),
                                tint =
                                    if (isHovered) {
                                        LocalIntelliJColors.current.textPrimary
                                    } else {
                                        LocalIntelliJColors.current.textSecondary
                                    },
                                modifier =
                                    Modifier
                                        .size(Dimensions.iconXs.dp)
                                        .hoverable(interactionSource),
                            )
                        }

                        lineNumber == executionLine -> {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowRightAlt,
                                contentDescription = "Execution line",
                                tint = LocalIntelliJColors.current.warning,
                                modifier = Modifier.size(Dimensions.iconMd.dp),
                            )
                        }

                        lineNumber in breakpointLines -> {
                            Box(
                                modifier =
                                    Modifier
                                        .size(Dimensions.breakpointDiameter.dp)
                                        .clip(CircleShape)
                                        .background(LocalIntelliJColors.current.breakpointRed),
                            )
                        }
                    }
                }
                if (testTargets.isNotEmpty()) {
                    val node = testTargets[lineNumber]
                    Box(Modifier.width(Dimensions.iconMd.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        if (node != null) {
                            var expanded by remember(node) { mutableStateOf(false) }
                            Icon(
                                Icons.Default.PlayArrow,
                                contentDescription = "Run or debug $node",
                                modifier = Modifier.size(Dimensions.iconMd.dp).clickable { expanded = true },
                                tint = LocalIntelliJColors.current.success,
                            )
                            DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                for (debug in listOf(false, true)) {
                                    DropdownMenuItem(
                                        text = { Text(if (debug) "Debug test" else "Run test") },
                                        onClick = {
                                            expanded = false
                                            onTest(node, debug)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    lineChangeMarkers[lineNumber - 1]?.let { marker ->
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
