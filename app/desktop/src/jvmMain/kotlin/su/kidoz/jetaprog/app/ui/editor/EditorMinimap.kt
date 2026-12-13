package su.kidoz.jetaprog.app.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.IntelliJPalette
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.editor.syntax.TokenList
import su.kidoz.jetaprog.editor.syntax.highlighting.SyntaxTheme
import kotlin.math.ceil
import kotlin.math.min

/** Share of the slider's color while the pointer is elsewhere. */
private const val SLIDER_ALPHA = 0.35f

/** Share of the slider's color while the pointer hovers it or drags it. */
private const val SLIDER_ACTIVE_ALPHA = 0.75f

/** Device px kept clear between the stripe gutter and the first character column. */
private const val GUTTER_GAP_DEVICE_PX = 1f

/**
 * The editor's minimap, as in VS Code: the file's lines drawn in their syntax colors down a
 * strip beside the editor, with the viewport marked by a slider.
 *
 * Lines sit two device pixels apart from the top until they run out of room; a longer document
 * is squeezed whole into the strip instead. A click centres the viewport on the spot, dragging
 * the slider scrolls with the pointer, and the wheel scrolls the editor. Diagnostics colour their
 * characters and leave a stripe in the gutter at the left edge.
 *
 * @param index Line starts for the document.
 * @param tokens Tokens of the document, for their colors.
 * @param sourceLines Document line shown on each line of the editor, as folding projects it.
 * @param marks Diagnostics painted over the tokens.
 * @param theme Source of the token colors.
 * @param scrollState The editor's vertical scroll.
 * @param lineHeightPx Editor line height in logical px.
 */
@Composable
internal fun EditorMinimap(
    index: EditorLineIndex,
    tokens: TokenList,
    sourceLines: List<Int>,
    marks: List<MinimapMark>,
    theme: SyntaxTheme,
    scrollState: ScrollState,
    lineHeightPx: Float,
    modifier: Modifier = Modifier,
) {
    val palette = LocalIntelliJColors.current
    val density = LocalDensity.current
    // Geometry is laid out in device pixels, so a line is as thick on a HiDPI display as on any other.
    val devicePx = 1f / density.density
    val gutterDevice = with(density) { ceil(Dimensions.editorMinimapGutterWidth.dp.toPx() * this.density) }
    val textLeftDevice = gutterDevice + GUTTER_GAP_DEVICE_PX
    val columns =
        with(density) {
            (Dimensions.editorMinimapWidth.dp.toPx() * this.density - textLeftDevice).toInt().coerceAtLeast(1)
        }
    val lines = remember(index, tokens, theme, marks, columns) { MinimapLines(index, tokens, theme, marks, columns) }
    val minSliderHeight = with(density) { Dimensions.editorMinimapSliderMinHeight.dp.toPx() * this.density }

    val layoutOf =
        remember(scrollState, sourceLines.size, lineHeightPx, minSliderHeight) {
            { heightDevice: Float ->
                MinimapLayout.of(
                    lines = sourceLines.size,
                    height = heightDevice,
                    scrollOffset = scrollState.value.toFloat(),
                    viewportHeight = scrollState.viewportSize.toFloat(),
                    lineHeight = lineHeightPx,
                    minSliderHeight = minSliderHeight,
                    maxScrollOffset = scrollState.maxValue.toFloat(),
                )
            }
        }
    val currentLayoutOf by rememberUpdatedState(layoutOf)

    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    var dragging by remember { mutableStateOf(false) }

    Box(
        modifier
            .width(Dimensions.editorMinimapWidth.dp)
            .fillMaxHeight()
            .background(palette.gutterBackground)
            .semantics { contentDescription = "Minimap" }
            .hoverable(interactionSource)
            // Reversed as the editor's own container is, so the wheel moves the content the same way.
            .scrollable(scrollState, Orientation.Vertical, reverseDirection = true)
            .pointerInput(scrollState) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    // A finger drags the content through the scrollable, as it does in any scroll container.
                    if (down.type != PointerType.Mouse) return@awaitEachGesture
                    down.consume()
                    dragging = true
                    try {
                        val scale = this@pointerInput.density

                        fun layout(): MinimapLayout = currentLayoutOf(size.height * scale)
                        val pressY = down.position.y * scale
                        var grabOffset = pressY - layout().sliderTop
                        if (grabOffset !in 0f..layout().sliderHeight) {
                            // Outside the slider: centre the viewport on the click, then hold on to it there.
                            scrollState.dispatchRawDelta(layout().scrollOffsetCenteredOn(pressY) - scrollState.value)
                            grabOffset = pressY - layout().sliderTop
                        }
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull() ?: break
                            if (!change.pressed) break
                            change.consume()
                            val sliderTop = change.position.y * scale - grabOffset
                            val scroll = layout().scrollOffsetForSliderTop(sliderTop)
                            scrollState.dispatchRawDelta(scroll - scrollState.value)
                        }
                    } finally {
                        dragging = false
                    }
                }
            },
    ) {
        MinimapRows(lines, sourceLines, textLeftDevice * devicePx, gutterDevice * devicePx)
        MinimapSlider(palette, layoutOf, devicePx, hovered || dragging)
    }
}

