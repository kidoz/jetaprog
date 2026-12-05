package su.kidoz.jetaprog.app.ui.editor

import kotlin.math.max

/**
 * Where a document sits on the minimap and where the viewport slider is over it, as VS Code
 * places them: lines run from the top at a fixed pitch until they no longer fit, and a longer
 * document is squeezed whole into the same height.
 *
 * Distances are device pixels. [LINE_PITCH] per line looks the same on every display scale,
 * while [lineHeight] is the editor's line height in logical pixels.
 *
 * @property height Minimap height.
 * @property lines Document lines shown on the minimap.
 * @property linePitch Device px per document line: [LINE_PITCH] while every line has a row of
 * its own, and what squeezes the whole document in otherwise.
 * @property sliderTop Top of the viewport slider.
 * @property sliderHeight Height of the viewport slider.
 * @property viewportHeight Editor viewport height in logical px.
 * @property lineHeight Editor line height in logical px.
 */
internal data class MinimapLayout(
    val height: Float,
    val lines: Int,
    val linePitch: Float,
    val sliderTop: Float,
    val sliderHeight: Float,
    private val viewportHeight: Float,
    private val lineHeight: Float,
) {
    /** The document line drawn on [row]. */
    fun lineAt(row: Int): Int = lineAt(row, lines, height)

    /** Where the slider belongs once the viewport is scrolled to [scrollOffset]. */
    fun sliderTopFor(scrollOffset: Float): Float = scrollOffset / lineHeight * linePitch

    /** The scroll offset that puts the slider's top at [top]. */
    fun scrollOffsetForSliderTop(top: Float): Float = top / linePitch * lineHeight

    /** The scroll offset that puts the minimap's spot [y] in the middle of the viewport. */
    fun scrollOffsetCenteredOn(y: Float): Float = scrollOffsetForSliderTop(y) - viewportHeight / 2

    internal companion object {
        /** Device px from the top of one minimap line to the next. */
        const val LINE_PITCH = 2f

        /** Device px painted for a line's characters; the rest of the pitch is the gap to the next line. */
        const val BLOCK_HEIGHT = 1f

        /** Rows of [LINE_PITCH] that fit in a minimap [height] device px tall. */
        fun rowCount(height: Float): Int = (height / LINE_PITCH).toInt()

        /** The line drawn on [row] of a minimap [height] device px tall showing [lines] lines. */
        fun lineAt(
            row: Int,
            lines: Int,
            height: Float,
        ): Int {
            val rows = rowCount(height)
            return if (rows == 0 || lines <= rows) row else (row.toLong() * lines / rows).toInt()
        }

        /**
         * Lays a document of [lines] lines onto a minimap [height] device px tall, with the slider
         * for a viewport scrolled to [scrollOffset] and [viewportHeight] px tall. [minSliderHeight]
         * keeps the slider grabbable in documents so long that its share of the minimap would be a
         * hairline.
         */
        fun of(
            lines: Int,
            height: Float,
            scrollOffset: Float,
            viewportHeight: Float,
            lineHeight: Float,
            minSliderHeight: Float,
        ): MinimapLayout {
            val shown = lines.coerceAtLeast(1)
            val rowHeight = lineHeight.coerceAtLeast(1f)
            val pitch = if (shown > rowCount(height)) height / shown else LINE_PITCH
            val sliderHeight = max(viewportHeight / rowHeight * pitch, minSliderHeight).coerceAtMost(height)
            return MinimapLayout(
                height = height,
                lines = shown,
                linePitch = pitch,
                sliderTop =
                    (scrollOffset / rowHeight * pitch).coerceIn(0f, (height - sliderHeight).coerceAtLeast(0f)),
                sliderHeight = sliderHeight,
                viewportHeight = viewportHeight,
                lineHeight = rowHeight,
            )
        }
    }
}
