package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowRightAlt
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.editorTextStyle
import su.kidoz.jetaprog.editor.state.LineChangeMarker
import kotlin.math.roundToInt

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
    visibleSourceLines: List<Int> = (0 until lineCount).toList(),
) {
    // Calculate width based on number of digits
    val digits = lineCount.toString().length.coerceAtLeast(3)
    val grid = editorTextStyle()
    val digitWidth = with(LocalDensity.current) { (grid.fontSize * 0.65f).toDp() }
    val gutterWidth = maxOf(Dimensions.gutterDigitWidth.dp, digitWidth) * digits + Dimensions.gutterInsets.dp

    val listState = rememberLazyListState()
    val density = LocalDensity.current

    // The editor's scroll state is in physical pixels while the rows are laid out
    // from the sp line height, so the gutter must convert through the density or it
    // scrolls at the wrong rate on HiDPI. The sub-line remainder goes into the item
    // offset so the gutter tracks the editor per pixel instead of snapping to rows.
    val lineHeightPxF = with(density) { grid.lineHeight.toPx() }
    val rowHeight = with(density) { lineHeightPxF.toDp() }

    LaunchedEffect(scrollState.value, visibleSourceLines, lineHeightPxF) {
        val firstVisibleLine = (scrollState.value / lineHeightPxF).toInt()
        if (firstVisibleLine in visibleSourceLines.indices) {
            val remainderPx = (scrollState.value - firstVisibleLine * lineHeightPxF).roundToInt()
            listState.scrollToItem(firstVisibleLine, remainderPx)
        }
    }

    Row(
        modifier =
            modifier
                .width(gutterWidth)
                .background(LocalIntelliJColors.current.gutterBackground),
    ) {
        // Fold markers column
        Box(
            modifier =
                Modifier
                    .width(16.dp)
                    .fillMaxHeight(),
        ) {
            LazyColumn(state = listState) {
                items(visibleSourceLines.size) { index ->
                    val lineNumber = visibleSourceLines[index] + 1
                    val foldRegion = foldRegions.find { it.startLine == lineNumber }

                    Box(
                        modifier =
                            Modifier
                                .height(rowHeight)
                                .width(16.dp)
                                .then(
                                    if (foldRegion == null) {
                                        Modifier.clickable { onToggleBreakpoint(lineNumber) }
                                    } else {
                                        Modifier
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
                                            .size(12.dp)
                                            .hoverable(interactionSource)
                                            .clickable { onToggleFold(foldRegion) },
                                )
                            }

                            lineNumber == executionLine -> {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowRightAlt,
                                    contentDescription = "Execution line",
                                    tint = LocalIntelliJColors.current.warning,
                                    modifier = Modifier.size(15.dp),
                                )
                            }

                            lineNumber in breakpointLines -> {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(10.dp)
                                            .clip(CircleShape)
                                            .background(LocalIntelliJColors.current.breakpointRed),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Divider line
        Box(
            modifier =
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(LocalIntelliJColors.current.divider),
        )

        // Line numbers column
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f),
        ) {
            items(visibleSourceLines.size) { index ->
                val lineNumber = visibleSourceLines[index] + 1
                val isCurrentLine = lineNumber == currentLine

                Box(
                    modifier =
                        Modifier
                            .height(rowHeight)
                            .padding(end = 8.dp)
                            .background(
                                if (isCurrentLine) {
                                    LocalIntelliJColors.current.editorCaretRow
                                } else {
                                    Color.Transparent
                                },
                            ),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    lineChangeMarkers[lineNumber - 1]?.let { marker ->
                        Box(
                            modifier =
                                Modifier
                                    .align(
                                        if (marker == LineChangeMarker.DELETED) {
                                            Alignment.BottomStart
                                        } else {
                                            Alignment.CenterStart
                                        },
                                    ).width(3.dp)
                                    .height(if (marker == LineChangeMarker.DELETED) 5.dp else rowHeight)
                                    .background(marker.toGutterColor()),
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
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
        }

        // Right edge border
        Box(
            modifier =
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(LocalIntelliJColors.current.divider),
        )
    }
}

/**
 * Gutter bar color for a VCS line change marker.
 */
@Composable
private fun LineChangeMarker.toGutterColor(): Color =
    when (this) {
        LineChangeMarker.ADDED -> LocalIntelliJColors.current.diffAddedGutter
        LineChangeMarker.MODIFIED -> LocalIntelliJColors.current.accent
        LineChangeMarker.DELETED -> LocalIntelliJColors.current.diffRemovedText
    }