/**
 * The document's lines. The canvas keeps a layer of its own, so that the editor redrawing on
 * every scroll frame leaves it alone.
 */
@Composable
private fun MinimapRows(
    lines: MinimapLines,
    sourceLines: List<Int>,
    textLeftPx: Float,
    gutterPx: Float,
) {
    Canvas(
        Modifier
            .fillMaxSize()
            .graphicsLayer(),
    ) {
        val devicePx = 1f / density
        val heightDevice = size.height / devicePx
        // A squeezed document fills every row; a shorter one stops at its last line.
        val rowCount = min(MinimapLayout.rowCount(heightDevice), sourceLines.size)
        for (row in 0 until rowCount) {
            val y = row * MinimapLayout.LINE_PITCH * devicePx
            val first = MinimapLayout.lineAt(row, sourceLines.size, heightDevice)
            val limit = MinimapLayout.lineAt(row + 1, sourceLines.size, heightDevice)
            // Vary the sample within each group so a repeated block cannot always land on
            // its blank separator. Try one neighbouring line without scanning the whole file.
            val span = limit - first
            val sample = first + row % span
            val runs =
                lines.runs(sourceLines[sample]).ifEmpty {
                    if (span == 1) emptyList() else lines.runs(sourceLines[first + (row + 1) % span])
                }
            for (run in runs) {
                drawRect(
                    color = run.color,
                    topLeft = Offset(textLeftPx + run.column * devicePx, y),
                    size = Size(run.length * devicePx, MinimapLayout.BLOCK_HEIGHT * devicePx),
                )
            }
            // A squeezed row stands for a run of lines, and any of their diagnostics marks it.
            val until = sourceLines.getOrElse(limit) { lines.lineCount }
            lines.stripe(sourceLines[first], until)?.let { color ->
                drawRect(color, topLeft = Offset(0f, y), size = Size(gutterPx, MinimapLayout.LINE_PITCH * devicePx))
            }
        }
    }
}

/** The slider over the part of the document the editor shows. */
@Composable
private fun MinimapSlider(
    palette: IntelliJPalette,
    layoutOf: (Float) -> MinimapLayout,
    devicePx: Float,
    active: Boolean,
) {
    Canvas(Modifier.fillMaxSize()) {
        val layout = layoutOf(size.height / devicePx)
        val color =
            if (active) {
                palette.scrollbarThumbHover.copy(alpha = SLIDER_ACTIVE_ALPHA)
            } else {
                palette.scrollbarThumb.copy(alpha = SLIDER_ALPHA)
            }
        drawRect(
            color = color,
            topLeft = Offset(0f, layout.sliderTop * devicePx),
            size = Size(size.width, layout.sliderHeight * devicePx),
        )
    }
}
